package com.edgedeck.data.library

import androidx.datastore.core.DataStore
import com.edgedeck.data.library.DirectoryModelFileStore.Companion.MODEL_EXTENSION
import com.edgedeck.data.store.LibraryState
import com.edgedeck.domain.ImportState
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelInspection
import com.edgedeck.domain.ModelInspector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Copies a picked `.litertlm` document into app-private storage and registers it in the library.
 *
 * Pipeline: validate name and free space, stream-copy to a `.part` file while hashing (SHA-256)
 * and reporting throttled [ImportState.Copying] progress, rename, verify size, reject duplicates
 * by hash, inspect with [ModelInspector] (a failure is recorded, not fatal), then save metadata.
 *
 * [importLocalFile] runs the same pipeline for a file that is already in app storage (a verified
 * download): it is moved into place instead of copied, then re-hashed and checked the same way.
 *
 * Cancelling collection stops the copy at the next chunk. Unless the entry was saved, partial
 * and copied files are always deleted, even when the collector is already gone.
 */
class ModelImporter(
    private val documents: DocumentSource,
    private val files: ModelFileStore,
    private val inspector: ModelInspector,
    private val library: DataStore<LibraryState>,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val nanoTime: () -> Long = System::nanoTime,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {

    /** Runs one import; see [com.edgedeck.domain.ModelLibraryRepository.import]. */
    fun import(uri: String): Flow<ImportState> = channelFlow {
        ImportRun(Source.Document(uri), newId(), this).execute()
    }.flowOn(ioDispatcher)

    /**
     * Imports [file] (already in app storage, e.g. a finished download) into the library: it is
     * moved to its final location, re-hashed and compared with [expectedSha256] (if given), then
     * goes through the same verify / duplicate / inspect / save steps as [import]. Unless the
     * entry is saved, [file] and its moved copy are deleted.
     * See [com.edgedeck.domain.ModelLibraryRepository.importDownloaded].
     */
    fun importLocalFile(
        file: File,
        displayName: String,
        sourceName: String,
        expectedSha256: String?,
    ): Flow<ImportState> = channelFlow {
        ImportRun(Source.Local(file, displayName, sourceName, expectedSha256), newId(), this).execute()
    }.flowOn(ioDispatcher)

    private sealed interface Source {
        data class Document(val uri: String) : Source
        data class Local(val file: File, val displayName: String, val sourceName: String, val expectedSha256: String?) : Source
    }

    private inner class ImportRun(
        private val source: Source,
        private val id: String,
        private val out: ProducerScope<ImportState>,
    ) {
        private val partFile: File = files.partFile(id)
        private val modelFile: File = files.modelFile(id)
        private var committed = false

        suspend fun execute() {
            try {
                out.send(perform())
            } catch (e: CancellationException) {
                out.trySend(ImportState.Cancelled)
                throw e
            } catch (e: ImportLimitExceeded) {
                out.send(ImportState.Failed(e.message ?: "Import stopped: limit exceeded."))
            } catch (e: Exception) {
                out.send(ImportState.Failed("Import failed: ${e.describe()}"))
            } finally {
                if (!committed) {
                    withContext(NonCancellable) {
                        partFile.delete()
                        modelFile.delete()
                        (source as? Source.Local)?.file?.delete()
                    }
                }
            }
        }

        /** Returns the terminal state ([ImportState.Done] or [ImportState.Failed]). */
        private suspend fun perform(): ImportState = when (source) {
            is Source.Document -> performDocument(source.uri)
            is Source.Local -> performLocal(source)
        }

        private suspend fun performDocument(uri: String): ImportState {
            val meta = documents.query(uri)
            val sourceName = meta.displayName?.trim().orEmpty()
            if (sourceName.isEmpty()) {
                return ImportState.Failed("The file name could not be read, so the file type cannot be checked.")
            }
            if (!sourceName.endsWith(MODEL_EXTENSION, ignoreCase = true)) {
                return ImportState.Failed(
                    "Only LiteRT-LM model files ($MODEL_EXTENSION) can be imported. \"$sourceName\" is not one.",
                )
            }
            val totalBytes = meta.sizeBytes
            if (totalBytes != null) {
                val available = files.availableBytes()
                if (totalBytes + FREE_SPACE_RESERVE_BYTES > available) {
                    return ImportState.Failed(
                        "Not enough free storage: the model needs ${formatBytes(totalBytes)} " +
                            "(plus ${formatBytes(FREE_SPACE_RESERVE_BYTES)} headroom), " +
                            "${formatBytes(available)} available.",
                    )
                }
            }

            val (copiedBytes, sha256) = copy(uri, totalBytes)

            if (!partFile.renameTo(modelFile)) {
                return ImportState.Failed("The copied file could not be moved into the model library.")
            }
            out.send(ImportState.Verifying)
            return finish(displayNameFor(sourceName), sourceName, copiedBytes, totalBytes, sha256)
        }

        private suspend fun performLocal(local: Source.Local): ImportState {
            val sourceName = local.sourceName.trim()
            if (!sourceName.endsWith(MODEL_EXTENSION, ignoreCase = true)) {
                return ImportState.Failed(
                    "Only LiteRT-LM model files ($MODEL_EXTENSION) can be imported. \"$sourceName\" is not one.",
                )
            }
            if (!local.file.isFile) {
                return ImportState.Failed("The downloaded file is missing: ${local.file.name}.")
            }
            out.send(ImportState.Verifying)
            val sizeBefore = local.file.length()
            if (!local.file.renameTo(modelFile)) {
                return ImportState.Failed("The downloaded file could not be moved into the model library.")
            }
            val (hashedBytes, sha256) = hash(modelFile)
            val expected = local.expectedSha256?.trim()?.lowercase()
            if (expected != null && expected != sha256) {
                return ImportState.Failed(
                    "SHA-256 mismatch: expected $expected, the file in app storage is $sha256.",
                )
            }
            val displayName = local.displayName.trim().ifEmpty { displayNameFor(sourceName) }
            return finish(displayName, sourceName, hashedBytes, sizeBefore, sha256)
        }

        /** Shared tail of every import: verify, reject duplicates, inspect, save. [modelFile] is in place. */
        private suspend fun finish(
            displayName: String,
            sourceName: String,
            copiedBytes: Long,
            reportedBytes: Long?,
            sha256: String,
        ): ImportState {
            verify(copiedBytes, reportedBytes)?.let { return ImportState.Failed(it) }
            findDuplicate(sha256)?.let { return duplicateFailure(it) }

            out.send(ImportState.Inspecting)
            val inspection = inspect(sourceName)
            val entry = ModelEntry(
                id = id,
                displayName = displayName,
                sourceName = sourceName,
                filePath = modelFile.absolutePath,
                sizeBytes = copiedBytes,
                sha256 = sha256,
                importedAtEpochMs = clock(),
                inspection = inspection.getOrNull(),
                inspectionError = inspection.exceptionOrNull()?.describe(),
            )
            save(entry)?.let { return duplicateFailure(it) }
            return ImportState.Done(entry)
        }

        /** Streams the document into [partFile]; returns bytes copied and the SHA-256 hex digest. */
        private suspend fun copy(uri: String, totalBytes: Long?): Pair<Long, String> {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(BUFFER_BYTES)
            var copied = 0L
            var lastReportedBytes = 0L
            var lastReportedAt = nanoTime()
            var nextSpaceCheckAt = 0L
            out.send(ImportState.Copying(0L, totalBytes))
            documents.open(uri).use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        // Never trust the provider beyond what it declared, and never fill the volume (code
                        // scanning alert #1, CWE-400): a provider can report a small/unknown size and stream forever.
                        ImportLimits.check(copied + read, totalBytes, nextSpaceCheckAt) { files.availableBytes() }
                            ?.let { throw ImportLimitExceeded(it) }
                        if (copied + read >= nextSpaceCheckAt) nextSpaceCheckAt = copied + read + ImportLimits.SPACE_CHECK_STEP_BYTES
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        copied += read
                        val now = nanoTime()
                        if (copied - lastReportedBytes >= PROGRESS_STEP_BYTES || now - lastReportedAt >= PROGRESS_INTERVAL_NANOS) {
                            out.send(ImportState.Copying(copied, totalBytes))
                            lastReportedBytes = copied
                            lastReportedAt = now
                        }
                    }
                    output.flush()
                    output.fd.sync()
                }
            }
            if (copied != lastReportedBytes) out.send(ImportState.Copying(copied, totalBytes))
            return copied to digest.digest().toHex()
        }

        /** Reads [file] once; returns its length and SHA-256 hex digest. */
        private suspend fun hash(file: File): Pair<Long, String> {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(BUFFER_BYTES)
            var total = 0L
            file.inputStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    total += read
                }
            }
            return total to digest.digest().toHex()
        }

        /** Returns a failure message, or null if the copy is intact. */
        private fun verify(copiedBytes: Long, reportedBytes: Long?): String? = when {
            copiedBytes == 0L -> "The selected file is empty."
            modelFile.length() != copiedBytes ->
                "The stored copy is ${formatBytes(modelFile.length())} but ${formatBytes(copiedBytes)} were copied."
            reportedBytes != null && reportedBytes != copiedBytes ->
                "The provider reported ${formatBytes(reportedBytes)} but ${formatBytes(copiedBytes)} were read; " +
                    "the copy is incomplete."
            else -> null
        }

        private suspend fun inspect(sourceName: String): Result<ModelInspection> = try {
            inspector.inspect(modelFile.absolutePath, sourceName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

        private suspend fun findDuplicate(sha256: String): ModelEntry? =
            library.data.first().models.firstOrNull { it.sha256 == sha256 }

        /** Atomically adds [entry] unless its hash is already present; returns the existing entry if so. */
        private suspend fun save(entry: ModelEntry): ModelEntry? = withContext(NonCancellable) {
            var duplicate: ModelEntry? = null
            library.updateData { state ->
                val existing = state.models.firstOrNull { it.sha256 == entry.sha256 }
                duplicate = existing
                if (existing != null) state else state.copy(models = state.models + entry)
            }
            if (duplicate == null) committed = true
            duplicate
        }

        private fun duplicateFailure(existing: ModelEntry) =
            ImportState.Failed("This model is already imported as \"${existing.displayName}\".")

        private fun displayNameFor(sourceName: String): String =
            sourceName.dropLast(MODEL_EXTENSION.length).trim().ifEmpty { sourceName }
    }

    private companion object {
        const val BUFFER_BYTES = 1 shl 20
        const val PROGRESS_STEP_BYTES = 4L shl 20
        const val PROGRESS_INTERVAL_NANOS = 200_000_000L
        const val FREE_SPACE_RESERVE_BYTES = 64L shl 20
    }
}

/** Thrown when a document stream breaks an [ImportLimits] rule; reported as a failed import, partial file deleted. */
internal class ImportLimitExceeded(message: String) : Exception(message)

/** Limits enforced while streaming a picked document into app storage (pure, unit-tested). */
internal object ImportLimits {
    /** Re-check free space at least every this many bytes copied. */
    const val SPACE_CHECK_STEP_BYTES = 64L shl 20
    /** Bytes that must stay free on the volume while copying. */
    const val FREE_SPACE_RESERVE_BYTES = 64L shl 20

    /**
     * Error text if writing up to [afterWrite] bytes breaks a limit, else null. [declared] is the provider's size
     * (null = unknown): the stream may not exceed it. Free space is re-read (via [available]) once [afterWrite] reaches
     * [nextSpaceCheckAt], and the copy stops before the volume drops below [FREE_SPACE_RESERVE_BYTES].
     */
    fun check(afterWrite: Long, declared: Long?, nextSpaceCheckAt: Long, available: () -> Long): String? {
        if (declared != null && afterWrite > declared) {
            return "Import stopped: the file sent more data than its reported size (${formatBytes(declared)})."
        }
        if (afterWrite >= nextSpaceCheckAt) {
            val free = available()
            if (free - SPACE_CHECK_STEP_BYTES < FREE_SPACE_RESERVE_BYTES) {
                return "Import stopped: storage is almost full (${formatBytes(free)} free after ${formatBytes(afterWrite)} copied)."
            }
        }
        return null
    }
}
