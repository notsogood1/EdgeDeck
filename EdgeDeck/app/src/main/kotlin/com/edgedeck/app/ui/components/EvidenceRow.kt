package com.edgedeck.app.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.Evidence

fun Evidence.answer(): String = when (this) {
    is Evidence.Yes -> "Yes"
    is Evidence.No -> "No"
    is Evidence.Unknown -> "Unknown"
}

/** Yes = filled white check, No = outlined X, Unknown = "?"; with the evidence detail below. */
@Composable
fun EvidenceRow(label: String, evidence: Evidence, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = "$label: ${evidence.answer()}. ${evidence.detail}"
            },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        EvidenceGlyph(evidence)
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Carbon.White,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = evidence.answer().uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (evidence is Evidence.Yes) Carbon.White else Carbon.Gray,
                )
            }
            if (evidence.detail.isNotBlank()) {
                Text(
                    text = evidence.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = Carbon.LightGray,
                )
            }
        }
    }
}

@Composable
private fun EvidenceGlyph(evidence: Evidence) {
    val glyphSize = 20.dp
    when (evidence) {
        is Evidence.Yes -> Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = Carbon.White,
            modifier = Modifier.size(glyphSize),
        )
        is Evidence.No -> Icon(
            imageVector = Icons.Outlined.Cancel,
            contentDescription = null,
            tint = Carbon.LightGray,
            modifier = Modifier.size(glyphSize),
        )
        is Evidence.Unknown -> Box(
            modifier = Modifier
                .size(glyphSize)
                .border(1.5.dp, Carbon.Gray, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "?", color = Carbon.Gray, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}
