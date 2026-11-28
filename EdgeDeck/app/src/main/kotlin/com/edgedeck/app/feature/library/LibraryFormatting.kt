package com.edgedeck.app.feature.library

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/* Small formatters private to the library/chat features (binary units, labelled as such). */

internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KiB", "MiB", "GiB", "TiB")
    var value = bytes / 1024.0
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return "%.2f %s".format(Locale.ROOT, value, units[unit])
}

internal fun formatEpoch(epochMs: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(epochMs))

internal fun shortSha(sha256: String): String =
    if (sha256.length <= 12) sha256 else sha256.take(12) + "…"
