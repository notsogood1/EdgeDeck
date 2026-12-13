package com.edgedeck.app.server

import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.AttachmentRules
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.ChatToolCall
import com.edgedeck.domain.ChatToolResult
import com.edgedeck.domain.ChatToolChoice
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.StructuredOutputFormat
import com.edgedeck.domain.ThinkingOptions
import com.edgedeck.domain.ToolChoiceMode
import com.edgedeck.domain.ToolDefinition
import com.edgedeck.domain.WavFormat
import java.util.Base64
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

data class ParsedMedia(
    val kind: AttachmentKind,
    val mimeType: String,
    val bytes: ByteArray,
    /** Per-image OpenAI detail translated to LiteRT-LM's closest supported visual-token budget. */
    val visualTokenBudget: Int? = null,
)

data class ParsedApiMessage(
    val role: ChatRole,
    val text: String,
    val media: List<ParsedMedia> = emptyList(),
    val toolCalls: List<ChatToolCall> = emptyList(),
    val toolResult: ChatToolResult? = null,
)

data class ParsedOpenAiRequest(
    val model: String,
    val messages: List<ParsedApiMessage>,
    val requestedSystemPrompt: String?,
    val params: GenerationParams,
    val stream: Boolean,
    val tools: List<ToolDefinition> = emptyList(),
    val toolChoice: ChatToolChoice? = null,
    val responseFormat: StructuredOutputFormat? = null,
    val thinking: ThinkingOptions? = null,
    val visualTokenBudget: Int? = null,
) {
    val imageCount: Int get() = messages.sumOf { m -> m.media.count { it.kind == AttachmentKind.IMAGE } }
    val audioCount: Int get() = messages.sumOf { m -> m.media.count { it.kind == AttachmentKind.AUDIO } }
    val totalMediaBytes: Long get() = messages.sumOf { m -> m.media.sumOf { it.bytes.size.toLong() } }

    fun toConversation(
        loadedModelId: String,
        defaultSystemPrompt: String,
        nowEpochMs: Long = System.currentTimeMillis(),
        newId: () -> String = { UUID.randomUUID().toString() },
        materializeMedia: (ParsedMedia) -> Attachment = {
            throw IllegalStateException("Inline media must be materialized before it can be sent to LiteRT-LM.")
        },
    ): Conversation {
        val system = requestedSystemPrompt ?: defaultSystemPrompt
        return Conversation(
            id = newId(),
            title = "API request",
            modelId = loadedModelId,
            createdAtEpochMs = nowEpochMs,
            updatedAtEpochMs = nowEpochMs,
            messages = messages.map { message ->
                ChatMessage(
                    id = newId(),
                    role = message.role,
                    text = message.text,
                    createdAtEpochMs = nowEpochMs,
                    attachments = message.media.map(materializeMedia),
                    toolCalls = message.toolCalls,
                    toolResult = message.toolResult,
                )
            },
            params = params,
            systemPrompt = system,
            tools = tools,
            toolChoice = toolChoice,
            responseFormat = responseFormat,
            thinking = thinking,
            visualTokenBudget = visualTokenBudget,
        )
    }
}

/** Pure parsing and response construction for the OpenAI-compatible local inference API. */
object OpenAiApiProtocol {
    const val MAX_BODY_BYTES = 12 * 1_024 * 1_024
    const val MAX_MESSAGES = 128
    const val MAX_CONTENT_PARTS = 128
    const val MAX_PROMPT_CHARS = 262_144
    const val MAX_MEDIA_BYTES = 8 * 1_024 * 1_024
    const val MAX_MEDIA_ITEMS = 16
    const val MAX_TOOLS = 64
    const val MAX_TOOL_CALLS_PER_MESSAGE = 32
    const val MAX_OUTPUT_TOKENS = 4_096
    const val DEFAULT_OUTPUT_TOKENS = 512
    val VISION_TOKEN_BUDGETS = setOf(70, 140, 280, 560, 1_120)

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

        val tools = parseTools(root)
        val toolChoice = parseToolChoice(root, tools)
        val responseFormat = parseResponseFormat(root)
        val thinking = parseThinking(root)
        val explicitVisualTokenBudget = intField(root, "visual_token_budget")?.also { budget ->
            if (budget !in VISION_TOKEN_BUDGETS) {
                throw OpenAiApiFailure(
                    400,
                    "'visual_token_budget' must be one of ${VISION_TOKEN_BUDGETS.sorted().joinToString()}.",
                    "invalid_visual_token_budget",
                )
            }
        }

        val messages = mutableListOf<ParsedApiMessage>()
        val systemParts = mutableListOf<String>()
        val outstandingToolCalls = linkedMapOf<String, String>()
        val mediaCounter = MediaCounter()
        var sawSystem = false
        var totalChars = 0L
        var nonSystemChars = 0L
        for (element in messageArray) {
            val message = element as? JsonObject
                ?: throw OpenAiApiFailure(400, "Every message must be an object.", "invalid_messages")
            val role = stringField(message, "role")?.lowercase()
                ?: throw OpenAiApiFailure(400, "Every message needs a string 'role'.", "invalid_messages")
            val toolCalls = if (role == "assistant") parseMessageToolCalls(message) else emptyList()
            val contentElement = message["content"]
            val content = when {
                contentElement == null || contentElement == JsonNull -> {
                    if (role == "assistant" && toolCalls.isNotEmpty()) ParsedContent("")
                    else throw OpenAiApiFailure(400, "Message content is required and must be a string or supported content array.", "unsupported_content")
                }
                else -> parseContent(contentElement, allowMedia = role == "user", mediaCounter = mediaCounter)
            }
            totalChars += content.text.length
            if (totalChars > MAX_PROMPT_CHARS) {
                throw OpenAiApiFailure(
                    413,
                    "Combined message text exceeds the $MAX_PROMPT_CHARS-character limit.",
                    "prompt_too_large",
                )
            }
            if (role != "system" && role != "developer") nonSystemChars += content.text.length

            when (role) {
                "system", "developer" -> {
                    if (toolCalls.isNotEmpty()) {
                        throw OpenAiApiFailure(400, "System/developer messages cannot contain tool calls.", "invalid_messages")
                    }
                    if (content.media.isNotEmpty()) {
                        throw OpenAiApiFailure(400, "System/developer messages cannot contain image or audio input.", "unsupported_content")
                    }
                    sawSystem = true
                    systemParts += content.text
                }
                "user" -> {
                    if (outstandingToolCalls.isNotEmpty()) {
                        throw OpenAiApiFailure(400, "Resolve all outstanding tool calls before sending another user message.", "unresolved_tool_calls")
                    }
                    if (content.text.isBlank() && content.media.isEmpty()) {
                        throw OpenAiApiFailure(400, "A user message must contain text or media.", "invalid_messages")
                    }
                    messages += ParsedApiMessage(ChatRole.USER, content.text, content.media)
                }
                "assistant" -> {
                    for (call in toolCalls) {
                        if (outstandingToolCalls.putIfAbsent(call.id, call.name) != null) {
                            throw OpenAiApiFailure(400, "Duplicate tool call id '${call.id}'.", "invalid_tool_calls")
                        }
                    }
                    if (content.text.isBlank() && toolCalls.isEmpty()) {
                        throw OpenAiApiFailure(400, "An assistant message must contain text or tool calls.", "invalid_messages")
                    }
                    messages += ParsedApiMessage(ChatRole.MODEL, content.text, toolCalls = toolCalls)
                }
                "tool" -> {
                    val callId = stringField(message, "tool_call_id")?.takeIf { it.isNotBlank() }
                        ?: throw OpenAiApiFailure(400, "A tool message needs a string 'tool_call_id'.", "invalid_tool_calls")
                    val expectedName = outstandingToolCalls.remove(callId)
                        ?: throw OpenAiApiFailure(400, "Tool result id '$callId' does not match an earlier assistant tool call.", "invalid_tool_calls")
                    val suppliedName = stringField(message, "name")
                    if (suppliedName != null && suppliedName != expectedName) {
                        throw OpenAiApiFailure(400, "Tool result name does not match tool call '$callId'.", "invalid_tool_calls")
                    }
                    if (content.media.isNotEmpty()) {
                        throw OpenAiApiFailure(400, "Tool result messages cannot contain image or audio input.", "unsupported_content")
                    }
                    messages += ParsedApiMessage(
                        role = ChatRole.TOOL,
                        text = content.text,
                        toolResult = ChatToolResult(callId, suppliedName ?: expectedName),
                    )
                }
                else -> throw OpenAiApiFailure(
                    400,
                    "Role '$role' is not supported; use system, developer, user, assistant, or tool.",
                    "unsupported_role",
                )
            }
        }
        if (outstandingToolCalls.isNotEmpty()) {
            throw OpenAiApiFailure(400, "The request contains tool calls without matching tool results.", "unresolved_tool_calls")
        }
        val finalRole = messages.lastOrNull()?.role
        if (finalRole != ChatRole.USER && finalRole != ChatRole.TOOL) {
            throw OpenAiApiFailure(400, "The final message must be a non-empty user message or a tool result.", "invalid_messages")
        }
        val finalMessage = messages.last()
        if (finalMessage.role == ChatRole.USER && finalMessage.text.isBlank() && finalMessage.media.isEmpty()) {
            throw OpenAiApiFailure(400, "The final user message must contain text or media.", "invalid_messages")
        }
        val systemPrompt = if (sawSystem) systemParts.joinToString("\n\n") else null
        val combinedPromptChars = (systemPrompt?.length ?: 0).toLong() + nonSystemChars
        val imageParts = messages.flatMap { message ->
            message.media.filter { it.kind == AttachmentKind.IMAGE }
        }
        val imageDetailBudgets = imageParts.mapNotNull { it.visualTokenBudget }
        if (explicitVisualTokenBudget == null && imageDetailBudgets.isNotEmpty() &&
            (imageDetailBudgets.distinct().size != 1 || imageDetailBudgets.size != imageParts.size)
        ) {
            throw OpenAiApiFailure(
                400,
                "LiteRT-LM uses one visual-token budget for every image in a request. Set the same non-auto image detail on every image, or use the top-level visual_token_budget extension.",
                "conflicting_image_detail",
            )
        }
        val imageDetailBudget = imageDetailBudgets.firstOrNull()
        val visualTokenBudget = explicitVisualTokenBudget ?: imageDetailBudget
        if (combinedPromptChars > MAX_PROMPT_CHARS) {
            throw OpenAiApiFailure(
                413,
                "Combined system and message text exceeds the $MAX_PROMPT_CHARS-character limit.",
                "prompt_too_large",
            )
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
            tools = tools,
            toolChoice = toolChoice,
            responseFormat = responseFormat,
            thinking = thinking,
            visualTokenBudget = visualTokenBudget,
        )
    }

    fun modelsResponse(
        model: ModelEntry,
        createdSeconds: Long,
        ready: EngineState.Ready? = null,
    ): String = buildJsonObject {
        put("object", "list")
        put("data", buildJsonArray {
            add(buildJsonObject {
                put("id", model.displayName)
                put("object", "model")
                put("created", createdSeconds)
                put("owned_by", "edgedeck")
                put("capabilities", buildJsonObject {
                    put("model_input_modalities", buildJsonArray {
                        val inspection = model.inspection
                        if (inspection?.textInput == true) add(JsonPrimitive("text"))
                        if (inspection?.visionInput == true) add(JsonPrimitive("image"))
                        if (inspection?.audioInput == true) add(JsonPrimitive("audio"))
                        if (inspection?.videoInput == true) add(JsonPrimitive("video"))
                    })
                    put("api_input_modalities", buildJsonArray {
                        if (model.inspection?.textInput == true) add(JsonPrimitive("text"))
                        if (ready?.visionBackend != null) add(JsonPrimitive("image"))
                        if (ready?.audioBackend != null) add(JsonPrimitive("audio"))
                    })
                    put("model_supports_tool_calling", model.inspection?.supportsFunctionCalling?.let(::JsonPrimitive) ?: JsonNull)
                    put("model_supports_thinking", model.inspection?.supportsThinking?.let(::JsonPrimitive) ?: JsonNull)
                    put("model_supports_speculative_decoding", model.inspection?.supportsSpeculativeDecoding?.let(::JsonPrimitive) ?: JsonNull)
                    put("max_vision_token_budget", model.inspection?.maxVisionTokenBudget?.let(::JsonPrimitive) ?: JsonNull)
                    put("api_supports_visual_token_budget", model.inspection?.maxVisionTokenBudget != null)
                    put("api_supports_tool_calls", model.inspection?.supportsFunctionCalling == true)
                    put("api_supports_json_schema", true)
                    put("api_supports_thinking_config", model.inspection?.supportsThinking == true)
                    put("api_supports_speculative_decoding", false)
                    put("api_supports_video_input", false)
                    put("api_supports_audio_output", false)
                })
            })
        })
    }.toString()

    fun completionResponse(
        id: String,
        createdSeconds: Long,
        model: String,
        text: String,
        stats: GenerationStats?,
        toolCalls: List<ChatToolCall> = emptyList(),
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
                    put("content", if (toolCalls.isNotEmpty() && text.isEmpty()) JsonNull else JsonPrimitive(text))
                    if (toolCalls.isNotEmpty()) put("tool_calls", toolCallsJson(toolCalls))
                })
                put("finish_reason", if (toolCalls.isNotEmpty()) "tool_calls" else "stop")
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
        toolCalls: List<ChatToolCall> = emptyList(),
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
                    if (toolCalls.isNotEmpty()) put("tool_calls", streamToolCallsJson(toolCalls))
                })
                put("finish_reason", finishReason?.let(::JsonPrimitive) ?: JsonNull)
            })
        })
    }.toString()

    /** Verifies that runtime output respects the declared function set and an enforceable tool choice. */
    fun toolCallOutputProblem(
        tools: List<ToolDefinition>,
        choice: ChatToolChoice?,
        toolCalls: List<ChatToolCall>,
    ): String? {
        if (toolCalls.size > MAX_TOOL_CALLS_PER_MESSAGE) {
            return "The model returned more than $MAX_TOOL_CALLS_PER_MESSAGE tool calls in one assistant message."
        }
        val declaredNames = tools.map { it.name }.toSet()
        toolCalls.firstOrNull { it.name !in declaredNames }?.let {
            return "The model returned undeclared function '${it.name}'."
        }
        return when (choice?.mode) {
            null, ToolChoiceMode.AUTO -> null
            ToolChoiceMode.NONE -> if (toolCalls.isEmpty()) null else "The model returned a tool call despite tool_choice 'none'."
            ToolChoiceMode.REQUIRED -> if (toolCalls.isNotEmpty()) null else "The model returned no tool call despite tool_choice 'required'."
            ToolChoiceMode.FUNCTION -> {
                if (toolCalls.isNotEmpty() && toolCalls.all { it.name == choice?.functionName }) null
                else "The model did not return only the forced function '${choice?.functionName}'."
            }
        }
    }

    fun errorResponse(message: String, type: String = "invalid_request_error", code: String? = null): String =
        buildJsonObject {
            put("error", buildJsonObject {
                put("message", message)
                put("type", type)
                if (code != null) put("code", code)
            })
        }.toString()

    private data class ParsedContent(val text: String, val media: List<ParsedMedia> = emptyList())

    private class MediaCounter {
        var totalBytes: Long = 0
        var itemCount: Int = 0

        fun add(media: ParsedMedia) {
            totalBytes += media.bytes.size
            itemCount++
            if (itemCount > MAX_MEDIA_ITEMS) {
                throw OpenAiApiFailure(413, "A request may contain at most $MAX_MEDIA_ITEMS media parts.", "too_many_media_parts")
            }
            if (totalBytes > MAX_MEDIA_BYTES) {
                throw OpenAiApiFailure(
                    413,
                    "Decoded image/audio data exceeds the ${MAX_MEDIA_BYTES}-byte per-request limit.",
                    "media_too_large",
                )
            }
        }
    }

    private fun parseContent(element: JsonElement, allowMedia: Boolean, mediaCounter: MediaCounter): ParsedContent {
        if (element is JsonPrimitive && element.isString) return ParsedContent(element.content)
        val parts = element as? JsonArray
            ?: throw OpenAiApiFailure(400, "Message content must be a string or an array of supported content objects.", "unsupported_content")
        if (parts.size > MAX_CONTENT_PARTS) {
            throw OpenAiApiFailure(413, "A message may contain at most $MAX_CONTENT_PARTS content parts.", "too_many_content_parts")
        }
        val text = StringBuilder()
        val media = mutableListOf<ParsedMedia>()
        for (partElement in parts) {
            val part = partElement as? JsonObject
                ?: throw OpenAiApiFailure(400, "Every content-array part must be an object.", "unsupported_content")
            when (stringField(part, "type")) {
                "text" -> text.append(
                    stringField(part, "text")
                        ?: throw OpenAiApiFailure(400, "Text content parts need a string 'text'.", "unsupported_content"),
                )
                "image_url" -> {
                    if (!allowMedia) throw OpenAiApiFailure(400, "Only user messages may contain images.", "unsupported_content")
                    val imageUrl = part["image_url"]
                    val urlAndDetail = when (imageUrl) {
                        is JsonPrimitive -> (imageUrl.takeIf { it.isString }?.content
                            ?: throw OpenAiApiFailure(400, "'image_url' must be a data URL string or object.", "invalid_image_url")) to null
                        is JsonObject -> {
                            val detailElement = imageUrl["detail"]
                            val detail = when {
                                detailElement == null -> null
                                detailElement is JsonPrimitive && detailElement.isString -> detailElement.content
                                else -> throw OpenAiApiFailure(400, "'image_url.detail' must be a string.", "invalid_image_detail")
                            }
                            if (detail != null && detail.lowercase() !in setOf("auto", "low", "high")) {
                                throw OpenAiApiFailure(400, "'image_url.detail' must be auto, low, or high.", "invalid_image_detail")
                            }
                            (stringField(imageUrl, "url")
                                ?: throw OpenAiApiFailure(400, "'image_url.url' is required.", "invalid_image_url")) to detail
                        }
                        else -> throw OpenAiApiFailure(400, "'image_url' must be a data URL string or object.", "invalid_image_url")
                    }
                    val decoded = decodeDataUrl(urlAndDetail.first, expectedKind = AttachmentKind.IMAGE)
                    validateImage(decoded.first, decoded.second)
                    val detailBudget = when (urlAndDetail.second?.lowercase()) {
                        "low" -> 70
                        "high" -> 1_120
                        else -> null
                    }
                    val parsed = ParsedMedia(AttachmentKind.IMAGE, decoded.first, decoded.second, detailBudget)
                    mediaCounter.add(parsed)
                    media += parsed
                }
                "input_audio" -> {
                    if (!allowMedia) throw OpenAiApiFailure(400, "Only user messages may contain audio.", "unsupported_content")
                    val audio = part["input_audio"] as? JsonObject
                        ?: throw OpenAiApiFailure(400, "'input_audio' must be an object.", "invalid_audio")
                    val format = stringField(audio, "format")?.lowercase()
                        ?: throw OpenAiApiFailure(400, "'input_audio.format' must be specified (supported: wav).", "invalid_audio")
                    if (format != "wav") {
                        throw OpenAiApiFailure(400, "This model runtime accepts WAV audio input only; got '$format'.", "unsupported_audio_format")
                    }
                    val data = stringField(audio, "data")
                        ?: throw OpenAiApiFailure(400, "'input_audio.data' must be a base64 string.", "invalid_audio")
                    val (mime, bytes) = if (data.startsWith("data:", ignoreCase = true)) {
                        decodeDataUrl(data, expectedKind = AttachmentKind.AUDIO)
                    } else {
                        decodeBase64(data, "audio/wav")
                    }
                    if (AttachmentRules.normalizeMime(mime) != "audio/wav") {
                        throw OpenAiApiFailure(400, "Audio data URL MIME type must be audio/wav.", "unsupported_audio_format")
                    }
                    validateApiWav(bytes)
                    val parsed = ParsedMedia(AttachmentKind.AUDIO, "audio/wav", bytes)
                    mediaCounter.add(parsed)
                    media += parsed
                }
                "audio_url" -> {
                    if (!allowMedia) throw OpenAiApiFailure(400, "Only user messages may contain audio.", "unsupported_content")
                    val audioUrl = part["audio_url"] as? JsonObject
                        ?: throw OpenAiApiFailure(400, "'audio_url' must be an object.", "invalid_audio")
                    val url = stringField(audioUrl, "url")
                        ?: throw OpenAiApiFailure(400, "'audio_url.url' is required.", "invalid_audio")
                    val (mime, bytes) = decodeDataUrl(url, expectedKind = AttachmentKind.AUDIO)
                    if (AttachmentRules.normalizeMime(mime) != "audio/wav") {
                        throw OpenAiApiFailure(400, "Audio data URL MIME type must be audio/wav.", "unsupported_audio_format")
                    }
                    validateApiWav(bytes)
                    val parsed = ParsedMedia(AttachmentKind.AUDIO, "audio/wav", bytes)
                    mediaCounter.add(parsed)
                    media += parsed
                }
                else -> throw OpenAiApiFailure(
                    400,
                    "Unsupported content part type '${stringField(part, "type")}'. Supported: text, image_url, input_audio.",
                    "unsupported_content",
                )
            }
        }
        return ParsedContent(text.toString(), media)
    }

    private fun parseTools(root: JsonObject): List<ToolDefinition> {
        val element = root["tools"] ?: return emptyList()
        if (element == JsonNull) return emptyList()
        val array = element as? JsonArray
            ?: throw OpenAiApiFailure(400, "'tools' must be an array.", "invalid_tools")
        if (array.size > MAX_TOOLS) {
            throw OpenAiApiFailure(413, "A request may define at most $MAX_TOOLS tools.", "too_many_tools")
        }
        val definitions = array.map { entry ->
            val tool = entry as? JsonObject
                ?: throw OpenAiApiFailure(400, "Every tool definition must be an object.", "invalid_tools")
            if (stringField(tool, "type") != "function") {
                throw OpenAiApiFailure(400, "Only function tools are supported.", "unsupported_tool_type")
            }
            val function = tool["function"] as? JsonObject
                ?: throw OpenAiApiFailure(400, "Function tools need a 'function' object.", "invalid_tools")
            val name = stringField(function, "name")?.takeIf { TOOL_NAME.matches(it) }
                ?: throw OpenAiApiFailure(400, "Tool function names must be 1-64 letters, digits, underscores, or hyphens.", "invalid_tool_name")
            val description = stringField(function, "description")
            val parameters = function["parameters"] ?: buildJsonObject { put("type", "object") }
            if (parameters !is JsonObject) {
                throw OpenAiApiFailure(400, "Function 'parameters' must be a JSON Schema object.", "invalid_tool_schema")
            }
            val schemaType = stringField(parameters, "type")
            if (schemaType != null && schemaType != "object") {
                throw OpenAiApiFailure(400, "Function 'parameters.type' must be 'object'.", "invalid_tool_schema")
            }
            val strict = booleanField(function, "strict")
            if (strict == true) {
                throw OpenAiApiFailure(
                    400,
                    "OpenAI strict tool mode is not exposed by this LiteRT-LM adapter; omit 'strict' or set it to false.",
                    "unsupported_strict_tool_mode",
                )
            }
            ToolDefinition(name, description, parameters.toString())
        }
        if (definitions.map { it.name }.distinct().size != definitions.size) {
            throw OpenAiApiFailure(400, "Tool function names must be unique.", "duplicate_tool_name")
        }
        return definitions
    }

    private fun parseToolChoice(root: JsonObject, tools: List<ToolDefinition>): ChatToolChoice? {
        val element = root["tool_choice"] ?: return null
        if (element == JsonNull) return null
        val choice = when (element) {
            is JsonPrimitive -> when (element.content.lowercase()) {
                "auto" -> ChatToolChoice(ToolChoiceMode.AUTO)
                "none" -> ChatToolChoice(ToolChoiceMode.NONE)
                "required" -> ChatToolChoice(ToolChoiceMode.REQUIRED)
                else -> throw OpenAiApiFailure(400, "'tool_choice' must be auto, none, required, or a function choice object.", "invalid_tool_choice")
            }
            is JsonObject -> {
                if (stringField(element, "type") != "function") {
                    throw OpenAiApiFailure(400, "Function tool choice objects must have 'type': 'function'.", "invalid_tool_choice")
                }
                val function = element["function"] as? JsonObject
                    ?: throw OpenAiApiFailure(400, "Function tool choice needs a 'function' object.", "invalid_tool_choice")
                val name = stringField(function, "name")?.takeIf { it.isNotBlank() }
                    ?: throw OpenAiApiFailure(400, "Forced function choice needs a function name.", "invalid_tool_choice")
                ChatToolChoice(ToolChoiceMode.FUNCTION, name)
            }
            else -> throw OpenAiApiFailure(400, "'tool_choice' must be a string or function choice object.", "invalid_tool_choice")
        }
        if (choice.mode in setOf(ToolChoiceMode.REQUIRED, ToolChoiceMode.FUNCTION) && tools.isEmpty()) {
            throw OpenAiApiFailure(400, "'tool_choice' requires at least one function in 'tools'.", "invalid_tool_choice")
        }
        if (choice.mode == ToolChoiceMode.FUNCTION && tools.none { it.name == choice.functionName }) {
            throw OpenAiApiFailure(400, "Forced tool '${choice.functionName}' is not in the 'tools' list.", "invalid_tool_choice")
        }
        return choice
    }

    private fun parseMessageToolCalls(message: JsonObject): List<ChatToolCall> {
        val element = message["tool_calls"] ?: return emptyList()
        val array = element as? JsonArray
            ?: throw OpenAiApiFailure(400, "Assistant 'tool_calls' must be an array.", "invalid_tool_calls")
        if (array.size > MAX_TOOL_CALLS_PER_MESSAGE) {
            throw OpenAiApiFailure(413, "An assistant message may contain at most $MAX_TOOL_CALLS_PER_MESSAGE tool calls.", "too_many_tool_calls")
        }
        return array.map { entry ->
            val call = entry as? JsonObject
                ?: throw OpenAiApiFailure(400, "Every assistant tool call must be an object.", "invalid_tool_calls")
            val id = stringField(call, "id")?.takeIf { it.isNotBlank() }
                ?: throw OpenAiApiFailure(400, "Every assistant tool call needs a string 'id'.", "invalid_tool_calls")
            if (stringField(call, "type") != "function") {
                throw OpenAiApiFailure(400, "Only function tool calls are supported.", "invalid_tool_calls")
            }
            val function = call["function"] as? JsonObject
                ?: throw OpenAiApiFailure(400, "Assistant tool calls need a 'function' object.", "invalid_tool_calls")
            val name = stringField(function, "name")?.takeIf { TOOL_NAME.matches(it) }
                ?: throw OpenAiApiFailure(400, "Assistant tool calls need a valid function name.", "invalid_tool_calls")
            val argumentElement = function["arguments"]
                ?: throw OpenAiApiFailure(400, "Assistant tool calls need 'function.arguments'.", "invalid_tool_calls")
            val arguments = when (argumentElement) {
                is JsonPrimitive -> if (argumentElement.isString) {
                    try { Json.parseToJsonElement(argumentElement.content) }
                    catch (_: Throwable) { throw OpenAiApiFailure(400, "Tool arguments must be a JSON object string.", "invalid_tool_arguments") }
                } else argumentElement
                else -> argumentElement
            }
            if (arguments !is JsonObject) {
                throw OpenAiApiFailure(400, "Tool arguments must be a JSON object.", "invalid_tool_arguments")
            }
            ChatToolCall(id, name, arguments.toString())
        }
    }

    private fun parseResponseFormat(root: JsonObject): StructuredOutputFormat? {
        val element = root["response_format"] ?: return null
        if (element == JsonNull) return null
        val format = element as? JsonObject
            ?: throw OpenAiApiFailure(400, "'response_format' must be an object.", "invalid_response_format")
        return when (stringField(format, "type")) {
            "json_object" -> StructuredOutputFormat("json_object", """{"type":"object"}""")
            "json_schema" -> {
                val spec = format["json_schema"] as? JsonObject
                    ?: throw OpenAiApiFailure(400, "'response_format.json_schema' must be an object.", "invalid_response_format")
                val name = stringField(spec, "name")?.takeIf { it.isNotBlank() }
                    ?: throw OpenAiApiFailure(400, "'response_format.json_schema.name' is required.", "invalid_response_format")
                val schema = spec["schema"] as? JsonObject
                    ?: throw OpenAiApiFailure(400, "'response_format.json_schema.schema' must be a JSON Schema object.", "invalid_response_format")
                booleanField(spec, "strict") // Validate the OpenAI field; LiteRT-LM receives the schema, not a separate strict flag.
                StructuredOutputFormat("json_schema:$name", schema.toString())
            }
            else -> throw OpenAiApiFailure(400, "Supported response_format types are json_object and json_schema.", "unsupported_response_format")
        }
    }

    private fun parseThinking(root: JsonObject): ThinkingOptions? {
        val element = root["thinking_config"] ?: return null
        if (element == JsonNull) return null
        val config = element as? JsonObject
            ?: throw OpenAiApiFailure(400, "'thinking_config' must be an object.", "invalid_thinking_config")
        val enabled = booleanField(config, "enable_thinking") ?: true
        val budget = intField(config, "thinking_token_budget")
        if (budget != null && (budget !in -1..MAX_OUTPUT_TOKENS || budget == 0)) {
            throw OpenAiApiFailure(400, "'thinking_token_budget' must be -1 or between 1 and $MAX_OUTPUT_TOKENS.", "invalid_thinking_config")
        }
        return ThinkingOptions(enabled, budget)
    }

    private fun decodeDataUrl(url: String, expectedKind: AttachmentKind): Pair<String, ByteArray> {
        if (!url.startsWith("data:", ignoreCase = true)) {
            throw OpenAiApiFailure(
                400,
                "Only inline data: URLs are accepted for local image/audio input; remote URLs are not fetched.",
                if (expectedKind == AttachmentKind.IMAGE) "unsupported_image_url" else "unsupported_audio_url",
            )
        }
        val comma = url.indexOf(',')
        if (comma <= 5) throw OpenAiApiFailure(400, "Malformed data URL.", "invalid_media_data")
        val metadata = url.substring(5, comma).split(';')
        val mime = AttachmentRules.normalizeMime(metadata.firstOrNull().orEmpty())
        if (!metadata.drop(1).any { it.equals("base64", ignoreCase = true) }) {
            throw OpenAiApiFailure(400, "Media data URLs must use base64 encoding.", "invalid_media_data")
        }
        val expected = when (expectedKind) {
            AttachmentKind.IMAGE -> AttachmentRules.IMAGE_MIME_TYPES
            AttachmentKind.AUDIO -> AttachmentRules.AUDIO_MIME_TYPES
        }
        if (mime !in expected) {
            throw OpenAiApiFailure(400, "Unsupported $expectedKind MIME type '$mime'.", "unsupported_media_type")
        }
        return decodeBase64(url.substring(comma + 1), mime)
    }

    private fun decodeBase64(data: String, mime: String): Pair<String, ByteArray> {
        val bytes = try {
            Base64.getDecoder().decode(data)
        } catch (_: IllegalArgumentException) {
            throw OpenAiApiFailure(400, "Media content must be valid base64.", "invalid_media_data")
        }
        if (bytes.isEmpty()) throw OpenAiApiFailure(400, "Media content must not be empty.", "invalid_media_data")
        if (bytes.size > MAX_MEDIA_BYTES) {
            throw OpenAiApiFailure(413, "One media part exceeds the ${MAX_MEDIA_BYTES}-byte limit.", "media_too_large")
        }
        return mime to bytes
    }

    private fun validateApiWav(bytes: ByteArray) {
        WavFormat.validatePcm16Mono(bytes)?.let { reason ->
            throw OpenAiApiFailure(400, "Invalid audio/wav input: $reason", "invalid_audio")
        }
        val header = (WavFormat.parse(bytes) as? WavFormat.ParseResult.Ok)?.header
            ?: throw OpenAiApiFailure(400, "Invalid audio/wav input: missing or malformed data chunk.", "invalid_audio")
        if (header.dataOffset + header.dataSize > bytes.size.toLong()) {
            throw OpenAiApiFailure(400, "Invalid audio/wav input: data chunk is truncated.", "invalid_audio")
        }
        if (header.dataSize % header.blockAlign.toLong() != 0L) {
            throw OpenAiApiFailure(400, "Invalid audio/wav input: PCM data is not frame-aligned.", "invalid_audio")
        }
    }

    private fun validateImage(mime: String, bytes: ByteArray) {
        val matches = when (mime) {
            "image/jpeg" -> bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
            "image/png" -> bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
            )
            "image/webp" -> bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
            else -> false
        }
        if (!matches) throw OpenAiApiFailure(400, "Image bytes do not match the declared MIME type '$mime'.", "invalid_image_data")
    }

    private fun toolCallsJson(toolCalls: List<ChatToolCall>): JsonArray = buildJsonArray {
        toolCalls.forEach { call ->
            add(buildJsonObject {
                put("id", call.id)
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", call.name)
                    put("arguments", call.argumentsJson)
                })
            })
        }
    }

    private fun streamToolCallsJson(toolCalls: List<ChatToolCall>): JsonArray = buildJsonArray {
        toolCalls.forEachIndexed { index, call ->
            add(buildJsonObject {
                put("index", index)
                put("id", call.id)
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", call.name)
                    put("arguments", call.argumentsJson)
                })
            })
        }
    }

    private fun rejectUnsupportedOptions(root: JsonObject) {
        if (root["functions"] != null && root["functions"] != JsonNull) {
            throw OpenAiApiFailure(400, "Legacy 'functions' is not supported; send OpenAI 'tools' instead.", "unsupported_functions")
        }
        if (root["function_call"] != null && root["function_call"] != JsonNull) {
            throw OpenAiApiFailure(400, "Legacy 'function_call' is not supported; send OpenAI 'tool_choice' instead.", "unsupported_function_call")
        }
        if (booleanField(root, "logprobs") == true) {
            throw OpenAiApiFailure(400, "Log probabilities are not supported.", "unsupported_logprobs")
        }
        if (booleanField(root, "parallel_tool_calls") == false) {
            throw OpenAiApiFailure(400, "Disabling parallel tool calls is not supported; the model controls how many calls it returns.", "unsupported_parallel_tool_calls")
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

    private val TOOL_NAME = Regex("[A-Za-z0-9_-]{1,64}")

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
