package com.edgedeck.domain

import kotlinx.coroutines.flow.Flow

interface ModelLibraryRepository {
    val models: Flow<List<ModelEntry>>
    /** Copies a SAF document (content:// uri string) into app storage. Cancel by cancelling collection. */
    fun import(uri: String): Flow<ImportState>
    suspend fun rename(id: String, displayName: String)
    /** Deletes metadata and the app-private copy. */
    suspend fun delete(id: String)
    /** Re-runs ModelInfo inspection on an existing file. */
    suspend fun reinspect(id: String): ModelEntry?
    suspend fun get(id: String): ModelEntry?

    /**
     * Imports a file that is already in app storage (e.g. a verified Hugging Face download):
     * the file is moved into the library, re-hashed and compared with [expectedSha256] (when
     * given), checked for duplicates, inspected and saved, emitting the same [ImportState]s as
     * [import]. Unless the import succeeds, the file is deleted. Cancel by cancelling collection.
     */
    fun importDownloaded(
        filePath: String,
        displayName: String,
        sourceName: String,
        expectedSha256: String?,
    ): Flow<ImportState> = throw UnsupportedOperationException("This library does not support importing downloaded files.")
}

interface ConversationRepository {
    val conversations: Flow<List<Conversation>>
    fun observe(id: String): Flow<Conversation?>
    suspend fun create(modelId: String?, params: GenerationParams, systemPrompt: String): Conversation
    suspend fun upsert(conversation: Conversation)
    suspend fun delete(id: String)
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun update(transform: (AppSettings) -> AppSettings)
}

/** Selected/active model id, persisted. */
interface SessionStateRepository {
    val activeModelId: Flow<String?>
    suspend fun setActiveModel(id: String?)
}

/** Stores recent load/generation measurements for the Performance screen (local only). */
interface PerformanceLogRepository {
    val records: Flow<List<PerformanceRecord>>
    suspend fun add(record: PerformanceRecord)
    suspend fun clear()
}

@kotlinx.serialization.Serializable
data class PerformanceRecord(
    val id: String,
    val epochMs: Long,
    val modelId: String,
    val modelName: String,
    val backend: BackendKind,
    val kind: Kind,
    val loadWallMs: Long? = null,
    val runtimeInitSec: Double? = null,
    val generation: GenerationStats? = null,
    val error: String? = null,
) {
    enum class Kind { LOAD, GENERATION, LOAD_FAILED }
}
