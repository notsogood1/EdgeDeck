package com.edgedeck.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/*
 * Hugging Face model browser contract. Every network call is user-initiated (opening the
 * Hugging Face tab, searching, opening a model, tapping Download). Only public, unauthenticated
 * endpoints are used; gated repositories are reported as unsupported, never worked around.
 */

/** Message shown for repositories that need a Hugging Face account to download. */
const val HF_GATED_MESSAGE = "gated — requires a Hugging Face login, not supported"

/** Sort orders offered by the browser, mapped to the Hub API `sort` parameter (always descending). */
enum class HfSort(val apiValue: String, val label: String) {
    DOWNLOADS("downloads", "Most downloads"),
    LIKES("likes", "Most likes"),
    LAST_MODIFIED("lastModified", "Recently updated"),
}

/** A repository as listed by the Hub search API. Null = the API did not report the value. */
data class HfModelSummary(
    /** Repository id, `author/name`. */
    val id: String,
    val author: String?,
    val downloads: Long?,
    val likes: Long?,
    val lastModifiedEpochMs: Long?,
    /** Null when the repository is not gated, otherwise the Hub's gating mode (`auto`, `manual`). */
    val gatedMode: String?,
    /** `.litertlm` file paths in the repository (sizes are only known from [HfModelDetails]). */
    val litertlmFiles: List<String>,
) {
    val isGated: Boolean get() = gatedMode != null
    val name: String get() = id.substringAfter('/')
}

/** One `.litertlm` file in a repository. */
data class HfModelFile(
    /** Path inside the repository (`rfilename`). */
    val path: String,
    /** Bytes, from the LFS pointer (or blob size); null if the API did not report it. */
    val sizeBytes: Long?,
    /** Lower-case hex SHA-256 of the file content from the LFS pointer; null if not published. */
    val sha256: String?,
) {
    val fileName: String get() = path.substringAfterLast('/')
}

/** Repository details (`/api/models/<repo>?blobs=true`), limited to `.litertlm` files. */
data class HfModelDetails(
    val id: String,
    val author: String?,
    val downloads: Long?,
    val likes: Long?,
    val lastModifiedEpochMs: Long?,
    val gatedMode: String?,
    /** Commit the file list was read at, if reported. */
    val sha: String?,
    val files: List<HfModelFile>,
) {
    val isGated: Boolean get() = gatedMode != null

    /** Sum of all `.litertlm` sizes, or null if any size is unknown (never a partial sum). */
    val totalLitertlmBytes: Long?
        get() = if (files.any { it.sizeBytes == null }) null else files.sumOf { it.sizeBytes ?: 0L }
}

/** A Hub request failed; [message] is shown to the user verbatim. */
class HuggingFaceException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Read-only access to the public Hugging Face Hub API. Implementations throw [HuggingFaceException]. */
interface HuggingFaceCatalog {
    /**
     * Lists repositories tagged `litert-lm`. Blank [query] lists all of them;
     * [author] restricts to one user/organization.
     */
    suspend fun search(query: String, sort: HfSort, author: String? = null): List<HfModelSummary>

    suspend fun details(repoId: String): HfModelDetails
}

/** Identifies one file of one repository. */
data class HfFileKey(val repoId: String, val path: String)

/** A download that was started and not finished; its partial file is kept for resuming. */
data class HfPendingDownload(
    val key: HfFileKey,
    val expectedSha256: String,
    val expectedSizeBytes: Long,
    /** Bytes currently in the partial file (measured from the file, not from the record). */
    val bytesOnDisk: Long,
)

/** Progress of one download → verify → import run. */
sealed interface HfDownloadProgress {
    data object Preparing : HfDownloadProgress

    /** Re-hashing an existing partial file before resuming it. */
    data class CheckingPartial(val bytesHashed: Long, val totalBytes: Long) : HfDownloadProgress

    /** [bytesPerSecond] is the average over the current connection; null until it can be measured. */
    data class Downloading(val bytesDone: Long, val totalBytes: Long, val bytesPerSecond: Double?) : HfDownloadProgress

    /** Comparing the SHA-256 of the downloaded bytes with the LFS pointer. */
    data object Verifying : HfDownloadProgress

    /** The verified file is going through the library import pipeline. */
    data class Importing(val state: ImportState) : HfDownloadProgress

    /**
     * The connection failed; the partial file is kept and the download resumes by itself (HTTP Range) after
     * [delaySeconds]. [attempt] of [maxAttempts] automatic retries.
     */
    data class Retrying(
        val attempt: Int,
        val maxAttempts: Int,
        val delaySeconds: Int,
        val reason: String,
        val bytesOnDisk: Long,
        val totalBytes: Long?,
    ) : HfDownloadProgress

    /** Stopped by the user; [bytesOnDisk] bytes are kept for resuming. */
    data class Paused(val bytesOnDisk: Long, val totalBytes: Long?) : HfDownloadProgress

    data class Done(val entry: ModelEntry) : HfDownloadProgress

    /** [partialKept] = a partial file remains and the download can be resumed. */
    data class Failed(
        val message: String,
        val partialKept: Boolean,
        /** A network error during the transfer: the download manager resumes it by itself after a backoff. */
        val retryable: Boolean = false,
    ) : HfDownloadProgress
}

/**
 * Process-wide download coordinator. Downloads survive leaving the screen and, with the app's foreground service,
 * leaving the app; after process death the partial file stays and can be resumed.
 */
interface HfDownloads {
    /** Latest progress of each file started (or stopped) in this process. */
    val progress: StateFlow<Map<HfFileKey, HfDownloadProgress>>

    /** Persisted unfinished downloads that can be resumed. */
    val pending: Flow<List<HfPendingDownload>>

    /**
     * Starts or resumes downloading [file] of [repoId]. Only one download runs at a time:
     * returns false (and changes nothing) while another download is running.
     */
    fun start(repoId: String, file: HfModelFile): Boolean

    /** Stops a running download and keeps the partial file. */
    fun cancel(key: HfFileKey)

    /** Stops the download if running and deletes its partial file and record. */
    fun discard(key: HfFileKey)

    /** Forgets a finished/failed/paused progress entry (does not touch files). */
    fun dismiss(key: HfFileKey)
}

/**
 * Hints parsed from a `.litertlm` file name only (e.g. `_Google_Tensor_G5`, `-gpu`, `-web`).
 * They describe what the uploader named the file, not what the file was verified to contain.
 */
object HfFilenameHints {
    private val tensor = Regex("""tensor[_\-]?(g\d+)""", RegexOption.IGNORE_CASE)
    private val npu = Regex("""(^|[^a-z])npu([^a-z]|$)""", RegexOption.IGNORE_CASE)
    private val gpu = Regex("""(^|[^a-z])gpu([^a-z]|$)""", RegexOption.IGNORE_CASE)
    private val web = Regex("""(^|[^a-z])web([^a-z]|$)""", RegexOption.IGNORE_CASE)
    private val qualcomm = Regex("""(qualcomm|(^|[^a-z])(sm\d{4}|qcs\d{4})([^a-z0-9]|$))""", RegexOption.IGNORE_CASE)
    private val mediatek = Regex("""(mediatek|(^|[^a-z])mt\d{4}([^a-z0-9]|$))""", RegexOption.IGNORE_CASE)
    private val intel = Regex("""(^|[^a-z])intel([^a-z]|$)""", RegexOption.IGNORE_CASE)

    /** Labels in a stable order: Tensor_Gx, NPU, GPU, Web, Qualcomm, MediaTek, Intel. */
    fun hintsFor(fileName: String): List<String> {
        val name = fileName.substringAfterLast('/').removeSuffix(".litertlm")
        return buildList {
            tensor.find(name)?.let { add("Tensor_" + it.groupValues[1].uppercase()) }
            if (npu.containsMatchIn(name)) add("NPU")
            if (gpu.containsMatchIn(name)) add("GPU")
            if (web.containsMatchIn(name)) add("Web")
            if (qualcomm.containsMatchIn(name)) add("Qualcomm")
            if (mediatek.containsMatchIn(name)) add("MediaTek")
            if (intel.containsMatchIn(name)) add("Intel")
        }
    }
}
