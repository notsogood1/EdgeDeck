package com.edgedeck.app.ui.format

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/*
 * Pure formatting helpers. Locale.ROOT keeps output deterministic (decimal point '.').
 * Byte sizes use decimal SI units (1 GB = 1,000,000,000 bytes), as Android's storage UI does.
 */

private val byteUnits = listOf("B", "KB", "MB", "GB", "TB")

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "-" + formatBytes(-bytes)
    if (bytes < 1000) return "$bytes B"
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1000.0 && unit < byteUnits.lastIndex) {
        value /= 1000.0
        unit++
    }
    // Rounding can push e.g. 999.996 MB to "1000 MB"; promote instead.
    if (decimalsFor(value).let { roundTo(value, it) } >= 1000.0 && unit < byteUnits.lastIndex) {
        value /= 1000.0
        unit++
    }
    return "${fixed(value, decimalsFor(value))} ${byteUnits[unit]}"
}

/** Android reports PSS in kB of 1024 bytes; converted to bytes, then shown in SI units. */
fun formatKilobytes(kb: Long): String = formatBytes(kb * 1024)

/** Milliseconds: "850 ms", "1.23 s", "2 min 05 s". */
fun formatMs(ms: Long): String = when {
    ms < 0 -> "-" + formatMs(-ms)
    ms < 1000 -> "$ms ms"
    ms < 60_000 -> "${fixed(ms / 1000.0, 2)} s"
    else -> {
        val totalSec = ms / 1000
        String.format(Locale.ROOT, "%d min %02d s", totalSec / 60, totalSec % 60)
    }
}

/** Seconds reported by the runtime (e.g. BenchmarkInfo), shown on the same scale as [formatMs]. */
fun formatSeconds(seconds: Double): String = formatMs((seconds * 1000.0).roundToLong())

fun formatTokPerSec(tokPerSec: Double): String = "${fixed(tokPerSec, if (abs(tokPerSec) >= 100) 0 else 1)} tok/s"

/** Google Tensor TPU tile execution time (hook dump), microseconds. */
fun formatMicros(us: Double): String = "${fixed(us, if (abs(us) >= 100) 0 else 1)} µs"

/** Google Tensor TPU energy per inference (hook dump), microjoules. */
fun formatMicrojoules(uj: Double): String = "${fixed(uj, if (abs(uj) >= 100) 0 else 1)} µJ"

fun formatCount(count: Long): String = String.format(Locale.ROOT, "%,d", count)

fun formatCelsius(celsius: Float): String = "${fixed(celsius.toDouble(), 1)} °C"

/** PowerManager thermal headroom: 1.0 means the device is at its throttling threshold. */
fun formatHeadroom(headroom: Float): String = fixed(headroom.toDouble(), 2)

fun formatYesNo(value: Boolean): String = if (value) "Yes" else "No"

private val timestampFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)

fun formatTimestamp(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    timestampFormatter.format(Instant.ofEpochMilli(epochMs).atZone(zone))

private fun decimalsFor(value: Double): Int = when {
    value >= 100 -> 0
    value >= 10 -> 1
    else -> 2
}

private fun roundTo(value: Double, decimals: Int): Double {
    var factor = 1.0
    repeat(decimals) { factor *= 10 }
    return (value * factor).roundToLong() / factor
}

private fun fixed(value: Double, decimals: Int): String =
    String.format(Locale.ROOT, "%.${decimals}f", value)

/** Adapters for MetricRow's `(Any) -> String` format parameter. */
object MetricFormat {
    val Bytes: (Any) -> String = { formatBytes((it as Number).toLong()) }
    val Kilobytes: (Any) -> String = { formatKilobytes((it as Number).toLong()) }
    val Millis: (Any) -> String = { formatMs((it as Number).toLong()) }
    val Seconds: (Any) -> String = { formatSeconds((it as Number).toDouble()) }
    val TokPerSec: (Any) -> String = { formatTokPerSec((it as Number).toDouble()) }
    val Micros: (Any) -> String = { formatMicros((it as Number).toDouble()) }
    val Microjoules: (Any) -> String = { formatMicrojoules((it as Number).toDouble()) }
    val Count: (Any) -> String = { formatCount((it as Number).toLong()) }
    val Celsius: (Any) -> String = { formatCelsius((it as Number).toFloat()) }
    val Headroom: (Any) -> String = { formatHeadroom((it as Number).toFloat()) }
    val YesNo: (Any) -> String = { formatYesNo(it as Boolean) }
    val Plain: (Any) -> String = { it.toString() }
}
