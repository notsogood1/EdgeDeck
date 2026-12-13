package com.edgedeck.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Engine lifecycle as observed by the app. */
sealed interface EngineState {
    data object Idle : EngineState
    data class Loading(val modelId: String, val backend: BackendKind) : EngineState
    data class Ready(
        val modelId: String,
        val backend: BackendKind,
        val loadWallMs: Long,
        /** BenchmarkInfo.initTimeInSecond if the runtime reported it. */
        val runtimeInitSec: Metric<Double>,
        /** EngineConfig.maxNumTokens actually requested (null = model default) and why it differs, if it does. */
        val contextTokens: Int? = null,
        val contextNote: String? = null,
        /** EngineConfig.visionBackend the engine was initialized with; null = vision encoder not enabled. */
        val visionBackend: BackendKind? = null,
        /** EngineConfig.audioBackend the engine was initialized with; null = audio encoder not enabled. */
        val audioBackend: BackendKind? = null,
        /** EngineConfig.maxNumImages passed with the vision backend; null when vision is not enabled. */
        val maxNumImages: Int? = null,
        /** Why an encoder runs on a different backend than chosen in Settings (e.g. encoder not NPU-compiled). */
        val encoderNote: String? = null,
        /** EngineConfig.activationDataType actually passed; null = runtime/model default. */
        val activationPrecision: String? = null,
        /** Set when the first NPU configuration failed and the engine loaded with changed encoders. Never silent. */
        val encoderFallback: EncoderFallback? = null,
        /** The only LiteRT dispatch library made visible for this NPU load (e.g. libLiteRtDispatch_GoogleTensor.so). */
        val npuDispatchLibrary: String? = null,
    ) : EngineState
    /** Initialization with [backend] failed. No other backend is tried automatically. */
    data class Failed(
        val modelId: String,
        val backend: BackendKind,
        val message: String,
        /** On-device facts for an NPU failure (vendor libraries, native log excerpt), for copying into a report. */
        val diagnostics: String? = null,
    ) : EngineState
}

/**
 * The NPU text decoder loaded, but only after the configured vision/audio encoders failed and were changed.
 * [changes] is e.g. "Vision moved to GPU" / "Audio moved to CPU" or "Images and audio off, text only";
 * [originalError] is the runtime's error for the first (configured) attempt; [attempts] lists every failed
 * configuration with its error, in order.
 */
data class EncoderFallback(
    val changes: List<String>,
    val originalError: String,
    val attempts: List<Pair<String, String>>,
    val textOnly: Boolean,
    val visionOff: Boolean,
    val audioOff: Boolean,
) {
    val summary: String get() = changes.joinToString(" · ")
    val headline: String get() = "NPU load: first attempt failed — $summary"
}

/** Streaming events from one generation. */
sealed interface GenerationEvent {
    /** Incremental text chunk as delivered by the runtime. */
    data class Token(val text: String) : GenerationEvent
    /** [toolCalls] is populated only when the model returned native function calls. */
    data class Completed(val stats: GenerationStats, val toolCalls: List<ChatToolCall> = emptyList()) : GenerationEvent
    data class Stopped(val stats: GenerationStats) : GenerationEvent
    data class Error(val message: String) : GenerationEvent
}

/**
 * Wraps LiteRT-LM. One engine (one loaded model) at a time; one native Conversation per chat.
 * Implementations MUST NOT fall back to another backend when the requested one fails.
 */
interface InferenceEngine {
    val state: StateFlow<EngineState>
    /** Status of each backend for the currently selected model and device. */
    val backendStatus: StateFlow<List<BackendStatus>>

    suspend fun load(model: ModelEntry, backend: BackendKind, settings: AppSettings): EngineState
    suspend fun unload()

    /**
     * Streams a reply for [conversation] (whose last message is a new USER message or a TOOL result to continue an OpenAI-style tool round trip).
     * The engine (re)builds the native conversation from history when the chat id or params change.
     * Cancelling the collecting coroutine, or calling [stop], stops native generation.
     */
    fun generate(conversation: Conversation): Flow<GenerationEvent>
    fun stop()

    /**
     * Latest Google Tensor TPU hook metrics (NPU + Settings.tensorTelemetryHooks), null if none were
     * produced. Default: never any (engines without hook support).
     */
    val tpuTelemetry: StateFlow<TpuTelemetry?>
        get() = NoTpuTelemetry
}

/** Metrics parsed from the Google Tensor dispatch telemetry-hook dumps (LITERT_VENDOR_HOOK_ARGS). */
data class TpuTelemetry(
    val modelId: String,
    /** "Average TPU tile time (us)" from the tile-time dump; null if absent/unparseable. */
    val tileTimeUs: Double?,
    /** "Average TPU Energy consumed per inference(uJ)" from the power dump; null if absent/unparseable. */
    val energyUj: Double?,
    val observedAtEpochMs: Long,
)

private val NoTpuTelemetry: StateFlow<TpuTelemetry?> = kotlinx.coroutines.flow.MutableStateFlow<TpuTelemetry?>(null)

/** Inspects .litertlm files with LiteRT-LM's ModelInfo (no engine load). */
interface ModelInspector {
    suspend fun inspect(filePath: String): Result<ModelInspection>

    /** [sourceName] = original file name, used only as a marked last-resort SoC hint. */
    suspend fun inspect(filePath: String, sourceName: String?): Result<ModelInspection> = inspect(filePath)
}

/** Device facts and live telemetry from Android APIs. */
interface DeviceProbe {
    fun profile(): DeviceProfile
    fun snapshot(): DeviceSnapshot
}

data class DeviceSnapshot(
    val appPssKb: Metric<Long>,
    val nativeHeapAllocatedBytes: Metric<Long>,
    val availRamBytes: Metric<Long>,
    val lowMemory: Metric<Boolean>,
    /** PowerManager.currentThermalStatus name (NONE, LIGHT, ...). */
    val thermalStatus: Metric<String>,
    /** PowerManager.getThermalHeadroom(10); NaN => Unavailable. */
    val thermalHeadroom: Metric<Float>,
    val batteryTempC: Metric<Float>,
)
