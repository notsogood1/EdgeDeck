package com.edgedeck.domain

/**
 * A measured value or an explicit "unavailable". EdgeDeck never substitutes 0
 * for a value it could not measure; the UI must render [Unavailable] as such.
 */
sealed interface Metric<out T> {
    data class Measured<T>(val value: T, val source: MetricSource) : Metric<T>
    data class Unavailable(val reason: String) : Metric<Nothing>

    val valueOrNull: T? get() = (this as? Measured<T>)?.value
}

/** Where a number came from, shown next to every metric. */
enum class MetricSource {
    /** Reported by the LiteRT-LM runtime (BenchmarkInfo). */
    RUNTIME,
    /** Measured by EdgeDeck with a monotonic wall clock around runtime calls. */
    WALL_CLOCK,
    /** Read from an Android platform API (Debug, ActivityManager, PowerManager...). */
    ANDROID_API,
    /** Dumped by the Google Tensor dispatch library's telemetry hooks (LITERT_VENDOR_HOOK_ARGS). */
    TENSOR_HOOK,
}
