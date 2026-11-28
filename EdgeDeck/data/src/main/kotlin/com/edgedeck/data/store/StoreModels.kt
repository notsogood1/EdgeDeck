package com.edgedeck.data.store

import com.edgedeck.domain.Conversation
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.PerformanceRecord
import kotlinx.serialization.Serializable

/** Persisted model library metadata. Model bytes live separately under `filesDir/models`. */
@Serializable
data class LibraryState(val models: List<ModelEntry> = emptyList())

/** Persisted chat history. */
@Serializable
data class ConversationsState(val conversations: List<Conversation> = emptyList())

/** Persisted session state (which model the user selected). */
@Serializable
data class SessionState(val activeModelId: String? = null)

/** Persisted performance measurements, newest first. */
@Serializable
data class PerformanceLogState(val records: List<PerformanceRecord> = emptyList())
