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
        ImportRun(uri, newId(), this).execute()
    }.flowOn(ioDispatcher)

    private inner class ImportRun(
        private val uri: String,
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
            } catch (e: Exception) {
                out.send(ImportState.Failed("Import failed: ${e.describe()}"))
            } finally {
                if (!committed) {
                    withContext(NonCancellable) {
                        partFile.delete()
                        modelFile.delete()
                    }
                }
            }
        }

        /** Returns the terminal state ([ImportState.Done] or [ImportState.Failed]). */
        private suspend fun perform(): ImportState {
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

            val (copiedBytes, sha256) = copy(totalBytes)

            if (!partFile.renameTo(modelFile)) {
                return ImportState.Failed("The copied file could not be moved into the model library.")
            }
            out.send(ImportState.Verifying)
            verify(copiedBytes, totalBytes)?.let { return ImportState.Failed(it) }
            findDuplicate(sha256)?.let { return duplicateFailure(it) }

            out.send(ImportState.Inspecting)
            val inspection = inspect()
            val entry = ModelEntry(
                id = id,
                displayName = displayNameFor(sourceName),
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
        private suspend fun copy(totalBytes: Long?): Pair<Long, String> {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(BUFFER_BYTES)
            var copied = 0L
            var lastReportedBytes = 0L
            var lastReportedAt = nanoTime()
            out.send(ImportState.Copying(0L, totalBytes))
            documents.open(uri).use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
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

        private suspend fun inspect(): Result<ModelInspection> = try {
            inspector.inspect(modelFile.absolutePath)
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
