package com.edgedeck.domain

import kotlinx.serialization.Serializable

/** Only settings that map to a LiteRT-LM 0.20.0 runtime option. */
@Serializable
data class AppSettings(
    val preferredBackend: BackendKind = BackendKind.CPU,
    /** Backend.CPU(numOfThreads); null = runtime default. */
    val cpuThreads: Int? = null,
    /** EngineConfig.maxNumTokens (context window); null = model default. */
    val maxNumTokens: Int? = null,
    /** EngineConfig.cacheDir: lets the runtime cache compiled artifacts to speed up reloads. */
    val useRuntimeCacheDir: Boolean = true,
    /** ExperimentalFlags.enableBenchmark: needed for runtime TTFT / tok/s telemetry. */
    val runtimeBenchmarkEnabled: Boolean = true,
    /** Engine.setNativeMinLogSeverity. */
    val nativeLogSeverity: String = "ERROR",
    /**
     * Google Tensor dispatch telemetry hooks (Tensor SDK v2.2): sets LITERT_VENDOR_HOOK_ARGS for the
     * process before an NPU engine is created so the dispatch library dumps TPU tile time / power.
     * Documented by Google for CLI runs; in-app behaviour is unverified until tested on a Pixel 10.
     */
    val tensorTelemetryHooks: Boolean = true,
    /** EngineConfig.visionBackend for models with a vision encoder (LiteRT-LM docs default: GPU). */
    val visionBackend: BackendKind = BackendKind.GPU,
    /** EngineConfig.audioBackend for models with an audio encoder (LiteRT-LM docs default: CPU). */
    val audioBackend: BackendKind = BackendKind.CPU,
    /** EngineConfig.maxNumImages for vision models. */
    val maxNumImages: Int = 4,
    /**
     * EngineConfig.activationDataType ("prefer activation type"): null = runtime default (fp16 text decoder,
     * fp32 vision/audio encoders), else "FLOAT32", "FLOAT16", "INT16" or "INT8". This is activation precision,
     * not KV-cache quantization — the KV-cache type is fixed in the model file.
     */
    val activationPrecision: String? = null,
    /**
     * Optional: unload the model after this many minutes in the background, counted only once no download, import
     * or generation is running (issue #4). null = never (default): leaving the app keeps the model loaded.
     */
    val backgroundUnloadMinutes: Int? = null,
    val defaultParams: GenerationParams = GenerationParams(),
    val defaultSystemPrompt: String = "",
)

/**
 * Settings that EdgeDeck passes to the runtime only on CPU and GPU. On NPU the model's AOT-compiled context sizes and
 * precision are used and EngineConfig.maxNumTokens / activationDataType are left unset.
 */
fun BackendKind.usesTunableContextAndPrecision(): Boolean = this != BackendKind.NPU
