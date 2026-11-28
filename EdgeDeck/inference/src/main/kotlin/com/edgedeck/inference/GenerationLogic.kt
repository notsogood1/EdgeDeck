package com.edgedeck.inference

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.GenerationStats

/*
 * Pure (JVM-only, no LiteRT/Android) logic used by LiteRtInferenceEngine, kept here so it can be
 * unit-tested without the native library.
 */

/** Role of a history turn handed to LiteRT-LM as ConversationConfig.initialMessages. */
enum class TurnRole { USER, MODEL }

/** Intermediate form of one prior message; mapped to Message.user()/Message.model() by the engine. */
data class HistoryTurn(val role: TurnRole, val text: String)

/** Result of splitting a domain [Conversation] into native history plus the new user prompt. */
sealed interface GenerationRequest {
    data class Valid(val priorTurns: List<HistoryTurn>, val userText: String) : GenerationRequest
    data class Invalid(val reason: String) : GenerationRequest
}

object ChatHistoryMapper {
    /**
     * The last message must be a non-blank USER message (the new prompt). Prior messages become
     * history, excluding SYSTEM messages (the system prompt travels as systemInstruction), messages
     * with an error, and blank messages. Stopped (partial) model replies are kept: they are real output.
     */
    fun map(conversation: Conversation): GenerationRequest {
        val last = conversation.messages.lastOrNull()
            ?: return GenerationRequest.Invalid("Conversation has no messages.")
        if (last.role != ChatRole.USER) return GenerationRequest.Invalid("Last message is ${last.role}, expected USER.")
        if (last.text.isBlank()) return GenerationRequest.Invalid("The new user message is empty.")
        val prior = conversation.messages.dropLast(1).mapNotNull(::toTurn)
        return GenerationRequest.Valid(prior, last.text)
    }

    fun toTurn(message: ChatMessage): HistoryTurn? {
        if (message.error != null || message.text.isBlank()) return null
        return when (message.role) {
            ChatRole.USER -> HistoryTurn(TurnRole.USER, message.text)
            ChatRole.MODEL -> HistoryTurn(TurnRole.MODEL, message.text)
            ChatRole.SYSTEM -> null
        }
    }
}

/** Everything that, if changed, requires a new native Conversation. */
data class ConversationKey(
    val conversationId: String,
    val params: GenerationParams,
    val systemPrompt: String,
    /** Incremented every time a new Engine is created. */
    val engineEpoch: Long,
)

object ConversationPlanner {
    /**
     * Reuse the existing native conversation only if the key is identical and the history it is
     * known to contain equals the history the app now wants (text compared trimmed). [nativeHistory]
     * is null when the native state is unknown (after a stop or an error).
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
        return nativeHistory.zip(desiredPrior).all { (a, b) -> a.role == b.role && a.text.trim() == b.text.trim() }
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
