package com.edgedeck.app.server

import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.ModelEntry
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Error with an HTTP status and OpenAI-shaped JSON error details. */
class OpenAiApiFailure(
    val status: Int,
    override val message: String,
    val code: String? = null,
) : Exception(message)

data class ParsedOpenAiRequest(
    val model: String,
    val messages: List<Pair<ChatRole, String>>,
    val requestedSystemPrompt: String?,
    val params: GenerationParams,
    val stream: Boolean,
) {
    fun toConversation(
        loadedModelId: String,
        defaultSystemPrompt: String,
        nowEpochMs: Long = System.currentTimeMillis(),
        newId: () -> String = { UUID.randomUUID().toString() },
    ): Conversation {
        val system = requestedSystemPrompt ?: defaultSystemPrompt
        return Conversation(
            id = newId(),
            title = "API request",
            modelId = loadedModelId,
            createdAtEpochMs = nowEpochMs,
            updatedAtEpochMs = nowEpochMs,
            messages = messages.map { (role, text) ->
                ChatMessage(
                    id = newId(),
                    role = role,
                    text = text,
                    createdAtEpochMs = nowEpochMs,
                )
            },
            params = params,
            systemPrompt = system,
        )
    }
}

/** Pure parsing and response construction for the small text-only OpenAI-compatible API surface. */
object OpenAiApiProtocol {
    const val MAX_BODY_BYTES = 1_048_576
    const val MAX_MESSAGES = 128
    const val MAX_PROMPT_CHARS = 262_144
    const val MAX_OUTPUT_TOKENS = 4_096
    const val DEFAULT_OUTPUT_TOKENS = 512

    fun parseChatRequest(body: String, defaults: GenerationParams): ParsedOpenAiRequest {
        val root = try {
            Json.parseToJsonElement(body).jsonObject
        } catch (_: Throwable) {
            throw OpenAiApiFailure(400, "Request body must be a JSON object.", "invalid_json")
        }
        val model = stringField(root, "model")?.takeIf { it.isNotBlank() }
            ?: throw OpenAiApiFailure(400, "Field 'model' is required.", "missing_model")
        val messageArray = root["messages"] as? JsonArray
            ?: throw OpenAiApiFailure(400, "Field 'messages' must be an array.", "invalid_messages")
        if (messageArray.isEmpty() || messageArray.size > MAX_MESSAGES) {
            throw OpenAiApiFailure(400, "'messages' must contain 1 to $MAX_MESSAGES entries.", "invalid_messages")
        }

        val messages = mutableListOf<Pair<ChatRole, String>>()
        val systemParts = mutableListOf<String>()
        var sawSystem = false
        var totalChars = 0
        for (element in messageArray) {
            val message = element as? JsonObject
                ?: throw OpenAiApiFailure(400, "Every message must be an object.", "invalid_messages")
            val role = stringField(message, "role")?.lowercase()
                ?: throw OpenAiApiFailure(400, "Every message needs a string 'role'.", "invalid_messages")
            val content = stringField(message, "content")
                ?: throw OpenAiApiFailure(400, "Only text-string message content is supported.", "unsupported_content")
            totalChars += content.length
            if (totalChars > MAX_PROMPT_CHARS) {
                throw OpenAiApiFailure(413, "Combined message text exceeds the ${MAX_PROMPT_CHARS}-character limit.", "prompt_too_large")
            }
            when (role) {
                "system", "developer" -> {
                    sawSystem = true
                    systemParts += content
                }
                "user" -> messages += ChatRole.USER to content
                "assistant" -> messages += ChatRole.MODEL to content
                else -> throw OpenAiApiFailure(400, "Role '$role' is not supported; use system, developer, user, or assistant.", "unsupported_role")
            }
        }
        if (messages.lastOrNull()?.first != ChatRole.USER || messages.last().second.isBlank()) {
            throw OpenAiApiFailure(400, "The final message must be a non-empty user message.", "invalid_messages")
        }
        val systemPrompt = if (sawSystem) systemParts.joinToString("\n\n") else null
        val combinedPromptChars = (systemPrompt?.length ?: 0) + messages.sumOf { it.second.length }
        if (combinedPromptChars > MAX_PROMPT_CHARS) {
            throw OpenAiApiFailure(413, "Combined system and message text exceeds the ${MAX_PROMPT_CHARS}-character limit.", "prompt_too_large")
        }

        rejectUnsupportedOptions(root)
        val base = defaults.validated()
        val temperature = numberField(root, "temperature") ?: base.temperature
        if (!temperature.isFinite() || temperature !in 0.0..2.0) {
            throw OpenAiApiFailure(400, "'temperature' must be between 0 and 2.", "invalid_temperature")
        }
        val topP = numberField(root, "top_p") ?: base.topP
        if (!topP.isFinite() || topP !in 0.0..1.0) {
            throw OpenAiApiFailure(400, "'top_p' must be between 0 and 1.", "invalid_top_p")
        }
        val maxTokens = intField(root, "max_completion_tokens") ?: intField(root, "max_tokens")
            ?: base.maxOutputTokens?.coerceAtMost(MAX_OUTPUT_TOKENS)
            ?: DEFAULT_OUTPUT_TOKENS
        if (maxTokens !in 1..MAX_OUTPUT_TOKENS) {
            throw OpenAiApiFailure(400, "Output token limit must be between 1 and $MAX_OUTPUT_TOKENS.", "invalid_max_tokens")
        }
        val topK = intField(root, "top_k") ?: base.topK
        if (topK !in 1..1_000) {
            throw OpenAiApiFailure(400, "'top_k' must be between 1 and 1000.", "invalid_top_k")
        }
        val seed = intField(root, "seed") ?: base.seed
        val stream = booleanField(root, "stream") ?: false

        return ParsedOpenAiRequest(
            model = model,
            messages = messages,
            requestedSystemPrompt = systemPrompt,
            params = GenerationParams(
                temperature = temperature,
                topK = topK,
                topP = topP,
                seed = seed,
                maxOutputTokens = maxTokens,
            ),
            stream = stream,
        )
    }

    fun modelsResponse(model: ModelEntry, createdSeconds: Long): String = buildJsonObject {
        put("object", "list")
        put("data", buildJsonArray {
            add(buildJsonObject {
                put("id", model.displayName)
                put("object", "model")
                put("created", createdSeconds)
                put("owned_by", "edgedeck")
            })
        })
    }.toString()

    fun completionResponse(
        id: String,
        createdSeconds: Long,
        model: String,
        text: String,
        stats: GenerationStats?,
    ): String = buildJsonObject {
        put("id", id)
        put("object", "chat.completion")
        put("created", createdSeconds)
        put("model", model)
        put("choices", buildJsonArray {
            add(buildJsonObject {
                put("index", 0)
                put("message", buildJsonObject {
                    put("role", "assistant")
                    put("content", text)
                })
                put("finish_reason", "stop")
            })
        })
        if (stats?.runtimePrefillTokens != null || stats?.runtimeDecodeTokens != null) {
            val promptTokens = stats.runtimePrefillTokens ?: 0
            val completionTokens = stats.runtimeDecodeTokens ?: 0
            put("usage", buildJsonObject {
                put("prompt_tokens", promptTokens)
                put("completion_tokens", completionTokens)
                put("total_tokens", promptTokens + completionTokens)
            })
        }
    }.toString()

    fun streamChunk(
        id: String,
        createdSeconds: Long,
        model: String,
        text: String? = null,
        initialRole: Boolean = false,
        finishReason: String? = null,
    ): String = buildJsonObject {
        put("id", id)
        put("object", "chat.completion.chunk")
        put("created", createdSeconds)
        put("model", model)
        put("choices", buildJsonArray {
            add(buildJsonObject {
                put("index", 0)
                put("delta", buildJsonObject {
                    if (initialRole) put("role", "assistant")
                    if (text != null) put("content", text)
                })
                put("finish_reason", finishReason?.let(::JsonPrimitive) ?: JsonNull)
            })
        })
    }.toString()

    fun errorResponse(message: String, type: String = "invalid_request_error", code: String? = null): String =
        buildJsonObject {
            put("error", buildJsonObject {
                put("message", message)
                put("type", type)
                if (code != null) put("code", code)
            })
        }.toString()

    private fun rejectUnsupportedOptions(root: JsonObject) {
        val tools = root["tools"]
        if (tools != null && tools !is JsonNull && (tools !is JsonArray || tools.isNotEmpty())) {
            throw OpenAiApiFailure(400, "Tool/function calling is not supported.", "unsupported_tools")
        }
        if (root["response_format"] != null && root["response_format"] != JsonNull) {
            throw OpenAiApiFailure(400, "Constrained response formats are not supported.", "unsupported_response_format")
        }
        if (booleanField(root, "logprobs") == true) {
            throw OpenAiApiFailure(400, "Log probabilities are not supported.", "unsupported_logprobs")
        }
        val n = intField(root, "n")
        if (n != null && n != 1) throw OpenAiApiFailure(400, "Only one completion ('n': 1) is supported.", "unsupported_n")
        for (name in listOf("presence_penalty", "frequency_penalty")) {
            val value = numberField(root, name)
            if (value != null && value != 0.0) {
                throw OpenAiApiFailure(400, "'$name' is not supported; use 0 or omit it.", "unsupported_penalty")
            }
        }
        val stop = root["stop"]
        if (stop != null && stop != JsonNull) {
            val empty = when (stop) {
                is JsonPrimitive -> stop.isString && stop.content.isEmpty()
                is JsonArray -> stop.isEmpty()
                else -> false
            }
            if (!empty) throw OpenAiApiFailure(400, "Custom stop sequences are not supported.", "unsupported_stop")
        }
    }

    private fun stringField(obj: JsonObject, name: String): String? = (obj[name] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content

    private fun numberField(obj: JsonObject, name: String): Double? {
        val element = obj[name] ?: return null
        if (element == JsonNull) throw OpenAiApiFailure(400, "'$name' must be a number.", "invalid_parameter")
        return (element as? JsonPrimitive)?.doubleOrNull
            ?: throw OpenAiApiFailure(400, "'$name' must be a number.", "invalid_parameter")
    }

    private fun intField(obj: JsonObject, name: String): Int? {
        val element = obj[name] ?: return null
        if (element == JsonNull) throw OpenAiApiFailure(400, "'$name' must be an integer.", "invalid_parameter")
        return (element as? JsonPrimitive)?.intOrNull
            ?: throw OpenAiApiFailure(400, "'$name' must be an integer.", "invalid_parameter")
    }

    private fun booleanField(obj: JsonObject, name: String): Boolean? {
        val element: JsonElement = obj[name] ?: return null
        if (element == JsonNull) return null
        return (element as? JsonPrimitive)?.booleanOrNull
            ?: throw OpenAiApiFailure(400, "'$name' must be a boolean.", "invalid_parameter")
    }
}
