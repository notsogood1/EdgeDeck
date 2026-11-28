package com.edgedeck.data.hf

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.edgedeck.data.library.ModelFileStore
import com.edgedeck.data.store.JsonStoreSerializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.io.File

/** One unfinished Hugging Face download; its bytes are in `ModelFileStore.partFile(id)`. */
@Serializable
data class HfDownloadRecord(
    val id: String,
    val repoId: String,
    val path: String,
    val expectedSha256: String,
    val expectedSizeBytes: Long,
    /** Bytes written when the record was last updated (the part file's length is authoritative). */
    val bytesSoFar: Long = 0L,
    val startedAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Serializable
data class HfDownloadsState(val downloads: List<HfDownloadRecord> = emptyList())

/** Persisted list of unfinished downloads, so partial files can be resumed and survive startup recovery. */
class HfDownloadRecords(
    private val store: DataStore<HfDownloadsState>,
    private val files: ModelFileStore,
) {
    val records: Flow<List<HfDownloadRecord>> = store.data.map { it.downloads }

    suspend fun all(): List<HfDownloadRecord> = store.data.first().downloads

    suspend fun find(repoId: String, path: String): HfDownloadRecord? =
        all().firstOrNull { it.repoId == repoId && it.path == path }

    suspend fun upsert(record: HfDownloadRecord) {
        store.updateData { state ->
            state.copy(downloads = state.downloads.filterNot { it.id == record.id } + record)
        }
    }

    suspend fun updateBytes(id: String, bytes: Long, nowEpochMs: Long) {
        store.updateData { state ->
            state.copy(
                downloads = state.downloads.map {
                    if (it.id == id) it.copy(bytesSoFar = bytes, updatedAtEpochMs = nowEpochMs) else it
                },
            )
        }
    }

    suspend fun remove(id: String) {
        store.updateData { state -> state.copy(downloads = state.downloads.filterNot { it.id == id }) }
    }

    /** True if [file] is the partial file of a tracked download (startup recovery must keep it). */
    suspend fun isTrackedPart(file: File): Boolean {
        val path = file.absoluteFile
        return all().any { files.partFile(it.id).absoluteFile == path }
    }

    fun partFile(record: HfDownloadRecord): File = files.partFile(record.id)
}

/** The process-wide DataStore holding [HfDownloadsState] (`filesDir/datastore/hf_downloads.json`). Create once. */
fun createHfDownloadsDataStore(context: Context): DataStore<HfDownloadsState> {
    val directory = File(context.applicationContext.filesDir, "datastore")
    return DataStoreFactory.create(
        serializer = JsonStoreSerializer(HfDownloadsState.serializer(), HfDownloadsState()),
        corruptionHandler = ReplaceFileCorruptionHandler { HfDownloadsState() },
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
        produceFile = {
            directory.mkdirs()
            File(directory, "hf_downloads.json")
        },
    )
}
