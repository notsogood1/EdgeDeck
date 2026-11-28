package com.edgedeck.app.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.app.ui.theme.MetricValueStyle
import com.edgedeck.app.ui.theme.TagTextStyle
import com.edgedeck.domain.Metric
import com.edgedeck.domain.MetricSource

/** Label of the source tag shown next to every measured value. */
fun MetricSource.tagLabel(): String = when (this) {
    MetricSource.RUNTIME -> "RUNTIME"
    MetricSource.WALL_CLOCK -> "WALL CLOCK"
    MetricSource.ANDROID_API -> "ANDROID API"
    MetricSource.TENSOR_HOOK -> "TENSOR HOOK"
}

/**
 * Label on the left; measured value + source tag on the right, or "Unavailable" plus the
 * reason. An unavailable metric is never rendered as 0.
 */
@Composable
fun MetricRow(
    label: String,
    metric: Metric<*>,
    format: (Any) -> String = { it.toString() },
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = Carbon.LightGray,
            modifier = Modifier.weight(1f).padding(top = 1.dp),
        )
        when (metric) {
            is Metric.Measured<*> -> {
                val value = metric.value?.let(format) ?: "Unavailable"
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        contentDescription = "$value, source ${metric.source.tagLabel().lowercase()}"
                    },
                ) {
                    Text(text = value, style = MetricValueStyle, color = Carbon.White)
                    SourceTag(metric.source.tagLabel())
                }
            }
            is Metric.Unavailable -> Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Text(
                    text = "Unavailable",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Carbon.Gray,
                )
                Text(
                    text = metric.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = Carbon.Gray,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/** Outlined mono-gray tag (RUNTIME / WALL CLOCK / ANDROID API, or any short uppercase tag). */
@Composable
fun SourceTag(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = TagTextStyle,
        color = Carbon.LightGray,
        modifier = modifier
            .border(1.dp, Carbon.Slate, MaterialTheme.shapes.extraSmall)
            .padding(horizontal = 5.dp, vertical = 2.dp),
    )
}
