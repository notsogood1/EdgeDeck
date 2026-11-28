package com.edgedeck.app.feature.performance

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.PerformanceRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceStateTest {
    private fun gen(t: Long, decode: Double?, total: Long? = 1000) = PerformanceRecord(
        id = "g$t", epochMs = t, modelId = "m", modelName = "M", backend = BackendKind.GPU,
        kind = PerformanceRecord.Kind.GENERATION,
        generation = GenerationStats(BackendKind.GPU, wallTotalMs = total, runtimeDecodeTokPerSec = decode),
    )

    private fun load(t: Long, failed: Boolean = false) = PerformanceRecord(
        id = "l$t", epochMs = t, modelId = "m", modelName = "M", backend = BackendKind.NPU,
        kind = if (failed) PerformanceRecord.Kind.LOAD_FAILED else PerformanceRecord.Kind.LOAD,
        loadWallMs = if (failed) null else 2000, error = if (failed) "init failed" else null,
    )

    @Test fun empty() {
        val s = buildPerformanceState(emptyList())
        assertTrue(s.records.isEmpty())
        assertNull(s.lastLoad)
        assertNull(s.lastGeneration)
        assertTrue(s.decodeSeries.isEmpty())
    }

    @Test fun ordersAndPicksLatest() {
        val s = buildPerformanceState(listOf(load(1), gen(2, 10.0), load(4, failed = true), gen(3, 12.0)))
        assertEquals(listOf("l4", "g3", "g2", "l1"), s.records.map { it.id })
        assertEquals("l4", s.lastLoad?.id)
        assertEquals("g3", s.lastGeneration?.id)
    }

    @Test fun decodeSeriesSkipsMissingValuesAndIsChronological() {
        val s = buildPerformanceState(listOf(gen(3, 30.0), gen(1, 10.0), gen(2, null)))
        assertEquals(listOf(10.0, 30.0), s.decodeSeries)
    }

    @Test fun decodeSeriesKeepsMostRecent() {
        val records = (1..40L).map { gen(it, it.toDouble()) }
        val series = buildPerformanceState(records).decodeSeries
        assertEquals(DECODE_SERIES_LIMIT, series.size)
        assertEquals(11.0, series.first(), 0.0)
        assertEquals(40.0, series.last(), 0.0)
    }

    @Test fun summariesNeverInventNumbers() {
        assertEquals("Load 2.00 s", recordSummary(load(1)))
        assertEquals("init failed", recordSummary(load(1, failed = true)))
        assertEquals("Decode 12.0 tok/s · total 1.00 s", recordSummary(gen(1, 12.0)))
        assertEquals("Decode speed unavailable · total unavailable", recordSummary(gen(1, null, null)))
    }
}
