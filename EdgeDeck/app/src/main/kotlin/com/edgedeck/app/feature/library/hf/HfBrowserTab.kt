package com.edgedeck.app.feature.library.hf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.ui.components.EmptyState
import com.edgedeck.app.ui.components.Notice
import com.edgedeck.app.ui.components.NoticeKind
import com.edgedeck.app.ui.components.SectionCard
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.HF_GATED_MESSAGE
import com.edgedeck.domain.HfDownloadProgress
import com.edgedeck.domain.HfFileKey
import com.edgedeck.app.ui.components.DeviceSocHolder
import com.edgedeck.domain.HfFilenameHints
import com.edgedeck.domain.HfModelDetails
import com.edgedeck.domain.HfModelFile
import com.edgedeck.domain.HfModelSummary
import com.edgedeck.domain.HfPendingDownload
import com.edgedeck.domain.HfSort
import org.koin.compose.viewmodel.koinViewModel

/** "Hugging Face" tab of the Library: browse `litert-lm` repositories and download `.litertlm` files. */
@Composable
fun HfBrowserTab(modifier: Modifier = Modifier) {
    val vm: HfBrowserViewModel = koinViewModel()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()

    val pendingByKey = pending.associateBy { it.key }
    val anyRunning = progress.values.any { it.isRunning() }
    val downloadKeys = (progress.keys + pendingByKey.keys).toList()

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "search") {
            SearchHeader(
                query = ui.queryText,
                sort = ui.sort,
                onQueryChange = vm::onQueryChange,
                onSearch = vm::search,
                onSort = vm::setSort,
            )
        }
        notice?.let { text ->
            item(key = "notice") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Notice(text, NoticeKind.WARNING, Modifier.weight(1f))
                    TextButton(onClick = vm::clearNotice) { Text("Dismiss") }
                }
            }
        }
        if (downloadKeys.isNotEmpty()) {
            item(key = "downloads") {
                SectionCard(title = "Downloads") {
                    downloadKeys.forEachIndexed { index, key ->
                        if (index > 0) HorizontalDivider(color = Carbon.Steel)
                        DownloadEntry(
                            fileKey = key,
                            progress = progress[key],
                            pending = pendingByKey[key],
                            anyRunning = anyRunning,
                            onResume = { p -> vm.resume(p) },
                            onCancel = { vm.cancel(key) },
                            onDiscard = { vm.discard(key) },
                            onDismiss = { vm.dismiss(key) },
                        )
                    }
                }
            }
        }
        when (val listing = ui.listing) {
            Listing.Loading -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Carbon.White)
                }
            }
            is Listing.Failed -> item(key = "error") {
                SectionCard(title = "Hugging Face unavailable") {
                    Notice(listing.message, NoticeKind.ERROR)
                    OutlinedButton(onClick = vm::search) { Text("Try again") }
                }
            }
            is Listing.Loaded -> if (listing.results.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        title = "No matching models",
                        body = "Hugging Face returned no repositories tagged litert-lm for this search.",
                    )
                }
            } else {
                item(key = "count") {
                    Text(
                        "${listing.results.size} repositories tagged litert-lm (Hugging Face returns at most 30)",
                        style = MaterialTheme.typography.labelSmall,
                        color = Carbon.LightGray,
                    )
                }
                items(listing.results.distinctBy { it.id }, key = { it.id }) { summary ->
                    ModelRow(summary, ui.details[summary.id], onClick = { vm.openDetails(summary.id) })
                }
            }
        }
    }

    val selected = ui.selectedRepoId
    if (selected != null) {
        val summary = (ui.listing as? Listing.Loaded)?.results?.firstOrNull { it.id == selected }
        DetailSheet(
            repoId = selected,
            summary = summary,
            details = ui.details[selected],
            progress = progress,
            pending = pendingByKey,
            anyRunning = anyRunning,
            onDismiss = vm::closeDetails,
            onRetry = { vm.retryDetails(selected) },
            onDownload = { file -> vm.download(selected, file) },
            onCancel = vm::cancel,
            onDiscard = vm::discard,
            onDismissProgress = vm::dismiss,
        )
    }
}

// ---- Header ---------------------------------------------------------------------------------

@Composable
private fun SearchHeader(
    query: String,
    sort: HfSort,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSort: (HfSort) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Search litert-lm models") },
            supportingText = { Text("Add author:name to filter by author, e.g. author:litert-community") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = {
                        onQueryChange("")
                        onSearch()
                    }) { Icon(Icons.Filled.Clear, contentDescription = "Clear search") }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HfSort.entries.forEach { option ->
                SortChip(option.label, selected = option == sort, onClick = { onSort(option) })
            }
        }
        Text(
            "Public Hugging Face Hub listing. Requests are made only when you open this tab, search, " +
                "open a model or download. No account, no tracking.",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.Gray,
        )
    }
}

/** Monochrome chip: selected = white fill with black text, otherwise steel outline. */
@Composable
private fun SortChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Surface(
        modifier = Modifier
            .clip(shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        shape = shape,
        color = if (selected) Carbon.White else Color.Transparent,
        contentColor = if (selected) Carbon.Black else Carbon.LightGray,
        border = if (selected) null else BorderStroke(1.dp, Carbon.Steel),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

// ---- List row -------------------------------------------------------------------------------

@Composable
private fun ModelRow(summary: HfModelSummary, details: DetailsLoad?, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = Carbon.Charcoal,
        contentColor = Carbon.White,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, Carbon.Steel),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    summary.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (summary.isGated) {
                    Spacer(Modifier.width(8.dp))
                    OutlineLabel("Gated", Icons.Outlined.Lock)
                }
            }
            Text(
                summary.author ?: DASH,
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.LightGray,
            )
            StatsLine(summary.downloads, summary.likes, summary.lastModifiedEpochMs)
            Text(filesLine(summary, details), style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
        }
    }
}

@Composable
private fun StatsLine(downloads: Long?, likes: Long?, lastModified: Long?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Stat(Icons.Filled.Download, formatCompactCount(downloads), "Downloads")
        Stat(Icons.Outlined.FavoriteBorder, formatCompactCount(likes), "Likes")
        Stat(Icons.Outlined.Schedule, "Updated ${formatHfDate(lastModified)}", "Last modified")
    }
}

@Composable
private fun Stat(icon: ImageVector, text: String, description: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = description, tint = Carbon.Gray, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = Carbon.LightGray, maxLines = 1)
    }
}

@Composable
private fun OutlineLabel(text: String, icon: ImageVector? = null) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = Color.Transparent,
        contentColor = Carbon.LightGray,
        border = BorderStroke(1.dp, Carbon.Slate),
    ) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(3.dp))
            }
            Text(text, style = MaterialTheme.typography.labelSmall)
        }
    }
}

// ---- Detail sheet ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailSheet(
    repoId: String,
    summary: HfModelSummary?,
    details: DetailsLoad?,
    progress: Map<HfFileKey, HfDownloadProgress>,
    pending: Map<HfFileKey, HfPendingDownload>,
    anyRunning: Boolean,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onDownload: (HfModelFile) -> Unit,
    onCancel: (HfFileKey) -> Unit,
    onDiscard: (HfFileKey) -> Unit,
    onDismissProgress: (HfFileKey) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Carbon.Charcoal,
        contentColor = Carbon.White,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val loaded = (details as? DetailsLoad.Loaded)?.details
            Text(repoId, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                loaded?.author ?: summary?.author ?: DASH,
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.LightGray,
            )
            StatsLine(
                loaded?.downloads ?: summary?.downloads,
                loaded?.likes ?: summary?.likes,
                loaded?.lastModifiedEpochMs ?: summary?.lastModifiedEpochMs,
            )
            val gated = loaded?.isGated ?: summary?.isGated ?: false
            if (gated) {
                Notice("This repository is $HF_GATED_MESSAGE. Its files cannot be downloaded here.", NoticeKind.WARNING)
            }
            HorizontalDivider(color = Carbon.Steel)
            when (details) {
                null, DetailsLoad.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = Carbon.White, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Loading file list…", style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
                }
                is DetailsLoad.Failed -> {
                    Notice(details.message, NoticeKind.ERROR)
                    OutlinedButton(onClick = onRetry) { Text("Try again") }
                }
                is DetailsLoad.Loaded -> DetailFiles(
                    details = details.details,
                    progress = progress,
                    pending = pending,
                    anyRunning = anyRunning,
                    onDownload = onDownload,
                    onCancel = onCancel,
                    onDiscard = onDiscard,
                    onDismissProgress = onDismissProgress,
                )
            }
            Spacer(Modifier.size(16.dp))
        }
    }
}

@Composable
private fun DetailFiles(
    details: HfModelDetails,
    progress: Map<HfFileKey, HfDownloadProgress>,
    pending: Map<HfFileKey, HfPendingDownload>,
    anyRunning: Boolean,
    onDownload: (HfModelFile) -> Unit,
    onCancel: (HfFileKey) -> Unit,
    onDiscard: (HfFileKey) -> Unit,
    onDismissProgress: (HfFileKey) -> Unit,
) {
    if (details.files.isEmpty()) {
        Text(
            "This repository has no .litertlm files. EdgeDeck can only import LiteRT-LM (.litertlm) models.",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.LightGray,
        )
        return
    }
    val total = details.totalLitertlmBytes
    Text(
        "${details.files.size} .litertlm file(s) · ${formatSize(total)} total" +
            (details.sha?.let { " · commit ${it.take(10)}" } ?: ""),
        style = MaterialTheme.typography.labelSmall,
        color = Carbon.LightGray,
    )
    details.files.forEachIndexed { index, file ->
        if (index > 0) HorizontalDivider(color = Carbon.Graphite)
        val key = HfFileKey(details.id, file.path)
        FileRow(
            file = file,
            gated = details.isGated,
            progress = progress[key],
            pending = pending[key],
            anyRunning = anyRunning,
            onDownload = { onDownload(file) },
            onCancel = { onCancel(key) },
            onDiscard = { onDiscard(key) },
            onDismiss = { onDismissProgress(key) },
        )
    }
}

@Composable
private fun FileRow(
    file: HfModelFile,
    gated: Boolean,
    progress: HfDownloadProgress?,
    pending: HfPendingDownload?,
    anyRunning: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(file.path, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "${formatSize(file.sizeBytes)} · " +
                (file.sha256?.let { "SHA-256 ${it.take(12)}…" } ?: "SHA-256 not published"),
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.LightGray,
        )
        com.edgedeck.domain.WebBuild.androidFileFor(file.fileName)?.let { androidFile ->
            com.edgedeck.app.ui.components.Notice(
                "Likely the web build (LiteRT-LM.js / WebGPU), going by the -gpu / -web name. On a Pixel 10 such a file " +
                    "produced garbled replies (issue #13). For Android download $androidFile instead, if this repository has it.",
                com.edgedeck.app.ui.components.NoticeKind.WARNING,
            )
        }
        val hints = HfFilenameHints.hintsFor(file.fileName)
        if (hints.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Filename hint:", style = MaterialTheme.typography.labelSmall, color = Carbon.Gray)
                hints.forEach { OutlineLabel(it) }
            }
            Text(
                "Parsed from the file name only; not verified. Import inspects the file with LiteRT-LM.",
                style = MaterialTheme.typography.labelSmall,
                color = Carbon.Gray,
            )
        }
        fileSocHints(file.fileName, DeviceSocHolder.soc).forEach { hint ->
            Text(
                fileSocHintLine(hint),
                style = MaterialTheme.typography.labelSmall,
                color = if (hint.matchesDevice) Carbon.White else Carbon.Gray,
                fontWeight = if (hint.matchesDevice) FontWeight.SemiBold else null,
            )
        }
        val blockedReason = when {
            gated -> "Not available: repository is $HF_GATED_MESSAGE."
            file.sha256 == null || file.sizeBytes == null ->
                "Not available: Hugging Face publishes no SHA-256/size for this file, so it cannot be verified."
            anyRunning -> "Another download is running."
            else -> null
        }
        DownloadControls(
            progress = progress,
            pending = pending,
            startLabel = "Download (${formatSize(file.sizeBytes)})",
            blockedReason = blockedReason,
            onStart = onDownload,
            onCancel = onCancel,
            onDiscard = onDiscard,
            onDismiss = onDismiss,
        )
    }
}

// ---- Download controls ----------------------------------------------------------------------

@Composable
private fun DownloadEntry(
    fileKey: HfFileKey,
    progress: HfDownloadProgress?,
    pending: HfPendingDownload?,
    anyRunning: Boolean,
    onResume: (HfPendingDownload) -> Unit,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            fileKey.path.substringAfterLast('/'),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(fileKey.repoId, style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
        DownloadControls(
            progress = progress,
            pending = pending,
            startLabel = null,
            blockedReason = if (anyRunning) "Another download is running." else null,
            onStart = { pending?.let(onResume) },
            onCancel = onCancel,
            onDiscard = onDiscard,
            onDismiss = onDismiss,
        )
    }
}

/**
 * Buttons and status for one file. [startLabel] null = no fresh "Download" button (the Downloads
 * section only resumes). Resume is offered whenever a partial file is tracked ([pending]).
 */
@Composable
private fun DownloadControls(
    progress: HfDownloadProgress?,
    pending: HfPendingDownload?,
    startLabel: String?,
    blockedReason: String?,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
) {
    val running = progress?.isRunning() == true
    if (running) {
        Text(progress!!.statusText(), style = MaterialTheme.typography.bodySmall)
        val fraction = progress.fraction()
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
                color = Carbon.White,
                trackColor = Carbon.Steel,
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Carbon.White, trackColor = Carbon.Steel)
        }
        if (progress.isCancellable()) {
            OutlinedButton(onClick = onCancel) { Text("Cancel (keep partial)") }
        }
        return
    }
    when (progress) {
        is HfDownloadProgress.Done -> Notice(progress.statusText(), NoticeKind.INFO)
        is HfDownloadProgress.Failed -> Notice(progress.message, NoticeKind.ERROR)
        else -> Unit
    }
    if (pending != null) {
        Text(
            "Partial download: ${formatSize(pending.bytesOnDisk)} of ${formatSize(pending.expectedSizeBytes)} kept",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.LightGray,
        )
    }
    val canStart = blockedReason == null
    if (!canStart && (pending != null || startLabel != null)) {
        Text(blockedReason!!, style = MaterialTheme.typography.labelSmall, color = Carbon.Gray)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            pending != null -> {
                Button(onClick = onStart, enabled = canStart) { Text("Resume") }
                OutlinedButton(onClick = onDiscard) { Text("Discard") }
            }
            startLabel != null && progress !is HfDownloadProgress.Done -> {
                Button(onClick = onStart, enabled = canStart) {
                    Text(if (progress is HfDownloadProgress.Failed) "Retry" else startLabel)
                }
            }
        }
        if (progress != null) {
            TextButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}
