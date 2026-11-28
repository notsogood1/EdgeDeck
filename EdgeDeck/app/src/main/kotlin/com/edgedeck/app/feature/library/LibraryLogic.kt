package com.edgedeck.app.feature.library

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.ImportState
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.Verdict

/* Pure library logic (unit-tested). */

enum class ImportPhase { Starting, Copying, Verifying, Inspecting }

/** UI view of an import. Byte counts are only shown when the repository reported them. */
sealed interface ImportUi {
    data class Running(
        val phase: ImportPhase,
        val bytesCopied: Long? = null,
        val totalBytes: Long? = null,
        /** 0..1 when the total size is known, null => indeterminate. */
        val fraction: Float? = null,
    ) : ImportUi {
        val percent: Int? get() = fraction?.let { (it * 100f).toInt().coerceIn(0, 100) }
    }
    data class Succeeded(val entry: ModelEntry) : ImportUi
    data class Failed(val message: String) : ImportUi
    data object Cancelled : ImportUi

    val isTerminal: Boolean get() = this !is Running
}

fun copyFraction(bytesCopied: Long, totalBytes: Long?): Float? {
    if (totalBytes == null || totalBytes <= 0L) return null
    return (bytesCopied.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0).toFloat()
}

/**
 * Maps a repository [ImportState] to [ImportUi]. Verifying/Inspecting keep the last known byte
 * counts from [previous] (they are real, already-copied numbers) but are indeterminate.
 */
fun ImportState.toImportUi(previous: ImportUi?): ImportUi {
    val prev = previous as? ImportUi.Running
    return when (this) {
        is ImportState.Copying -> ImportUi.Running(
            phase = ImportPhase.Copying,
            bytesCopied = bytesCopied,
            totalBytes = totalBytes,
            fraction = copyFraction(bytesCopied, totalBytes),
        )
        ImportState.Verifying -> ImportUi.Running(ImportPhase.Verifying, prev?.bytesCopied, prev?.totalBytes, null)
        ImportState.Inspecting -> ImportUi.Running(ImportPhase.Inspecting, prev?.bytesCopied, prev?.totalBytes, null)
        is ImportState.Done -> ImportUi.Succeeded(entry)
        is ImportState.Failed -> ImportUi.Failed(message.ifBlank { "Import failed (no message)" })
        ImportState.Cancelled -> ImportUi.Cancelled
    }
}

/** One backend option in the Load picker. */
data class BackendChoice(
    val kind: BackendKind,
    val enabled: Boolean,
    val verdict: Verdict?,
    /** Why it is disabled, or a caveat when enabled. null = no caveat. */
    val note: String?,
)

fun backendChoices(report: CompatibilityReport?): List<BackendChoice> = BackendKind.entries.map { kind ->
    val verdict = report?.perBackend?.get(kind)
    when (verdict) {
        Verdict.INCOMPATIBLE -> BackendChoice(kind, false, verdict, incompatibleReason(report, kind))
        Verdict.UNKNOWN -> BackendChoice(kind, true, verdict, "Compatibility could not be determined; loading may fail.")
        Verdict.COMPATIBLE_WITH_WARNINGS -> BackendChoice(kind, true, verdict, "Compatible with warnings; see findings.")
        Verdict.COMPATIBLE -> BackendChoice(kind, true, verdict, null)
        null -> BackendChoice(
            kind, true, null,
            if (report == null) "Compatibility was not evaluated; loading may fail." else "No verdict for ${kind.name}; loading may fail.",
        )
    }
}

private fun incompatibleReason(report: CompatibilityReport, kind: BackendKind): String {
    val specific = report.findings
        .filter { it.severity == CompatibilityReport.Severity.BLOCKER && it.message.contains(kind.name, ignoreCase = true) }
        .joinToString("; ") { it.message }
    return specific.ifBlank { "The compatibility check marks ${kind.name} as incompatible on this device; see findings." }
}

/** Preferred backend if it is enabled, else the first enabled one, else null. */
fun defaultBackendChoice(choices: List<BackendChoice>, preferred: BackendKind?): BackendKind? =
    choices.firstOrNull { it.kind == preferred && it.enabled }?.kind ?: choices.firstOrNull { it.enabled }?.kind

fun verdictLabel(verdict: Verdict?): String = when (verdict) {
    Verdict.COMPATIBLE -> "Compatible"
    Verdict.COMPATIBLE_WITH_WARNINGS -> "Warnings"
    Verdict.INCOMPATIBLE -> "Incompatible"
    Verdict.UNKNOWN -> "Unknown"
    null -> "Not evaluated"
}
