package com.edgedeck.data.library

import java.util.Locale

/** Human-readable byte count (binary units) for user-facing messages. */
internal fun formatBytes(bytes: Long): String {
    val units = arrayOf("B", "KiB", "MiB", "GiB", "TiB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return if (unit == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", value, units[unit])
}

/** Lower-case hex encoding of a digest. */
internal fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

/** A short, non-empty description of an error for display. */
internal fun Throwable.describe(): String = message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName
