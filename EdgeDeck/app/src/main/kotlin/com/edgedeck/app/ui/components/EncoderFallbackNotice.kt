package com.edgedeck.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.EncoderFallback
import com.edgedeck.domain.EngineState

/** What the user can no longer do after the fallback, or null if only a backend moved. */
fun encoderFallbackImpact(f: EncoderFallback): String? = when {
    f.visionOff && f.audioOff -> "Image and audio input are off until the model is loaded again."
    f.visionOff -> "Image input is off until the model is loaded again."
    f.audioOff -> "Audio input is off until the model is loaded again."
    else -> null
}

/**
 * Warning for an NPU load that only succeeded after the encoders were changed. Always shows what changed and the
 * original error; [compact] shows just the headline with an expandable detail list.
 */
@Composable
fun EncoderFallbackNotice(fallback: EncoderFallback, compact: Boolean = false) {
    var expanded by rememberSaveable(fallback.originalError) { mutableStateOf(!compact) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Notice(fallback.headline, NoticeKind.WARNING)
        encoderFallbackImpact(fallback)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = Carbon.White)
        }
        if (expanded) {
            Text(
                "Original error (${fallback.attempts.first().first}): ${fallback.originalError}",
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.LightGray,
            )
            fallback.attempts.drop(1).forEach { (config, error) ->
                Text("Also failed (${config}): $error", style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
            }
            Text(
                "The text decoder stayed on the NPU; only the vision/audio encoders were changed.",
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.Gray,
            )
        }
        if (compact) {
            TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
                Text(if (expanded) "Hide details" else "Show original error", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * Shown once right after a load that needed the encoder fallback (keyed by model and load time), so it can't
 * go unnoticed even if the user is on another screen.
 */
@Composable
fun EncoderFallbackDialog(state: EngineState) {
    val ready = state as? EngineState.Ready
    val fallback = ready?.encoderFallback ?: return
    val key = "${ready.modelId}|${ready.loadWallMs}|${fallback.originalError.hashCode()}"
    var dismissed by rememberSaveable { mutableStateOf<String?>(null) }
    if (dismissed == key) return
    AlertDialog(
        onDismissRequest = { dismissed = key },
        confirmButton = { TextButton(onClick = { dismissed = key }) { Text("OK") } },
        title = { Text("NPU loaded with changes") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The first NPU attempt failed. What changed: ${fallback.summary}.")
                encoderFallbackImpact(fallback)?.let { Text(it) }
                Text("Original error: ${fallback.originalError.take(600)}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "The text decoder is on the NPU. Details stay on Home, in Backend status and in the chat.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
    )
}
