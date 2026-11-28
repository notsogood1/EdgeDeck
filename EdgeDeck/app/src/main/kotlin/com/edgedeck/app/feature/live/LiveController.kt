package com.edgedeck.app.feature.live

import com.edgedeck.domain.Attachment
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.ConversationRepository
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.PerformanceLogRepository
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Spoken output (Android TextToSpeech in the app, a fake in tests). */
interface LiveSpeaker {
    /** True from the first queued piece until the queue has played out or [stop] was called. */
    val speaking: StateFlow<Boolean>
    /** Queues [text] after anything already queued (TextToSpeech.QUEUE_ADD). */
    fun speak(text: String)
    /** Stops playback and drops the queue. */
    fun stop()
}

enum class LivePhase { IDLE, LISTENING, HEARING, THINKING, RESPONDING }

data class LiveState(
    val phase: LivePhase = LivePhase.IDLE,
    val listening: Boolean = false,
    /** Mic level 0..1 for the indicator (RMS / 4000, clipped). */
    val level: Float = 0f,
    val user: UserTurnCaption? = null,
    val reply: String = "",
    val replyStopped: Boolean = false,
    val replyError: String? = null,
    val replyStats: String? = null,
    /** Last problem worth showing (save failure, mic failure, model not ready...). */
    val notice: String? = null,
    val completedTurns: Int = 0,
)

/**
 * The live turn loop: mic PCM → [EnergyVad] → on utterance end save WAV (+ newest camera JPEG),
 * persist a USER message with empty text and those attachments, stream [InferenceEngine.generate],
 * speak sentence by sentence as tokens arrive, persist the MODEL message + GENERATION record.
 *
 * Barge-in: while the reply is streaming or being spoken, speech detected by the VAD stops TTS
 * and calls [InferenceEngine.stop]; that speech becomes the next turn. With barge-in off, mic audio
 * is discarded while a turn is in progress.
 *
 * All methods must be called from [scope]'s (serial) dispatcher; the app uses a single-threaded
 * view of Dispatchers.Default, tests a test dispatcher.
 */
class LiveController(
    private val engine: InferenceEngine,
    private val conversations: ConversationRepository,
    private val perfLog: PerformanceLogRepository,
    private val speaker: LiveSpeaker,
    private val media: LiveMediaStore,
    private val frames: FrameSource,
    private val scope: CoroutineScope,
    private val modelName: suspend (modelId: String) -> String = { it },
    vadConfig: VadConfig = VadConfig(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** After InferenceEngine.stop(), how long to wait for the runtime's Stopped event before cancelling. */
    private val stopGraceMs: Long = 5_000L,
    /** Threshold multiplier while TTS is playing (speaker echo resistance). */
    private val speakingThresholdBoost: Double = 2.0,
) {
    private val vad = EnergyVad(vadConfig)
    private val _state = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = _state.asStateFlow()

    /** Conversation the turns are appended to. */
    var conversationId: String? = null

    /** Barge-in (default on). Off: mic input is ignored while a turn is in progress. */
    var bargeInEnabled: Boolean = true

    /** Attach the newest camera frame to each turn (vision model + camera on). */
    var attachCameraFrame: Boolean = false

    private class Turn(val id: Long) {
        @Volatile var interrupted = false
        @Volatile var generating = false
        var job: Job? = null
    }

    private var turnSeq = 0L
    private var current: Turn? = null
    private var stage: LivePhase? = null // THINKING / RESPONDING while a turn runs
    private var micJob: Job? = null

    private val turnActive: Boolean get() = current?.job?.isActive == true

    // ---- Mic -------------------------------------------------------------------------------

    /** Starts consuming [pcm] (16 kHz mono PCM16 chunks). Errors end listening and show a notice. */
    fun startListening(pcm: Flow<ShortArray>) {
        if (micJob?.isActive == true) return
        vad.reset()
        _state.update { it.copy(listening = true) }
        publish()
        micJob = scope.launch {
            try {
                pcm.collect { onPcm(it) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _state.update { it.copy(notice = "Microphone stopped: ${t.message ?: t::class.java.simpleName}") }
            } finally {
                _state.update { it.copy(listening = false, level = 0f) }
                vad.reset()
                publish()
            }
        }
    }

    fun stopListening() {
        micJob?.cancel()
        micJob = null
        vad.reset()
        _state.update { it.copy(listening = false, level = 0f) }
        publish()
    }

    /** One chunk of mic audio. */
    fun onPcm(chunk: ShortArray) {
        val speaking = speaker.speaking.value
        val busy = turnActive || speaking
        val bargeable = speaking || stage == LivePhase.RESPONDING
        if (busy && !(bargeInEnabled && bargeable)) {
            // Not recorded: dropped without analysis, so nothing of it is kept.
            vad.reset()
            _state.update { it.copy(level = 0f) }
            publish()
            return
        }
        vad.thresholdBoost = if (speaking) speakingThresholdBoost else 1.0
        val events = vad.process(chunk)
        _state.update { it.copy(level = (vad.level / 4000.0).toFloat().coerceIn(0f, 1f)) }
        for (e in events) {
            when (e) {
                VadEvent.SpeechStarted -> if (busy) interrupt()
                is VadEvent.SpeechEnded -> startTurn(TurnInput(text = "", pcm = e.pcm))
            }
        }
        publish()
    }

    // ---- Turns -----------------------------------------------------------------------------

    private class TurnInput(val text: String, val pcm: ShortArray?)

    /** Typed question (camera-text mode). Interrupts a running turn first. Returns false if blank. */
    fun submitText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (turnActive || speaker.speaking.value) interrupt()
        startTurn(TurnInput(text = trimmed, pcm = null))
        return true
    }

    /** Barge-in / Stop: stops speech and asks the runtime to stop the generation. */
    fun interrupt() {
        speaker.stop()
        val t = current ?: return
        if (t.job?.isActive != true) return
        t.interrupted = true
        if (t.generating) {
            engine.stop()
            val job = t.job
            scope.launch {
                delay(stopGraceMs)
                if (job?.isActive == true) job.cancel()
            }
        }
    }

    /** Leaving / background: stop mic, speech and generation. */
    fun pause() {
        stopListening()
        interrupt()
    }

    private fun startTurn(input: TurnInput) {
        val previous = current?.job?.takeIf { it.isActive }
        val turn = Turn(++turnSeq)
        current = turn
        turn.job = scope.launch {
            if (previous != null) {
                // Let the interrupted turn persist its partial reply first, so messages stay in order.
                withTimeoutOrNull(stopGraceMs) { previous.join() } ?: previous.cancelAndJoin()
            }
            runTurn(turn, input)
        }
    }

    private suspend fun runTurn(turn: Turn, input: TurnInput) {
        stage = LivePhase.THINKING
        _state.update {
            it.copy(
                user = UserTurnCaption(input.text.takeIf { input.pcm == null }, input.pcm?.let { p -> p.size * 1000L / LIVE_SAMPLE_RATE }, false),
                reply = "", replyStopped = false, replyError = null, replyStats = null, notice = null,
            )
        }
        publish()
        try {
            val reply = generateTurn(turn, input)
            if (reply != null) {
                // Stay in RESPONDING until the queued speech has played (or was stopped by barge-in).
                speaker.speaking.first { !it }
                _state.update { it.copy(completedTurns = it.completedTurns + 1) }
            }
        } finally {
            if (current === turn) stage = null
            publish()
        }
    }

    /** Returns the final reply, or null if nothing was sent to the model. */
    private suspend fun generateTurn(turn: Turn, input: TurnInput): LiveReply? {
        val conversationId = conversationId ?: return fail("No conversation is open.")
        val base = conversations.observe(conversationId).first() ?: return fail("The conversation was deleted.")
        val ready = engine.state.value as? EngineState.Ready
            ?: return fail("No model is loaded. Load the conversation's model in Chat, then come back.")
        if (base.modelId != null && base.modelId != ready.modelId) {
            return fail("Another model is loaded than this conversation's. Switch models in Chat first.")
        }
        if (turn.interrupted) return null

        val attachments = ArrayList<Attachment>(2)
        try {
            if (attachCameraFrame) {
                val frame = frames.capture()
                if (frame != null) attachments += media.saveImage(frame)
            }
            if (input.pcm != null) attachments += media.saveAudio(input.pcm, LIVE_SAMPLE_RATE)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return fail("Could not save the turn's media: ${t.message ?: t::class.java.simpleName}")
        }
        val withImage = attachments.any { it.kind == com.edgedeck.domain.AttachmentKind.IMAGE }
        _state.update { s -> s.copy(user = s.user?.copy(withImage = withImage)) }

        val now = clock()
        val user = ChatMessage(
            id = newId(), role = ChatRole.USER, text = input.text, createdAtEpochMs = now, attachments = attachments,
        )
        val firstUser = base.messages.none { it.role == ChatRole.USER }
        val withUser = base.copy(
            modelId = base.modelId ?: ready.modelId,
            title = if (firstUser) liveTitle(input.text) else base.title,
            messages = base.messages + user,
            updatedAtEpochMs = now,
        )
        try {
            conversations.upsert(withUser)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return fail("Could not save your turn: ${t.message ?: t::class.java.simpleName}")
        }

        val messageId = newId()
        val startedAt = clock()
        val splitter = SentenceSplitter()
        var reply = LiveReply()
        turn.generating = true
        try {
            engine.generate(withUser)
                .transformWhile { emit(it); it is GenerationEvent.Token }
                .collect { event ->
                    reply = reply.apply(event)
                    if (event is GenerationEvent.Token) {
                        if (stage != LivePhase.RESPONDING) {
                            stage = LivePhase.RESPONDING
                            publish()
                        }
                        if (!turn.interrupted) splitter.add(event.text).forEach(speaker::speak)
                        val text = reply.text
                        _state.update { it.copy(reply = text) }
                    }
                }
            reply = reply.interrupted(stoppedByUser = turn.interrupted, reason = null)
        } catch (ce: CancellationException) {
            reply = reply.interrupted(stoppedByUser = true, reason = null)
            withContext(NonCancellable) { persistReply(conversationId, messageId, startedAt, reply, ready) }
            throw ce
        } catch (t: Throwable) {
            reply = reply.interrupted(stoppedByUser = false, reason = t.message ?: t::class.java.simpleName)
        } finally {
            turn.generating = false
        }
        if (!turn.interrupted) splitter.flush()?.let(speaker::speak)
        persistReply(conversationId, messageId, startedAt, reply, ready)
        return reply
    }

    private suspend fun persistReply(
        conversationId: String,
        messageId: String,
        startedAt: Long,
        reply: LiveReply,
        ready: EngineState.Ready,
    ) {
        _state.update {
            it.copy(
                reply = reply.text,
                replyStopped = reply.stopped,
                replyError = reply.error,
                replyStats = reply.stats?.let(::liveStatsLine),
            )
        }
        try {
            val latest = conversations.observe(conversationId).first()
            if (latest != null) {
                conversations.upsert(
                    latest.copy(messages = latest.messages + reply.toMessage(messageId, startedAt), updatedAtEpochMs = clock()),
                )
            }
            liveGenerationRecord(newId(), clock(), ready.modelId, modelName(ready.modelId), ready.backend, reply)
                ?.let { perfLog.add(it) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            _state.update { it.copy(notice = "Could not save the reply: ${t.message ?: t::class.java.simpleName}") }
        }
    }

    private fun fail(message: String): LiveReply? {
        _state.update { it.copy(notice = message, user = null) }
        return null
    }

    private fun publish() {
        val s = _state.value
        val phase = when {
            vad.inSpeech -> LivePhase.HEARING
            stage != null -> stage!!
            speaker.speaking.value -> LivePhase.RESPONDING
            s.listening -> LivePhase.LISTENING
            else -> LivePhase.IDLE
        }
        if (phase != s.phase) _state.update { it.copy(phase = phase) }
    }
}
