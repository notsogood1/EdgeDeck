package com.edgedeck.domain

import kotlinx.serialization.Serializable

@Serializable
enum class ChatRole { USER, MODEL, SYSTEM }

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
