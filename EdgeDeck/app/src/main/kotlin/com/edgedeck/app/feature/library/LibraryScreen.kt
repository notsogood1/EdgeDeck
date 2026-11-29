@file:OptIn(ExperimentalLayoutApi::class)

package com.edgedeck.app.feature.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.feature.library.hf.HfBrowserTab
import com.edgedeck.app.ui.components.BackendStatusPanel
import com.edgedeck.app.ui.components.MonoSegmentedControl
import com.edgedeck.app.ui.components.EdgeDeckTopBar
import com.edgedeck.app.ui.components.backendDisplayName
import com.edgedeck.app.ui.components.EmptyState
import com.edgedeck.app.ui.components.MetricRow
import com.edgedeck.app.ui.components.SectionCard
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.DeviceProfile
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.Metric
import com.edgedeck.domain.MetricSource
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelInspection
import com.edgedeck.domain.Verdict
import java.util.Locale
import org.koin.compose.viewmodel.koinViewModel

private val IMPORT_MIME_TYPES = arrayOf("application/octet-stream", "*/*")

/** Library tabs: models already in app storage, and the Hugging Face browser. */
private enum class LibraryTab(val label: String) { ON_DEVICE("On device"), HUGGING_FACE("Hugging Face") }

@Composable
fun LibraryScreen(onOpenChat: (conversationId: String) -> Unit) {
    val vm: LibraryViewModel = koinViewModel()
    val models by vm.models.collectAsStateWithLifecycle()
    val importUi by vm.importUi.collectAsStateWithLifecycle()
    val engineState by vm.engineState.collectAsStateWithLifecycle()
    val activeModel by vm.activeModel.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val device by vm.device.collectAsStateWithLifecycle()
    val reinspecting by vm.reinspecting.collectAsStateWithLifecycle()
    val backendStatus by vm.backendStatus.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    val openChat by rememberUpdatedState(onOpenChat)
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(vm) { vm.openChat.collect { openChat(it) } }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.startImport(uri.toString())
    }
    val importRunning = importUi is ImportUi.Running
    val launchImport: () -> Unit = { if (!importRunning) importLauncher.launch(IMPORT_MIME_TYPES) }

    var loadTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf(LibraryTab.ON_DEVICE) }

    Scaffold(
        topBar = {
            EdgeDeckTopBar(
                title = "Library",
                actions = {
                    if (tab == LibraryTab.ON_DEVICE) {
                        IconButton(onClick = launchImport, enabled = !importRunning) {
                            Icon(Icons.Filled.FileOpen, contentDescription = "Import model")
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            MonoSegmentedControl(
                options = LibraryTab.entries,
                selected = tab,
                onSelect = { tab = it },
                label = { it.label },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )
            if (tab == LibraryTab.HUGGING_FACE) {
                HfBrowserTab(Modifier.fillMaxSize())
            } else {
                val list = models
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "import") {
                        ImportCard(
                            importUi = importUi,
                            onImport = launchImport,
                            onCancel = vm::cancelImport,
                            onDismiss = vm::dismissImportResult,
                        )
                    }
                    when {
                        list == null -> item(key = "loading") {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        list.isEmpty() -> item(key = "empty") {
                            EmptyState(
                                title = "No models in the library",
                                body = "EdgeDeck ships no models. Copy a .litertlm model file to this phone " +
                                    "(for example into Downloads), then tap Import and pick it. The file is copied " +
                                    "into app storage, verified and inspected with LiteRT-LM.",
                                action = {
                                    Button(onClick = launchImport, enabled = !importRunning) {
                                        Icon(Icons.Filled.FileOpen, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Import .litertlm")
                                    }
                                },
                            )
                        }
                        else -> {
                            item(key = "device") { DeviceLine(device) }
                            items(list, key = { it.entry.id }) { item ->
                                ModelCard(
                                    item = item,
                                    engineState = engineState,
                                    isActive = activeModel?.id == item.entry.id,
                                    reinspecting = item.entry.id in reinspecting,
                                    onLoad = { loadTargetId = item.entry.id },
                                    onUnload = vm::unload,
                                    onStartChat = { vm.startChat(item.entry.id) },
                                    onRename = { renameTargetId = item.entry.id },
                                    onReinspect = { vm.reinspect(item.entry.id) },
                                    onDelete = { deleteTargetId = item.entry.id },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val modelList = models.orEmpty()
    val loadTarget = loadTargetId?.let { id -> modelList.firstOrNull { it.entry.id == id } }
    if (loadTarget != null) {
        LoadDialog(
            item = loadTarget,
            preferred = loadTarget.loadPickerDefault(settings?.preferredBackend),
            backendStatus = backendStatus,
            engineModelId = engineModelId(engineState),
            onDismiss = { loadTargetId = null },
            onConfirm = { backend ->
                loadTargetId = null
                vm.load(loadTarget.entry.id, backend)
            },
        )
    }
    val renameTarget = renameTargetId?.let { id -> modelList.firstOrNull { it.entry.id == id }?.entry }
    if (renameTarget != null) {
        RenameDialog(
            initial = renameTarget.displayName,
            onDismiss = { renameTargetId = null },
            onConfirm = { name ->
                renameTargetId = null
                vm.rename(renameTarget.id, name)
            },
        )
    }
    val deleteTarget = deleteTargetId?.let { id -> modelList.firstOrNull { it.entry.id == id }?.entry }
    if (deleteTarget != null) {
        DeleteDialog(
            entry = deleteTarget,
            isLoaded = (engineState as? EngineState.Ready)?.modelId == deleteTarget.id,
            onDismiss = { deleteTargetId = null },
            onConfirm = {
                deleteTargetId = null
                vm.delete(deleteTarget.id)
            },
        )
    }
}

// ---- Import ---------------------------------------------------------------------------------

@Composable
private fun ImportCard(importUi: ImportUi?, onImport: () -> Unit, onCancel: () -> Unit, onDismiss: () -> Unit) {
    SectionCard(title = "Import") {
        Text(
            "Pick a .litertlm file with the system file picker. It is copied into app-private storage, " +
                "hashed (SHA-256) and inspected with LiteRT-LM. To download a model instead, use the Hugging Face tab.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(8.dp))
        when (importUi) {
            null -> Button(onClick = onImport) {
                Icon(Icons.Filled.FileOpen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Import .litertlm")
            }
            is ImportUi.Running -> ImportProgress(importUi, onCancel)
            is ImportUi.Succeeded -> ImportResult(
                icon = Icons.Filled.CheckCircle,
                title = "Imported ${importUi.entry.displayName}",
                detail = buildString {
                    append(formatBytes(importUi.entry.sizeBytes))
                    importUi.entry.inspectionError?.let { append(" · Inspection failed: ").append(it) }
                },
                onDismiss = onDismiss,
                onImport = onImport,
            )
            is ImportUi.Failed -> ImportResult(
                icon = Icons.Outlined.ErrorOutline,
                title = "Import failed",
                detail = importUi.message,
                onDismiss = onDismiss,
                onImport = onImport,
            )
            ImportUi.Cancelled -> ImportResult(
                icon = Icons.Outlined.Info,
                title = "Import cancelled",
                detail = "No model was added.",
                onDismiss = onDismiss,
                onImport = onImport,
            )
        }
    }
}

@Composable
private fun ImportProgress(state: ImportUi.Running, onCancel: () -> Unit) {
    val phase = when (state.phase) {
        ImportPhase.Starting -> "Opening file…"
        ImportPhase.Copying -> "Copying…"
        ImportPhase.Verifying -> "Verifying (SHA-256)…"
        ImportPhase.Inspecting -> "Inspecting with LiteRT-LM…"
    }
    Text(phase, style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.size(6.dp))
    val fraction = state.fraction
    if (fraction != null) {
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
    Spacer(Modifier.size(6.dp))
    val copied = state.bytesCopied
    val total = state.totalBytes
    val bytesText = when {
        copied == null -> null
        total != null && total > 0 -> "${formatBytes(copied)} / ${formatBytes(total)}" +
            (state.percent?.let { " ($it%)" } ?: "")
        else -> "${formatBytes(copied)} copied (total size not reported)"
    }
    bytesText?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.size(8.dp))
    OutlinedButton(onClick = onCancel) { Text("Cancel") }
}

@Composable
private fun ImportResult(icon: ImageVector, title: String, detail: String, onDismiss: () -> Unit, onImport: () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Spacer(Modifier.size(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onDismiss) { Text("Dismiss") }
        Button(onClick = onImport) { Text("Import another") }
    }
}

@Composable
private fun DeviceLine(device: DeviceProfile?) {
    val text = if (device == null) {
        "Compatibility is checked against this device's Android build facts."
    } else {
        "Compatibility checked against ${device.manufacturer} ${device.model} · SoC ${device.socManufacturer} " +
            "${device.socModel} · API ${device.sdkInt} · LiteRT-LM ${device.runtimeVersion}"
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---- Model card -----------------------------------------------------------------------------

@Composable
private fun ModelCard(
    item: ModelItem,
    engineState: EngineState,
    isActive: Boolean,
    reinspecting: Boolean,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onStartChat: () -> Unit,
    onRename: () -> Unit,
    onReinspect: () -> Unit,
    onDelete: () -> Unit,
) {
    val entry = item.entry
    val stateForThis = engineState.takeIf { engineModelId(it) == entry.id }
    SectionCard(title = entry.displayName) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (stateForThis is EngineState.Ready) TextBadge("Loaded · ${stateForThis.backend.name}", filled = true)
            if (isActive) TextBadge("Active", filled = false)
        }
        EngineStateSection(stateForThis)
        InfoRow("File", entry.sourceName)
        InfoRow("Size", formatBytes(entry.sizeBytes))
        InfoRow("SHA-256", shortSha(entry.sha256))
        InfoRow("Imported", formatEpoch(entry.importedAtEpochMs))
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        InspectionSection(entry, reinspecting)
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        CompatibilitySection(item)
        Spacer(Modifier.size(8.dp))
        ModelActions(
            isReady = stateForThis is EngineState.Ready,
            anyLoading = engineState is EngineState.Loading,
            onLoad = onLoad,
            onUnload = onUnload,
            onStartChat = onStartChat,
            onRename = onRename,
            onReinspect = onReinspect,
            onDelete = onDelete,
            reinspecting = reinspecting,
        )
    }
}

private fun engineModelId(state: EngineState): String? = when (state) {
    EngineState.Idle -> null
    is EngineState.Loading -> state.modelId
    is EngineState.Ready -> state.modelId
    is EngineState.Failed -> state.modelId
}

@Composable
private fun EngineStateSection(state: EngineState?) {
    when (state) {
        null, EngineState.Idle -> Unit
        is EngineState.Loading -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text("Loading on ${state.backend.name}…", style = MaterialTheme.typography.bodyMedium)
        }
        is EngineState.Ready -> {
            MetricRow(
                label = "Load time",
                metric = Metric.Measured(state.loadWallMs, MetricSource.WALL_CLOCK),
                format = { "$it ms" },
            )
            MetricRow(
                label = "Runtime init",
                metric = state.runtimeInitSec,
                format = { v -> if (v is Double) "%.2f s".format(Locale.ROOT, v) else v.toString() },
            )
            state.encoderFallback?.let { com.edgedeck.app.ui.components.EncoderFallbackNotice(it) }
            state.encoderNote?.let {
                com.edgedeck.app.ui.components.Notice(it, com.edgedeck.app.ui.components.NoticeKind.WARNING)
            }
        }
        is EngineState.Failed -> Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 4.dp)) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                Text("Load failed on ${state.backend.name}", style = MaterialTheme.typography.titleSmall)
                Text(state.message, style = MaterialTheme.typography.bodySmall)
                state.diagnostics?.let { com.edgedeck.app.ui.components.DiagnosticsBlock(it) }
                Text(
                    "EdgeDeck never switches the main backend. On the NPU it retries only with changed image/audio encoders " +
                        "(shown above if they failed too). Choose another backend explicitly with Load.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun InspectionSection(entry: ModelEntry, reinspecting: Boolean) {
    Text("Inspection (LiteRT-LM ModelInfo)", style = MaterialTheme.typography.labelLarge)
    if (reinspecting) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
    }
    val inspection = entry.inspection
    when {
        inspection != null -> InspectionRows(inspection)
        entry.inspectionError != null -> Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 4.dp)) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Inspection failed: ${entry.inspectionError}", style = MaterialTheme.typography.bodySmall)
        }
        else -> Text("Not inspected.", style = MaterialTheme.typography.bodySmall)
    }
    if (inspection != null && entry.inspectionError != null) {
        Text("Last re-inspection failed: ${entry.inspectionError}", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun InspectionRows(i: ModelInspection) {
    InfoRow("Model type", i.modelType)
    InfoRow("Context", i.maxContextTokens?.let { "$it tokens" } ?: "Unavailable")
    val modalities = buildList {
        if (i.textInput) add("Text")
        if (i.visionInput) add("Vision")
        if (i.audioInput) add("Audio")
    }
    InfoRow("Input", modalities.joinToString(", ").ifEmpty { "None reported" })
    InfoRow("Backends", i.supportedBackends.joinToString(", ") { it.name }.ifEmpty { "None declared" })
    val npu = listOfNotNull(i.npuBrand, i.npuSocName).joinToString(" · ")
    InfoRow("NPU target", npu.ifEmpty { "None declared" })
    i.npuSocSource?.let { InfoRow("NPU target source", it.label) }
    InfoRow(
        "KV cache",
        i.kvCacheType?.let { t ->
            t + (i.kvCacheLengths?.takeIf { it.isNotEmpty() }?.let { l -> " · cache " + l.joinToString("/") } ?: "") +
                " (fixed at conversion)"
        } ?: "Unavailable (not readable from this file)",
    )
    InfoRow(
        "Max context",
        com.edgedeck.domain.ContextLimits.limitOf(i)?.let { "${it.maxTokens} tokens (${it.source.label})" }
            ?: "Unavailable (not readable from this file)",
    )
    InfoRow(
        "Build",
        when (i.webArtisanBuild) {
            true -> "Web GPU build (Artisan text decoder, for LiteRT-LM.js), not the Android model"
            false -> "Standard (prefill/decode)"
            null -> "Not inspected yet"
        },
    )
    if (i.webArtisanBuild == true) {
        com.edgedeck.app.ui.components.Notice(com.edgedeck.domain.WebBuild.GPU_WARNING.removePrefix("GPU: "), com.edgedeck.app.ui.components.NoticeKind.WARNING)
    }
    InfoRow(
        "NPU-compiled",
        i.npuCompiledSections?.let { if (it.isEmpty()) "None (no DISPATCH_OP section)" else it.joinToString(", ") }
            ?: "Not inspected yet",
    )
    InfoRow("Min runtime", i.minRuntimeVersion ?: "Unavailable")
    InfoRow(
        "Thinking",
        when (i.supportsThinking) {
            true -> "Supported"
            false -> "Not supported"
            null -> "Unavailable"
        },
    )
}

@Composable
private fun CompatibilitySection(item: ModelItem) {
    val report = item.report
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Compatibility", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        VerdictBadge(label = "Overall", verdict = report?.overall)
    }
    Spacer(Modifier.size(6.dp))
    if (report == null) {
        Text(item.reportError ?: "Not evaluated.", style = MaterialTheme.typography.bodySmall)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BackendKind.entries.forEach { kind -> VerdictBadge(label = backendDisplayName(kind), verdict = report.perBackend[kind]) }
    }
    if (report.findings.isNotEmpty()) {
        var expanded by rememberSaveable(item.entry.id) { mutableStateOf(false) }
        TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)) {
            Text("Findings (${report.findings.size})")
            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
        }
        if (expanded) {
            report.findings.forEach { FindingRow(it) }
        }
    }
}

@Composable
private fun FindingRow(finding: CompatibilityReport.Finding) {
    val (icon, label) = when (finding.severity) {
        CompatibilityReport.Severity.INFO -> Icons.Outlined.Info to "Info"
        CompatibilityReport.Severity.WARNING -> Icons.Outlined.WarningAmber to "Warning"
        CompatibilityReport.Severity.BLOCKER -> Icons.Filled.Block to "Blocker"
    }
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 3.dp)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            finding.message,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (finding.severity == CompatibilityReport.Severity.BLOCKER) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun ModelActions(
    isReady: Boolean,
    anyLoading: Boolean,
    reinspecting: Boolean,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onStartChat: () -> Unit,
    onRename: () -> Unit,
    onReinspect: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isReady) {
                Button(onClick = onStartChat) {
                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Start chat")
                }
                OutlinedButton(onClick = onUnload) {
                    Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Unload")
                }
            } else {
                Button(onClick = onLoad, enabled = !anyLoading) {
                    Icon(Icons.Filled.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Load…")
                }
                OutlinedButton(onClick = onStartChat) {
                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Start chat")
                }
            }
        }
        var menu by remember { mutableStateOf(false) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More actions") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Rename") },
                    leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    onClick = { menu = false; onRename() },
                )
                DropdownMenuItem(
                    text = { Text("Re-inspect") },
                    leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                    enabled = !reinspecting,
                    onClick = { menu = false; onReinspect() },
                )
                DropdownMenuItem(
                    text = { Text("Delete") },
                    leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}

// ---- Small monochrome pieces ----------------------------------------------------------------

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(104.dp),
        )
        Text(value, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TextBadge(text: String, filled: Boolean) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (filled) cs.onSurface else Color.Transparent,
        contentColor = if (filled) cs.surface else cs.onSurface,
        border = if (filled) null else BorderStroke(1.dp, cs.outline),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

/** Filled = compatible; outlined otherwise. Icon + text carry meaning, never color. */
@Composable
private fun VerdictBadge(label: String, verdict: Verdict?) {
    val cs = MaterialTheme.colorScheme
    val filled = verdict == Verdict.COMPATIBLE
    val icon = when (verdict) {
        Verdict.COMPATIBLE -> Icons.Filled.CheckCircle
        Verdict.COMPATIBLE_WITH_WARNINGS -> Icons.Outlined.WarningAmber
        Verdict.INCOMPATIBLE -> Icons.Filled.Block
        Verdict.UNKNOWN, null -> Icons.AutoMirrored.Outlined.HelpOutline
    }
    val content = when {
        filled -> cs.surface
        verdict == Verdict.UNKNOWN || verdict == null -> cs.onSurfaceVariant
        else -> cs.onSurface
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (filled) cs.onSurface else Color.Transparent,
        contentColor = content,
        border = if (filled) null else BorderStroke(1.dp, cs.outline),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                "$label · ${verdictLabel(verdict)}",
                style = MaterialTheme.typography.labelSmall,
                textDecoration = if (verdict == Verdict.INCOMPATIBLE) TextDecoration.LineThrough else null,
            )
        }
    }
}

// ---- Dialogs --------------------------------------------------------------------------------

@Composable
private fun LoadDialog(
    item: ModelItem,
    preferred: BackendKind?,
    backendStatus: List<BackendStatus>,
    engineModelId: String?,
    onDismiss: () -> Unit,
    onConfirm: (BackendKind) -> Unit,
) {
    val choices = item.backendChoices
    var selected by rememberSaveable(item.entry.id) { mutableStateOf(defaultBackendChoice(choices, preferred)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Load ${item.entry.displayName}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                choices.forEach { choice ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = selected == choice.kind,
                                enabled = choice.enabled,
                                role = Role.RadioButton,
                                onClick = { selected = choice.kind },
                            )
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        RadioButton(selected = selected == choice.kind, onClick = null, enabled = choice.enabled)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            val alpha = if (choice.enabled) 1f else 0.6f
                            Text(
                                "${backendDisplayName(choice.kind)} · ${verdictLabel(choice.verdict)}",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                            )
                            choice.note?.let {
                                Text(
                                    if (choice.enabled) it else "Unavailable: $it",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    backendStatus.firstOrNull { it.kind == choice.kind }?.let { status ->
                        BackendStatusPanel(status, modifier = Modifier.padding(start = 32.dp, bottom = 8.dp), collapsible = true)
                    }
                }
                if (backendStatus.isNotEmpty()) {
                    Text(
                        if (engineModelId != null && engineModelId != item.entry.id) {
                            "Backend status is reported by the engine for the model it last loaded, not this one."
                        } else {
                            "Backend status is reported by the engine for this device."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.size(8.dp))
                Text(
                    "If initialization fails, EdgeDeck shows the error and does not switch to another backend.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            val kind = selected
            TextButton(onClick = { if (kind != null) onConfirm(kind) }, enabled = kind != null) {
                Text(if (kind != null) "Load on ${backendDisplayName(kind)}" else "No backend available")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename model") },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Display name") })
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text("Rename") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun DeleteDialog(entry: ModelEntry, isLoaded: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Delete, contentDescription = null) },
        title = { Text("Delete ${entry.displayName}?") },
        text = {
            Text(
                buildString {
                    append("This removes EdgeDeck's private copy of the model file (")
                    append(formatBytes(entry.sizeBytes))
                    append(") and its library metadata. The original file you imported from is not touched. ")
                    if (isLoaded) append("The model is currently loaded and will be unloaded first. ")
                    append("Conversations that used it stay, but cannot generate until you pick another model.")
                },
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Delete") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
