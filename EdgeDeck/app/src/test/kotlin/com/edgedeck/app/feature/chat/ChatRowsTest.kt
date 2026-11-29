package com.edgedeck.app.feature.chat

import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Issue #12: "Key … was already used" in the chat LazyColumn when a reply finished. */
class ChatRowsTest {
    private fun msg(id: String, role: ChatRole = ChatRole.MODEL) = ChatMessage(id = id, role = role, text = id, createdAtEpochMs = 1)
    private val live = StreamingMessage("c", "reply-1", "partial", 1)

    @Test fun placeholderShownWhileReplyIsStreaming() {
        val rows = chatRows(listOf(msg("u1", ChatRole.USER)), live)
        assertEquals(listOf("u1"), rows.messages.map { it.id })
        assertEquals(live, rows.streaming)
    }

    @Test fun savedReplyReplacesPlaceholderWithTheSameId() {
        // The conversation already holds the finished reply while the placeholder is not yet cleared.
        val rows = chatRows(listOf(msg("u1", ChatRole.USER), msg("reply-1")), live)
        assertNull(rows.streaming)
        val keys = rows.messages.map { it.id } + listOfNotNull(rows.streaming?.messageId)
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test fun duplicateMessageIdsAreDropped() {
        val rows = chatRows(listOf(msg("a"), msg("b"), msg("a")), null)
        assertEquals(listOf("a", "b"), rows.messages.map { it.id })
    }
}
