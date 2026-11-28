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
    val defaultParams: GenerationParams = GenerationParams(),
    val defaultSystemPrompt: String = "",
)
