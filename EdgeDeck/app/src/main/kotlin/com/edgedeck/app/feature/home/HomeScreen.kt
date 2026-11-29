package com.edgedeck.app.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.ui.components.EdgeDeckTopBar
import com.edgedeck.app.ui.components.EmptyState
import com.edgedeck.app.ui.components.BackendStatusPanel
import com.edgedeck.app.ui.components.InfoRow
import com.edgedeck.app.ui.components.MetricRow
import com.edgedeck.app.ui.components.MonoSegmentedControl
import com.edgedeck.app.ui.components.Notice
import com.edgedeck.app.ui.components.NoticeKind
import com.edgedeck.app.ui.components.OptionDropdown
import com.edgedeck.app.ui.components.SectionCard
import com.edgedeck.app.ui.format.MetricFormat
import com.edgedeck.app.ui.format.formatBytes
import com.edgedeck.app.ui.format.formatTimestamp
import com.edgedeck.app.ui.format.generationMetricLines
import com.edgedeck.app.ui.format.wallClockMetric
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.PerformanceRecord
import com.edgedeck.domain.Verdict
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun HomeScreen(
    onOpenLibrary: () -> Unit,
    onOpenChat: () -> Unit,
    viewModel: HomeViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxSize()) {
        EdgeDeckTopBar(title = "EdgeDeck")
        val current = state
        if (current == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Carbon.LightGray)
            }
        } else {
            HomeContent(
                state = current,
                onSelectModel = viewModel::selectModel,
                onSelectBackend = viewModel::selectBackend,
                onLoad = viewModel::load,
                onUnload = viewModel::unload,
                onOpenLibrary = onOpenLibrary,
                onOpenChat = onOpenChat,
            )
        }
    }
}

@Composable
private fun HomeContent(
    state: HomeUiState,
    onSelectModel: (String) -> Unit,
    onSelectBackend: (BackendKind) -> Unit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenChat: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.models.isEmpty()) {
            SectionCard(title = "Model") {
                EmptyState(
                    title = "No models imported",
                    body = "Import a .litertlm model file from the Library tab. EdgeDeck copies it into " +
                        "app storage and inspects it with LiteRT-LM. Nothing is downloaded.",
                    action = { Button(onClick = onOpenLibrary) { Text("Open Library") } },
                )
            }
        } else {
            ModelCard(state, onSelectModel, onSelectBackend, onLoad, onUnload)
        }
        BackendStatusCard(state.backendStatus)
        LibrarySummaryCard(state, onOpenLibrary, onOpenChat)
        LastGenerationCard(state.lastGeneration)
        DeviceCard(state.device)
    }
}

@Composable
private fun ModelCard(
    state: HomeUiState,
    onSelectModel: (String) -> Unit,
    onSelectBackend: (BackendKind) -> Unit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
) {
    SectionCard(title = "Model") {
        val selected = state.selectedModel
        if (state.models.size > 1 && selected != null) {
            OptionDropdown(
                options = state.models,
                selected = selected,
                onSelect = { onSelectModel(it.id) },
                label = ModelEntry::displayName,
                enabled = state.engine !is EngineState.Loading,
            )
        }
        if (selected != null) ModelFacts(selected)
        HorizontalDivider(color = Carbon.Steel)
        EngineStateBlock(state)
        HorizontalDivider(color = Carbon.Steel)
        Text("Backend", style = MaterialTheme.typography.labelLarge, color = Carbon.LightGray)
        MonoSegmentedControl(
            options = BackendKind.entries,
            selected = state.selectedBackend,
            onSelect = onSelectBackend,
            label = { it.name },
            enabled = state.engine !is EngineState.Loading,
        )
        state.verdict?.let { VerdictBlock(it) }
        state.loadBlockedReason?.let { Notice(it, NoticeKind.INFO) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onLoad, enabled = state.canLoad) {
                Text("Load on ${state.selectedBackend}")
            }
            OutlinedButton(onClick = onUnload, enabled = state.canUnload) { Text("Unload") }
        }
        Text(
            text = "EdgeDeck initializes exactly the backend you pick and never switches it. On the NPU, if the first attempt " +
                "fails, the text decoder stays on the NPU and only the image/audio encoders are changed (vision GPU + " +
                "audio CPU, then text only); every change is shown with the original error.",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.Gray,
        )
    }
}

@Composable
private fun ModelFacts(model: ModelEntry) {
    Text(model.displayName, style = MaterialTheme.typography.titleMedium, color = Carbon.White)
    InfoRow("File size", formatBytes(model.sizeBytes))
    val inspection = model.inspection
    if (inspection != null) {
        InfoRow(
            "Declared backends",
            inspection.supportedBackends.joinToString().ifEmpty { "None declared" },
        )
        inspection.npuSocName?.let { InfoRow("Compiled for NPU", listOfNotNull(inspection.npuBrand, it).joinToString(" ")) }
        inspection.npuSocSource?.let { InfoRow("NPU target source", it.label) }
    } else {
        Notice(
            "Not inspected: ${model.inspectionError ?: "LiteRT-LM ModelInfo returned no data"}",
            NoticeKind.WARNING,
        )
    }
}

@Composable
private fun EngineStateBlock(state: HomeUiState) {
    val engine = state.engine
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (engine is EngineState.Loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = Carbon.White,
                strokeWidth = 2.dp,
            )
        }
        Column {
            Text(engine.headline(), style = MaterialTheme.typography.titleSmall, color = Carbon.White)
            state.engineModelName?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
            }
        }
    }
    when (engine) {
        is EngineState.Ready -> {
            MetricRow("Load time", wallClockMetric(engine.loadWallMs), MetricFormat.Millis)
            MetricRow("Runtime init time", engine.runtimeInitSec, MetricFormat.Seconds)
            engine.encoderFallback?.let { com.edgedeck.app.ui.components.EncoderFallbackNotice(it) }
            engine.npuDispatchLibrary?.let { InfoRow("NPU dispatch library", it) }
            InfoRow("Context", engine.contextTokens?.let { "$it tokens" } ?: "Model default")
            engine.visionBackend?.let { InfoRow("Vision encoder", it.name) }
            engine.audioBackend?.let { InfoRow("Audio encoder", it.name) }
            engine.contextNote?.let { Notice(it, NoticeKind.INFO) }
            engine.encoderNote?.let { Notice(it, NoticeKind.WARNING) }
        }
        is EngineState.Failed -> {
            Notice(engine.message, NoticeKind.ERROR)
            engine.diagnostics?.let { com.edgedeck.app.ui.components.DiagnosticsBlock(it) }
        }
        else -> Unit
    }
}

@Composable
private fun VerdictBlock(verdict: BackendVerdict) {
    val v = verdict.verdict
    if (v == null) {
        Notice("Compatibility for ${verdict.backend}: unknown. ${verdict.unavailableReason.orEmpty()}", NoticeKind.INFO)
        return
    }
    InfoRow("Compatibility (${verdict.backend})", v.label())
    if (verdict.backend == BackendKind.NPU || v != Verdict.COMPATIBLE) {
        verdict.findings.forEach { finding ->
            Notice(
                text = finding.message,
                kind = when (finding.severity) {
                    CompatibilityReport.Severity.INFO -> NoticeKind.INFO
                    CompatibilityReport.Severity.WARNING -> NoticeKind.WARNING
                    CompatibilityReport.Severity.BLOCKER -> NoticeKind.ERROR
                },
            )
        }
    }
}

@Composable
private fun BackendStatusCard(statuses: List<BackendStatus>) {
    SectionCard(title = "Backend status") {
        if (statuses.isEmpty()) {
            Text(
                "The inference engine has not reported backend status yet.",
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.Gray,
            )
        }
        statuses.forEachIndexed { index, status ->
            if (index > 0) HorizontalDivider(color = Carbon.Steel)
            BackendStatusPanel(status)
        }
        if (statuses.isNotEmpty()) {
            Text(
                "LiteRT-LM does not expose per-op delegate placement. Runtime telemetry from a real " +
                    "generation is the strongest confirmation available; for the TPU, Google Tensor hook " +
                    "metrics are quoted in the telemetry evidence when the dispatch library reports them.",
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.Gray,
            )
        }
    }
}

@Composable
private fun LibrarySummaryCard(state: HomeUiState, onOpenLibrary: () -> Unit, onOpenChat: () -> Unit) {
    SectionCard(title = "Library") {
        InfoRow("Models", state.libraryCount.toString())
        InfoRow("Total size", formatBytes(state.libraryTotalBytes))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenLibrary) { Text("Library") }
            OutlinedButton(onClick = onOpenChat) { Text("Chat") }
        }
    }
}

@Composable
private fun LastGenerationCard(record: PerformanceRecord?) {
    SectionCard(title = "Last generation") {
        val stats = record?.generation
        if (record == null || stats == null) {
            Text(
                "No generations recorded yet. Stats appear here after a chat reply finishes.",
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.Gray,
            )
            return@SectionCard
        }
        InfoRow("Model", record.modelName)
        InfoRow("Backend", stats.backend.name)
        InfoRow("When", formatTimestamp(record.epochMs))
        generationMetricLines(stats).forEach { MetricRow(it.label, it.metric, it.format) }
    }
}

@Composable
private fun DeviceCard(device: DeviceInfo) {
    SectionCard(title = "Device") {
        when (device) {
            DeviceInfo.Loading -> Text("Reading device facts", color = Carbon.Gray)
            is DeviceInfo.Failed -> Notice("Device facts unavailable: ${device.message}", NoticeKind.ERROR)
            is DeviceInfo.Loaded -> {
                val p = device.profile
                InfoRow("Model", "${p.manufacturer} ${p.model}")
                InfoRow("SoC", "${p.socManufacturer} ${p.socModel}")
                deviceSocRows(p).forEach { (label, value) -> InfoRow(label, value) }
                InfoRow("RAM", formatBytes(p.totalRamBytes))
                InfoRow("Android API level", p.sdkInt.toString())
                InfoRow("LiteRT-LM", p.runtimeVersion)
            }
        }
    }
}
