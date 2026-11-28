package com.edgedeck.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edgedeck.app.ui.theme.Carbon

/** Monochrome single-choice segmented control (selected = white fill, black text). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> MonoSegmentedControl(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = Carbon.White,
                    activeContentColor = Carbon.Black,
                    activeBorderColor = Carbon.White,
                    inactiveContainerColor = Color.Transparent,
                    inactiveContentColor = Carbon.LightGray,
                    inactiveBorderColor = Carbon.Steel,
                    disabledActiveContainerColor = Carbon.Slate,
                    disabledActiveContentColor = Carbon.LightGray,
                    disabledActiveBorderColor = Carbon.Slate,
                    disabledInactiveContainerColor = Color.Transparent,
                    disabledInactiveContentColor = Carbon.Gray,
                    disabledInactiveBorderColor = Carbon.Graphite,
                ),
            ) {
                Text(label(option), maxLines = 1)
            }
        }
    }
}

/** Outlined button that opens a dropdown of options. */
@Composable
fun <T> OptionDropdown(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            shape = MaterialTheme.shapes.small,
        ) {
            Text(label(selected), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = Carbon.Graphite,
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = label(option),
                            color = if (option == selected) Carbon.White else Carbon.LightGray,
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

/** Plain label/value line for facts that are not measurements (device model, file name...). */
@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = Carbon.LightGray,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = Carbon.White,
            modifier = Modifier.weight(1.4f, fill = false),
        )
    }
}

enum class NoticeKind { INFO, WARNING, ERROR }

/** Icon + text notice. Severity is conveyed by icon shape and weight, never color. */
@Composable
fun Notice(text: String, kind: NoticeKind, modifier: Modifier = Modifier) {
    val icon: ImageVector = when (kind) {
        NoticeKind.INFO -> Icons.Outlined.Info
        NoticeKind.WARNING -> Icons.Outlined.WarningAmber
        NoticeKind.ERROR -> Icons.Outlined.ErrorOutline
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = kind.name.lowercase(),
            tint = if (kind == NoticeKind.INFO) Carbon.LightGray else Carbon.White,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (kind == NoticeKind.INFO) Carbon.LightGray else Carbon.White,
            )
        }
    }
}
