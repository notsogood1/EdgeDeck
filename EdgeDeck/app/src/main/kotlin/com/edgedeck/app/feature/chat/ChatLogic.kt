package com.edgedeck.app.feature.chat

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.PerformanceRecord
import java.util.Locale

/* Pure chat logic, kept free of Android/Compose so it can be unit-tested directly. */

const val TITLE_MAX_CHARS = 40

/** Placeholder for any value that was not reported. Never rendered as 0. */
const val ABSENT = "—"

/**
 * Conversation title derived from the first user message: whitespace collapsed,
 * cut to [maxChars] (preferring a word boundary) with an ellipsis when truncated.
 */
fun deriveTitle(firstUserMessage: String, maxChars: Int = TITLE_MAX_CHARS): String {
    val collapsed = firstUserMessage.trim().replace(Regex("\\s+"), " ")
    if (collapsed.length <= maxChars) return collapsed
    val cut = collapsed.take(maxChars)
    val lastSpace = cut.lastIndexOf(' ')
    val base = if (lastSpace >= maxChars / 2) cut.substring(0, lastSpace) else cut
    return base.trimEnd() + "…"
}

/**
 * Folds the runtime's [GenerationEvent]s into the state of one MODEL message.
 * Only text actually delivered by the runtime is kept; nothing is synthesized.
 */
data class GenerationAccumulator(
    val text: String = "",
    val chunks: Int = 0,
    val stats: GenerationStats? = null,
    val stopped: Boolean = false,
    val error: String? = null,
    val finished: Boolean = false,
) {
    fun apply(event: GenerationEvent): GenerationAccumulator = when (event) {
        is GenerationEvent.Token -> if (finished) this else copy(text = text + event.text, chunks = chunks + 1)
        is GenerationEvent.Completed -> copy(stats = event.stats, finished = true)
        is GenerationEvent.Stopped -> copy(stats = event.stats, stopped = true, finished = true)
        is GenerationEvent.Error -> copy(
            error = event.message.ifBlank { "Generation failed (the runtime gave no message)" },
            finished = true,
        )
    }

    /**
     * Called when the stream ended without a terminal event (job cancelled, stop requested,
     * exception or a flow that simply completed). A no-op if a terminal event was seen.
     */
    fun interrupted(stoppedByUser: Boolean, reason: String?): GenerationAccumulator = when {
        finished -> this
        stoppedByUser -> copy(stopped = true, finished = true)
        else -> copy(error = reason ?: "Generation ended without a result from the runtime", finished = true)
    }

    fun toMessage(id: String, createdAtEpochMs: Long): ChatMessage = ChatMessage(
        id = id,
        role = ChatRole.MODEL,
        text = text,
        createdAtEpochMs = createdAtEpochMs,
        stats = stats,
        stopped = stopped,
        error = error,
    )
}

/**
 * Performance record for a finished generation, or null when there is nothing real to record
 * (e.g. cancelled before the runtime reported stats and without an error).
 */
fun generationRecord(
    id: String,
    epochMs: Long,
    modelId: String,
    modelName: String,
    engineBackend: BackendKind,
    result: GenerationAccumulator,
): PerformanceRecord? {
    if (result.stats == null && result.error == null) return null
    return PerformanceRecord(
        id = id,
        epochMs = epochMs,
        modelId = modelId,
        modelName = modelName,
        backend = result.stats?.backend ?: engineBackend,
        kind = PerformanceRecord.Kind.GENERATION,
        generation = result.stats,
        error = result.error,
    )
}

/** Why Send is disabled (null = allowed). */
enum class SendBlock {
    NoConversation, EmptyInput, Generating, EngineNotReady, ModelMismatch,
    /** An attachment is still being imported or recorded. */
    AttachmentsBusy,
    /** A pending attachment needs a modality the loaded model does not have. */
    UnsupportedAttachment,
}

/**
 * Text may be empty when the message has attachments ([hasAttachments]); it is then sent as an empty string.
 */
fun sendBlock(
    conversation: Conversation?,
    engine: EngineState,
    generating: Boolean,
    input: String,
    hasAttachments: Boolean = false,
    attachmentsBusy: Boolean = false,
    unsupportedAttachments: Boolean = false,
): SendBlock? = when {
    conversation == null -> SendBlock.NoConversation
    generating -> SendBlock.Generating
    engine !is EngineState.Ready -> SendBlock.EngineNotReady
    conversation.modelId != null && conversation.modelId != engine.modelId -> SendBlock.ModelMismatch
    attachmentsBusy -> SendBlock.AttachmentsBusy
    unsupportedAttachments -> SendBlock.UnsupportedAttachment
    input.isBlank() && !hasAttachments -> SendBlock.EmptyInput
    else -> null
}

/** What the banner above the chat should say about the engine vs this conversation's model. */
sealed interface ChatBanner {
    data object None : ChatBanner
    /** Conversation has no model and nothing is loaded. */
    data object NoModel : ChatBanner
    /** Conversation has no model yet; the loaded model will be assigned on first send. */
    data class WillUseLoaded(val loadedModelId: String) : ChatBanner
    /** The conversation's model id is not in the library anymore. */
    data class ModelMissing(val modelId: String, val loadedModelId: String?) : ChatBanner
    /** The conversation's model is not Ready (Idle / Loading / Failed for it). */
    data class NotReady(val modelId: String, val state: EngineState) : ChatBanner
    /** Another model is loaded. */
    data class Mismatch(val modelId: String, val loaded: EngineState.Ready) : ChatBanner
}

fun chatBanner(conversation: Conversation?, engine: EngineState, library: List<ModelEntry>?): ChatBanner {
    if (conversation == null) return ChatBanner.None
    val ready = engine as? EngineState.Ready
    val modelId = conversation.modelId
        ?: return if (ready != null) ChatBanner.WillUseLoaded(ready.modelId) else ChatBanner.NoModel
    if (library != null && library.none { it.id == modelId }) return ChatBanner.ModelMissing(modelId, ready?.modelId)
    return when {
        ready == null -> ChatBanner.NotReady(modelId, engine)
        ready.modelId != modelId -> ChatBanner.Mismatch(modelId, ready)
        else -> ChatBanner.None
    }
}

/** Compact stats line under a model message. Absent values are "—", never 0. */
fun statsLine(stats: GenerationStats): String {
    val ttft = stats.wallTtftMs?.let { "$it ms" } ?: ABSENT
    val decode = stats.runtimeDecodeTokPerSec?.let { "%.1f tok/s".format(Locale.ROOT, it) } ?: ABSENT
    val tokens = stats.runtimeDecodeTokens?.let { "$it" } ?: ABSENT
    val base = "TTFT (wall) $ttft · decode (runtime) $decode · $tokens tokens · ${stats.backend.name}"
    val tile = stats.tpuTileTimeUs?.let { "%.1f µs".format(Locale.ROOT, it) } ?: return base
    return "$base · TPU tile $tile"
}

data class ConversationSummary(
    val id: String,
    val title: String,
    val modelName: String?,
    val modelMissing: Boolean,
    val updatedAtEpochMs: Long,
    val messageCount: Int,
)

fun summarize(conversations: List<Conversation>, library: List<ModelEntry>): List<ConversationSummary> {
    val names = library.associate { it.id to it.displayName }
    return conversations.sortedByDescending { it.updatedAtEpochMs }.map { c ->
        ConversationSummary(
            id = c.id,
            title = c.title,
            modelName = c.modelId?.let { names[it] },
            modelMissing = c.modelId != null && c.modelId !in names,
            updatedAtEpochMs = c.updatedAtEpochMs,
            messageCount = c.messages.size,
        )
    }
}

/** Backend the engine is loading / has loaded / failed on; null when idle. */
fun EngineState.backendOrNull(): BackendKind? = when (this) {
    EngineState.Idle -> null
    is EngineState.Loading -> backend
    is EngineState.Ready -> backend
    is EngineState.Failed -> backend
}

fun EngineState.modelIdOrNull(): String? = when (this) {
    EngineState.Idle -> null
    is EngineState.Loading -> modelId
    is EngineState.Ready -> modelId
    is EngineState.Failed -> modelId
}

/** Wrapper so "valid, but blank => runtime default (null)" differs from "invalid" (null wrapper). */
data class OptionalValue(val value: Int?)

/** Blank => runtime default; otherwise 1..32768 (GenerationParams.validated range); invalid => null. */
fun parseMaxOutputTokens(text: String): OptionalValue? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return OptionalValue(null)
    val v = trimmed.toIntOrNull() ?: return null
    return if (v in 1..32768) OptionalValue(v) else null
}

fun parseTopK(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..1000 }

/** Messages and the streaming placeholder to show, with every LazyColumn key unique. */
data class ChatRows(val messages: List<ChatMessage>, val streaming: StreamingMessage?)

/**
 * Drops duplicate message ids (first kept) and hides the streaming placeholder once a saved message has its id.
 * When a reply finishes, the saved message lands in the conversation before the placeholder is cleared; showing
 * both crashed Compose with "Key … was already used" (issue #12).
 */
fun chatRows(messages: List<ChatMessage>, streaming: StreamingMessage?): ChatRows {
    val unique = messages.distinctBy { it.id }
    val live = streaming?.takeIf { s -> unique.none { it.id == s.messageId } }
    return ChatRows(unique, live)
}
