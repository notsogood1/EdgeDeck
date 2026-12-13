package com.edgedeck.app.server

import android.content.Context
import android.content.Intent
import java.net.NetworkInterface
import androidx.core.content.ContextCompat
import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.SettingsRepository
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

sealed interface ApiServerState {
    data object Stopped : ApiServerState
    data object Starting : ApiServerState
    data class Running(val port: Int, val ipv4Addresses: List<String>) : ApiServerState
    data class Failed(val message: String) : ApiServerState
}

/** Manages the manual foreground service and a bounded, single-request-at-a-time HTTP listener. */
class OpenAiApiController(
    context: Context,
    private val engine: InferenceEngine,
    private val library: ModelLibraryRepository,
    private val settings: SettingsRepository,
    private val tokenStore: ApiTokenStore,
) {
    private val appContext = context.applicationContext
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generationMutex = Mutex()
    private val _state = MutableStateFlow<ApiServerState>(ApiServerState.Stopped)
    private val _hasApiKey = MutableStateFlow(tokenStore.hasToken())
    val state: StateFlow<ApiServerState> = _state.asStateFlow()
    val hasApiKey: StateFlow<Boolean> = _hasApiKey.asStateFlow()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var activeClient: Socket? = null
    @Volatile private var listenerJob: Job? = null
    private var listenerGeneration = 0L

    /** Creates/replaces the bearer key; the caller must show this value once and then discard it. */
    fun rotateApiKey(): String {
        val token = tokenStore.createToken()
        _hasApiKey.value = true
        return token
    }

    fun requestStart() {
        if (!tokenStore.hasToken()) {
            _state.value = ApiServerState.Failed("Create an API key before starting the server.")
            return
        }
        if (engine.state.value !is EngineState.Ready) {
            _state.value = ApiServerState.Failed("Load a model in EdgeDeck before starting the API server.")
            return
        }
        if (_state.value is ApiServerState.Running || _state.value is ApiServerState.Starting) return
        _state.value = ApiServerState.Starting
        try {
            ContextCompat.startForegroundService(
                appContext,
                Intent(appContext, OpenAiApiService::class.java).setAction(OpenAiApiService.ACTION_START),
            )
        } catch (t: Throwable) {
            _state.value = ApiServerState.Failed("Android could not start the foreground API service: ${safeMessage(t)}")
        }
    }

    fun requestStop() {
        if (_state.value == ApiServerState.Stopped) return
        try {
            appContext.startService(
                Intent(appContext, OpenAiApiService::class.java).setAction(OpenAiApiService.ACTION_STOP),
            )
        } catch (t: Throwable) {
            stopListening()
            _state.value = ApiServerState.Failed("Android could not stop the API service: ${safeMessage(t)}")
        }
    }

    /** Rotating the key invalidates all previous client configurations immediately. */
    fun revokeApiKey() {
        requestStop()
        tokenStore.revoke()
        _hasApiKey.value = false
    }

    internal suspend fun startListening() = withContext(Dispatchers.IO) {
        check(tokenStore.hasToken()) { "Create an API key before starting the server." }
        val generation = synchronized(this@OpenAiApiController) {
            if (serverSocket?.isClosed == false) return@withContext
            listenerGeneration
        }
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress("0.0.0.0", PORT), 1)
        } catch (t: Throwable) {
            runCatching { socket.close() }
            throw t
        }

        val addresses = localIpv4Addresses()
        val context = currentCoroutineContext()
        try {
            context.ensureActive()
            val attached = synchronized(this@OpenAiApiController) {
                if (generation != listenerGeneration) {
                    throw CancellationException("API server start was cancelled.")
                }
                if (serverSocket?.isClosed == false) {
                    false
                } else {
                    serverSocket = socket
                    _state.value = ApiServerState.Running(PORT, addresses)
                    listenerJob = serviceScope.launch { acceptLoop(socket) }
                    true
                }
            }
            if (!attached) runCatching { socket.close() }
        } catch (ce: CancellationException) {
            runCatching { socket.close() }
            throw ce
        } catch (t: Throwable) {
            runCatching { socket.close() }
            throw t
        }
    }

    /** Called by the foreground service on stop and destruction. */
    internal fun stopListening(preserveFailure: Boolean = false) {
        val socket: ServerSocket?
        val client: Socket?
        val job: Job?
        synchronized(this) {
            listenerGeneration++
            socket = serverSocket
            serverSocket = null
            client = activeClient
            activeClient = null
            job = listenerJob
            listenerJob = null
        }
        job?.cancel()
        runCatching { client?.close() }
        runCatching { socket?.close() }
        if (!preserveFailure) _state.value = ApiServerState.Stopped
    }

    internal fun reportFailure(message: String) {
        stopListening(preserveFailure = true)
        _state.value = ApiServerState.Failed(message)
    }

    private suspend fun acceptLoop(server: ServerSocket) {
        while (currentCoroutineContext().isActive && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (failure: SocketException) {
                if (!server.isClosed) reportFailure("The API listener stopped unexpectedly: ${safeMessage(failure)}")
                break
            } catch (ce: CancellationException) {
                throw ce
            } catch (failure: IOException) {
                if (!server.isClosed) reportFailure("The API listener stopped unexpectedly: ${safeMessage(failure)}")
                break
            }
            val isCurrentListener = synchronized(this) {
                if (serverSocket !== server || server.isClosed) false
                else {
                    activeClient = client
                    true
                }
            }
            if (!isCurrentListener) {
                runCatching { client.close() }
                break
            }
            try {
                client.use { socket -> handleClient(socket) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: IOException) {
                // A client may disconnect while a response is being written. Never log request data or credentials.
            } catch (_: Throwable) {
                // Malformed requests and runtime failures are converted to protocol errors by handleClient.
            } finally {
                synchronized(this) {
                    if (activeClient === client) activeClient = null
                }
            }
        }
    }

    private suspend fun handleClient(socket: Socket) {
        socket.soTimeout = READ_TIMEOUT_MS
        socket.tcpNoDelay = true
        val writer = ResponseWriter(socket.getOutputStream())
        try {
            val request = readRequest(socket)
            route(request, writer)
        } catch (failure: HttpFailure) {
            if (!writer.started) writer.json(failure.status, OpenAiApiProtocol.errorResponse(failure.message, code = failure.code))
        } catch (failure: OpenAiApiFailure) {
            if (!writer.started) writer.json(failure.status, OpenAiApiProtocol.errorResponse(failure.message, code = failure.code))
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            if (!writer.started) {
                writer.json(500, OpenAiApiProtocol.errorResponse("The request failed inside EdgeDeck.", "server_error", "internal_error"))
            }
        }
    }

    private suspend fun route(request: HttpRequest, writer: ResponseWriter) {
        if (request.method == "OPTIONS") {
            writer.empty(204)
            return
        }
        val authorization = request.headers["authorization"].orEmpty()
        val bearer = authorization.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substringAfter(' ', "")
        if (bearer.isNullOrBlank() || !tokenStore.verify(bearer)) {
            writer.json(401, OpenAiApiProtocol.errorResponse("A valid Authorization: Bearer API key is required.", "authentication_error", "invalid_api_key"))
            return
        }

        val path = try {
            URI(request.target).rawPath
        } catch (_: Throwable) {
            throw HttpFailure(400, "Invalid request path.", "invalid_path")
        }
        when {
            path == "/v1/models" && request.method == "GET" -> listModels(writer)
            path == "/v1/chat/completions" && request.method == "POST" -> chatCompletions(request, writer)
            path == "/v1/models" || path == "/v1/chat/completions" ->
                writer.json(405, OpenAiApiProtocol.errorResponse("Method not allowed for this endpoint.", "invalid_request_error", "method_not_allowed"))
            else -> writer.json(404, OpenAiApiProtocol.errorResponse("Endpoint not found.", "invalid_request_error", "not_found"))
        }
    }

    private suspend fun listModels(writer: ResponseWriter) {
        val ready = engine.state.value as? EngineState.Ready ?: run {
            writer.json(503, OpenAiApiProtocol.errorResponse("Load a model in EdgeDeck before calling the API.", "server_error", "model_not_loaded"))
            return
        }
        val model = library.get(ready.modelId) ?: run {
            writer.json(503, OpenAiApiProtocol.errorResponse("The loaded model is no longer in the library.", "server_error", "model_unavailable"))
            return
        }
        writer.json(200, OpenAiApiProtocol.modelsResponse(model, System.currentTimeMillis() / 1_000, ready))
    }

    private suspend fun chatCompletions(request: HttpRequest, writer: ResponseWriter) {
        if (request.body.size > OpenAiApiProtocol.MAX_BODY_BYTES) {
            throw HttpFailure(413, "Request body is too large.", "request_too_large")
        }
        val appSettings = settings.settings.first()
        val defaults = appSettings.defaultParams.copy(
            maxOutputTokens = appSettings.defaultParams.maxOutputTokens?.coerceAtMost(OpenAiApiProtocol.MAX_OUTPUT_TOKENS)
                ?: OpenAiApiProtocol.DEFAULT_OUTPUT_TOKENS,
        )
        val parsed = OpenAiApiProtocol.parseChatRequest(String(request.body, StandardCharsets.UTF_8), defaults)
        val ready = engine.state.value as? EngineState.Ready ?: run {
            writer.json(503, OpenAiApiProtocol.errorResponse("Load a model in EdgeDeck before calling the API.", "server_error", "model_not_loaded"))
            return
        }
        val model = library.get(ready.modelId) ?: run {
            writer.json(503, OpenAiApiProtocol.errorResponse("The loaded model is no longer in the library.", "server_error", "model_unavailable"))
            return
        }
        if (parsed.model != "local" && parsed.model != model.id && parsed.model != model.displayName) {
            writer.json(404, OpenAiApiProtocol.errorResponse("Model '${model.displayName}' is loaded; requested model was not found.", "invalid_request_error", "model_not_found"))
            return
        }
        if (model.inspection?.modelType == "EMBEDDING") {
            writer.json(400, OpenAiApiProtocol.errorResponse("The loaded model is an embedding model; chat completions require an LLM.", "invalid_request_error", "not_chat_model"))
            return
        }
        if (model.inspection?.textInput == false) {
            writer.json(400, OpenAiApiProtocol.errorResponse("The loaded model does not report text input support.", "invalid_request_error", "unsupported_text_input"))
            return
        }
        if (parsed.imageCount > 0 && ready.visionBackend == null) {
            writer.json(400, OpenAiApiProtocol.errorResponse("This model load has no vision encoder enabled; remove image input or reload with vision enabled.", "invalid_request_error", "vision_not_enabled"))
            return
        }
        if (parsed.audioCount > 0 && ready.audioBackend == null) {
            writer.json(400, OpenAiApiProtocol.errorResponse("This model load has no audio encoder enabled; remove audio input or reload with audio enabled.", "invalid_request_error", "audio_not_enabled"))
            return
        }
        val maxImages = ready.maxNumImages ?: 0
        if (parsed.messages.any { message -> message.media.count { it.kind == AttachmentKind.IMAGE } > maxImages }) {
            writer.json(400, OpenAiApiProtocol.errorResponse("A message exceeds the loaded engine's maximum of $maxImages image(s).", "invalid_request_error", "too_many_images"))
            return
        }
        if (parsed.tools.isNotEmpty() && model.inspection?.supportsFunctionCalling != true) {
            writer.json(400, OpenAiApiProtocol.errorResponse("LiteRT-LM ModelInfo does not confirm function-calling support for this model.", "invalid_request_error", "tool_calling_not_supported"))
            return
        }
        if (parsed.thinking?.enabled == true && model.inspection?.supportsThinking != true) {
            writer.json(400, OpenAiApiProtocol.errorResponse("LiteRT-LM ModelInfo does not confirm thinking/reasoning support for this model.", "invalid_request_error", "thinking_not_supported"))
            return
        }
        if (parsed.visualTokenBudget != null) {
            if (parsed.imageCount == 0 || ready.visionBackend == null) {
                writer.json(400, OpenAiApiProtocol.errorResponse("'visual_token_budget' requires image input and an enabled vision encoder.", "invalid_request_error", "visual_budget_without_image"))
                return
            }
            val maxBudget = model.inspection?.maxVisionTokenBudget
            if (maxBudget == null) {
                writer.json(400, OpenAiApiProtocol.errorResponse("LiteRT-LM ModelInfo does not report visual-token-budget support for this model.", "invalid_request_error", "visual_budget_not_supported"))
                return
            }
            if (parsed.visualTokenBudget > maxBudget) {
                writer.json(400, OpenAiApiProtocol.errorResponse("The model's maximum vision token budget is $maxBudget.", "invalid_request_error", "visual_budget_exceeded"))
                return
            }
        }

        val now = System.currentTimeMillis()
        val tempMediaFiles = mutableListOf<File>()
        try {
            val conversation: Conversation = parsed.toConversation(
                loadedModelId = ready.modelId,
                defaultSystemPrompt = appSettings.defaultSystemPrompt,
                nowEpochMs = now,
                materializeMedia = { media -> materializeApiMedia(media, tempMediaFiles) },
            )
            val combinedPromptChars = conversation.systemPrompt.length.toLong() +
                conversation.messages.sumOf { it.text.length.toLong() }
            if (combinedPromptChars > OpenAiApiProtocol.MAX_PROMPT_CHARS) {
                writer.json(413, OpenAiApiProtocol.errorResponse(
                    "Combined system and message text exceeds the ${OpenAiApiProtocol.MAX_PROMPT_CHARS}-character limit.",
                    "prompt_too_large",
                ))
                return
            }
            val completionId = "chatcmpl-${UUID.randomUUID()}"
            val created = now / 1_000
            generationMutex.withLock {
                if (parsed.stream) {
                    streamCompletion(writer, conversation, completionId, created, model, parsed.tools, parsed.toolChoice)
                } else {
                    val result = generateCompletion(conversation)
                    OpenAiApiProtocol.toolCallOutputProblem(parsed.tools, parsed.toolChoice, result.toolCalls)?.let { problem ->
                        throw OpenAiApiFailure(502, problem, "tool_output_invalid")
                    }
                    writer.json(
                        200,
                        OpenAiApiProtocol.completionResponse(
                            completionId,
                            created,
                            model.displayName,
                            result.text,
                            result.stats,
                            result.toolCalls,
                        ),
                    )
                }
            }
        } finally {
            tempMediaFiles.forEach { file -> runCatching { file.delete() } }
        }
    }

    private fun materializeApiMedia(media: ParsedMedia, createdFiles: MutableList<File>): Attachment {
        val directory = File(appContext.cacheDir, "openai-api-media")
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw OpenAiApiFailure(500, "EdgeDeck could not create temporary media storage.", "media_staging_failed")
        }
        val extension = when (media.mimeType) {
            "image/jpeg" -> ".jpg"
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "audio/wav" -> ".wav"
            else -> throw OpenAiApiFailure(400, "Unsupported media MIME type '${media.mimeType}'.", "unsupported_media_type")
        }
        var staged: File? = null
        val file = try {
            File.createTempFile("api-", extension, directory).also {
                staged = it
                it.writeBytes(media.bytes)
            }
        } catch (_: Throwable) {
            staged?.delete()
            throw OpenAiApiFailure(500, "EdgeDeck could not stage request media.", "media_staging_failed")
        }
        createdFiles += file
        return Attachment(
            id = UUID.randomUUID().toString(),
            kind = media.kind,
            filePath = file.absolutePath,
            mimeType = media.mimeType,
            sizeBytes = media.bytes.size.toLong(),
            source = "openai-api",
        )
    }

    private suspend fun generateCompletion(conversation: Conversation): GeneratedReply {
        val text = StringBuilder()
        var stats: GenerationStats? = null
        var toolCalls = emptyList<com.edgedeck.domain.ChatToolCall>()
        var ended = false
        try {
            withTimeout(GENERATION_TIMEOUT_MS) {
                engine.generate(conversation).collect { event ->
                    when (event) {
                        is GenerationEvent.Token -> text.append(event.text)
                        is GenerationEvent.Completed -> { stats = event.stats; toolCalls = event.toolCalls; ended = true }
                        is GenerationEvent.Stopped -> { stats = event.stats; ended = true }
                        is GenerationEvent.Error -> throw OpenAiApiFailure(500, event.message, "generation_failed")
                    }
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            engine.stop()
            throw OpenAiApiFailure(504, "Generation exceeded the ten-minute server time limit.", "generation_timeout")
        }
        if (!ended) throw OpenAiApiFailure(500, "The inference engine ended without a completion event.", "generation_failed")
        return GeneratedReply(text.toString(), stats, toolCalls)
    }

    private suspend fun streamCompletion(
        writer: ResponseWriter,
        conversation: Conversation,
        id: String,
        created: Long,
        model: ModelEntry,
        tools: List<com.edgedeck.domain.ToolDefinition>,
        toolChoice: com.edgedeck.domain.ChatToolChoice?,
    ) {
        writer.beginSse()
        writer.sse(OpenAiApiProtocol.streamChunk(id, created, model.displayName, initialRole = true))
        var ended = false
        try {
            withTimeout(GENERATION_TIMEOUT_MS) {
                engine.generate(conversation).collect { event ->
                    when (event) {
                        is GenerationEvent.Token -> writer.sse(
                            OpenAiApiProtocol.streamChunk(id, created, model.displayName, text = event.text),
                        )
                        is GenerationEvent.Completed -> {
                            OpenAiApiProtocol.toolCallOutputProblem(tools, toolChoice, event.toolCalls)?.let { problem ->
                                throw OpenAiApiFailure(502, problem, "tool_output_invalid")
                            }
                            ended = true
                            writer.sse(OpenAiApiProtocol.streamChunk(
                                id,
                                created,
                                model.displayName,
                                finishReason = if (event.toolCalls.isNotEmpty()) "tool_calls" else "stop",
                                toolCalls = event.toolCalls,
                            ))
                            writer.sse("[DONE]")
                        }
                        is GenerationEvent.Stopped -> {
                            ended = true
                            writer.sse(OpenAiApiProtocol.streamChunk(id, created, model.displayName, finishReason = "stop"))
                            writer.sse("[DONE]")
                        }
                        is GenerationEvent.Error -> {
                            ended = true
                            writer.sse(OpenAiApiProtocol.errorResponse(event.message, "server_error", "generation_failed"))
                            writer.sse("[DONE]")
                        }
                    }
                }
            }
            if (!ended) {
                writer.sse(OpenAiApiProtocol.errorResponse("The inference engine ended without a completion event.", "server_error", "generation_failed"))
                writer.sse("[DONE]")
            }
        } catch (timeout: TimeoutCancellationException) {
            engine.stop()
            runCatching {
                writer.sse(OpenAiApiProtocol.errorResponse("Generation exceeded the ten-minute server time limit.", "server_error", "generation_timeout"))
                writer.sse("[DONE]")
            }
            ended = true
        } catch (failure: OpenAiApiFailure) {
            engine.stop()
            runCatching {
                writer.sse(OpenAiApiProtocol.errorResponse(failure.message, "server_error", failure.code))
                writer.sse("[DONE]")
            }
            ended = true
        } catch (ce: CancellationException) {
            engine.stop()
            throw ce
        } catch (t: Throwable) {
            engine.stop()
            runCatching {
                writer.sse(OpenAiApiProtocol.errorResponse("Generation stopped before completion.", "server_error", "generation_failed"))
                writer.sse("[DONE]")
            }
        } finally {
            if (!ended) engine.stop()
        }
    }

    private fun readRequest(socket: Socket): HttpRequest {
        val input = socket.getInputStream()
        val requestLine = readLine(input, MAX_REQUEST_LINE) ?: throw HttpFailure(400, "Empty HTTP request.", "invalid_request")
        val parts = requestLine.split(' ', limit = 3)
        if (parts.size != 3 || (!parts[2].equals("HTTP/1.1", true) && !parts[2].equals("HTTP/1.0", true))) {
            throw HttpFailure(400, "Malformed HTTP request line.", "invalid_request")
        }
        val headers = linkedMapOf<String, String>()
        var consumed = requestLine.length
        while (true) {
            val line = readLine(input, MAX_HEADER_BYTES) ?: throw HttpFailure(400, "Incomplete HTTP headers.", "invalid_headers")
            consumed += line.length + 2
            if (consumed > MAX_HEADER_BYTES) throw HttpFailure(431, "HTTP headers are too large.", "headers_too_large")
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) throw HttpFailure(400, "Malformed HTTP header.", "invalid_headers")
            val name = line.substring(0, colon).trim().lowercase(Locale.ROOT)
            val value = line.substring(colon + 1).trim()
            if (name.isEmpty() || headers.putIfAbsent(name, value) != null) {
                throw HttpFailure(400, "Duplicate or empty HTTP header.", "invalid_headers")
            }
        }
        if (headers["expect"] != null) throw HttpFailure(417, "Expect headers are not supported.", "unsupported_expectation")
        if (headers["transfer-encoding"] != null) throw HttpFailure(400, "Chunked request bodies are not supported; send Content-Length.", "unsupported_transfer_encoding")
        val rawLength = headers["content-length"]
        val length = if (rawLength == null) 0L else rawLength.toLongOrNull()
            ?: throw HttpFailure(400, "Invalid Content-Length.", "invalid_content_length")
        if (length < 0 || length > OpenAiApiProtocol.MAX_BODY_BYTES) {
            throw HttpFailure(413, "Request body exceeds the ${OpenAiApiProtocol.MAX_BODY_BYTES}-byte limit.", "request_too_large")
        }
        val body = ByteArray(length.toInt())
        var offset = 0
        while (offset < body.size) {
            val read = input.read(body, offset, body.size - offset)
            if (read < 0) throw HttpFailure(400, "Request body ended early.", "incomplete_body")
            offset += read
        }
        return HttpRequest(parts[0].uppercase(Locale.ROOT), parts[1], headers, body)
    }

    private fun readLine(input: java.io.InputStream, limit: Int): String? {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value < 0) return if (bytes.size() == 0) null else throw HttpFailure(400, "Incomplete HTTP line.", "invalid_request")
            if (value == '\n'.code) {
                val data = bytes.toByteArray()
                if (data.isEmpty() || data.last() != '\r'.code.toByte()) {
                    throw HttpFailure(400, "HTTP lines must end with CRLF.", "invalid_request")
                }
                return String(data, 0, data.size - 1, StandardCharsets.ISO_8859_1)
            }
            bytes.write(value)
            if (bytes.size() > limit) throw HttpFailure(431, "HTTP line is too large.", "headers_too_large")
        }
    }

    private fun localIpv4Addresses(): List<String> = try {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        buildList {
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress && !address.isMulticastAddress) {
                        add(address.hostAddress)
                    }
                }
            }
        }.distinct().sorted()
    } catch (_: Throwable) {
        emptyList()
    }

    private data class HttpRequest(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    private data class GeneratedReply(
        val text: String,
        val stats: GenerationStats?,
        val toolCalls: List<com.edgedeck.domain.ChatToolCall> = emptyList(),
    )

    private class HttpFailure(val status: Int, override val message: String, val code: String) : Exception(message)

    private class ResponseWriter(private val output: OutputStream) {
        var started: Boolean = false
            private set

        fun json(status: Int, body: String) {
            if (started) return
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            val headers = commonHeaders() + "Content-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n\r\n"
            output.write("HTTP/1.1 $status ${reason(status)}\r\n$headers".toByteArray(StandardCharsets.US_ASCII))
            output.write(bytes)
            output.flush()
            started = true
        }

        fun empty(status: Int) {
            if (started) return
            val headers = commonHeaders() + "Content-Length: 0\r\n\r\n"
            output.write("HTTP/1.1 $status ${reason(status)}\r\n$headers".toByteArray(StandardCharsets.US_ASCII))
            output.flush()
            started = true
        }

        fun beginSse() {
            if (started) return
            val headers = commonHeaders() + "Content-Type: text/event-stream; charset=utf-8\r\nCache-Control: no-cache\r\n\r\n"
            output.write("HTTP/1.1 200 OK\r\n$headers".toByteArray(StandardCharsets.US_ASCII))
            output.flush()
            started = true
        }

        fun sse(data: String) {
            output.write("data: $data\n\n".toByteArray(StandardCharsets.UTF_8))
            output.flush()
        }

        private fun commonHeaders(): String = buildString {
            append("Connection: close\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Cache-Control: no-store\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Authorization, Content-Type\r\n")
        }

        private fun reason(status: Int): String = when (status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            413 -> "Payload Too Large"
            417 -> "Expectation Failed"
            431 -> "Request Header Fields Too Large"
            500 -> "Internal Server Error"
            503 -> "Service Unavailable"
            504 -> "Gateway Timeout"
            else -> "Error"
        }
    }

    private fun safeMessage(error: Throwable): String = error.message?.take(180) ?: error::class.java.simpleName

    internal companion object {
        const val PORT = 8765
        private const val MAX_REQUEST_LINE = 8_192
        private const val MAX_HEADER_BYTES = 16_384
        private const val READ_TIMEOUT_MS = 15_000
        private const val GENERATION_TIMEOUT_MS = 10 * 60 * 1_000L
    }
}
