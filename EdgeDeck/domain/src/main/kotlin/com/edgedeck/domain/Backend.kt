package com.edgedeck.domain

import kotlinx.serialization.Serializable

/** Accelerators that LiteRT-LM 0.20.0 exposes (Backend.CPU / GPU / NPU). */
@Serializable
enum class BackendKind { CPU, GPU, NPU }

/**
 * Honest, layered backend reporting. Each level is only claimed with evidence:
 *  - [available]: the device/APK appears to provide it (e.g. Tensor SoC + dispatch lib present).
 *  - [supported]: the selected model declares it (ModelInfo.supportedBackends) and, for NPU,
 *    was compiled for this SoC.
 *  - [initialized]: an Engine was initialized with exactly this backend requested and did not throw.
 *  - [telemetryConfirmed]: the runtime returned BenchmarkInfo for a real generation on an engine
 *    initialized with this backend. LiteRT-LM does not expose per-op delegate placement, so this
 *    is the strongest confirmation available; it is described as such in the UI.
 */
data class BackendStatus(
    val kind: BackendKind,
    val available: Evidence,
    val supported: Evidence,
    val initialized: Evidence,
    val telemetryConfirmed: Evidence,
    /** Yes while/after a generation on an engine initialized with this backend streamed >= 1 token. */
    val inferenceActive: Evidence = Evidence.No("No generation has streamed tokens on this backend yet."),
    /**
     * Yes only on the physical target (device SoC is the model's NPU SoC, e.g. Tensor G5 on Pixel 10)
     * after telemetry confirmation; for NPU it additionally requires Google Tensor TPU hook metrics.
     */
    val physicallyVerified: Evidence = Evidence.No("Not verified on a physical Pixel 10."),
    /** Last real error for this backend (failed init or failed generation); null when none. */
    val error: String? = null,
) {
    /** Highest level reached, or ERROR / UNAVAILABLE. */
    val state: BackendState
        get() = when {
            error != null -> BackendState.ERROR
            physicallyVerified is Evidence.Yes -> BackendState.PHYSICALLY_VERIFIED
            telemetryConfirmed is Evidence.Yes -> BackendState.TELEMETRY_CONFIRMED
            inferenceActive is Evidence.Yes -> BackendState.INFERENCE_ACTIVE
            initialized is Evidence.Yes -> BackendState.INITIALIZED
            supported is Evidence.Yes -> BackendState.SUPPORTED
            available is Evidence.Yes -> BackendState.AVAILABLE
            else -> BackendState.UNAVAILABLE
        }
}

/** Ordered backend verification ladder shown in the UI. */
enum class BackendState(val label: String) {
    UNAVAILABLE("Unavailable"),
    AVAILABLE("Available"),
    SUPPORTED("Supported"),
    INITIALIZED("Initialized"),
    INFERENCE_ACTIVE("Inference active"),
    TELEMETRY_CONFIRMED("Telemetry confirmed"),
    PHYSICALLY_VERIFIED("Physically verified"),
    ERROR("Error"),
}

/** Tri-state with a human-readable justification. */
sealed interface Evidence {
    val detail: String
    data class Yes(override val detail: String) : Evidence
    data class No(override val detail: String) : Evidence
    data class Unknown(override val detail: String) : Evidence
}
