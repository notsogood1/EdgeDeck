package com.edgedeck.app.feature.performance

import com.edgedeck.app.ui.format.formatMs
import com.edgedeck.app.ui.format.formatTokPerSec
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.DeviceSnapshot
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.PerformanceRecord

data class PerformanceUiState(
    /** Newest first. */
    val records: List<PerformanceRecord> = emptyList(),
    /** Latest LOAD or LOAD_FAILED record. */
    val lastLoad: PerformanceRecord? = null,
    val lastGeneration: PerformanceRecord? = null,
    /** Runtime-reported decode tok/s of recent generations, oldest first. Only real records. */
    val decodeSeries: List<Double> = emptyList(),
)

sealed interface SnapshotState {
    data object Reading : SnapshotState
    data class Live(val snapshot: DeviceSnapshot) : SnapshotState
    data class Failed(val message: String) : SnapshotState
}

const val DECODE_SERIES_LIMIT = 30

fun buildPerformanceState(records: List<PerformanceRecord>): PerformanceUiState {
    val newestFirst = records.sortedByDescending { it.epochMs }
    val generations = newestFirst.filter { it.kind == PerformanceRecord.Kind.GENERATION && it.generation != null }
    return PerformanceUiState(
        records = newestFirst,
        lastLoad = newestFirst.firstOrNull {
            it.kind == PerformanceRecord.Kind.LOAD || it.kind == PerformanceRecord.Kind.LOAD_FAILED
        },
        lastGeneration = generations.firstOrNull(),
        decodeSeries = generations
            .mapNotNull { it.generation?.runtimeDecodeTokPerSec }
            .take(DECODE_SERIES_LIMIT)
            .reversed(),
    )
}

fun PerformanceRecord.Kind.label(): String = when (this) {
    PerformanceRecord.Kind.LOAD -> "LOAD"
    PerformanceRecord.Kind.GENERATION -> "GENERATION"
    PerformanceRecord.Kind.LOAD_FAILED -> "LOAD FAILED"
}

/** One-line summary for the history list. Missing values say "unavailable", never 0. */
fun recordSummary(record: PerformanceRecord): String = when (record.kind) {
    PerformanceRecord.Kind.LOAD ->
        "Load " + (record.loadWallMs?.let(::formatMs) ?: "time unavailable")
    PerformanceRecord.Kind.LOAD_FAILED ->
        record.error ?: "Initialization failed (no message)"
    PerformanceRecord.Kind.GENERATION -> {
        val g = record.generation
        if (g == null) {
            "No stats recorded"
        } else {
            val decode = g.runtimeDecodeTokPerSec?.let { "Decode ${formatTokPerSec(it)}" }
                ?: "Decode speed unavailable"
            val total = g.wallTotalMs?.let { "total ${formatMs(it)}" } ?: "total unavailable"
            "$decode · $total"
        }
    }
}

/** Status of the backend the engine is loading / has loaded / failed on; null when idle or not reported. */
fun activeBackendStatus(engine: EngineState, statuses: List<BackendStatus>): BackendStatus? {
    val backend = when (engine) {
        EngineState.Idle -> return null
        is EngineState.Loading -> engine.backend
        is EngineState.Ready -> engine.backend
        is EngineState.Failed -> engine.backend
    }
    return statuses.firstOrNull { it.kind == backend }
}
