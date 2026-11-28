package com.edgedeck.app.feature.live

import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.ConversationRepository
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.Metric
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.PerformanceRecord
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/* Fakes and synthetic PCM for the Live tests (own copies, independent of the chat test fakes). */

const val SR = 16_000

/** Sine tone: RMS = amplitude / √2. */
fun tone(ms: Int, amplitude: Int = 6000, hz: Double = 300.0): ShortArray {
    val n = SR * ms / 1000
    return ShortArray(n) { i -> (amplitude * sin(2 * PI * hz * i / SR)).toInt().toShort() }
}

/** Seeded Gaussian noise: RMS ≈ amplitude. */
fun noise(ms: Int, amplitude: Int = 30, seed: Long = 7L): ShortArray {
    val r = Random(seed)
    val n = SR * ms / 1000
    return ShortArray(n) { (r.nextGaussian() * amplitude).toInt().coerceIn(-32768, 32767).toShort() }
}

fun pcm(vararg parts: ShortArray): ShortArray {
    val out = ShortArray(parts.sumOf { it.size })
    var o = 0
    for (p in parts) {
        p.copyInto(out, o)
        o += p.size
    }
    return out
}

/** Quiet lead-in (calibration) + 500 ms of speech + enough silence to end the utterance. */
fun utterance(): ShortArray = pcm(noise(400), tone(500), noise(900, seed = 11L))

val testStats = GenerationStats(backend = BackendKind.CPU, wallTtftMs = 120, runtimeDecodeTokens = 7)

class LiveFakeEngine : InferenceEngine {
    override val state = MutableStateFlow<EngineState>(EngineState.Ready("m1", BackendKind.CPU, 10, Metric.Unavailable("test")))
    override val backendStatus: StateFlow<List<BackendStatus>> = MutableStateFlow(emptyList())
    val events = Channel<GenerationEvent>(Channel.UNLIMITED)
    val generated = mutableListOf<Conversation>()
    var stops = 0
    /** What the runtime emits when stop() is called (null = nothing). */
    var onStop: GenerationEvent? = GenerationEvent.Stopped(testStats)

    override suspend fun load(model: ModelEntry, backend: BackendKind, settings: AppSettings): EngineState = state.value
    override suspend fun unload() {
        state.value = EngineState.Idle
    }

    override fun generate(conversation: Conversation): Flow<GenerationEvent> = flow {
        generated += conversation
        for (e in events) emit(e)
    }

    override fun stop() {
        stops++
        onStop?.let { events.trySend(it) }
    }
}

class LiveFakeConversations(initial: List<Conversation>) : ConversationRepository {
    val state = MutableStateFlow(initial)
    override val conversations: Flow<List<Conversation>> = state
    override fun observe(id: String): Flow<Conversation?> = state.map { list -> list.firstOrNull { it.id == id } }
    override suspend fun create(modelId: String?, params: GenerationParams, systemPrompt: String): Conversation {
        val c = Conversation("new", "New chat", modelId, 0, 0, params = params, systemPrompt = systemPrompt)
        state.update { it + c }
        return c
    }
    override suspend fun upsert(conversation: Conversation) = state.update { list ->
        if (list.any { it.id == conversation.id }) list.map { if (it.id == conversation.id) conversation else it } else list + conversation
    }
    override suspend fun delete(id: String) = state.update { list -> list.filterNot { it.id == id } }
    fun get(id: String) = state.value.first { it.id == id }
}

class LiveFakePerfLog : PerformanceLogRepository {
    override val records = MutableStateFlow<List<PerformanceRecord>>(emptyList())
    override suspend fun add(record: PerformanceRecord) = records.update { it + record }
    override suspend fun clear() {
        records.value = emptyList()
    }
}

class FakeSpeaker : LiveSpeaker {
    override val speaking = MutableStateFlow(false)
    val spoken = mutableListOf<String>()
    var stops = 0
    override fun speak(text: String) {
        spoken += text
        speaking.value = true
    }
    override fun stop() {
        stops++
        speaking.value = false
    }
    /** The TTS queue played out. */
    fun finish() {
        speaking.value = false
    }
}

class FakeMediaStore : LiveMediaStore {
    var n = 0
    override suspend fun saveAudio(pcm: ShortArray, sampleRate: Int) = Attachment(
        id = "a${n++}", kind = AttachmentKind.AUDIO, filePath = "/files/attachments/a.wav", mimeType = "audio/wav",
        sizeBytes = 44L + pcm.size * 2, durationMs = pcm.size * 1000L / sampleRate, source = ATTACHMENT_SOURCE_LIVE,
    )
    override suspend fun saveImage(frame: CapturedFrame) = Attachment(
        id = "i${n++}", kind = AttachmentKind.IMAGE, filePath = "/files/attachments/i.jpg", mimeType = "image/jpeg",
        sizeBytes = frame.jpeg.size.toLong(), widthPx = frame.width, heightPx = frame.height, source = ATTACHMENT_SOURCE_LIVE,
    )
}
