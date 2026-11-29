package com.edgedeck.app.feature.live

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.PerformanceRecord
import java.util.Locale

/* Pure Live-mode logic (no Android), unit-tested directly. Small helpers are duplicated from
 * feature/chat on purpose so the two features can change independently. */

/** System prompt of a conversation created from Live mode (only then; existing chats keep theirs). */
const val LIVE_SYSTEM_PROMPT = "You are a helpful live assistant. Answer briefly and conversationally."

/** Title of a conversation whose first user turn was voice only. */
const val LIVE_VOICE_TITLE = "Live voice chat"

/** Route argument meaning "create a new live conversation with the loaded model". */
const val NEW_LIVE_CONVERSATION = "new"

/** Frames older than this are not sent (the camera stalled or was just switched). */
const val MAX_FRAME_AGE_MS = 3_000L

/** What the loaded model accepts, with the evidence the library recorded. */
data class LiveCapabilities(
    val vision: Boolean,
    val audio: Boolean,
    val visionEvidence: String,
    val audioEvidence: String,
)

/** As [liveCapabilities], with modalities the loaded engine did not enable (e.g. NPU fallback to text only) turned off. */
fun liveCapabilities(entry: ModelEntry?, ready: EngineState.Ready?): LiveCapabilities {
    val caps = liveCapabilities(entry)
    if (ready == null || entry == null || ready.modelId != entry.id) return caps
    val why = ready.encoderFallback?.let { "off for this load (NPU fallback: ${it.summary})" } ?: return caps
    return caps.copy(
        vision = caps.vision && ready.visionBackend != null,
        audio = caps.audio && ready.audioBackend != null,
        visionEvidence = if (caps.vision && ready.visionBackend == null) "Vision $why" else caps.visionEvidence,
        audioEvidence = if (caps.audio && ready.audioBackend == null) "Audio $why" else caps.audioEvidence,
    )
}

fun liveCapabilities(entry: ModelEntry?): LiveCapabilities {
    val inspection = entry?.inspection
        ?: return LiveCapabilities(
            vision = false, audio = false,
            visionEvidence = if (entry == null) "No model entry" else "Model not inspected (${entry.inspectionError ?: "no ModelInfo"})",
            audioEvidence = if (entry == null) "No model entry" else "Model not inspected (${entry.inspectionError ?: "no ModelInfo"})",
        )
    val m = inspection.modalities
    return if (m != null) {
        LiveCapabilities(m.vision, m.audio, m.visionEvidence, m.audioEvidence)
    } else {
        LiveCapabilities(
            vision = inspection.visionInput,
            audio = inspection.audioInput,
            visionEvidence = "LiteRT-LM ModelInfo input modalities",
            audioEvidence = "LiteRT-LM ModelInfo input modalities",
        )
    }
}

enum class LiveMode {
    /** Voice in (as audio) + camera frame with each turn. */
    VOICE_CAMERA,
    /** Voice in (as audio), no camera. */
    VOICE,
    /** Model has vision but no usable voice: typed question + camera frame. */
    CAMERA_TEXT,
    /** Nothing live can be sent. */
    NONE,
}

fun liveMode(caps: LiveCapabilities, micGranted: Boolean, cameraGranted: Boolean): LiveMode {
    val voice = caps.audio && micGranted
    val camera = caps.vision && cameraGranted
    return when {
        voice && camera -> LiveMode.VOICE_CAMERA
        voice -> LiveMode.VOICE
        camera -> LiveMode.CAMERA_TEXT
        else -> LiveMode.NONE
    }
}

/** Plain-language notes on what is and is not sent, and why. */
fun liveNotes(caps: LiveCapabilities, micGranted: Boolean, cameraGranted: Boolean): List<String> = buildList {
    if (!caps.audio) add("This model has no audio input (${caps.audioEvidence}), so your voice is not sent.")
    else if (!micGranted) add("Microphone permission not granted, so voice is off.")
    if (!caps.vision) add("This model has no vision input (${caps.visionEvidence}), so no camera is used.")
    else if (!cameraGranted) add("Camera permission not granted, so no frames are sent.")
}

/** Why Live cannot run right now (null = it can). */
sealed interface LiveBlock {
    data object NoConversation : LiveBlock
    data class EngineNotReady(val state: EngineState) : LiveBlock
    data class ModelMismatch(val conversationModelId: String, val loadedModelId: String) : LiveBlock
    data class Unsupported(val caps: LiveCapabilities) : LiveBlock
    /** Model supports something, but the permissions it needs were refused. */
    data class PermissionsDenied(val caps: LiveCapabilities) : LiveBlock
}

fun liveBlock(
    conversation: Conversation?,
    engine: EngineState,
    caps: LiveCapabilities,
    mode: LiveMode,
): LiveBlock? {
    if (conversation == null) return LiveBlock.NoConversation
    val ready = engine as? EngineState.Ready ?: return LiveBlock.EngineNotReady(engine)
    val convModel = conversation.modelId
    if (convModel != null && convModel != ready.modelId) return LiveBlock.ModelMismatch(convModel, ready.modelId)
    if (!caps.vision && !caps.audio) return LiveBlock.Unsupported(caps)
    if (mode == LiveMode.NONE) return LiveBlock.PermissionsDenied(caps)
    return null
}

/** Folds [GenerationEvent]s into one MODEL message (same rules as chat: nothing synthesized). */
data class LiveReply(
    val text: String = "",
    val chunks: Int = 0,
    val stats: GenerationStats? = null,
    val stopped: Boolean = false,
    val error: String? = null,
    val finished: Boolean = false,
) {
    fun apply(event: GenerationEvent): LiveReply = when (event) {
        is GenerationEvent.Token -> if (finished) this else copy(text = text + event.text, chunks = chunks + 1)
        is GenerationEvent.Completed -> copy(stats = event.stats, finished = true)
        is GenerationEvent.Stopped -> copy(stats = event.stats, stopped = true, finished = true)
        is GenerationEvent.Error -> copy(
            error = event.message.ifBlank { "Generation failed (the runtime gave no message)" },
            finished = true,
        )
    }

    fun interrupted(stoppedByUser: Boolean, reason: String?): LiveReply = when {
        finished -> this
        stoppedByUser -> copy(stopped = true, finished = true)
        else -> copy(error = reason ?: "Generation ended without a result from the runtime", finished = true)
    }

    fun toMessage(id: String, createdAtEpochMs: Long): ChatMessage = ChatMessage(
        id = id,
        role = ChatRole.MODEL,
        text = text,
        createdAtEpochMs = createdAtEpochMs,
        stats = stats,
        stopped = stopped,
        error = error,
    )
}

/** GENERATION performance record, or null when there is nothing real to record. */
fun liveGenerationRecord(
    id: String,
    epochMs: Long,
    modelId: String,
    modelName: String,
    engineBackend: BackendKind,
    reply: LiveReply,
): PerformanceRecord? {
    if (reply.stats == null && reply.error == null) return null
    return PerformanceRecord(
        id = id,
        epochMs = epochMs,
        modelId = modelId,
        modelName = modelName,
        backend = reply.stats?.backend ?: engineBackend,
        kind = PerformanceRecord.Kind.GENERATION,
        generation = reply.stats,
        error = reply.error,
    )
}

private const val NOT_REPORTED = "—"

/** Compact stats line under the live reply. Absent values are "—", never 0. */
fun liveStatsLine(stats: GenerationStats): String {
    val ttft = stats.wallTtftMs?.let { "$it ms" } ?: NOT_REPORTED
    val prefill = stats.runtimePrefillTokens?.let { "$it" } ?: NOT_REPORTED
    val decode = stats.runtimeDecodeTokPerSec?.let { "%.1f tok/s".format(Locale.ROOT, it) } ?: NOT_REPORTED
    return "TTFT (wall) $ttft · prefill tokens (runtime) $prefill · decode (runtime) $decode · ${stats.backend.name}"
}

/** Title from a typed first question (whitespace collapsed, cut at a word boundary). */
fun liveTitle(firstText: String, maxChars: Int = 40): String {
    val collapsed = firstText.trim().replace(Regex("\\s+"), " ")
    if (collapsed.isEmpty()) return LIVE_VOICE_TITLE
    if (collapsed.length <= maxChars) return collapsed
    val cut = collapsed.take(maxChars)
    val lastSpace = cut.lastIndexOf(' ')
    return (if (lastSpace >= maxChars / 2) cut.substring(0, lastSpace) else cut).trimEnd() + "…"
}

/** Caption for what the user sent in the current turn. */
data class UserTurnCaption(
    /** Typed text (camera-text mode); null for a voice turn. */
    val text: String?,
    /** Voice length, null for a typed turn. */
    val audioMs: Long?,
    val withImage: Boolean,
) {
    fun describe(): String = buildString {
        if (audioMs != null) {
            append("Voice sent to model as audio · ")
            append("%.1f s".format(Locale.ROOT, audioMs / 1000.0))
        } else {
            append(text.orEmpty())
        }
        if (withImage) append(if (audioMs != null) " · with camera frame" else "  (with camera frame)")
    }
}

/** A TTS voice reduced to the facts used for choosing one (pure, so the choice is testable). */
data class VoiceCandidate(
    val name: String,
    val locale: Locale,
    val networkRequired: Boolean,
    val notInstalled: Boolean,
    /** android.speech.tts.Voice quality constant (higher = better). */
    val quality: Int,
)

/**
 * Prefers an installed offline voice: exact locale, then same language; best quality first.
 * Returns null when no offline voice exists (the engine default is then used and labelled).
 */
fun pickOfflineVoice(voices: Collection<VoiceCandidate>, locale: Locale): VoiceCandidate? {
    val offline = voices.filter { !it.networkRequired && !it.notInstalled }
    val exact = offline.filter { it.locale == locale }
    val sameLanguage = offline.filter { it.locale.language == locale.language }
    val pool = exact.ifEmpty { sameLanguage }
    return pool.sortedWith(compareByDescending<VoiceCandidate> { it.quality }.thenBy { it.name }).firstOrNull()
}
