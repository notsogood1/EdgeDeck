package com.edgedeck.domain

import kotlinx.serialization.Serializable

@Serializable
enum class ChatRole { USER, MODEL, SYSTEM, TOOL }

/** A function call returned by the model, or preserved from an OpenAI-compatible transcript. */
@Serializable
data class ChatToolCall(
    val id: String,
    val name: String,
    /** JSON object string, kept verbatim for OpenAI's function.arguments field. */
    val argumentsJson: String,
)

/** Metadata for a tool result message. Its textual result is [ChatMessage.text]. */
@Serializable
data class ChatToolResult(
    val toolCallId: String,
    val name: String,
)

/** OpenAI function-tool schema passed through to LiteRT-LM. */
@Serializable
data class ToolDefinition(
    val name: String,
    val description: String? = null,
    /** JSON Schema object string. */
    val parametersJson: String,
)

@Serializable
enum class ToolChoiceMode { AUTO, NONE, REQUIRED, FUNCTION }

@Serializable
data class ChatToolChoice(
    val mode: ToolChoiceMode,
    /** Required only for [ToolChoiceMode.FUNCTION]. */
    val functionName: String? = null,
)

@Serializable
data class StructuredOutputFormat(
    /** `json_object` or `json_schema`. */
    val type: String,
    /** JSON Schema object string passed to LiteRT-LM's constrained decoder. */
    val schemaJson: String,
)

@Serializable
data class ThinkingOptions(
    val enabled: Boolean,
    /** LiteRT-LM thinking-token budget; null means the runtime default (-1). */
    val tokenBudget: Int? = null,
)

@Serializable
data class ChatMessage(
    val id: String,
    val role: ChatRole,
    val text: String,
    val createdAtEpochMs: Long,
    /** Present on MODEL messages produced by a real generation. */
    val stats: GenerationStats? = null,
    /** True if the user stopped the generation; text is the partial output. */
    val stopped: Boolean = false,
    val error: String? = null,
    /** Images / audio sent with this (USER) message. */
    val attachments: List<Attachment> = emptyList(),
    /** Calls on assistant messages, preserved when mapping OpenAI-compatible history. */
    val toolCalls: List<ChatToolCall> = emptyList(),
    /** Present on TOOL messages; [text] contains the tool's result. */
    val toolResult: ChatToolResult? = null,
)

@Serializable
data class Conversation(
    val id: String,
    val title: String,
    val modelId: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val messages: List<ChatMessage> = emptyList(),
    val params: GenerationParams = GenerationParams(),
    val systemPrompt: String = "",
    /** OpenAI-compatible function schemas for this request; LiteRT-LM never executes them automatically. */
    val tools: List<ToolDefinition> = emptyList(),
    val toolChoice: ChatToolChoice? = null,
    val responseFormat: StructuredOutputFormat? = null,
    val thinking: ThinkingOptions? = null,
    /** LiteRT-LM Gemma vision token budget (70, 140, 280, 560, or 1120); null = runtime default. */
    val visualTokenBudget: Int? = null,
)

/** Parameters LiteRT-LM 0.20.0 actually accepts (SamplerConfig + ConversationConfig.maxOutputToken). */
@Serializable
data class GenerationParams(
    val temperature: Double = 0.8,
    val topK: Int = 40,
    val topP: Double = 0.95,
    val seed: Int = 0,
    /** null = runtime default. */
    val maxOutputTokens: Int? = null,
) {
    fun validated(): GenerationParams = copy(
        temperature = temperature.coerceIn(0.0, 2.0),
        topK = topK.coerceIn(1, 1000),
        topP = topP.coerceIn(0.0, 1.0),
        maxOutputTokens = maxOutputTokens?.coerceIn(1, 32768),
    )
}

/**
 * Per-generation numbers. Every field is a [Metric]; runtime-reported values are kept
 * distinct from EdgeDeck's own wall-clock measurements. Persisted as nullable numbers.
 */
@Serializable
data class GenerationStats(
    val backend: BackendKind,
    val wallTtftMs: Long? = null,
    val wallTotalMs: Long? = null,
    val runtimeTtftSec: Double? = null,
    val runtimePrefillTokens: Int? = null,
    val runtimeDecodeTokens: Int? = null,
    val runtimePrefillTokPerSec: Double? = null,
    val runtimeDecodeTokPerSec: Double? = null,
    val streamedChunks: Int = 0,
    /** LiteRT-LM 0.20.0 BenchmarkInfo.markDurationsInSecond (runtime phase marks), if reported. */
    val runtimeMarkDurationsSec: Map<String, Double>? = null,
    /** Google Tensor TPU hook metrics (LITERT_VENDOR_HOOK_ARGS dumps), NPU only, if produced. */
    val tpuTileTimeUs: Double? = null,
    val tpuEnergyUj: Double? = null,
)
