package com.edgedeck.data.repository

import com.edgedeck.data.store.ConversationsState
import com.edgedeck.data.testing.InMemoryDataStore
import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.GenerationParams
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DataStoreConversationRepositoryTest {

    private var now = 100L
    private var ids = 0
    private val deletedFiles = mutableListOf<String>()
    private val repo = DataStoreConversationRepository(
        store = InMemoryDataStore(ConversationsState()),
        clock = { now },
        newId = { "c${++ids}" },
        deleteFile = { deletedFiles += it },
    )

    private fun image(path: String) = Attachment(
        id = path, kind = AttachmentKind.IMAGE, filePath = path, mimeType = "image/jpeg", sizeBytes = 1,
    )

    @Test
    fun createUsesDefaultsAndTimestamps() = runTest {
        val params = GenerationParams(temperature = 0.3)
        val created = repo.create("model", params, "system")

        assertEquals("c1", created.id)
        assertEquals("New chat", created.title)
        assertEquals("model", created.modelId)
        assertEquals(100L, created.createdAtEpochMs)
        assertEquals(100L, created.updatedAtEpochMs)
        assertEquals(params, created.params)
        assertEquals("system", created.systemPrompt)
        assertEquals(listOf(created), repo.conversations.first())
    }

    @Test
    fun upsertMovesConversationToTop() = runTest {
        val first = repo.create(null, GenerationParams(), "")
        now = 200
        repo.create(null, GenerationParams(), "")
        assertEquals(listOf("c2", "c1"), repo.conversations.first().map { it.id })

        now = 300
        repo.upsert(first.copy(messages = listOf(ChatMessage("m", ChatRole.USER, "hi", 300))))

        val list = repo.conversations.first()
        assertEquals(listOf("c1", "c2"), list.map { it.id })
        assertEquals(300L, list.first().updatedAtEpochMs)
        assertEquals(1, repo.observe("c1").first()?.messages?.size)
    }

    @Test
    fun upsertNeverMovesBackwardsInTime() = runTest {
        now = 500
        val created = repo.create(null, GenerationParams(), "")
        now = 400
        repo.upsert(created.copy(title = "Renamed"))
        assertEquals(500L, repo.observe(created.id).first()?.updatedAtEpochMs)
    }

    @Test
    fun deleteRemovesConversation() = runTest {
        val created = repo.create(null, GenerationParams(), "")
        repo.delete(created.id)
        assertNull(repo.observe(created.id).first())
        assertEquals(emptyList<Any>(), repo.conversations.first())
    }

    @Test
    fun deleteRemovesItsAttachmentFilesButKeepsSharedOnes() = runTest {
        val a = repo.create(null, GenerationParams(), "")
        val b = repo.create(null, GenerationParams(), "")
        repo.upsert(a.copy(messages = listOf(
            ChatMessage("m1", ChatRole.USER, "", 1, attachments = listOf(image("/att/1.jpg"), image("/att/shared.jpg"))),
        )))
        repo.upsert(b.copy(messages = listOf(
            ChatMessage("m2", ChatRole.USER, "x", 1, attachments = listOf(image("/att/shared.jpg"))),
        )))

        repo.delete(a.id)

        assertEquals(listOf("/att/1.jpg"), deletedFiles)
        assertNull(repo.observe(a.id).first())
    }

    @Test
    fun deletingAnUnknownConversationDeletesNothing() = runTest {
        repo.delete("missing")
        assertEquals(emptyList<String>(), deletedFiles)
    }
}
