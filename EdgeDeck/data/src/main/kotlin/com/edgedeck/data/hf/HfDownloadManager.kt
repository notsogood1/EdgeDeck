package com.edgedeck.data.hf

import com.edgedeck.data.library.describe
import com.edgedeck.domain.HfDownloadProgress
import com.edgedeck.domain.HfDownloads
import com.edgedeck.domain.HfFileKey
import com.edgedeck.domain.HfModelFile
import com.edgedeck.domain.HfPendingDownload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [HfDownloads] that runs downloads in an application-lifetime [scope], so they continue while the user leaves the
 * Library screen; the app's foreground service keeps the process alive while one runs. One download runs at a time.
 * A dropped connection (IOException with a partial file kept) resumes by itself with HTTP Range after a backoff, up
 * to five times. After process death the partial file stays and can be resumed from the Library.
 */
class HfDownloadManager(
    private val downloader: HfFileDownloader,
    private val scope: CoroutineScope,
) : HfDownloads {

    private val _progress = MutableStateFlow<Map<HfFileKey, HfDownloadProgress>>(emptyMap())
    override val progress: StateFlow<Map<HfFileKey, HfDownloadProgress>> = _progress.asStateFlow()

    override val pending: Flow<List<HfPendingDownload>> = downloader.pending

    private val lock = Any()
    private val jobs = mutableMapOf<HfFileKey, Job>()

    override fun start(repoId: String, file: HfModelFile): Boolean {
        val key = HfFileKey(repoId, file.path)
        val job: Job = synchronized(lock) {
            if (jobs.values.any { !it.isCompleted }) return false
            set(key, HfDownloadProgress.Preparing)
            scope.launch(start = CoroutineStart.LAZY) { runDownload(key, repoId, file) }.also { jobs[key] = it }
        }
        job.invokeOnCompletion { synchronized(lock) { if (jobs[key] === job) jobs.remove(key) } }
        job.start()
        return true
    }

    private suspend fun runDownload(key: HfFileKey, repoId: String, file: HfModelFile) {
        var attempt = 0
        while (true) {
            val outcome = runOnce(key, repoId, file)
            if (outcome !is Outcome.Retryable) return
            // A dropped connection with a partial file kept: resume by itself after a backoff.
            attempt++
            if (attempt > RETRY_DELAYS_S.size) {
                set(key, HfDownloadProgress.Failed(
                    "Download failed after ${RETRY_DELAYS_S.size} automatic retries: ${outcome.reason}",
                    partialKept = true,
                ))
                return
            }
            val wait = RETRY_DELAYS_S[attempt - 1]
            set(key, HfDownloadProgress.Retrying(attempt, RETRY_DELAYS_S.size, wait, outcome.reason, outcome.kept, file.sizeBytes))
            try {
                kotlinx.coroutines.delay(wait * 1_000L)
            } catch (e: CancellationException) {
                set(key, HfDownloadProgress.Paused(outcome.kept, file.sizeBytes))
                throw e
            }
        }
    }

    private sealed interface Outcome {
        data object Finished : Outcome
        data class Retryable(val reason: String, val kept: Long) : Outcome
    }

    private suspend fun runOnce(key: HfFileKey, repoId: String, file: HfModelFile): Outcome {
        try {
            var last: HfDownloadProgress? = null
            downloader.download(repoId, file).collect { last = it; set(key, it) }
            val end = last
            if (end is HfDownloadProgress.Failed && end.retryable && end.partialKept) {
                val kept = withContext(NonCancellable) { downloader.bytesOnDisk(key) } ?: 0L
                if (kept > 0L) return Outcome.Retryable(end.message, kept)
            }
            return Outcome.Finished
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val kept = downloader.bytesOnDisk(key)
                set(
                    key,
                    if (kept != null) {
                        HfDownloadProgress.Paused(kept, file.sizeBytes)
                    } else {
                        HfDownloadProgress.Failed("Stopped. No partial file was kept.", partialKept = false)
                    },
                )
            }
            throw e
        } catch (e: Exception) {
            val kept = withContext(NonCancellable) { downloader.bytesOnDisk(key) }
            if (e is java.io.IOException && (kept ?: 0L) > 0L && _progress.value[key] !is HfDownloadProgress.Importing) {
                return Outcome.Retryable(e.describe(), kept!!)
            }
            set(key, HfDownloadProgress.Failed("Download failed: ${e.describe()}", partialKept = (kept ?: 0L) > 0L))
            return Outcome.Finished
        }
    }

    override fun cancel(key: HfFileKey) {
        synchronized(lock) { jobs[key] }?.cancel()
    }

    override fun discard(key: HfFileKey) {
        val job = synchronized(lock) { jobs[key] }
        scope.launch {
            job?.cancelAndJoin()
            downloader.discard(key)
            _progress.update { it - key }
        }
    }

    override fun dismiss(key: HfFileKey) {
        if (synchronized(lock) { jobs[key]?.isCompleted == false }) return
        _progress.update { it - key }
    }

    private companion object {
        /** Waits before each automatic resume after a dropped connection. */
        val RETRY_DELAYS_S = intArrayOf(5, 15, 30, 60, 120)
    }

    private fun set(key: HfFileKey, value: HfDownloadProgress) {
        _progress.update { it + (key to value) }
    }
}
