package com.edgedeck.app.crash

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pure rules for which process exits count as a crash report (unit-tested). */
object CrashRules {
    /**
     * Java crashes, native crashes, ANRs and init failures are always reported. Kills for memory (low-memory killer,
     * SIGKILL) or excessive resource use are reported only if EdgeDeck was in use (foreground, visible or running its
     * foreground service), because Android routinely kills apps that sit in the background.
     */
    fun shouldReport(reason: Int, importance: Int): Boolean = when (reason) {
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        -> true
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_SIGNALED,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        -> importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE
        else -> false
    }

    fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "Java/Kotlin crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
        ApplicationExitInfo.REASON_ANR -> "App not responding (ANR)"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Initialization failure"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Killed by the system for low memory"
        ApplicationExitInfo.REASON_SIGNALED -> "Killed by a signal"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Killed for excessive resource use"
        else -> "Exit reason $reason"
    }

    /** Readable strings from a binary (tombstone protobuf): runs of >= [min] printable characters. */
    fun printableStrings(bytes: ByteArray, min: Int = 6, maxLines: Int = 250): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        fun flush() {
            if (sb.length >= min && out.size < maxLines) out += sb.toString().trim()
            sb.setLength(0)
        }
        for (b in bytes) {
            val c = b.toInt() and 0xff
            if (c in 0x20..0x7e) sb.append(c.toChar()) else flush()
        }
        flush()
        return out.filter { it.isNotBlank() }.distinct()
    }
}

/** Read at most [maxBytes], probing one extra byte to report whether the input was truncated. */
internal data class BoundedTrace(val bytes: ByteArray, val truncated: Boolean)

internal fun readBoundedTrace(input: InputStream, maxBytes: Int): BoundedTrace {
    require(maxBytes >= 0) { "maxBytes must not be negative" }
    val output = ByteArrayOutputStream(minOf(maxBytes, 8 * 1024))
    val buffer = ByteArray(8 * 1024)
    while (output.size() < maxBytes) {
        val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - output.size()))
        when {
            count < 0 -> break
            count == 0 -> {
                val next = input.read()
                if (next < 0) break
                output.write(next)
            }
            else -> output.write(buffer, 0, count)
        }
    }
    val bytes = output.toByteArray()
    val truncated = bytes.size == maxBytes && input.read() >= 0
    return BoundedTrace(bytes, truncated)
}

private const val MAX_EXIT_TRACE_BYTES = 1024 * 1024

/**
 * Saves crash reports to `filesDir/crash_reports/` and shows them on the next start:
 * - uncaught Java/Kotlin exceptions, written by a default handler before the process dies;
 * - native crashes, ANRs and in-use kills (e.g. low memory), read from Android's ApplicationExitInfo on the next
 *   start, with the tombstone's readable strings (native) or the ANR trace.
 * Reports stay on the device; the user copies them from the dialog or Settings.
 */
class CrashLog(private val context: Context) {
    data class Report(val file: File, val title: String, val text: String)

    private val dir = File(context.filesDir, "crash_reports").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("crash_log", Context.MODE_PRIVATE)
    private val _unseen = MutableStateFlow<List<Report>>(emptyList())
    /** Reports not yet shown to the user. */
    val unseen: StateFlow<List<Report>> = _unseen.asStateFlow()

    fun installHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                write("java", "Java/Kotlin crash", buildString {
                    appendLine("Thread: ${thread.name}")
                    appendLine()
                    append(stackTrace(error))
                })
            } catch (_: Throwable) {
                // Never let the crash logger hide the original crash.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Reads exit reasons since the last start and refreshes [unseen]. Call once at app start (off the main thread). */
    fun collectExitReasons() {
        try {
            val am = context.getSystemService(ActivityManager::class.java)
            val last = prefs.getLong(KEY_LAST_EXIT_TS, 0L)
            val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 20)
            var newest = last
            for (e in exits.sortedBy { it.timestamp }) {
                if (e.timestamp <= last) continue
                newest = maxOf(newest, e.timestamp)
                if (!CrashRules.shouldReport(e.reason, e.importance)) continue
                // The Java handler already saved this crash with its stack; only add the exit record.
                write("exit", CrashRules.reasonName(e.reason), describe(e), e.timestamp)
            }
            prefs.edit().putLong(KEY_LAST_EXIT_TS, newest).apply()
        } catch (t: Throwable) {
            Log.w(TAG, "Could not read process exit reasons", t)
        }
        refresh()
    }

    private fun describe(e: ApplicationExitInfo): String = buildString {
        appendLine("Reason: ${CrashRules.reasonName(e.reason)} (code ${e.reason}, status ${e.status})")
        e.description?.let { appendLine("Description: $it") }
        appendLine("Importance at exit: ${e.importance}")
        appendLine("Memory at exit: PSS ${e.pss / 1024} MB, RSS ${e.rss / 1024} MB")
        appendLine("Process: ${e.processName} (pid ${e.pid})")
        val trace = try {
            e.traceInputStream?.use { readBoundedTrace(it, MAX_EXIT_TRACE_BYTES) }
        } catch (_: Throwable) { null }
        if (trace != null) {
            appendLine()
            if (trace.truncated) appendLine("Trace truncated after $MAX_EXIT_TRACE_BYTES bytes.")
            when (e.reason) {
                ApplicationExitInfo.REASON_ANR -> {
                    appendLine("ANR trace (first 400 lines):")
                    append(trace.bytes.decodeToString().lineSequence().take(400).joinToString("\n"))
                }
                ApplicationExitInfo.REASON_CRASH_NATIVE -> {
                    appendLine("Native tombstone (readable strings: signal, abort message, backtrace symbols):")
                    append(CrashRules.printableStrings(trace.bytes).joinToString("\n"))
                }
                else -> append("Trace: ${trace.bytes.size} bytes${if (trace.truncated) " (truncated)" else ""}")
            }
        }
    }

    fun all(): List<Report> = dir.listFiles { f -> f.name.endsWith(".txt") }?.sortedByDescending { it.name }
        ?.map { Report(it, it.readLines().firstOrNull()?.removePrefix("# ") ?: it.name, it.readText()) }.orEmpty()

    fun markSeen() {
        prefs.edit().putLong(KEY_SEEN_UNTIL, System.currentTimeMillis()).apply()
        _unseen.value = emptyList()
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
        markSeen()
    }

    private fun refresh() {
        val seen = prefs.getLong(KEY_SEEN_UNTIL, 0L)
        _unseen.value = all().filter { it.file.lastModified() > seen }
    }

    private fun write(kind: String, title: String, body: String, timestamp: Long = System.currentTimeMillis()) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(Date(timestamp))
        val name = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(timestamp)) + "-$kind.txt"
        File(dir, name).writeText(buildString {
            appendLine("# $title · $stamp")
            appendLine("EdgeDeck ${appVersion()} · ${Build.MANUFACTURER} ${Build.MODEL} · SoC ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine()
            append(body)
        })
        // Keep the newest 20 reports.
        dir.listFiles()?.sortedByDescending { it.name }?.drop(MAX_REPORTS)?.forEach { it.delete() }
    }

    private fun appVersion(): String = try {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        "${pi.versionName} (${pi.longVersionCode})"
    } catch (_: Throwable) { "?" }

    private companion object {
        const val TAG = "EdgeDeckCrashLog"
        const val KEY_LAST_EXIT_TS = "last_exit_ts"
        const val KEY_SEEN_UNTIL = "seen_until"
        const val MAX_REPORTS = 20

        fun stackTrace(t: Throwable): String = StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString()
    }
}
