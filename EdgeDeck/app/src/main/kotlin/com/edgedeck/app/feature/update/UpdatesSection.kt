package com.edgedeck.app.feature.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.ui.components.InfoRow
import com.edgedeck.app.ui.components.Notice
import com.edgedeck.app.ui.components.NoticeKind
import com.edgedeck.app.ui.components.SectionCard
import com.edgedeck.app.ui.format.formatBytes
import com.edgedeck.app.ui.format.formatTimestamp
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.data.update.CheckStatus
import com.edgedeck.domain.ChecksumSource
import com.edgedeck.domain.UpdateCandidate
import com.edgedeck.domain.UpdateRules
import org.koin.compose.viewmodel.koinViewModel

/**
 * Settings card: current version and a user-initiated update check. EdgeDeck does not download or install
 * APKs; for a newer release it shows the version, notes, file name and published SHA-256, and opens the
 * GitHub release page in the browser.
 */
@Composable
fun UpdatesSection(viewModel: UpdateViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var actionError by remember { mutableStateOf<String?>(null) }

    SectionCard(title = "Updates") {
        val installed = state.installed
        InfoRow("Installed", UpdateFormatting.versionLabel(installed.versionName, installed.versionCode))
        InfoRow("Package", installed.packageName)
        if (UpdateFormatting.isDebugPackage(installed.packageName)) {
            Notice(UpdateFormatting.debugBuildNotice(installed.packageName), NoticeKind.WARNING)
        }

        val check = state.check
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { actionError = null; viewModel.check() }, enabled = check !is CheckStatus.Checking) {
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
                onOpenRelease = { actionError = openUrl(context, check.candidate.release.htmlUrl) },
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
                "EdgeDeck never downloads or installs updates itself: download the APK from the release page, " +
                "compare its SHA-256 with the one shown here, and install it with Android's installer. Release " +
                "builds signed with the same key update in place and keep your data.",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.Gray,
        )
    }
}

@Composable
private fun AvailableUpdate(candidate: UpdateCandidate, checkedAtMillis: Long, onOpenRelease: () -> Unit) {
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
            Text(
                "SHA-256 " + when (c.source) {
                    ChecksumSource.ASSET_DIGEST -> "(GitHub asset digest)"
                    ChecksumSource.RELEASE_NOTES -> "(from the release notes)"
                },
                style = MaterialTheme.typography.labelMedium,
                color = Carbon.LightGray,
            )
            SelectionContainer {
                Text(c.sha256Hex.lowercase(), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = Carbon.White)
            }
        }
        candidate.note?.let { Notice(it, NoticeKind.WARNING) }
        val notes = UpdateRules.releaseNotesExcerpt(release.body)
        if (notes.isNotBlank()) {
            Text(notes, style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
        }
        OutlinedButton(onClick = onOpenRelease) { Text("Open release page") }
    }
}

/** Opens [url] in the browser; returns an error message, or null on success. */
private fun openUrl(context: Context, url: String): String? = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    null
} catch (e: ActivityNotFoundException) {
    "No app can open $url"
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
