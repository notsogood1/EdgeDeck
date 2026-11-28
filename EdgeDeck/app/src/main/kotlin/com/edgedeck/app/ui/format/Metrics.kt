package com.edgedeck.app.ui.format

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.Metric
import com.edgedeck.domain.MetricSource
import com.edgedeck.domain.PerformanceRecord

/** One labelled metric ready for `MetricRow`. */
data class MetricLine(
    val label: String,
    val metric: Metric<*>,
    val format: (Any) -> String,
)

const val REASON_RUNTIME_NOT_REPORTED =
    "Not reported by the runtime (requires runtime benchmark telemetry in Settings)"
const val REASON_WALL_NOT_MEASURED = "Not measured for this run"
const val REASON_TPU_HOOK_NOT_PRODUCED = "TPU hook dump not produced (NPU only; app-level hooks unverified)"
const val REASON_MARKS_NOT_REPORTED =
    "Runtime phase marks not reported (BenchmarkInfo.markDurationsInSecond; requires runtime benchmark telemetry)"

/** Reason a TPU hook metric is missing for a generation that ran on [backend]. */
fun tpuUnavailableReason(backend: BackendKind): String =
    if (backend == BackendKind.NPU) REASON_TPU_HOOK_NOT_PRODUCED
    else "Not applicable: this generation ran on ${backend.name}; TPU hook metrics exist only for the Tensor NPU backend"

/** Persisted nullable numbers -> Metric. null is never turned into 0. */
fun <T : Any> runtimeMetric(value: T?, reason: String = REASON_RUNTIME_NOT_REPORTED): Metric<T> =
    if (value != null) Metric.Measured(value, MetricSource.RUNTIME) else Metric.Unavailable(reason)

fun <T : Any> tensorHookMetric(value: T?, reason: String): Metric<T> =
    if (value != null) Metric.Measured(value, MetricSource.TENSOR_HOOK) else Metric.Unavailable(reason)

fun <T : Any> wallClockMetric(value: T?, reason: String = REASON_WALL_NOT_MEASURED): Metric<T> =
    if (value != null) Metric.Measured(value, MetricSource.WALL_CLOCK) else Metric.Unavailable(reason)

fun generationMetricLines(stats: GenerationStats): List<MetricLine> = listOf(
    MetricLine("Time to first token", wallClockMetric(stats.wallTtftMs), MetricFormat.Millis),
    MetricLine("Time to first token", runtimeMetric(stats.runtimeTtftSec), MetricFormat.Seconds),
    MetricLine("Prefill tokens", runtimeMetric(stats.runtimePrefillTokens), MetricFormat.Count),
    MetricLine("Decode tokens", runtimeMetric(stats.runtimeDecodeTokens), MetricFormat.Count),
    MetricLine("Prefill speed", runtimeMetric(stats.runtimePrefillTokPerSec), MetricFormat.TokPerSec),
    MetricLine("Decode speed", runtimeMetric(stats.runtimeDecodeTokPerSec), MetricFormat.TokPerSec),
    MetricLine("Generation duration", wallClockMetric(stats.wallTotalMs), MetricFormat.Millis),
) + phaseMarkLines(stats) + listOf(
    MetricLine(
        "TPU tile execution time",
        tensorHookMetric(stats.tpuTileTimeUs, tpuUnavailableReason(stats.backend)),
        MetricFormat.Micros,
    ),
    MetricLine(
        "TPU energy per inference",
        tensorHookMetric(stats.tpuEnergyUj, tpuUnavailableReason(stats.backend)),
        MetricFormat.Microjoules,
    ),
)

/** One line per runtime phase mark, or a single Unavailable line when none were reported. */
fun phaseMarkLines(stats: GenerationStats): List<MetricLine> {
    val marks = stats.runtimeMarkDurationsSec
    if (marks.isNullOrEmpty()) {
        return listOf(MetricLine("Runtime phase marks", Metric.Unavailable(REASON_MARKS_NOT_REPORTED), MetricFormat.Plain))
    }
    return marks.entries.map { (name, sec) ->
        MetricLine("Phase: $name", Metric.Measured(sec, MetricSource.RUNTIME), MetricFormat.Seconds)
    }
}

fun loadMetricLines(record: PerformanceRecord): List<MetricLine> = listOf(
    MetricLine("Load time", wallClockMetric(record.loadWallMs), MetricFormat.Millis),
    MetricLine("Runtime init time", runtimeMetric(record.runtimeInitSec), MetricFormat.Seconds),
)
