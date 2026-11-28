package com.edgedeck.app.ui.format

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.Metric
import com.edgedeck.domain.MetricSource
import com.edgedeck.domain.PerformanceRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricsTest {
    @Test fun missingValuesAreUnavailableNeverZero() {
        val lines = generationMetricLines(GenerationStats(backend = BackendKind.GPU))
        // 7 core lines + 1 "phase marks unavailable" + TPU tile time + TPU energy.
        assertEquals(10, lines.size)
        assertTrue(lines.all { it.metric is Metric.Unavailable })
    }

    @Test fun sourcesAreKeptDistinct() {
        val stats = GenerationStats(
            backend = BackendKind.NPU,
            wallTtftMs = 120,
            wallTotalMs = 2400,
            runtimeTtftSec = 0.11,
            runtimePrefillTokens = 40,
            runtimeDecodeTokens = 200,
            runtimePrefillTokPerSec = 350.0,
            runtimeDecodeTokPerSec = 21.5,
        )
        val lines = generationMetricLines(stats)
        assertEquals(Metric.Measured(120L, MetricSource.WALL_CLOCK), lines[0].metric)
        assertEquals(Metric.Measured(0.11, MetricSource.RUNTIME), lines[1].metric)
        assertEquals(Metric.Measured(21.5, MetricSource.RUNTIME), lines[5].metric)
        assertEquals(Metric.Measured(2400L, MetricSource.WALL_CLOCK), lines[6].metric)
        assertEquals("21.5 tok/s", lines[5].format(21.5))
    }

    @Test fun zeroIsAMeasurementNotMissing() {
        assertEquals(Metric.Measured(0L, MetricSource.WALL_CLOCK), wallClockMetric(0L))
    }

    @Test fun loadLines() {
        val record = PerformanceRecord(
            id = "r", epochMs = 1, modelId = "m", modelName = "M", backend = BackendKind.CPU,
            kind = PerformanceRecord.Kind.LOAD, loadWallMs = 900, runtimeInitSec = null,
        )
        val lines = loadMetricLines(record)
        assertEquals(Metric.Measured(900L, MetricSource.WALL_CLOCK), lines[0].metric)
        assertTrue(lines[1].metric is Metric.Unavailable)
    }

    @Test fun tpuMetricsUnavailableWithHonestReason() {
        val npu = generationMetricLines(GenerationStats(backend = BackendKind.NPU))
        val tile = npu.first { it.label == "TPU tile execution time" }.metric as Metric.Unavailable
        assertEquals(REASON_TPU_HOOK_NOT_PRODUCED, tile.reason)
        val cpu = generationMetricLines(GenerationStats(backend = BackendKind.CPU))
        val energy = cpu.first { it.label == "TPU energy per inference" }.metric as Metric.Unavailable
        assertTrue(energy.reason.startsWith("Not applicable"))
    }

    @Test fun tpuMetricsAndPhaseMarksWhenReported() {
        val stats = GenerationStats(
            backend = BackendKind.NPU,
            runtimeMarkDurationsSec = linkedMapOf("prefill" to 0.25, "decode" to 1.5),
            tpuTileTimeUs = 812.4,
            tpuEnergyUj = 0.0,
        )
        val lines = generationMetricLines(stats)
        assertEquals(11, lines.size)
        assertEquals(Metric.Measured(0.25, MetricSource.RUNTIME), lines.first { it.label == "Phase: prefill" }.metric)
        assertEquals(Metric.Measured(1.5, MetricSource.RUNTIME), lines.first { it.label == "Phase: decode" }.metric)
        val tile = lines.first { it.label == "TPU tile execution time" }
        assertEquals(Metric.Measured(812.4, MetricSource.TENSOR_HOOK), tile.metric)
        assertEquals("812 µs", tile.format(812.4))
        // A reported 0 stays a measurement.
        assertEquals(Metric.Measured(0.0, MetricSource.TENSOR_HOOK), lines.first { it.label == "TPU energy per inference" }.metric)
        assertEquals("1.5 µJ", formatMicrojoules(1.5))
        assertEquals("12.3 µs", formatMicros(12.34))
    }

    @Test fun durationLabel() {
        val lines = generationMetricLines(GenerationStats(backend = BackendKind.GPU, wallTotalMs = 10))
        assertEquals("Generation duration", lines[6].label)
    }
}
