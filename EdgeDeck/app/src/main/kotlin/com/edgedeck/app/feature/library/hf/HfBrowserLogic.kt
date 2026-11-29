package com.edgedeck.app.feature.library.hf

import com.edgedeck.app.ui.format.formatBytes
import com.edgedeck.domain.HfDownloadProgress
import com.edgedeck.domain.HfModelDetails
import com.edgedeck.domain.HfModelSummary
import com.edgedeck.domain.ImportState
import com.edgedeck.domain.SocCatalog
import com.edgedeck.domain.SocInfo
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/* Pure helpers for the Hugging Face tab (unit-tested). Unknown values render as "—", never 0. */

internal const val DASH = "—"

/** Search text split into free text and an optional `author:<name>` filter. */
data class HfQuery(val text: String, val author: String?)

/** Parses `author:litert-community gemma` into author + text. The last `author:` token wins. */
fun parseHfQuery(raw: String): HfQuery {
    var author: String? = null
    val words = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.filter { word ->
        if (word.startsWith("author:", ignoreCase = true)) {
            author = word.substringAfter(':').trim().ifEmpty { null }
            false
        } else {
            true
        }
    }
    return HfQuery(words.joinToString(" "), author)
}

/** Hugging Face style compact count: 950, 12.3k, 1.59M. Null → "—". */
fun formatCompactCount(value: Long?): String {
    if (value == null) return DASH
    return when {
        value < 1_000 -> value.toString()
        value < 1_000_000 -> compact(value / 1_000.0, "k")
        value < 1_000_000_000 -> compact(value / 1_000_000.0, "M")
        else -> compact(value / 1_000_000_000.0, "B")
    }
}

private fun compact(v: Double, suffix: String): String {
    val text = when {
        v >= 100 -> String.format(Locale.ROOT, "%.0f", v)
        v >= 10 -> String.format(Locale.ROOT, "%.1f", v)
        else -> String.format(Locale.ROOT, "%.2f", v)
    }
    val trimmed = if ('.' in text) text.trimEnd('0').trimEnd('.') else text
    return trimmed + suffix
}

/** Date in the device's zone, e.g. "Nov 20, 2026". Null → "—". */
fun formatHfDate(epochMs: Long?, zone: ZoneId = ZoneId.systemDefault()): String {
    if (epochMs == null) return DASH
    return DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US).withZone(zone).format(Instant.ofEpochMilli(epochMs))
}

fun formatSize(bytes: Long?): String = if (bytes == null) DASH else formatBytes(bytes)

/** Row line about `.litertlm` files: count from the search listing, total size once details load. */
fun filesLine(summary: HfModelSummary, details: DetailsLoad?): String {
    val loaded = (details as? DetailsLoad.Loaded)?.details
    val count = loaded?.files?.size ?: summary.litertlmFiles.size
    if (count == 0) return "No .litertlm files"
    val countText = if (count == 1) "1 .litertlm file" else "$count .litertlm files"
    return when (details) {
        is DetailsLoad.Loaded -> "$countText · ${totalSizeText(details.details)}"
        is DetailsLoad.Failed -> "$countText · size unavailable"
        DetailsLoad.Loading, null -> "$countText · size loading…"
    }
}

private fun totalSizeText(details: HfModelDetails): String =
    details.totalLitertlmBytes?.let { "${formatBytes(it)} total" } ?: "size unavailable"

/** True while a download/verify/import is in flight (a new one may not start). */
fun HfDownloadProgress.isRunning(): Boolean = when (this) {
    HfDownloadProgress.Preparing,
    is HfDownloadProgress.CheckingPartial,
    is HfDownloadProgress.Downloading,
    HfDownloadProgress.Verifying,
    is HfDownloadProgress.Importing,
    is HfDownloadProgress.Retrying,
    -> true
    is HfDownloadProgress.Paused, is HfDownloadProgress.Done, is HfDownloadProgress.Failed -> false
}

/** Only the transfer itself can be cancelled (and resumed later). */
fun HfDownloadProgress.isCancellable(): Boolean = when (this) {
    HfDownloadProgress.Preparing, is HfDownloadProgress.CheckingPartial, is HfDownloadProgress.Downloading,
    is HfDownloadProgress.Retrying -> true
    else -> false
}

/** 0..1 progress for a bar, or null for an indeterminate bar. */
fun HfDownloadProgress.fraction(): Float? = when (this) {
    is HfDownloadProgress.CheckingPartial -> ratio(bytesHashed, totalBytes)
    is HfDownloadProgress.Downloading -> ratio(bytesDone, totalBytes)
    is HfDownloadProgress.Retrying -> totalBytes?.let { ratio(bytesOnDisk, it) }
    else -> null
}

private fun ratio(done: Long, total: Long): Float? =
    if (total <= 0) null else (done.toDouble() / total).coerceIn(0.0, 1.0).toFloat()

/** One-line status of a download. */
fun HfDownloadProgress.statusText(): String = when (this) {
    HfDownloadProgress.Preparing -> "Preparing…"
    is HfDownloadProgress.CheckingPartial ->
        "Checking partial file (SHA-256) ${formatBytes(bytesHashed)} / ${formatBytes(totalBytes)}"
    is HfDownloadProgress.Downloading -> buildString {
        append("Downloading ${formatBytes(bytesDone)} / ${formatBytes(totalBytes)}")
        fraction()?.let { append(String.format(Locale.ROOT, " (%.0f%%)", it * 100)) }
        append(" · ")
        append(bytesPerSecond?.let { "${formatBytes(it.toLong())}/s" } ?: "speed $DASH")
    }
    HfDownloadProgress.Verifying -> "Verifying SHA-256 against Hugging Face's LFS pointer…"
    is HfDownloadProgress.Importing -> "Importing: " + when (val s = state) {
        is ImportState.Copying -> "copying…"
        ImportState.Verifying -> "verifying the copy in the library (SHA-256)…"
        ImportState.Inspecting -> "inspecting with LiteRT-LM…"
        is ImportState.Done -> "done"
        is ImportState.Failed -> s.message
        ImportState.Cancelled -> "cancelled"
    }
    is HfDownloadProgress.Retrying ->
        "Connection lost ($reason) · ${formatBytes(bytesOnDisk)} kept · resuming in $delaySeconds s (retry $attempt of $maxAttempts)"
    is HfDownloadProgress.Paused ->
        "Paused · ${formatBytes(bytesOnDisk)} of ${formatSize(totalBytes)} kept for resuming"
    is HfDownloadProgress.Done -> buildString {
        append("Imported as \"${entry.displayName}\" (${formatBytes(entry.sizeBytes)})")
        entry.inspectionError?.let { append(" · Inspection failed: ").append(it) }
    }
    is HfDownloadProgress.Failed -> message
}

/**
 * A SoC named in a `.litertlm` file name (not verified: import inspects the file with LiteRT-LM).
 *
 * @property label e.g. "Snapdragon SM8850", "Qualcomm QCS8275", "Tensor_G5".
 * @property matchesDevice true only when the hinted SoC equals the device SoC.
 */
data class FileSocHint(val label: String, val socId: String, val matchesDevice: Boolean)

private val qualcommFileSoc = Regex("""(?i)(?:^|[^a-z0-9])(?:qualcomm[_\-]?)?(sm|qcs)(\d{4})(?![0-9])""")
private val tensorFileSoc = Regex("""(?i)tensor[_\-]?g(\d+)""")

/** SoC hints parsed from the file name only (Tensor first, then Qualcomm). */
fun fileSocHints(fileName: String, device: SocInfo?): List<FileSocHint> {
    val name = fileName.substringAfterLast('/').removeSuffix(".litertlm")
    val ids = buildList {
        tensorFileSoc.findAll(name).forEach { add("Tensor_G" + it.groupValues[1]) }
        qualcommFileSoc.findAll(name).forEach { add(it.groupValues[1].uppercase() + it.groupValues[2]) }
    }.distinct()
    return ids.map { id ->
        val label = when {
            id.startsWith("SM") -> "Snapdragon $id"
            id.startsWith("QCS") -> "Qualcomm $id"
            else -> id
        }
        val matches = device != null &&
            SocCatalog.vendorOfSocName(id) == device.vendor &&
            SocCatalog.matches(id, device.id)
        FileSocHint(label, id, matches)
    }
}

/** One line per hint, e.g. "Snapdragon SM8850 (Snapdragon 8 Elite Gen 5) · filename hint, not verified · matches this device". */
fun fileSocHintLine(hint: FileSocHint): String = buildString {
    append(hint.label)
    SocCatalog.qualcommMarketingName(hint.socId)?.let { append(" (").append(it).append(')') }
    append(" · filename hint, not verified")
    if (hint.matchesDevice) append(" · matches this device")
}
