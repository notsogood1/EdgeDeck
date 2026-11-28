package com.edgedeck.data.library

import androidx.datastore.core.DataStore
import com.edgedeck.data.store.LibraryState
import com.edgedeck.domain.ImportState
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelInspector
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.SessionStateRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

/**
 * [ModelLibraryRepository] with metadata in a DataStore and model bytes as app-private files.
 * Imports are delegated to [ModelImporter]. Deleting the active model clears the session's
 * active model id.
 */
class DataStoreModelLibraryRepository(
    private val store: DataStore<LibraryState>,
    private val importer: ModelImporter,
    private val inspector: ModelInspector,
    private val session: SessionStateRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val files: ModelFileStore? = null,
    /** Partial files [recover] must keep (e.g. resumable downloads that are still tracked). */
    private val keepPartial: suspend (File) -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
) : ModelLibraryRepository {

    /** Outcome of [recover]. */
    data class RecoveryReport(val removedPartials: Int, val adoptedOrphans: Int, val removedDuplicates: Int)

    /**
     * Startup recovery: deletes partial imports left by a killed process (except those
     * [keepPartial] claims, such as tracked resumable downloads), and re-registers model
     * files that exist in app storage but have no metadata (e.g. after a corrupt metadata store was
     * reset). Orphans whose SHA-256 matches an existing entry are deleted as duplicates.
     */
    suspend fun recover(): RecoveryReport = withContext(ioDispatcher) {
        val store = files ?: return@withContext RecoveryReport(0, 0, 0)
        var partials = 0
        store.partialFiles().forEach { if (!keepPartial(it) && it.delete()) partials++ }
        val known = this@DataStoreModelLibraryRepository.store.data.first().models
        val knownPaths = known.map { File(it.filePath).absolutePath }.toSet()
        val knownHashes = known.map { it.sha256 }.toMutableSet()
        var adopted = 0
        var duplicates = 0
        for (file in store.modelFiles()) {
            if (file.absolutePath in knownPaths) continue
            val sha = sha256Of(file)
            if (sha in knownHashes) {
                if (file.delete()) duplicates++
                continue
            }
            val inspection = try {
                inspector.inspect(file.absolutePath, file.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val entry = ModelEntry(
                id = file.name.removeSuffix(DirectoryModelFileStore.MODEL_EXTENSION),
                displayName = "Recovered model",
                sourceName = file.name,
                filePath = file.absolutePath,
                sizeBytes = file.length(),
                sha256 = sha,
                importedAtEpochMs = clock(),
                inspection = inspection.getOrNull(),
                inspectionError = inspection.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName },
            )
            this@DataStoreModelLibraryRepository.store.updateData { it.copy(models = it.models + entry) }
            knownHashes += sha
            adopted++
        }
        RecoveryReport(partials, adopted, duplicates)
    }

    private fun sha256Of(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Library entries, most recently imported first. */
    override val models: Flow<List<ModelEntry>> =
        store.data.map { state -> state.models.sortedByDescending { it.importedAtEpochMs } }

    override fun import(uri: String): Flow<ImportState> = importer.import(uri)

    override fun importDownloaded(
        filePath: String,
        displayName: String,
        sourceName: String,
        expectedSha256: String?,
    ): Flow<ImportState> = importer.importLocalFile(File(filePath), displayName, sourceName, expectedSha256)

    override suspend fun rename(id: String, displayName: String) {
        val name = displayName.trim()
        if (name.isEmpty()) return
        updateEntry(id) { it.copy(displayName = name) }
    }

    override suspend fun delete(id: String) {
        var removed: ModelEntry? = null
        store.updateData { state ->
            removed = state.models.firstOrNull { it.id == id }
            state.copy(models = state.models.filterNot { it.id == id })
        }
        removed?.let { entry -> withContext(ioDispatcher) { File(entry.filePath).delete() } }
        if (session.activeModelId.first() == id) session.setActiveModel(null)
    }

    override suspend fun reinspect(id: String): ModelEntry? {
        val entry = get(id) ?: return null
        val file = File(entry.filePath)
        val result = if (withContext(ioDispatcher) { file.isFile }) {
            try {
                inspector.inspect(file.absolutePath, entry.sourceName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        } else {
            Result.failure(IllegalStateException("The model file is missing from app storage."))
        }
        return updateEntry(id) {
            it.copy(inspection = result.getOrNull(), inspectionError = result.exceptionOrNull()?.describe())
        }
    }

    override suspend fun get(id: String): ModelEntry? =
        store.data.first().models.firstOrNull { it.id == id }

    /** Applies [transform] to the entry with [id]; returns the updated entry or null if absent. */
    private suspend fun updateEntry(id: String, transform: (ModelEntry) -> ModelEntry): ModelEntry? {
        var updated: ModelEntry? = null
        store.updateData { state ->
            state.copy(
                models = state.models.map { entry ->
                    if (entry.id == id) transform(entry).also { updated = it } else entry
                },
            )
        }
        return updated
    }
}
