package com.edgedeck.inference

import com.edgedeck.domain.usesTunableContextAndPrecision
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.BackendStatusRules
import com.edgedeck.domain.DeviceProbe
import com.edgedeck.domain.DeviceProfile
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.ChatToolCall
import com.edgedeck.domain.ChatToolChoice
import com.edgedeck.domain.StructuredOutputFormat
import com.edgedeck.domain.ThinkingOptions
import com.edgedeck.domain.ToolChoiceMode
import com.edgedeck.domain.ToolDefinition
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.Metric
import com.edgedeck.domain.MetricSource
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.SocCatalog
import com.edgedeck.domain.SocVendor
import com.edgedeck.domain.InferenceActivity
import com.edgedeck.domain.TelemetryConfirmation
import com.edgedeck.domain.TpuTelemetry
import android.system.Os
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.ToolCall as LiteRtToolCall
import com.google.ai.edge.litertlm.ToolChoice as LiteRtToolChoice
import com.google.ai.edge.litertlm.ToolProvider
import com.google.ai.edge.litertlm.tool as liteRtTool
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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import com.edgedeck.domain.Conversation as ChatConversation

/**
 * LiteRT-LM 0.20.0 wrapper.
 *
 * - All native Engine/Conversation calls (create, initialize, createConversation, sendMessageAsync,
 *   getBenchmarkInfo, close) run on one dedicated thread and under [mutex]. The only exception is
 *   [Conversation.cancelProcess], which is the runtime's cross-thread cancel entry point.
 * - The engine is initialized with exactly the requested backend. A failure becomes
 *   [EngineState.Failed]; no other backend is ever tried.
 */
@OptIn(ExperimentalApi::class)
class LiteRtInferenceEngine(
    private val context: Context,
    private val deviceProbe: DeviceProbe,
) : InferenceEngine {

    private val nativeDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "edgedeck-litertlm").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + nativeDispatcher)
    private val mutex = Mutex()

    private val _state = MutableStateFlow<EngineState>(EngineState.Idle)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _backendStatus = MutableStateFlow(
        BackendStatusRules.compute(null, null, EngineState.Idle, emptyList(), runtimeBenchmarkEnabled = true),
    )
    override val backendStatus: StateFlow<List<BackendStatus>> = _backendStatus.asStateFlow()

    // ---- Native state: only touched on nativeDispatcher while holding mutex. ----
    private var engine: Engine? = null
    private var engineEpoch = 0L
    private var loadedModel: ModelEntry? = null
    private var loadedBackend: BackendKind? = null
    /** Vision/audio encoders the current engine was initialized with. */
    private var loadedEncoders: EncoderPlan = EncoderPlan.NONE
    private var benchmarkEnabledForEngine = false
    private var nativeConversation: Conversation? = null
    private var conversationKey: ConversationKey? = null
    /** History the native conversation is known to hold; null = unknown (forces recreation). */
    private var nativeHistory: List<HistoryTurn>? = null

    // ---- Cross-thread state. ----
    @Volatile private var activeConversation: Conversation? = null
    @Volatile private var activeSignals: Channel<NativeSignal>? = null
    @Volatile private var stopRequested = false
    @Volatile private var deviceProfile: DeviceProfile? = null
    @Volatile private var statusModel: ModelEntry? = null
    @Volatile private var statusBenchmarkEnabled = true
    private val telemetry = CopyOnWriteArrayList<TelemetryConfirmation>()
    private val activity = CopyOnWriteArrayList<InferenceActivity>()
    private val generationErrors = java.util.concurrent.ConcurrentHashMap<BackendKind, String>()
    private val tpuObservations = CopyOnWriteArrayList<TpuTelemetry>()
    /** Hook dump files for the current NPU engine, null when hooks are not armed. */
    @Volatile private var hookFiles: HookFiles? = null

    private val _tpuTelemetry = MutableStateFlow<TpuTelemetry?>(null)
    override val tpuTelemetry: StateFlow<TpuTelemetry?> = _tpuTelemetry.asStateFlow()

    init {
        scope.launch {
            deviceProfile = try { deviceProbe.profile() } catch (t: Throwable) {
                Log.w(TAG, "Device profile failed", t); null
            }
            refreshStatus()
        }
    }

    // ------------------------------------------------------------------ load / unload

    override suspend fun load(model: ModelEntry, backend: BackendKind, settings: AppSettings): EngineState {
        stop()
        return mutex.withLock {
            withContext(nativeDispatcher) {
                val previous = loadedModel
                closeNativeLocked()
                if (previous != null) readTpuDumps(previous.id)
                statusModel = model
                statusBenchmarkEnabled = settings.runtimeBenchmarkEnabled
                _state.value = EngineState.Loading(model.id, backend)
                refreshStatus()

                // Encoders follow the model's inspected modalities; their backends come from Settings.
                val encoders = EncoderPlanner.plan(model.inspection, settings)
                val result = try {
                    if (backend == BackendKind.NPU) {
                        loadNpuLocked(model, settings, encoders)
                    } else {
                        try {
                            initializeLocked(model, backend, settings, encoders)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            Log.e(TAG, "Engine init with $backend (encoders: $encoders) failed", t)
                            EngineState.Failed(model.id, backend, EncoderPlanner.failureMessage(backend, encoders, describe(t)))
                        }
                    }
                } catch (ce: CancellationException) {
                    closeNativeLocked()
                    _state.value = EngineState.Idle
                    refreshStatus()
                    throw ce
                }
                if (result is EngineState.Ready) generationErrors.remove(backend)
                _state.value = result
                refreshStatus()
                result
            }
        }
    }

    /**
     * NPU load: the text decoder always stays on the NPU. If engine creation fails, the vision/audio encoders are
     * moved to LiteRT-LM's defaults and then dropped (text only), per [NpuLoadLadder]; every failed configuration is
     * reported with the loaded engine or in the final error, together with on-device diagnostics.
     */
    private fun loadNpuLocked(model: ModelEntry, settings: AppSettings, configured: EncoderPlan): EngineState {
        val marker = NpuDiagnostics.marker()
        val failures = mutableListOf<Pair<EncoderPlan, String>>()
        for (plan in NpuLoadLadder.attempts(configured)) {
            try {
                // After a failure, raise native logging so the diagnostics capture the runtime's own messages.
                val result = initializeLocked(model, BackendKind.NPU, settings, plan, verboseNative = failures.isNotEmpty())
                if (result is EngineState.Ready && failures.isNotEmpty()) {
                    Log.w(TAG, NpuLoadLadder.recoveredNote(failures, plan))
                    return result.copy(encoderFallback = NpuLoadLadder.fallback(configured, plan, failures))
                }
                return result
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "NPU engine init (${NpuLoadLadder.label(plan)}) failed", t)
                failures += plan to describe(t)
            }
        }
        val diagnostics = try {
            NpuDiagnostics.report(currentSocVendor(), context.applicationInfo.nativeLibraryDir, marker, preparedDispatch)
        } catch (t: Throwable) {
            "Diagnostics unavailable: ${t.message}"
        }
        Log.e(TAG, diagnostics)
        return EngineState.Failed(model.id, BackendKind.NPU, NpuLoadLadder.failedMessage(failures), diagnostics)
    }

    private fun initializeLocked(
        model: ModelEntry,
        backend: BackendKind,
        settings: AppSettings,
        encoders: EncoderPlan,
        verboseNative: Boolean = false,
    ): EngineState {
        if (!File(model.filePath).isFile) {
            return EngineState.Failed(model.id, backend, "Model file not found: ${model.filePath}")
        }
        val severityName = if (verboseNative) "VERBOSE" else LogSeverityNames.normalize(settings.nativeLogSeverity)
        if (severityName == null) {
            Log.w(TAG, "Unknown native log severity '${settings.nativeLogSeverity}', leaving runtime default")
        } else {
            Engine.setNativeMinLogSeverity(LogSeverity.valueOf(severityName))
        }
        // Read by Engine.initialize() (verified in bytecode), so it must be set before it.
        ExperimentalFlags.enableBenchmark = settings.runtimeBenchmarkEnabled
        // The 0.20.0 NPU flags (enableNeonForNpuGreedySampling, useHwMaskingForNpu, useHwCacheUpdateForNpu,
        // useHwPleForNpu) are deliberately left null so the runtime uses the bundle's
        // llm_npu_executor_metadata unchanged.
        val vendor = currentSocVendor()
        configureTpuHooks(model, backend, settings, vendor)
        val anyNpu = backend == BackendKind.NPU ||
            encoders.visionBackend == BackendKind.NPU || encoders.audioBackend == BackendKind.NPU
        if (anyNpu) {
            // Only this SoC's dispatch library is visible to LiteRT (never both; see DispatchLibrarySelection).
            preparedDispatch = DispatchLibraryDir(context.filesDir, context.applicationInfo.nativeLibraryDir)
                .prepare(vendor).getOrThrow()
        }

        val cacheDir = if (settings.useRuntimeCacheDir) {
            File(context.cacheDir, "litertlm").apply { mkdirs() }.absolutePath
        } else null

        // On NPU neither the context window nor the activation precision is passed: the bundle is AOT-compiled for
        // fixed context sizes and precision, and overriding them broke NPU engine creation on a Pixel 10 (v0.4.1).
        val context = com.edgedeck.domain.ContextLimits.decide(settings.maxNumTokens, model.inspection, backend)
        context.note?.let { android.util.Log.i(TAG, it) }
        val activation = settings.activationPrecision.takeIf { backend.usesTunableContextAndPrecision() }
        encoders.note?.let { android.util.Log.i(TAG, it) }
        val config = EngineConfig(
            modelPath = model.filePath,
            backend = nativeBackend(backend, settings),
            // Null = encoder disabled (the 0.20.0 default), so text-only models are unchanged.
            visionBackend = encoders.visionBackend?.let { encoderBackend(it) },
            audioBackend = encoders.audioBackend?.let { encoderBackend(it) },
            maxNumTokens = context.maxNumTokens,
            maxNumImages = encoders.maxNumImages,
            cacheDir = cacheDir,
            activationDataType = activationType(activation),
        )
        val startNs = SystemClock.elapsedRealtimeNanos()
        val created = Engine(config)
        try {
            created.initialize()
        } catch (t: Throwable) {
            runCatching { created.close() }
            throw t
        }
        val wallMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000
        engine = created
        engineEpoch++
        loadedModel = model
        loadedBackend = backend
        loadedEncoders = encoders
        benchmarkEnabledForEngine = settings.runtimeBenchmarkEnabled
        return EngineState.Ready(
            modelId = model.id,
            backend = backend,
            loadWallMs = wallMs,
            runtimeInitSec = Metric.Unavailable(
                if (settings.runtimeBenchmarkEnabled) {
                    "LiteRT-LM reports init time only through Conversation.getBenchmarkInfo(); filled after the first completed generation if the runtime reports it."
                } else {
                    "Runtime benchmark disabled in Settings."
                },
            ),
            visionBackend = encoders.visionBackend,
            audioBackend = encoders.audioBackend,
            maxNumImages = encoders.maxNumImages,
            contextTokens = context.maxNumTokens,
            contextNote = context.note,
            encoderNote = encoders.note,
            npuDispatchLibrary = preparedDispatch?.dispatchLibrary?.takeIf { anyNpu },
            activationPrecision = activationTypeName(activation),
        )
    }

    private fun nativeBackend(kind: BackendKind, settings: AppSettings): Backend = when (kind) {
        BackendKind.CPU -> Backend.CPU(threadCount = settings.cpuThreads?.takeIf { it > 0 })
        BackendKind.GPU -> Backend.GPU()
        BackendKind.NPU -> Backend.NPU(nativeLibraryDir = npuLibraryDir())
    }

    /** EngineConfig.visionBackend / audioBackend: plain backends as in the LiteRT-LM docs. */
    private fun encoderBackend(kind: BackendKind): Backend = when (kind) {
        BackendKind.CPU -> Backend.CPU()
        BackendKind.GPU -> Backend.GPU()
        BackendKind.NPU -> Backend.NPU(nativeLibraryDir = npuLibraryDir())
    }

    /** Per-SoC dispatch directory prepared for the current load (see [DispatchLibraryDir]); set before any NPU config. */
    private var preparedDispatch: DispatchLibraryDir.Prepared? = null

    private fun npuLibraryDir(): String =
        preparedDispatch?.dir ?: error("NPU dispatch directory was not prepared")

    override suspend fun unload() {
        stop()
        mutex.withLock {
            withContext(nativeDispatcher) {
                val model = loadedModel
                closeNativeLocked()
                // Some dumps may only be flushed when the dispatch library tears down.
                if (model != null) readTpuDumps(model.id)
                hookFiles = null
                _state.value = EngineState.Idle
                refreshStatus()
            }
        }
    }

    private fun closeNativeLocked() {
        closeConversationLocked()
        engine?.let { e -> runCatching { e.close() }.onFailure { Log.w(TAG, "Engine.close failed", it) } }
        engine = null
        loadedModel = null
        loadedBackend = null
        loadedEncoders = EncoderPlan.NONE
    }

    private fun closeConversationLocked() {
        nativeConversation?.let { c -> runCatching { c.close() }.onFailure { Log.w(TAG, "Conversation.close failed", it) } }
        nativeConversation = null
        conversationKey = null
        nativeHistory = null
    }

    // ------------------------------------------------------------------ generation

    override fun generate(conversation: ChatConversation): Flow<GenerationEvent> = flow {
        mutex.withLock {
            val eng = engine
            val ready = _state.value as? EngineState.Ready
            val backend = loadedBackend
            val model = loadedModel
            if (eng == null || ready == null || backend == null || model == null) {
                emit(GenerationEvent.Error("No model is loaded.")); return@withLock
            }
            // Attachments the engine has no encoder for (or whose file is gone) fail here, never dropped.
            val request = ChatHistoryMapper.map(conversation, loadedEncoders.support)
            if (request is GenerationRequest.Invalid) {
                emit(GenerationEvent.Error(request.reason)); return@withLock
            }
            request as GenerationRequest.Valid

            val params = conversation.params.validated()
            val key = ConversationKey(
                conversationId = conversation.id,
                params = params,
                systemPrompt = conversation.systemPrompt,
                engineEpoch = engineEpoch,
                tools = conversation.tools,
                toolChoice = conversation.toolChoice,
                responseFormat = conversation.responseFormat,
                thinking = conversation.thinking,
                visualTokenBudget = conversation.visualTokenBudget,
            )
            val previousVisualTokenBudget = ExperimentalFlags.visualTokenBudget
            conversation.visualTokenBudget?.let { ExperimentalFlags.visualTokenBudget = it }
            val conv = try {
                obtainConversationLocked(eng, key, request.priorTurns)
            } catch (ce: CancellationException) {
                ExperimentalFlags.visualTokenBudget = previousVisualTokenBudget
                throw ce
            } catch (t: Throwable) {
                ExperimentalFlags.visualTokenBudget = previousVisualTokenBudget
                Log.e(TAG, "createConversation failed", t)
                emit(GenerationEvent.Error(EncoderPlanner.conversationFailureMessage(backend, loadedEncoders, describe(t))))
                return@withLock
            }

            val signals = Channel<NativeSignal>(Channel.UNLIMITED)
            val nativeFinished = CompletableDeferred<Unit>()
            val callback = object : MessageCallback {
                override fun onMessage(message: Message) {
                    signals.trySend(NativeSignal.Chunk(textOf(message), message.toolCalls.map(::nativeToolCall)))
                }
                override fun onDone() {
                    signals.trySend(NativeSignal.Done); signals.close(); nativeFinished.complete(Unit)
                }
                override fun onError(throwable: Throwable) {
                    signals.trySend(NativeSignal.Failed(throwable)); signals.close(); nativeFinished.complete(Unit)
                }
            }

            val acc = ChunkAccumulator(ChunkAccumulator.Mode.DELTA)
            val generatedToolCalls = mutableListOf<ChatToolCall>()
            var firstTokenMs: Long? = null
            var outcome: NativeSignal? = null
            stopRequested = false
            activeSignals = signals
            activeConversation = conv
            // Native state becomes unknown until this turn finishes cleanly.
            nativeHistory = null
            val startNs = SystemClock.elapsedRealtimeNanos()
            try {
                try {
                    val nativeMessage = when (request.userTurn.role) {
                        TurnRole.USER -> Message.user(userContents(request.userText, request.userMedia))
                        TurnRole.TOOL -> {
                            val result = request.userTurn.toolResult
                                ?: throw IllegalStateException("Tool result message has no tool metadata.")
                            Message.tool(Contents.of(listOf(Content.ToolResponse(result.name, request.userText))))
                        }
                        TurnRole.MODEL -> throw IllegalStateException("A model message cannot start a generation.")
                    }
                    conv.sendMessageAsync(
                        message = nativeMessage,
                        callback = callback,
                        thinkingConfig = conversation.thinking?.let {
                            ThinkingConfig(it.enabled, it.tokenBudget ?: -1)
                        },
                        responseFormat = conversation.responseFormat?.let { ResponseFormat.json(it.schemaJson) },
                        toolChoice = nativeToolChoice(conversation.toolChoice),
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    signals.trySend(NativeSignal.Failed(t)); signals.close(); nativeFinished.complete(Unit)
                }
                if (stopRequested) runCatching { conv.cancelProcess() }

                for (signal in signals) {
                    when (signal) {
                        is NativeSignal.Chunk -> {
                            val delta = acc.accept(signal.text)
                            generatedToolCalls += signal.toolCalls
                            if (delta.isNotEmpty() || signal.toolCalls.isNotEmpty()) {
                                if (firstTokenMs == null) {
                                    firstTokenMs = elapsedMs(startNs)
                                    markActive(model, backend)
                                }
                                if (delta.isNotEmpty()) emit(GenerationEvent.Token(delta))
                            }
                        }
                        NativeSignal.Done, is NativeSignal.Failed, NativeSignal.StopTimedOut -> {
                            outcome = signal
                            break
                        }
                    }
                }
            } catch (ce: CancellationException) {
                // Collector cancelled: stop native work and give it a moment to acknowledge
                // before another call can reach this conversation.
                runCatching { conv.cancelProcess() }
                withContext(NonCancellable) {
                    if (withTimeoutOrNull(STOP_GRACE_MS) { nativeFinished.await() } == null) {
                        Log.w(TAG, "Native generation did not acknowledge cancel within $STOP_GRACE_MS ms")
                    }
                    closeConversationLocked()
                }
                throw ce
            } finally {
                ExperimentalFlags.visualTokenBudget = previousVisualTokenBudget
                activeConversation = null
                activeSignals = null
            }

            val totalMs = elapsedMs(startNs)
            when (val o = outcome) {
                NativeSignal.Done -> {
                    val runtime = if (benchmarkEnabledForEngine) readBenchmark(conv) else null
                    val tpu = if (backend == BackendKind.NPU) readTpuDumps(model.id) else null
                    val stats = StatsMapper.build(backend, firstTokenMs, totalMs, acc.chunks, runtime, tpu)
                    generationErrors.remove(backend)
                    nativeHistory = request.priorTurns +
                        request.userTurn +
                        HistoryTurn(TurnRole.MODEL, acc.text, toolCalls = generatedToolCalls.toList())
                    recordTelemetry(model, backend, ready, runtime, stats.runtimeDecodeTokPerSec)
                    emit(GenerationEvent.Completed(stats, generatedToolCalls.toList()))
                }
                is NativeSignal.Failed -> {
                    val cancelled = o.error is java.util.concurrent.CancellationException
                    if (stopRequested || cancelled) {
                        // Runtime fields are not read after a cancel: they could describe a previous turn.
                        emit(GenerationEvent.Stopped(StatsMapper.build(backend, firstTokenMs, totalMs, acc.chunks, null)))
                    } else {
                        Log.e(TAG, "Generation failed", o.error)
                        generationErrors[backend] = describe(o.error)
                        refreshStatus()
                        closeConversationLocked()
                        emit(GenerationEvent.Error(describe(o.error)))
                    }
                }
                NativeSignal.StopTimedOut -> {
                    // Native side never acknowledged the cancel; do not reuse this conversation.
                    withTimeoutOrNull(STOP_GRACE_MS) { nativeFinished.await() }
                    closeConversationLocked()
                    emit(GenerationEvent.Stopped(StatsMapper.build(backend, firstTokenMs, totalMs, acc.chunks, null)))
                }
                is NativeSignal.Chunk, null -> {
                    generationErrors[backend] = "Runtime ended the response without a completion signal."
                    refreshStatus()
                    closeConversationLocked()
                    emit(GenerationEvent.Error("Runtime ended the response without a completion signal."))
                }
            }
        }
    }.flowOn(nativeDispatcher)

    private fun obtainConversationLocked(eng: Engine, key: ConversationKey, prior: List<HistoryTurn>): Conversation {
        val existing = nativeConversation
        if (existing != null &&
            ConversationPlanner.canReuse(conversationKey, nativeHistory, key, prior)
        ) {
            return existing
        }
        closeConversationLocked()
        val config = ConversationConfig(
            systemInstruction = key.systemPrompt.takeIf { it.isNotBlank() }?.let { Contents.of(it) },
            initialMessages = prior.map { turn ->
                when (turn.role) {
                    TurnRole.USER -> Message.user(userContents(turn.text, turn.media))
                    TurnRole.MODEL -> Message.model(
                        contents = if (turn.text.isEmpty()) Contents.of(emptyList<Content>()) else Contents.of(turn.text),
                        toolCalls = turn.toolCalls.map(::nativeToolCall),
                    )
                    TurnRole.TOOL -> {
                        val result = turn.toolResult
                            ?: throw IllegalArgumentException("A prior TOOL message has no tool-result metadata.")
                        Message.tool(Contents.of(listOf(Content.ToolResponse(result.name, turn.text))))
                    }
                }
            },
            tools = key.tools.map(::toolProvider),
            samplerConfig = SamplerConfig(
                topK = key.params.topK,
                topP = key.params.topP,
                temperature = key.params.temperature,
                seed = key.params.seed,
            ),
            automaticToolCalling = false,
            maxOutputToken = key.params.maxOutputTokens,
            thinkingConfig = key.thinking?.let { ThinkingConfig(it.enabled, it.tokenBudget ?: -1) },
            enableResponseFormat = key.responseFormat != null,
        )
        val wasConstrainedDecodingEnabled = ExperimentalFlags.enableConversationConstrainedDecoding
        ExperimentalFlags.enableConversationConstrainedDecoding = key.tools.isNotEmpty() || key.responseFormat != null
        val created = try {
            eng.createConversation(config)
        } finally {
            ExperimentalFlags.enableConversationConstrainedDecoding = wasConstrainedDecodingEnabled
        }
        nativeConversation = created
        conversationKey = key
        nativeHistory = prior
        return created
    }

    /** Converts an OpenAI function schema into LiteRT-LM's manual (never auto-executed) tool provider. */
    private fun toolProvider(definition: ToolDefinition): ToolProvider {
        val schema = buildJsonObject {
            put("name", definition.name)
            definition.description?.let { put("description", it) }
            put("parameters", Json.parseToJsonElement(definition.parametersJson))
        }.toString()
        return liteRtTool(object : OpenApiTool {
            override fun getToolDescriptionJsonString(): String = schema
            override fun execute(paramsJsonString: String): String =
                throw UnsupportedOperationException("EdgeDeck returns tool calls to the API client; it never executes them.")
        })
    }

    private fun nativeToolChoice(choice: ChatToolChoice?): LiteRtToolChoice? = when (choice?.mode) {
        null -> null
        ToolChoiceMode.AUTO -> LiteRtToolChoice.Auto
        ToolChoiceMode.NONE -> LiteRtToolChoice.None
        ToolChoiceMode.REQUIRED -> LiteRtToolChoice.Required
        ToolChoiceMode.FUNCTION -> LiteRtToolChoice.ForcedFunction(
            choice.functionName ?: throw IllegalArgumentException("Forced tool choice is missing its function name."),
        )
    }

    private fun nativeToolCall(call: ChatToolCall): LiteRtToolCall {
        val arguments = Json.parseToJsonElement(call.argumentsJson).jsonObject
            .mapValues { (_, value) -> value.toNativeValue() }
        return LiteRtToolCall(call.name, arguments)
    }

    private fun nativeToolCall(call: com.google.ai.edge.litertlm.ToolCall): ChatToolCall = ChatToolCall(
        id = "call_${UUID.randomUUID()}",
        name = call.name,
        argumentsJson = buildJsonObject {
            call.arguments.forEach { (name, value) -> put(name, value.toJsonElement()) }
        }.toString(),
    )

    private fun JsonElement.toNativeValue(): Any? = when (this) {
        JsonNull -> null
        is JsonObject -> entries.associate { (key, value) -> key to value.toNativeValue() }
        is JsonArray -> map { it.toNativeValue() }
        is JsonPrimitive -> when {
            isString -> content
            booleanOrNull != null -> booleanOrNull!!
            intOrNull != null -> intOrNull!!
            longOrNull != null -> longOrNull!!
            doubleOrNull != null -> doubleOrNull!!
            else -> content
        }
    }

    private fun Any?.toJsonElement(): JsonElement = when (this) {
        null -> JsonNull
        is JsonElement -> this
        is String -> JsonPrimitive(this)
        is Number -> JsonPrimitive(this)
        is Boolean -> JsonPrimitive(this)
        is Map<*, *> -> buildJsonObject {
            for ((key, value) in this@toJsonElement) if (key is String) put(key, value.toJsonElement())
        }
        is Iterable<*> -> buildJsonArray { for (value in this@toJsonElement) add(value.toJsonElement()) }
        is Array<*> -> buildJsonArray { for (value in this@toJsonElement) add(value.toJsonElement()) }
        else -> JsonPrimitive(toString())
    }

    private fun readBenchmark(conv: Conversation): RuntimeBenchmark? = try {
        val b = conv.getBenchmarkInfo()
        RuntimeBenchmark(
            initTimeSec = b.initTimeInSecond,
            timeToFirstTokenSec = b.timeToFirstTokenInSecond,
            prefillTokens = b.lastPrefillTokenCount,
            decodeTokens = b.lastDecodeTokenCount,
            prefillTokensPerSec = b.lastPrefillTokensPerSecond,
            decodeTokensPerSec = b.lastDecodeTokensPerSecond,
            markDurationsSec = b.markDurationsInSecond,
        )
    } catch (t: Throwable) {
        Log.w(TAG, "getBenchmarkInfo failed", t)
        null
    }

    private fun recordTelemetry(
        model: ModelEntry,
        backend: BackendKind,
        ready: EngineState.Ready,
        runtime: RuntimeBenchmark?,
        decodeTps: Double?,
    ) {
        if (runtime == null) return
        if (runtime.decodeTokens > 0) {
            telemetry.removeAll { it.modelId == model.id && it.backend == backend }
            telemetry.add(TelemetryConfirmation(model.id, backend, runtime.decodeTokens, decodeTps))
        }
        val initSec = runtime.initTimeSec
        if (ready.runtimeInitSec is Metric.Unavailable && initSec.isFinite() && initSec > 0.0) {
            val current = _state.value
            if (current is EngineState.Ready && current.modelId == ready.modelId && current.backend == ready.backend) {
                _state.value = current.copy(runtimeInitSec = Metric.Measured(initSec, MetricSource.RUNTIME))
            }
        }
        refreshStatus()
    }

    override fun stop() {
        stopRequested = true
        val conv = activeConversation ?: return
        runCatching { conv.cancelProcess() }.onFailure { Log.w(TAG, "cancelProcess failed", it) }
        val signals = activeSignals ?: return
        scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            delay(STOP_GRACE_MS)
            signals.trySend(NativeSignal.StopTimedOut)
        }
    }

    // ------------------------------------------------------------------ Tensor TPU telemetry hooks

    private data class HookFiles(val config: File, val power: File, val tileTime: File)

    /**
     * Google Tensor SDK v2.2 telemetry hooks: the dispatch library reads the textproto named by
     * LITERT_VENDOR_HOOK_ARGS when it is loaded during Engine.initialize(). Armed only for NPU loads
     * with Settings.tensorTelemetryHooks; unset for every other load. A failure here only disables
     * the hooks (logged); it never changes the backend.
     */
    private fun configureTpuHooks(model: ModelEntry, backend: BackendKind, settings: AppSettings, vendor: SocVendor?) {
        hookFiles = null
        // Tensor-only: on a device known not to be Google Tensor the hooks are never armed.
        val tensorOrUnknown = vendor == null || vendor == SocVendor.GOOGLE_TENSOR
        if (backend != BackendKind.NPU || !settings.tensorTelemetryHooks || !tensorOrUnknown) {
            runCatching { Os.unsetenv(TpuHooks.ENV_VAR) }.onFailure { Log.w(TAG, "unsetenv failed", it) }
            return
        }
        try {
            val dir = File(context.filesDir, TpuHooks.DIR_NAME).apply { mkdirs() }
            val files = HookFiles(
                config = File(dir, TpuHooks.CONFIG_FILE),
                power = File(dir, TpuHooks.POWER_FILE),
                tileTime = File(dir, TpuHooks.TILE_TIME_FILE),
            )
            files.power.delete()
            files.tileTime.delete()
            files.config.writeText(TpuHooks.config(files.power.absolutePath, files.tileTime.absolutePath))
            Os.setenv(TpuHooks.ENV_VAR, files.config.absolutePath, true)
            hookFiles = files
            Log.i(TAG, "Tensor telemetry hooks armed for ${model.id}: ${files.config.absolutePath}")
        } catch (t: Throwable) {
            Log.w(TAG, "Could not arm Tensor telemetry hooks", t)
            runCatching { Os.unsetenv(TpuHooks.ENV_VAR) }
        }
    }

    /** SoC vendor from the device profile (read now if the init-time read has not finished); null if unknown. */
    private fun currentSocVendor(): SocVendor? {
        val profile = deviceProfile ?: runCatching { deviceProbe.profile() }.getOrNull()?.also { deviceProfile = it }
        return profile?.let { SocCatalog.vendorOf(it.socManufacturer, it.socModel) }
    }

    /** Reads and parses the dump files if present; records an observation only if a value parsed. */
    private fun readTpuDumps(modelId: String): TpuHookMetrics? {
        val files = hookFiles ?: return null
        val metrics = try {
            TpuHooks.parse(
                powerDump = files.power.takeIf { it.isFile }?.readText(),
                tileTimeDump = files.tileTime.takeIf { it.isFile }?.readText(),
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Reading Tensor hook dumps failed", t)
            return null
        }
        if (metrics.isEmpty) return metrics
        val observation = TpuTelemetry(modelId, metrics.tileTimeUs, metrics.energyUj, System.currentTimeMillis())
        tpuObservations.removeAll { it.modelId == modelId }
        tpuObservations.add(observation)
        _tpuTelemetry.value = observation
        refreshStatus()
        return metrics
    }

    private fun markActive(model: ModelEntry, backend: BackendKind) {
        if (activity.none { it.modelId == model.id && it.backend == backend }) {
            activity.add(InferenceActivity(model.id, backend))
            refreshStatus()
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun refreshStatus() {
        val ready = _state.value as? EngineState.Ready
        _backendStatus.value = BackendStatusRules.compute(
            device = deviceProfile,
            model = statusModel,
            engineState = _state.value,
            telemetry = telemetry.toList(),
            runtimeBenchmarkEnabled = statusBenchmarkEnabled,
            activity = activity.toList(),
            generationErrors = generationErrors.toMap(),
            tpuTelemetry = tpuObservations.toList(),
        ).map { s -> if (ready?.encoderFallback != null && s.kind == ready.backend) s.copy(encoderFallback = ready.encoderFallback) else s }
    }

    private sealed interface NativeSignal {
        data class Chunk(val text: String, val toolCalls: List<ChatToolCall> = emptyList()) : NativeSignal
        data object Done : NativeSignal
        data class Failed(val error: Throwable) : NativeSignal
        data object StopTimedOut : NativeSignal
    }

    private companion object {
        const val TAG = "EdgeDeckInference"
        const val STOP_GRACE_MS = 3_000L

        fun elapsedMs(startNs: Long): Long = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000

        /** Text first, then images, then audio (see [UserContentPlan.parts]). */
        fun userContents(text: String, media: List<TurnMedia>): Contents =
            Contents.of(
                UserContentPlan.parts(text, media).map { part ->
                    when (part) {
                        is UserPart.Text -> Content.Text(part.text)
                        is UserPart.Image -> Content.ImageFile(part.path)
                        is UserPart.Audio -> Content.AudioFile(part.path)
                    }
                },
            )

        fun textOf(message: Message): String =
            message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

        fun describe(t: Throwable): String {
            val msg = t.message?.takeIf { it.isNotBlank() }
            val cause = t.cause?.message?.takeIf { it.isNotBlank() && it != msg }
            return buildString {
                append(t.javaClass.simpleName)
                if (msg != null) append(": ").append(msg)
                if (cause != null) append(" (cause: ").append(cause).append(')')
            }
        }
    }
}


/** Normalizes the persisted setting to an ActivationDataType constant name; null/unknown = runtime default. */
internal fun activationTypeName(name: String?): String? =
    name?.trim()?.uppercase()?.takeIf { it in setOf("FLOAT32", "FLOAT16", "INT16", "INT8") }

/** Maps the persisted setting to LiteRT-LM's ActivationDataType; null/unknown = runtime default. */
internal fun activationType(name: String?): com.google.ai.edge.litertlm.ActivationDataType? =
    activationTypeName(name)?.let { com.google.ai.edge.litertlm.ActivationDataType.valueOf(it) }
