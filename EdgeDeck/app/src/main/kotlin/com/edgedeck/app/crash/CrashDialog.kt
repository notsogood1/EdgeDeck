package com.edgedeck.app.crash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/** Shows crash reports with Copy; [title] differs for "closed unexpectedly last time" vs. Settings. */
@Composable
fun CrashReportsDialog(
    reports: List<CrashLog.Report>,
    title: String,
    onDismiss: () -> Unit,
    onClear: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    val text = if (reports.isEmpty()) "No crash reports saved." else reports.joinToString("\n\n----\n\n") { it.text }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (reports.isNotEmpty()) {
                    Text(
                        "${reports.size} report(s), newest first. Copy and paste them into a GitHub issue.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                SelectionContainer {
                    Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        },
        confirmButton = {
            if (reports.isNotEmpty()) {
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("EdgeDeck crash log", text))
                    copied = true
                }) { Text(if (copied) "Copied" else "Copy") }
            }
        },
        dismissButton = {
            Column {
                if (onClear != null && reports.isNotEmpty()) TextButton(onClick = onClear) { Text("Clear") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}
