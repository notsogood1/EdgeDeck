package com.edgedeck.app.feature.update

import com.edgedeck.app.ui.format.formatTimestamp
import java.time.ZoneId

/** Pure text helpers for the Updates section. */
object UpdateFormatting {

    /** Appends when the GitHub rate limit resets (local time) or the Retry-After delay, when known. */
    fun problemText(
        message: String,
        rateLimitResetEpochSeconds: Long?,
        retryAfterSeconds: Long?,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = when {
        rateLimitResetEpochSeconds != null ->
            "$message Resets at ${formatTimestamp(rateLimitResetEpochSeconds * 1000, zone)}."
        retryAfterSeconds != null -> "$message Retry after $retryAfterSeconds s."
        else -> message
    }

    /** "2026-11-23T23:31:21Z" -> "2026-11-23"; anything else is returned unchanged. */
    fun publishedDate(iso: String?): String? =
        iso?.let { if (Regex("""^\d{4}-\d{2}-\d{2}T.*""").matches(it)) it.substring(0, 10) else it }

    fun versionLabel(versionName: String, versionCode: Long): String = "$versionName (versionCode $versionCode)"

    /** The v0.1.0 build was a debug build (applicationId suffix ".debug", debug key). */
    fun isDebugPackage(packageName: String): Boolean = packageName.endsWith(".debug")

    fun debugBuildNotice(packageName: String): String =
        "You are running the debug build ($packageName). It is signed with a debug key and has a different " +
            "package name, so release builds cannot update it in place. Install the release APK " +
            "(${packageName.removeSuffix(".debug")}) once from the release page; it installs as a separate app " +
            "with its own data. Later release builds then update it in place when you install them."
}
