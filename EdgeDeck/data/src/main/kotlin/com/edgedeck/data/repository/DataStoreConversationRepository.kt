package com.edgedeck.data.repository

import androidx.datastore.core.DataStore
import com.edgedeck.data.store.ConversationsState
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.ConversationRepository
import com.edgedeck.domain.GenerationParams
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * [ConversationRepository] persisted in a DataStore. Conversations are kept and emitted
 * most recently updated first; every [upsert] stamps the conversation's update time.
 */
class DataStoreConversationRepository(
    private val store: DataStore<ConversationsState>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** Deletes an attachment file (absolute path) of a deleted conversation. */
    private val deleteFile: (String) -> Unit = { path -> File(path).delete() },
) : ConversationRepository {

    override val conversations: Flow<List<Conversation>> =
        store.data.map { state -> state.conversations.sortedByDescending { it.updatedAtEpochMs } }

    override fun observe(id: String): Flow<Conversation?> =
        store.data.map { state -> state.conversations.firstOrNull { it.id == id } }.distinctUntilChanged()

    override suspend fun create(modelId: String?, params: GenerationParams, systemPrompt: String): Conversation {
        val now = clock()
        val conversation = Conversation(
            id = newId(),
            title = DEFAULT_TITLE,
            modelId = modelId,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
            params = params,
            systemPrompt = systemPrompt,
        )
        store.updateData { state -> state.copy(conversations = listOf(conversation) + state.conversations) }
        return conversation
    }

    override suspend fun upsert(conversation: Conversation) {
        store.updateData { state ->
            val previous = state.conversations.firstOrNull { it.id == conversation.id }
            // Never move a conversation backwards in time, even if the clock jumps.
            val updatedAt = maxOf(clock(), previous?.updatedAtEpochMs ?: 0L)
            val stamped = conversation.copy(updatedAtEpochMs = updatedAt)
            val others = state.conversations.filterNot { it.id == conversation.id }
            state.copy(conversations = (others + stamped).sortedByDescending { it.updatedAtEpochMs })
        }
    }

    /** Removes the conversation and deletes its attachment files (unless another conversation still uses one). */
    override suspend fun delete(id: String) {
        var orphaned: Set<String> = emptySet()
        store.updateData { state ->
            val removed = state.conversations.firstOrNull { it.id == id } ?: return@updateData state
            val remaining = state.conversations.filterNot { it.id == id }
            val stillUsed = remaining.flatMap { it.attachmentPaths() }.toSet()
            orphaned = removed.attachmentPaths().toSet() - stillUsed
            state.copy(conversations = remaining)
        }
        withContext(Dispatchers.IO) { orphaned.forEach { runCatching { deleteFile(it) } } }
    }

    private fun Conversation.attachmentPaths(): List<String> =
        messages.flatMap { m -> m.attachments.map { it.filePath } }

    private companion object {
        const val DEFAULT_TITLE = "New chat"
    }
}
