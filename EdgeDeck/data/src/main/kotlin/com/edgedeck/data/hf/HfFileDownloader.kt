package com.edgedeck.data.hf

import com.edgedeck.data.library.ModelFileStore
import com.edgedeck.data.library.describe
import com.edgedeck.data.library.formatBytes
import com.edgedeck.data.library.toHex
import com.edgedeck.domain.HfDownloadProgress
import com.edgedeck.domain.HfFileKey
import com.edgedeck.domain.HfModelFile
import com.edgedeck.domain.HfPendingDownload
import com.edgedeck.domain.ImportState
import com.edgedeck.domain.ModelLibraryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/**
 * Resumable download of one `.litertlm` file from Hugging Face into the model store, followed by
 * SHA-256 verification against the LFS pointer and the library's import pipeline.
 *
 * - Bytes go to `ModelFileStore.partFile(id)`; an [HfDownloadRecord] tracks it so it can resume.
 * - Resume sends `Range: bytes=N-` after re-hashing the existing N bytes. 206 appends, 200 (range
 *   ignored) restarts from byte 0 on the same response, 416 or a mismatched Content-Range deletes
 *   the partial file and restarts once.
 * - Cancelling collection keeps the partial file and its record; [discard] deletes both.
 * - A SHA-256 or size mismatch deletes the partial file: those bytes can never verify.
 * - The verified file is handed to [ModelLibraryRepository.importDownloaded].
 */
class HfFileDownloader(
    private val transport: HttpTransport,
    private val userAgent: String,
    private val files: ModelFileStore,
    private val records: HfDownloadRecords,
    private val library: ModelLibraryRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = HF_BASE_URL,
    private val clock: () -> Long = System::currentTimeMillis,
    private val nanoTime: () -> Long = System::nanoTime,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {

    /** Unfinished downloads with the current size of their partial files. */
    val pending: Flow<List<HfPendingDownload>> = records.records.map { list ->
        list.map { r ->
            val part = records.partFile(r)
            HfPendingDownload(
                key = HfFileKey(r.repoId, r.path),
                expectedSha256 = r.expectedSha256,
                expectedSizeBytes = r.expectedSizeBytes,
                bytesOnDisk = if (part.isFile) part.length() else 0L,
            )
        }
    }.flowOn(ioDispatcher)

    fun download(repoId: String, file: HfModelFile): Flow<HfDownloadProgress> = channelFlow {
        DownloadRun(repoId, file, this).execute()
    }.flowOn(ioDispatcher)

    /** Bytes kept for [key], or null if no unfinished download is tracked for it. */
    suspend fun bytesOnDisk(key: HfFileKey): Long? = withContext(ioDispatcher) {
        records.find(key.repoId, key.path)?.let { r ->
            val part = records.partFile(r)
            if (part.isFile) part.length() else 0L
        }
    }

    /** Deletes the partial file and record of [key]. Call only while it is not downloading. */
    suspend fun discard(key: HfFileKey) = withContext(ioDispatcher + NonCancellable) {
        val record = records.find(key.repoId, key.path) ?: return@withContext
        records.partFile(record).delete()
        records.remove(record.id)
    }

    private sealed interface Transfer {
        data object Complete : Transfer
        data class Restart(val reason: String) : Transfer
        data class Failure(val failed: HfDownloadProgress.Failed) : Transfer
    }

    private inner class DownloadRun(
        private val repoId: String,
        private val file: HfModelFile,
        private val out: ProducerScope<HfDownloadProgress>,
    ) {
        private val url = resolveUrl(baseUrl, repoId, file.path)
        private val digest: MessageDigest = MessageDigest.getInstance("SHA-256")
        private val buffer = ByteArray(BUFFER_BYTES)

        suspend fun execute() {
            out.send(HfDownloadProgress.Preparing)
            if (!file.path.endsWith(LITERTLM_EXTENSION, ignoreCase = true)) {
                out.send(failed("Only LiteRT-LM model files ($LITERTLM_EXTENSION) can be downloaded.", false))
                return
            }
            val sha = file.sha256?.lowercase()
            val size = file.sizeBytes
            if (sha == null || size == null || size <= 0L) {
                out.send(
                    failed(
                        "Hugging Face does not publish a SHA-256 and size for ${file.fileName}, " +
                            "so the download could not be verified. Nothing was downloaded.",
                        false,
                    ),
                )
                return
            }
            val record = recordFor(sha, size)
            val part = records.partFile(record)
            var transferring = true
            try {
                val failure = downloadAndVerify(record, part)
                transferring = false
                if (failure != null) {
                    persistBytes(record, part)
                    out.send(failure)
                    return
                }
                importVerified(record, part, sha)
            } catch (e: CancellationException) {
                withContext(NonCancellable) { persistBytes(record, part) }
                throw e
            } catch (e: IOException) {
                withContext(NonCancellable) { persistBytes(record, part) }
                val kept = part.isFile && part.length() > 0
                out.send(HfDownloadProgress.Failed(networkErrorMessage(e, hostOf(url)), kept, retryable = transferring && kept))
            } catch (e: Exception) {
                withContext(NonCancellable) { persistBytes(record, part) }
                out.send(failed("Download failed: ${e.describe()}", part.isFile && part.length() > 0))
            }
        }

        /** Reuses the record of an earlier attempt at the same file content, else starts a new one. */
        private suspend fun recordFor(sha: String, size: Long): HfDownloadRecord {
            val existing = records.find(repoId, file.path)
            if (existing != null) {
                if (existing.expectedSha256 == sha && existing.expectedSizeBytes == size) return existing
                // The file changed upstream: the old partial bytes belong to other content.
                records.partFile(existing).delete()
                records.remove(existing.id)
            }
            val now = clock()
            return HfDownloadRecord(
                id = newId(),
                repoId = repoId,
                path = file.path,
                expectedSha256 = sha,
                expectedSizeBytes = size,
                bytesSoFar = 0L,
                startedAtEpochMs = now,
                updatedAtEpochMs = now,
            ).also { records.upsert(it) }
        }

        /** Returns a failure, or null when [part] holds exactly the expected, hash-verified bytes. */
        private suspend fun downloadAndVerify(record: HfDownloadRecord, part: File): HfDownloadProgress.Failed? {
            val total = record.expectedSizeBytes
            var existing = if (part.isFile) part.length() else 0L
            if (existing > total) {
                part.delete()
                existing = 0L
            }
            val needed = total - existing + FREE_SPACE_RESERVE_BYTES
            val available = files.availableBytes()
            if (needed > available) {
                return failed(
                    "Not enough free storage: ${formatBytes(total - existing)} still to download " +
                        "(plus ${formatBytes(FREE_SPACE_RESERVE_BYTES)} headroom), ${formatBytes(available)} available.",
                    existing > 0,
                )
            }
            if (existing > 0) rehash(part, existing, total)

            var restarted = false
            while (existing < total) {
                when (val result = transfer(record, part, existing, total)) {
                    Transfer.Complete -> existing = part.length()
                    is Transfer.Failure -> return result.failed
                    is Transfer.Restart -> {
                        if (restarted || existing == 0L) {
                            part.delete()
                            records.updateBytes(record.id, 0L, clock())
                            return failed("Download failed: ${result.reason}.", false)
                        }
                        restarted = true
                        part.delete()
                        digest.reset()
                        existing = 0L
                        records.updateBytes(record.id, 0L, clock())
                    }
                }
            }

            out.send(HfDownloadProgress.Verifying)
            val actualSize = part.length()
            if (actualSize != total) {
                discardRecord(record, part)
                return failed(
                    "Size mismatch: Hugging Face lists ${formatBytes(total)} ($total bytes) but " +
                        "$actualSize bytes were received. The downloaded file was deleted.",
                    false,
                )
            }
            val actualSha = digest.digest().toHex()
            if (actualSha != record.expectedSha256) {
                discardRecord(record, part)
                return failed(
                    "SHA-256 mismatch: expected ${record.expectedSha256}, downloaded file is $actualSha. " +
                        "The downloaded file was deleted.",
                    false,
                )
            }
            records.updateBytes(record.id, actualSize, clock())
            return null
        }

        /** Feeds the first [length] bytes of an existing partial file into [digest]. */
        private suspend fun rehash(part: File, length: Long, total: Long) {
            var hashed = 0L
            var lastReport = nanoTime()
            out.send(HfDownloadProgress.CheckingPartial(0L, length))
            part.inputStream().use { input ->
                while (hashed < length) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), length - hashed).toInt())
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    hashed += n
                    val now = nanoTime()
                    if (now - lastReport >= PROGRESS_INTERVAL_NANOS) {
                        out.send(HfDownloadProgress.CheckingPartial(hashed, length))
                        lastReport = now
                    }
                }
            }
            if (hashed != length) throw IOException("The partial file shrank while it was being checked.")
            out.send(HfDownloadProgress.CheckingPartial(hashed, length))
            out.send(HfDownloadProgress.Downloading(length, total, null))
        }

        private suspend fun transfer(record: HfDownloadRecord, part: File, startAt: Long, total: Long): Transfer {
            val headers = buildMap {
                put("User-Agent", userAgent)
                put("Accept-Encoding", "identity")
                if (startAt > 0) put("Range", "bytes=$startAt-")
            }
            return transport.executeFollowingRedirects(HttpRequest(url, headers)).use { response ->
                when (response.code) {
                    206 -> {
                        val range = parseContentRange(response.header("Content-Range"))
                        when {
                            range == null ->
                                Transfer.Restart("the server sent a partial response without a valid Content-Range")
                            range.first != startAt ->
                                Transfer.Restart("the server resumed at byte ${range.first} instead of $startAt")
                            range.total != null && range.total != total ->
                                Transfer.Failure(sizeConflict(range.total, total, startAt > 0))
                            else -> stream(response, record, part, append = true, startAt = startAt, total = total)
                        }
                    }
                    200 -> {
                        val length = response.header("Content-Length")?.trim()?.toLongOrNull()
                        if (length != null && length != total) {
                            Transfer.Failure(sizeConflict(length, total, startAt > 0))
                        } else {
                            if (startAt > 0) digest.reset() // Range ignored: the body starts at byte 0.
                            stream(response, record, part, append = false, startAt = 0L, total = total)
                        }
                    }
                    416 -> Transfer.Restart("the server rejected the resume range (HTTP 416)")
                    else -> Transfer.Failure(failed(httpErrorMessage(response, "$repoId/${file.path}"), startAt > 0))
                }
            }
        }

        private suspend fun stream(
            response: HttpResponse,
            record: HfDownloadRecord,
            part: File,
            append: Boolean,
            startAt: Long,
            total: Long,
        ): Transfer {
            var done = startAt
            val sessionStart = nanoTime()
            var lastReport = sessionStart
            var lastPersisted = startAt
            out.send(HfDownloadProgress.Downloading(done, total, null))
            FileOutputStream(part, append).use { output ->
                val input = response.body
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    if (done + n > total) {
                        output.close()
                        discardRecord(record, part)
                        return Transfer.Failure(
                            failed(
                                "The server sent more than the ${formatBytes(total)} Hugging Face lists for this file. " +
                                    "The downloaded file was deleted.",
                                false,
                            ),
                        )
                    }
                    output.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    done += n
                    val now = nanoTime()
                    if (now - lastReport >= PROGRESS_INTERVAL_NANOS) {
                        out.send(HfDownloadProgress.Downloading(done, total, speed(done - startAt, now - sessionStart)))
                        lastReport = now
                    }
                    if (done - lastPersisted >= PERSIST_STEP_BYTES) {
                        records.updateBytes(record.id, done, clock())
                        lastPersisted = done
                    }
                }
                output.flush()
                output.fd.sync()
            }
            records.updateBytes(record.id, done, clock())
            out.send(HfDownloadProgress.Downloading(done, total, speed(done - startAt, nanoTime() - sessionStart)))
            if (done < total) {
                throw IOException("Connection closed after ${formatBytes(done)} of ${formatBytes(total)}; the partial file was kept")
            }
            return Transfer.Complete
        }

        private suspend fun importVerified(record: HfDownloadRecord, part: File, sha: String) {
            var terminal: HfDownloadProgress? = null
            // Obtained before the try: if the library cannot import, the verified file is kept.
            val imports = library.importDownloaded(
                filePath = part.absolutePath,
                displayName = file.fileName.dropLast(LITERTLM_EXTENSION.length),
                sourceName = file.fileName,
                expectedSha256 = sha,
            )
            try {
                imports.collect { state ->
                    out.send(HfDownloadProgress.Importing(state))
                    when (state) {
                        is ImportState.Done -> terminal = HfDownloadProgress.Done(state.entry)
                        is ImportState.Failed -> terminal = failed(state.message, false)
                        ImportState.Cancelled -> terminal = failed("The import was cancelled; the downloaded file was removed.", false)
                        else -> Unit
                    }
                }
            } finally {
                // Whatever the outcome, the part file has been moved into the library or deleted by the importer.
                withContext(NonCancellable) { discardRecord(record, part) }
            }
            out.send(terminal ?: failed("The import ended without a result.", false))
        }

        private suspend fun discardRecord(record: HfDownloadRecord, part: File) {
            part.delete()
            records.remove(record.id)
        }

        /** Saves the partial file's size in the record; drops the record if nothing worth resuming is left. */
        private suspend fun persistBytes(record: HfDownloadRecord, part: File) {
            if (records.find(repoId, file.path)?.id != record.id) return
            val bytes = if (part.isFile) part.length() else 0L
            if (bytes == 0L) {
                part.delete()
                records.remove(record.id)
            } else {
                records.updateBytes(record.id, bytes, clock())
            }
        }

        private fun sizeConflict(serverSize: Long, listed: Long, partialKept: Boolean) = failed(
            "The server reports $serverSize bytes but Hugging Face lists $listed bytes for ${file.fileName}; " +
                "refusing to download a file that cannot verify.",
            partialKept,
        )

        private fun failed(message: String, partialKept: Boolean) = HfDownloadProgress.Failed(message, partialKept)
    }

    internal companion object {
        const val BUFFER_BYTES = 1 shl 20
        const val FREE_SPACE_RESERVE_BYTES = 64L shl 20
        const val PROGRESS_INTERVAL_NANOS = 250_000_000L
        const val PERSIST_STEP_BYTES = 32L shl 20
        private const val MIN_SPEED_WINDOW_NANOS = 500_000_000L

        /** Average bytes/second, or null while the window is too short to mean anything. */
        fun speed(bytes: Long, elapsedNanos: Long): Double? =
            if (elapsedNanos < MIN_SPEED_WINDOW_NANOS || bytes <= 0) null else bytes * 1_000_000_000.0 / elapsedNanos
    }
}

/** Parsed `Content-Range: bytes first-last/total` (total null for `*`). */
internal data class ContentRange(val first: Long, val last: Long, val total: Long?)

internal fun parseContentRange(header: String?): ContentRange? {
    val match = Regex("""^\s*bytes\s+(\d+)-(\d+)/(\d+|\*)\s*$""", RegexOption.IGNORE_CASE).find(header ?: return null)
        ?: return null
    val first = match.groupValues[1].toLongOrNull() ?: return null
    val last = match.groupValues[2].toLongOrNull() ?: return null
    val total = match.groupValues[3].let { if (it == "*") null else it.toLongOrNull() ?: return null }
    if (last < first) return null
    return ContentRange(first, last, total)
}
