package com.edgedeck.app.feature.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.ui.components.InfoRow
import com.edgedeck.app.ui.components.Notice
import com.edgedeck.app.ui.components.NoticeKind
import com.edgedeck.app.ui.components.SectionCard
import com.edgedeck.app.ui.format.formatBytes
import com.edgedeck.app.ui.format.formatTimestamp
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.data.update.CheckStatus
import com.edgedeck.data.update.DownloadStatus
import com.edgedeck.domain.ChecksumSource
import com.edgedeck.domain.UpdateCandidate
import com.edgedeck.domain.UpdateRules
import com.edgedeck.domain.VerificationCheck
import org.koin.compose.viewmodel.koinViewModel

/** Settings card: current version, user-initiated update check, download, verification and install. */
@Composable
fun UpdatesSection(viewModel: UpdateViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var canInstall by remember { mutableStateOf(UpdateInstaller.canRequestInstalls(context)) }
    var actionError by remember { mutableStateOf<String?>(null) }
    // Re-read the "Install unknown apps" permission when returning from system settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canInstall = UpdateInstaller.canRequestInstalls(context) }

    SectionCard(title = "Updates") {
        val installed = state.installed
        if (installed == null) {
            Text("Reading installed version…", style = MaterialTheme.typography.bodySmall, color = Carbon.Gray)
        } else {
            InfoRow("Installed", UpdateFormatting.versionLabel(installed.versionName, installed.versionCode))
            InfoRow("Package", installed.packageName)
            if (UpdateFormatting.isDebugPackage(installed.packageName)) {
                Notice(UpdateFormatting.debugBuildNotice(installed.packageName), NoticeKind.WARNING)
            }
        }

        val check = state.check
        val busy = check is CheckStatus.Checking ||
            state.download is DownloadStatus.Downloading || state.download is DownloadStatus.Verifying
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { actionError = null; viewModel.check() }, enabled = !busy) {
                Text("Check for updates")
            }
            if (check is CheckStatus.Checking) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Carbon.LightGray, strokeWidth = 2.dp)
            }
        }

        when (check) {
            CheckStatus.Idle, CheckStatus.Checking -> Unit
            is CheckStatus.UpToDate -> Notice(
                "Up to date. Latest release: ${check.latestTag}. Checked ${formatTimestamp(check.checkedAtMillis)}.",
                NoticeKind.INFO,
            )
            is CheckStatus.Problem -> Notice(
                UpdateFormatting.problemText(check.message, check.rateLimitResetEpochSeconds, check.retryAfterSeconds),
                if (check.isError) NoticeKind.ERROR else NoticeKind.INFO,
            )
            is CheckStatus.Available -> AvailableUpdate(
                candidate = check.candidate,
                checkedAtMillis = check.checkedAtMillis,
                download = state.download,
                canInstall = canInstall,
                onDownload = { actionError = null; viewModel.download() },
                onCancel = viewModel::cancelDownload,
                onDiscard = viewModel::discardDownload,
                onOpenRelease = { actionError = UpdateInstaller.openUrl(context, check.candidate.release.htmlUrl) },
                onAllowInstalls = { actionError = UpdateInstaller.openUnknownSourcesSettings(context) },
                onInstall = {
                    val apk = viewModel.verifiedApk()
                    actionError = if (apk == null) {
                        "The verified APK is no longer available. Download it again."
                    } else {
                        UpdateInstaller.launchInstaller(context, apk)
                    }
                },
            )
        }
        actionError?.let { Notice(it, NoticeKind.ERROR) }

        HorizontalDivider(color = Carbon.Steel)
        val current = prefs
        ToggleRow(
            title = "Check on launch",
            explanation = "Contact GitHub once each time EdgeDeck starts. Off: only when you tap Check for updates.",
            checked = current?.checkOnLaunch ?: false,
            enabled = current != null,
            onChange = viewModel::setCheckOnLaunch,
        )
        ToggleRow(
            title = "Include pre-releases",
            explanation = "Also offer GitHub releases marked as pre-release.",
            checked = current?.includePrereleases ?: false,
            enabled = current != null,
            onChange = viewModel::setIncludePrereleases,
        )
        Text(
            "Checks contact api.github.com (unauthenticated, no identifiers beyond the app version in the User-Agent). " +
                "Downloads are verified by SHA-256, package name, signing certificate and version code before the " +
                "Android installer is shown.",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.Gray,
        )
    }
}

@Composable
private fun AvailableUpdate(
    candidate: UpdateCandidate,
    checkedAtMillis: Long,
    download: DownloadStatus,
    canInstall: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
    onOpenRelease: () -> Unit,
    onAllowInstalls: () -> Unit,
    onInstall: () -> Unit,
) {
    val release = candidate.release
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "v${candidate.version} available" + if (release.prerelease) " (pre-release)" else "",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = Carbon.White,
        )
        release.name?.takeIf { it.isNotBlank() && it != release.tagName }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = Carbon.OffWhite)
        }
        UpdateFormatting.publishedDate(release.publishedAt)?.let { InfoRow("Published", it) }
        InfoRow("Checked", formatTimestamp(checkedAtMillis))
        candidate.asset?.let { asset ->
            InfoRow("File", asset.name)
            InfoRow("Size", if (asset.sizeBytes > 0) formatBytes(asset.sizeBytes) else "Not reported")
        }
        candidate.checksum?.let { c ->
            InfoRow(
                "Checksum",
                UpdateRules.shortHash(c.sha256Hex) + when (c.source) {
                    ChecksumSource.ASSET_DIGEST -> " (GitHub digest)"
                    ChecksumSource.RELEASE_NOTES -> " (release notes)"
                },
            )
        }
        val notes = UpdateRules.releaseNotesExcerpt(release.body)
        if (notes.isNotBlank()) {
            Text(notes, style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
        }
        TextButton(onClick = onOpenRelease) { Text("View release on GitHub", color = Carbon.LightGray) }

        val blocker = candidate.blocker
        if (blocker != null) {
            Notice(blocker, NoticeKind.WARNING)
        } else {
            DownloadControls(candidate, download, canInstall, onDownload, onCancel, onDiscard, onAllowInstalls, onInstall)
        }
    }
}

@Composable
private fun DownloadControls(
    candidate: UpdateCandidate,
    download: DownloadStatus,
    canInstall: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
    onAllowInstalls: () -> Unit,
    onInstall: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (download) {
            DownloadStatus.Idle -> OutlinedButton(onClick = onDownload) { Text("Download") }
            is DownloadStatus.Downloading -> {
                val fraction = UpdateFormatting.progressFraction(download.bytes, download.totalBytes)
                if (fraction == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Carbon.White, trackColor = Carbon.Steel)
                } else {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth(),
                        color = Carbon.White,
                        trackColor = Carbon.Steel,
                    )
                }
                Text(
                    UpdateFormatting.progressText(download.bytes, download.totalBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = Carbon.LightGray,
                )
                OutlinedButton(onClick = onCancel) { Text("Cancel") }
            }
            is DownloadStatus.Cancelled -> {
                Notice("Download cancelled at ${formatBytes(download.bytes)}. The partial file is kept; Download resumes it.", NoticeKind.INFO)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDownload) { Text("Resume download") }
                    TextButton(onClick = onDiscard) { Text("Discard", color = Carbon.LightGray) }
                }
            }
            is DownloadStatus.Verifying -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Carbon.LightGray, strokeWidth = 2.dp)
                Text("Verifying checksum, package and signer…", style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
            }
            is DownloadStatus.Failed -> {
                Notice("Download failed: ${download.message}", NoticeKind.ERROR)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDownload) { Text("Retry") }
                    TextButton(onClick = onDiscard) { Text("Discard", color = Carbon.LightGray) }
                }
            }
            is DownloadStatus.Finished -> {
                Text("Verification", style = MaterialTheme.typography.titleSmall, color = Carbon.White)
                download.verification.checks.forEach { CheckLine(it) }
                if (download.verification.allPassed) {
                    if (!canInstall) {
                        Notice(
                            "Android requires you to allow EdgeDeck to install apps (\"Install unknown apps\"). " +
                                "Allow it, return here, then tap Install.",
                            NoticeKind.INFO,
                        )
                        OutlinedButton(onClick = onAllowInstalls) { Text("Allow installs from EdgeDeck") }
                    } else {
                        OutlinedButton(onClick = onInstall) { Text("Install v${candidate.version}") }
                        Text(
                            "Android shows its update prompt. The app updates in place and keeps your models, chats and settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Carbon.Gray,
                        )
                    }
                } else {
                    Notice("Not installing: verification failed. The downloaded file was deleted.", NoticeKind.ERROR)
                    OutlinedButton(onClick = onDownload) { Text("Download again") }
                }
            }
        }
    }
}

@Composable
private fun CheckLine(check: VerificationCheck) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = if (check.passed) Icons.Outlined.CheckCircle else Icons.Outlined.HighlightOff,
            contentDescription = if (check.passed) "passed" else "failed",
            tint = if (check.passed) Carbon.LightGray else Carbon.White,
            modifier = Modifier.size(18.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                check.label + if (check.passed) "" else " — failed",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (check.passed) FontWeight.Normal else FontWeight.SemiBold,
                color = Carbon.White,
            )
            Text(check.detail, style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
        }
    }
}

@Composable
private fun ToggleRow(title: String, explanation: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Carbon.White)
            Text(explanation, style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
