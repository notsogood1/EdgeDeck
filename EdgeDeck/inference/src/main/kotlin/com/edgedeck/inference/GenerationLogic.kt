package com.edgedeck.inference

import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.ChatToolCall
import com.edgedeck.domain.ChatToolResult
import com.edgedeck.domain.ChatToolChoice
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.ModelInspection
import com.edgedeck.domain.StructuredOutputFormat
import com.edgedeck.domain.ThinkingOptions
import com.edgedeck.domain.ToolDefinition
import java.io.File

/*
 * Pure (JVM-only, no LiteRT/Android) logic used by LiteRtInferenceEngine, kept here so it can be
 * unit-tested without the native library.
 */

/** Role of a history turn handed to LiteRT-LM as ConversationConfig.initialMessages. */
enum class TurnRole { USER, MODEL, TOOL }

/** One media file handed to LiteRT-LM with a user turn (Content.ImageFile / Content.AudioFile). */
data class TurnMedia(val kind: AttachmentKind, val path: String, val attachmentId: String)

/**
 * Intermediate form of one message; mapped to Message.user()/Message.model()/Message.tool() by the engine.
 * [media], [toolCalls], and [toolResult] are part of the turn's identity (conversation reuse compares them).
 */
data class HistoryTurn(
    val role: TurnRole,
    val text: String,
    val media: List<TurnMedia> = emptyList(),
    val toolCalls: List<ChatToolCall> = emptyList(),
    val toolResult: ChatToolResult? = null,
)

/** One element of a user turn's Contents, in the order handed to LiteRT-LM. */
sealed interface UserPart {
    data class Text(val text: String) : UserPart
    data class Image(val path: String) : UserPart
    data class Audio(val path: String) : UserPart
}

object UserContentPlan {
    /**
     * Content order for a user turn: the text first (LiteRT-LM requires Content.Text before any media),
     * then each image, then each audio clip, each in attachment order.
     */
    fun parts(text: String, media: List<TurnMedia>): List<UserPart> = buildList {
        add(UserPart.Text(text))
        media.filter { it.kind == AttachmentKind.IMAGE }.forEach { add(UserPart.Image(it.path)) }
        media.filter { it.kind == AttachmentKind.AUDIO }.forEach { add(UserPart.Audio(it.path)) }
    }
}

/** Which encoders the loaded engine was initialized with. */
data class EngineMediaSupport(val vision: Boolean, val audio: Boolean, val maxNumImages: Int?) {
    companion object {
        val TEXT_ONLY = EngineMediaSupport(vision = false, audio = false, maxNumImages = null)
    }
}

/** Result of splitting a domain [Conversation] into native history plus the new user prompt. */
sealed interface GenerationRequest {
    data class Valid(
        val priorTurns: List<HistoryTurn>,
        val userText: String,
        val userMedia: List<TurnMedia> = emptyList(),
        val userToolResult: ChatToolResult? = null,
    ) : GenerationRequest {
        val userTurn: HistoryTurn get() = if (userToolResult != null) {
            HistoryTurn(TurnRole.TOOL, userText, toolResult = userToolResult)
        } else {
            HistoryTurn(TurnRole.USER, userText, userMedia)
        }
    }
    data class Invalid(val reason: String) : GenerationRequest
}

object ChatHistoryMapper {
    const val IMAGE_MISSING = "[image no longer available]"
    const val AUDIO_MISSING = "[audio no longer available]"
    const val IMAGE_NOT_SUPPORTED = "[image omitted: the loaded model has no vision input enabled]"
    const val AUDIO_NOT_SUPPORTED = "[audio omitted: the loaded model has no audio input enabled]"

    /**
     * The last message must be a USER prompt (text or attachments) or a TOOL result continuation. Its
     * attachments must all exist and match an encoder the engine was initialized with ([support]),
     * and images must not exceed [EngineMediaSupport.maxNumImages]; otherwise the request is
     * Invalid (media is never dropped silently).
     *
     * Prior messages become history, excluding SYSTEM messages (the system prompt travels as
     * systemInstruction), messages with an error, and blank messages. Stopped (partial) model replies
     * are kept: they are real output. Prior attachments whose file is gone, or whose modality the
     * engine lacks, are replaced by a text marker in that turn.
     */
    fun map(
        conversation: Conversation,
        support: EngineMediaSupport = EngineMediaSupport.TEXT_ONLY,
        fileExists: (String) -> Boolean = { File(it).isFile },
    ): GenerationRequest {
        val last = conversation.messages.lastOrNull()
            ?: return GenerationRequest.Invalid("Conversation has no messages.")
        if (last.role != ChatRole.USER && last.role != ChatRole.TOOL) {
            return GenerationRequest.Invalid("Last message is ${last.role}, expected USER or TOOL.")
        }
        if (last.role == ChatRole.USER && last.text.isBlank() && last.attachments.isEmpty()) {
            return GenerationRequest.Invalid("The new user message is empty.")
        }
        if (last.role == ChatRole.TOOL && last.toolResult == null) {
            return GenerationRequest.Invalid("The final TOOL message has no tool-result metadata.")
        }
        if (last.role == ChatRole.TOOL && last.attachments.isNotEmpty()) {
            return GenerationRequest.Invalid("A TOOL result message cannot contain media attachments.")
        }
        if (last.role == ChatRole.USER) {
            newTurnProblem(last.attachments, support, fileExists)?.let { return GenerationRequest.Invalid(it) }
        }
        val prior = conversation.messages.dropLast(1).mapNotNull { toTurn(it, support, fileExists) }
        return GenerationRequest.Valid(prior, last.text, last.attachments.map(::toMedia), last.toolResult)
    }

    private fun newTurnProblem(
        attachments: List<Attachment>,
        support: EngineMediaSupport,
        fileExists: (String) -> Boolean,
    ): String? {
        val images = attachments.count { it.kind == AttachmentKind.IMAGE }
        val audio = attachments.count { it.kind == AttachmentKind.AUDIO }
        if (images > 0 && !support.vision) {
            return "This message has $images image(s), but the loaded model was not initialized with a vision " +
                "encoder (the model does not report vision input). Remove the image(s) or load a model with vision support."
        }
        if (audio > 0 && !support.audio) {
            return "This message has $audio audio clip(s), but the loaded model was not initialized with an audio " +
                "encoder (the model does not report audio input). Remove the audio or load a model with audio support."
        }
        val max = support.maxNumImages
        if (max != null && images > max) {
            return "This message has $images images; the engine was configured for at most $max (Settings: max images)."
        }
        attachments.firstOrNull { !fileExists(it.filePath) }?.let {
            return "Attached ${it.kind.name.lowercase()} file is missing: ${it.filePath}"
        }
        return null
    }

    fun toTurn(
        message: ChatMessage,
        support: EngineMediaSupport = EngineMediaSupport.TEXT_ONLY,
        fileExists: (String) -> Boolean = { File(it).isFile },
    ): HistoryTurn? {
        if (message.error != null) return null
        return when (message.role) {
            ChatRole.MODEL -> when {
                message.toolCalls.isNotEmpty() -> HistoryTurn(TurnRole.MODEL, message.text, toolCalls = message.toolCalls)
                message.text.isNotBlank() -> HistoryTurn(TurnRole.MODEL, message.text)
                else -> null
            }
            ChatRole.TOOL -> message.toolResult?.let {
                HistoryTurn(TurnRole.TOOL, message.text, toolResult = it)
            }
            ChatRole.SYSTEM -> null
            ChatRole.USER -> {
                if (message.text.isBlank() && message.attachments.isEmpty()) return null
                val markers = mutableListOf<String>()
                val media = mutableListOf<TurnMedia>()
                for (a in message.attachments) {
                    val image = a.kind == AttachmentKind.IMAGE
                    val supported = if (image) support.vision else support.audio
                    when {
                        !fileExists(a.filePath) -> markers += if (image) IMAGE_MISSING else AUDIO_MISSING
                        !supported -> markers += if (image) IMAGE_NOT_SUPPORTED else AUDIO_NOT_SUPPORTED
                        else -> media += toMedia(a)
                    }
                }
                val text = (listOfNotNull(message.text.takeIf { it.isNotBlank() }) + markers).joinToString("\n")
                HistoryTurn(TurnRole.USER, text, media)
            }
        }
    }

    private fun toMedia(a: Attachment) = TurnMedia(a.kind, a.filePath, a.id)
}

/** Everything that, if changed, requires a new native Conversation. */
data class ConversationKey(
    val conversationId: String,
    val params: GenerationParams,
    val systemPrompt: String,
    /** Incremented every time a new Engine is created. */
    val engineEpoch: Long,
    val tools: List<ToolDefinition> = emptyList(),
    val toolChoice: ChatToolChoice? = null,
    val responseFormat: StructuredOutputFormat? = null,
    val thinking: ThinkingOptions? = null,
    val visualTokenBudget: Int? = null,
)

object ConversationPlanner {
    /**
     * Reuse the existing native conversation only if the key is identical and the history it is
     * known to contain equals the history the app now wants (text compared trimmed, attachments
     * compared exactly). [nativeHistory] is null when the native state is unknown (after a stop or
     * an error).
     */
    fun canReuse(
        existingKey: ConversationKey?,
        nativeHistory: List<HistoryTurn>?,
        newKey: ConversationKey,
        desiredPrior: List<HistoryTurn>,
    ): Boolean {
        if (existingKey == null || nativeHistory == null) return false
        if (existingKey != newKey) return false
        if (nativeHistory.size != desiredPrior.size) return false
        return nativeHistory.zip(desiredPrior).all { (a, b) ->
            a.role == b.role && a.text.trim() == b.text.trim() && a.media == b.media &&
                a.toolCalls == b.toolCalls && a.toolResult == b.toolResult
        }
    }
}

/** Vision/audio encoder settings for one EngineConfig. Null backend = that encoder is not enabled. */
data class EncoderPlan(
    val visionBackend: BackendKind?,
    val audioBackend: BackendKind?,
    /** EngineConfig.maxNumImages; set only together with [visionBackend]. */
    val maxNumImages: Int?,
    /** Set when an encoder runs on a different backend than chosen in Settings, with the reason. */
    val note: String? = null,
) {
    val support: EngineMediaSupport
        get() = EngineMediaSupport(vision = visionBackend != null, audio = audioBackend != null, maxNumImages = maxNumImages)

    val hasEncoders: Boolean get() = visionBackend != null || audioBackend != null

    companion object {
        val NONE = EncoderPlan(null, null, null)
    }
}

object EncoderPlanner {
    /**
     * Enables the vision encoder (AppSettings.visionBackend, maxNumImages) only when the model's
     * inspection reports vision input, and the audio encoder (AppSettings.audioBackend) only when it
     * reports audio input. No inspection = text only.
     */
    fun plan(inspection: ModelInspection?, settings: AppSettings): EncoderPlan {
        val vision = inspection?.modalities?.vision ?: inspection?.visionInput ?: false
        val audio = inspection?.modalities?.audio ?: inspection?.audioInput ?: false
        val notes = mutableListOf<String>()
        val visionBackend = if (vision) {
            npuCheckedEncoder(inspection, settings.visionBackend, ModalityResolution::isVisionEncoder, "vision", VISION_DEFAULT, notes)
        } else null
        val audioBackend = if (audio) {
            npuCheckedEncoder(inspection, audioChoice(settings.audioBackend, notes), ModalityResolution::isAudioEncoder, "audio", AUDIO_DEFAULT, notes)
        } else null
        return EncoderPlan(
            visionBackend = visionBackend,
            audioBackend = audioBackend,
            maxNumImages = settings.maxNumImages.coerceAtLeast(1).takeIf { vision },
            note = notes.takeIf { it.isNotEmpty() }?.joinToString(" "),
        )
    }

    /**
     * The audio encoder never runs on the GPU. With Backend.GPU, LiteRT-LM 0.20.0 builds the audio encoder's
     * CompiledModel with GPU options when a conversation is created, and that failed on a Pixel 10 for
     * LFM3-Omni-2B ("Failed to create conversation … audio_litert_compiled_model_executor.cc", issue #14), so every
     * chat failed, even text-only ones. Google's AI Edge Gallery always passes audioBackend = CPU ("must be CPU"), and
     * the LFM3-Omni-2B and Gemma model cards run audio on the CPU. A stored GPU choice (Settings offered it before
     * v0.5.4) becomes CPU, with a note shown on the loaded engine.
     */
    internal fun audioChoice(chosen: BackendKind, notes: MutableList<String>): BackendKind {
        if (chosen != BackendKind.GPU) return chosen
        notes += "The audio encoder runs on CPU: LiteRT-LM's audio encoder on the GPU made conversations fail to " +
            "start (issue #14); Google's own app and the model cards run audio on the CPU."
        return BackendKind.CPU
    }

    /** LiteRT-LM's documented encoder defaults. */
    val VISION_DEFAULT = BackendKind.GPU
    val AUDIO_DEFAULT = BackendKind.CPU

    /**
     * NPU for an encoder only when the model file's encoder section is AOT-compiled for the NPU (has `DISPATCH_OP`).
     * Otherwise Backend.NPU would ask LiteRT to compile a plain TFLite encoder for the NPU at load time, which fails
     * engine creation. (The official Tensor_G5 Gemma 4 E2B bundle's vision and audio encoders are NPU-compiled.)
     * In that case the encoder uses LiteRT-LM's default backend and [notes] says so; it is shown with the loaded engine.
     * Unknown (null) inspection data keeps the user's choice.
     */
    private fun npuCheckedEncoder(
        inspection: ModelInspection?,
        chosen: BackendKind,
        isSection: (String) -> Boolean,
        what: String,
        default: BackendKind,
        notes: MutableList<String>,
    ): BackendKind {
        if (chosen != BackendKind.NPU) return chosen
        val compiled = inspection?.npuCompiledSections ?: return chosen
        if (compiled.any(isSection)) return chosen
        notes += "The ${what} encoder in this model file is not compiled for the NPU, so it runs on $default " +
            "(LiteRT-LM's default) instead of the NPU chosen in Settings."
        return default
    }

    /** "Could not create conversation" text naming the backends the engine was initialized with. */
    fun conversationFailureMessage(main: BackendKind, plan: EncoderPlan, runtimeMessage: String): String = buildString {
        append("Could not create conversation: ").append(runtimeMessage)
        append(" (engine: main backend ").append(main)
        plan.visionBackend?.let { append(", vision encoder ").append(it) }
        plan.audioBackend?.let { append(", audio encoder ").append(it) }
        append(')')
    }

    /**
     * Engine init failure text. With encoders configured it always lists the requested encoder
     * backends; when the runtime's message points at the vision or audio side, that encoder backend
     * is named first. Nothing is retried.
     */
    fun failureMessage(main: BackendKind, plan: EncoderPlan, runtimeMessage: String): String {
        if (!plan.hasEncoders) return runtimeMessage
        val lower = runtimeMessage.lowercase()
        val suspects = buildList {
            plan.visionBackend?.let { if ("vision" in lower || "image" in lower) add("vision encoder backend $it") }
            plan.audioBackend?.let { if ("audio" in lower) add("audio encoder backend $it") }
        }
        val config = buildString {
            append("requested: main backend ").append(main)
            plan.visionBackend?.let { append(", vision encoder backend ").append(it) }
            plan.audioBackend?.let { append(", audio encoder backend ").append(it) }
        }
        return if (suspects.isNotEmpty()) {
            "Initialization failed with the ${suspects.joinToString(" / ")}: $runtimeMessage ($config). " +
                "Choose another encoder backend in Settings."
        } else {
            "$runtimeMessage ($config)"
        }
    }
}

/**
 * Turns runtime chunks into the text deltas emitted as GenerationEvent.Token.
 *
 * In LiteRT-LM 0.20.0 the Kotlin layer forwards each native callback JSON as one Message without
 * accumulating (Conversation$JniMessageCallbackImpl.onMessage -> MessageCallback.onMessage), and the
 * native conversation reports per-step new text, so chunks are [Mode.DELTA]. [Mode.CUMULATIVE] exists
 * for runtimes that resend the whole text so far; it emits only the new suffix.
 */
class ChunkAccumulator(private val mode: Mode = Mode.DELTA) {
    enum class Mode { DELTA, CUMULATIVE }

    private val sb = StringBuilder()
    var chunks: Int = 0
        private set

    val text: String get() = sb.toString()

    /** Returns the new text contributed by [chunk] (possibly empty). */
    fun accept(chunk: String): String {
        chunks++
        return when (mode) {
            Mode.DELTA -> { sb.append(chunk); chunk }
            Mode.CUMULATIVE -> {
                val current = sb.toString()
                if (chunk.startsWith(current)) {
                    val delta = chunk.substring(current.length)
                    sb.append(delta)
                    delta
                } else {
                    // Runtime rewrote earlier text; keep its version and emit nothing we cannot express as a delta.
                    sb.setLength(0); sb.append(chunk); ""
                }
            }
        }
    }
}

/** Plain copy of LiteRT-LM BenchmarkInfo so the mapping is testable without the native class. */
data class RuntimeBenchmark(
    val initTimeSec: Double,
    val timeToFirstTokenSec: Double,
    val prefillTokens: Int,
    val decodeTokens: Int,
    val prefillTokensPerSec: Double,
    val decodeTokensPerSec: Double,
    /** BenchmarkInfo.markDurationsInSecond (0.20.0+). */
    val markDurationsSec: Map<String, Double> = emptyMap(),
)

object StatsMapper {
    /**
     * Builds GenerationStats. Runtime fields are filled only from a [RuntimeBenchmark] actually
     * returned by the runtime; non-positive or non-finite runtime values mean "not measured" and
     * become null (rendered as Unavailable), never 0.
     */
    fun build(
        backend: BackendKind,
        wallTtftMs: Long?,
        wallTotalMs: Long?,
        streamedChunks: Int,
        runtime: RuntimeBenchmark?,
        tpu: TpuHookMetrics? = null,
    ): GenerationStats = GenerationStats(
        backend = backend,
        wallTtftMs = wallTtftMs,
        wallTotalMs = wallTotalMs,
        runtimeTtftSec = runtime?.timeToFirstTokenSec?.positiveOrNull(),
        runtimePrefillTokens = runtime?.prefillTokens?.takeIf { it > 0 },
        runtimeDecodeTokens = runtime?.decodeTokens?.takeIf { it > 0 },
        runtimePrefillTokPerSec = runtime?.prefillTokensPerSec?.positiveOrNull(),
        runtimeDecodeTokPerSec = runtime?.decodeTokensPerSec?.positiveOrNull(),
        streamedChunks = streamedChunks,
        runtimeMarkDurationsSec = runtime?.markDurationsSec
            ?.filterValues { it.isFinite() && it >= 0.0 }
            ?.takeIf { it.isNotEmpty() },
        tpuTileTimeUs = tpu?.tileTimeUs,
        tpuEnergyUj = tpu?.energyUj,
    )

    fun Double.positiveOrNull(): Double? = takeIf { it.isFinite() && it > 0.0 }
}

/** Parses AppSettings.nativeLogSeverity; null if it is not a LiteRT-LM LogSeverity name. */
object LogSeverityNames {
    val NAMES = listOf("VERBOSE", "DEBUG", "INFO", "WARNING", "ERROR", "FATAL", "INFINITY")
    fun normalize(raw: String): String? = raw.trim().uppercase().takeIf { it in NAMES }
}

/** Values parsed from the Google Tensor telemetry-hook dump files; null = absent or unparseable. */
data class TpuHookMetrics(val tileTimeUs: Double?, val energyUj: Double?) {
    val isEmpty: Boolean get() = tileTimeUs == null && energyUj == null
}

/**
 * Google Tensor SDK v2.2 telemetry hooks. The Tensor dispatch library reads a textproto whose path is
 * given in the LITERT_VENDOR_HOOK_ARGS environment variable (keys confirmed as strings in
 * libLiteRtDispatch_GoogleTensor.so) and writes dump files, e.g.
 *   "Average TPU tile time (us): 105"
 *   "Average TPU Energy consumed per inference(uJ): 20.681"
 */
object TpuHooks {
    const val ENV_VAR = "LITERT_VENDOR_HOOK_ARGS"
    const val DIR_NAME = "tensor_hooks"
    const val CONFIG_FILE = "hook_args.textproto"
    const val POWER_FILE = "power.txt"
    const val TILE_TIME_FILE = "tile_time.txt"

    private const val NUMBER = """([0-9]+(?:\.[0-9]+)?(?:[eE][-+]?[0-9]+)?)"""
    private val TILE = Regex("""average\s+tpu\s+tile\s+time\s*\(\s*us\s*\)\s*[:=]?\s*$NUMBER""", RegexOption.IGNORE_CASE)
    private val ENERGY = Regex(
        """average\s+tpu\s+energy\s+consumed\s+per\s+inference\s*\(\s*uj\s*\)\s*[:=]?\s*$NUMBER""",
        RegexOption.IGNORE_CASE,
    )

    /** Textproto handed to the dispatch library. */
    fun config(powerDumpPath: String, tileTimeDumpPath: String): String = buildString {
        append("dump_power_metrics: true\n")
        append("power_dump_path: \"").append(escape(powerDumpPath)).append("\"\n")
        append("dump_tpu_tile_time_metrics: true\n")
        append("tpu_tile_time_metrics_dump_path: \"").append(escape(tileTimeDumpPath)).append("\"\n")
    }

    private fun escape(path: String) = path.replace("\\", "\\\\").replace("\"", "\\\"")

    /** Last reported average tile time in microseconds; null if absent, non-finite or <= 0. */
    fun parseTileTimeUs(text: String?): Double? = lastValue(TILE, text)

    /** Last reported average energy per inference in microjoules; null if absent, non-finite or <= 0. */
    fun parseEnergyUj(text: String?): Double? = lastValue(ENERGY, text)

    fun parse(powerDump: String?, tileTimeDump: String?): TpuHookMetrics =
        TpuHookMetrics(
            tileTimeUs = parseTileTimeUs(tileTimeDump) ?: parseTileTimeUs(powerDump),
            energyUj = parseEnergyUj(powerDump) ?: parseEnergyUj(tileTimeDump),
        )

    private fun lastValue(regex: Regex, text: String?): Double? {
        if (text.isNullOrEmpty()) return null
        return regex.findAll(text).lastOrNull()?.groupValues?.get(1)?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
    }
}
