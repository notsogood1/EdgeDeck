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
 * [HfDownloads] that runs downloads in an application-lifetime [scope], so they continue while
 * the user leaves the Library screen. One download runs at a time. Downloads stop with the process
 * (there is no foreground service); the partial file stays and can be resumed.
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
        try {
            downloader.download(repoId, file).collect { set(key, it) }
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
            set(key, HfDownloadProgress.Failed("Download failed: ${e.describe()}", partialKept = (kept ?: 0L) > 0L))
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

    private fun set(key: HfFileKey, value: HfDownloadProgress) {
        _progress.update { it + (key to value) }
    }
}
