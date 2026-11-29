package com.edgedeck.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendState
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.Evidence
import com.edgedeck.domain.SocInfo
import com.edgedeck.domain.SocVendor

/* ---- Pure helpers (unit-tested) ---------------------------------------------------------- */

/**
 * The device's SoC (from Build.SOC_MANUFACTURER / Build.SOC_MODEL), set once at app start by
 * EdgeDeckApp. Null until set (and in unit tests), in which case labels keep the Tensor wording of
 * EdgeDeck's original target device.
 */
object DeviceSocHolder {
    @Volatile var soc: SocInfo? = null
}

/** Backend label for this device ([DeviceSocHolder]). */
fun backendDisplayName(kind: BackendKind): String = backendDisplayName(kind, DeviceSocHolder.soc?.vendor)

/**
 * Backend label by device SoC vendor: NPU = "TPU / NPU (Tensor)" on Google Tensor (or vendor not yet
 * known), "NPU (Hexagon)" on Qualcomm Snapdragon, "NPU" otherwise; GPU = "GPU (Adreno, OpenCL)" on
 * Qualcomm, "GPU" otherwise.
 */
fun backendDisplayName(kind: BackendKind, vendor: SocVendor?): String = when (kind) {
    BackendKind.CPU -> "CPU"
    BackendKind.GPU -> if (vendor == SocVendor.QUALCOMM) "GPU (Adreno, OpenCL)" else "GPU"
    BackendKind.NPU -> when (vendor) {
        null, SocVendor.GOOGLE_TENSOR -> "TPU / NPU (Tensor)"
        SocVendor.QUALCOMM -> "NPU (Hexagon)"
        else -> "NPU"
    }
}

/** The five evidence rungs in ladder order, labelled for display. */
fun backendEvidenceRows(status: BackendStatus): List<Pair<String, Evidence>> = listOf(
    "Available" to status.available,
    "Supported by model" to status.supported,
    "Initialized" to status.initialized,
    "Inference active" to status.inferenceActive,
    "Telemetry confirmed" to status.telemetryConfirmed,
)

/** Error text to show, only when the derived state is ERROR. */
fun backendErrorText(status: BackendStatus): String? =
    if (status.state == BackendState.ERROR) status.error?.ifBlank { "Error (no message)" } else null

/** One-line summary, e.g. "TPU / NPU (Tensor): Initialized". */
fun backendStateLine(status: BackendStatus): String = "${backendDisplayName(status.kind)}: ${status.state.label}"

/* ---- Composables ------------------------------------------------------------------------- */

/**
 * Backend verification ladder: name + derived state label, a row of five steps (filled = evidence
 * Yes, outlined = not), the five evidence rows and the error text when the state is ERROR.
 * Monochrome only; progress is shape and weight, never color.
 *
 * @param collapsible when true the evidence rows sit behind an "Evidence" toggle.
 */
@Composable
fun BackendStatusPanel(
    status: BackendStatus,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
) {
    val rows = backendEvidenceRows(status)
    val state = status.state
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                backendDisplayName(status.kind),
                style = MaterialTheme.typography.titleSmall,
                color = Carbon.White,
                modifier = Modifier.weight(1f),
            )
            BackendStateBadge(state)
        }
        LadderSteps(rows)
        backendErrorText(status)?.let { Notice(it, NoticeKind.ERROR) }
        status.encoderFallback?.let { EncoderFallbackNotice(it, compact = true) }
        if (collapsible) {
            var expanded by rememberSaveable(status.kind) { mutableStateOf(false) }
            TextButton(
                onClick = { expanded = !expanded },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
            ) {
                Text("Evidence (${rows.size})", style = MaterialTheme.typography.labelMedium)
                Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
            }
            if (expanded) rows.forEach { (label, evidence) -> EvidenceRow(label, evidence) }
        } else {
            rows.forEach { (label, evidence) -> EvidenceRow(label, evidence) }
        }
    }
}

/** Filled for the telemetry-confirmed state, outlined otherwise; ERROR is bold outlined. */
@Composable
fun BackendStateBadge(state: BackendState, modifier: Modifier = Modifier) {
    val filled = state == BackendState.TELEMETRY_CONFIRMED
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = if (filled) Carbon.White else Color.Transparent,
        contentColor = if (filled) Carbon.Black else if (state == BackendState.UNAVAILABLE) Carbon.Gray else Carbon.White,
        border = if (filled) null else BorderStroke(if (state == BackendState.ERROR) 2.dp else 1.dp, Carbon.Slate),
    ) {
        Text(
            state.label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (state == BackendState.ERROR || filled) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun LadderSteps(rows: List<Pair<String, Evidence>>) {
    val reached = rows.count { it.second is Evidence.Yes }
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = "$reached of ${rows.size} verification steps have evidence"
        },
    ) {
        rows.forEach { (_, evidence) ->
            val base = Modifier.size(10.dp)
            Box(
                when (evidence) {
                    is Evidence.Yes -> base.background(Carbon.White, CircleShape)
                    is Evidence.Unknown -> base.border(1.dp, Carbon.Gray, CircleShape)
                    is Evidence.No -> base.border(1.dp, Carbon.Slate, CircleShape)
                },
            )
        }
        Text(
            "$reached/${rows.size}",
            style = MaterialTheme.typography.labelSmall,
            color = Carbon.LightGray,
        )
    }
}
