package com.edgedeck.app.feature.performance

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.ui.components.BackendStatusPanel
import com.edgedeck.app.ui.components.EdgeDeckTopBar
import com.edgedeck.app.ui.components.backendDisplayName
import com.edgedeck.app.ui.components.InfoRow
import com.edgedeck.app.ui.components.MetricRow
import com.edgedeck.app.ui.components.Notice
import com.edgedeck.app.ui.components.NoticeKind
import com.edgedeck.app.ui.components.SectionCard
import com.edgedeck.app.ui.components.SourceTag
import com.edgedeck.app.ui.format.MetricFormat
import com.edgedeck.app.ui.format.formatTimestamp
import com.edgedeck.app.ui.format.formatTokPerSec
import com.edgedeck.app.ui.format.generationMetricLines
import com.edgedeck.app.ui.format.loadMetricLines
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.DeviceSnapshot
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.Metric
import com.edgedeck.domain.MetricSource
import com.edgedeck.domain.PerformanceRecord
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun PerformanceScreen(viewModel: PerformanceViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val engineState by viewModel.engineState.collectAsStateWithLifecycle()
    val backendStatus by viewModel.backendStatus.collectAsStateWithLifecycle()
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        EdgeDeckTopBar(
            title = "Performance",
            actions = {
                IconButton(onClick = { confirmClear = true }, enabled = state.records.isNotEmpty()) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear history")
                }
            },
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ActiveBackendCard(engineState, activeBackendStatus(engineState, backendStatus))
            LiveDeviceCard(snapshot)
            LastLoadCard(state.lastLoad)
            LastGenerationCard(state.lastGeneration)
            DecodeTrendCard(state.decodeSeries)
            HistoryCard(state.records)
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = Carbon.Graphite,
            title = { Text("Clear performance history?") },
            text = { Text("Deletes all recorded loads and generations stored on this device.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    viewModel.clearHistory()
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ActiveBackendCard(engine: EngineState, status: BackendStatus?) {
    SectionCard(title = "Active backend") {
        when (engine) {
            EngineState.Idle -> {
                MetricRow("Active backend", Metric.Unavailable("No model is loaded"), MetricFormat.Plain)
                return@SectionCard
            }
            is EngineState.Loading -> InfoRow("Loading on", backendDisplayName(engine.backend))
            is EngineState.Ready -> {
                InfoRow("Active backend", backendDisplayName(engine.backend))
                MetricRow(
                    "Model load time",
                    Metric.Measured(engine.loadWallMs, MetricSource.WALL_CLOCK),
                    MetricFormat.Millis,
                )
                MetricRow("Runtime init time", engine.runtimeInitSec, MetricFormat.Seconds)
            }
            is EngineState.Failed -> {
                InfoRow("Requested backend", backendDisplayName(engine.backend))
                Notice("Initialization failed: ${engine.message}. No other backend was tried.", NoticeKind.ERROR)
            }
        }
        if (status != null) {
            BackendStatusPanel(status)
        } else {
            Text(
                "The engine has not reported a status for this backend.",
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.Gray,
            )
        }
    }
}

@Composable
private fun LiveDeviceCard(state: SnapshotState) {
    SectionCard(title = "Live device · 1 s") {
        when (state) {
            SnapshotState.Reading -> Text("Reading", color = Carbon.Gray)
            is SnapshotState.Failed -> Notice("Device snapshot failed: ${state.message}", NoticeKind.ERROR)
            is SnapshotState.Live -> SnapshotRows(state.snapshot)
        }
    }
}

@Composable
private fun SnapshotRows(s: DeviceSnapshot) {
    MetricRow("App memory (PSS)", s.appPssKb, MetricFormat.Kilobytes)
    MetricRow("Native heap allocated", s.nativeHeapAllocatedBytes, MetricFormat.Bytes)
    MetricRow("Available RAM", s.availRamBytes, MetricFormat.Bytes)
    MetricRow("Low memory", s.lowMemory, MetricFormat.YesNo)
    MetricRow("Thermal status", s.thermalStatus, MetricFormat.Plain)
    MetricRow("Thermal headroom (10 s)", s.thermalHeadroom, MetricFormat.Headroom)
    MetricRow("Battery temperature", s.batteryTempC, MetricFormat.Celsius)
}

@Composable
private fun RecordHeader(record: PerformanceRecord) {
    InfoRow("Model", record.modelName)
    InfoRow("Backend", backendDisplayName(record.backend))
    InfoRow("When", formatTimestamp(record.epochMs))
}

@Composable
private fun LastLoadCard(record: PerformanceRecord?) {
    SectionCard(title = "Last load") {
        if (record == null) {
            Text("No model loads recorded yet.", style = MaterialTheme.typography.bodySmall, color = Carbon.Gray)
            return@SectionCard
        }
        RecordHeader(record)
        if (record.kind == PerformanceRecord.Kind.LOAD_FAILED) {
            Notice(record.error ?: "Initialization failed (no message)", NoticeKind.ERROR)
        } else {
            loadMetricLines(record).forEach { MetricRow(it.label, it.metric, it.format) }
        }
    }
}

@Composable
private fun LastGenerationCard(record: PerformanceRecord?) {
    SectionCard(title = "Last generation") {
        val stats = record?.generation
        if (record == null || stats == null) {
            Text("No generations recorded yet.", style = MaterialTheme.typography.bodySmall, color = Carbon.Gray)
            return@SectionCard
        }
        RecordHeader(record)
        generationMetricLines(stats).forEach { MetricRow(it.label, it.metric, it.format) }
    }
}

@Composable
private fun DecodeTrendCard(series: List<Double>) {
    SectionCard(title = "Decode speed · recent") {
        if (series.size < 2) {
            Text(
                "Needs at least two generations with runtime decode telemetry. " +
                    "Recorded so far: ${series.size}.",
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.Gray,
            )
            return@SectionCard
        }
        val max = series.max()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Peak ${formatTokPerSec(max)} · latest ${formatTokPerSec(series.last())}",
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.LightGray,
                modifier = Modifier.weight(1f),
            )
            SourceTag("RUNTIME")
        }
        DecodeBars(series, max)
    }
}

/** White bars for the latest value, light gray for earlier ones. Values come only from real records. */
@Composable
private fun DecodeBars(series: List<Double>, max: Double) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
            .semantics {
                contentDescription = "Decode tokens per second over the last ${series.size} generations, " +
                    "from ${formatTokPerSec(series.first())} to ${formatTokPerSec(series.last())}"
            },
    ) {
        val gap = 3.dp.toPx()
        val barWidth = ((size.width - gap * (series.size - 1)) / series.size).coerceAtLeast(1f)
        drawLine(Carbon.Steel, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        series.forEachIndexed { i, value ->
            val h = if (max > 0) (value / max).toFloat() * size.height else 0f
            drawRect(
                color = if (i == series.lastIndex) Carbon.White else Carbon.Gray,
                topLeft = Offset(i * (barWidth + gap), size.height - h),
                size = Size(barWidth, h),
            )
        }
    }
}

@Composable
private fun HistoryCard(records: List<PerformanceRecord>) {
    SectionCard(title = "History (${records.size})") {
        if (records.isEmpty()) {
            Text(
                "Empty. Loads and generations are recorded locally as they happen.",
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.Gray,
            )
        }
        records.forEachIndexed { index, record ->
            if (index > 0) HorizontalDivider(color = Carbon.Steel)
            HistoryItem(record)
        }
    }
}

@Composable
private fun HistoryItem(record: PerformanceRecord) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SourceTag(record.kind.label())
            SourceTag(record.backend.name)
            Text(
                formatTimestamp(record.epochMs),
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.Gray,
            )
        }
        Text(record.modelName, style = MaterialTheme.typography.bodyMedium, color = Carbon.White)
        Text(recordSummary(record), style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
    }
}
