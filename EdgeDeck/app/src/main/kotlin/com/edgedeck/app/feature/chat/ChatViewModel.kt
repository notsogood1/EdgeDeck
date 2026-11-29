package com.edgedeck.app.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.edgedeck.app.session.SessionController
import com.edgedeck.data.attachments.AUDIO_SAMPLE_RATE_HZ
import com.edgedeck.data.attachments.AttachmentStore
import com.edgedeck.data.attachments.pcmDurationMs
import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.CompatibilityChecker
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.ConversationRepository
import com.edgedeck.domain.DeviceProbe
import com.edgedeck.domain.DeviceProfile
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.ModelSettings
import com.edgedeck.domain.ModelSettingsRepository
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.SettingsRepository
import com.edgedeck.domain.effectiveBackend
import com.edgedeck.domain.effectiveParams
import com.edgedeck.domain.effectiveSystemPrompt
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The MODEL message being streamed; shown live and persisted only when the generation ends. */
data class StreamingMessage(
    val conversationId: String,
    val messageId: String,
    val text: String,
    val startedAtEpochMs: Long,
)

sealed interface ChatEvent {
    data class OpenConversation(val id: String) : ChatEvent
    data class Message(val text: String) : ChatEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val conversations: ConversationRepository,
    private val library: ModelLibraryRepository,
    private val settingsRepository: SettingsRepository,
    private val perfLog: PerformanceLogRepository,
    private val engine: InferenceEngine,
    private val session: SessionController,
    private val modelSettingsRepository: ModelSettingsRepository,
    private val checker: CompatibilityChecker,
    private val deviceProbe: DeviceProbe,
    private val attachmentStore: AttachmentStore,
    /** Where generations run; the app passes an application-scoped host so they outlive this ViewModel. */
    private val host: com.edgedeck.app.work.GenerationHost = com.edgedeck.app.work.GenerationHost(),
) : ViewModel() {

    private val runScope: kotlinx.coroutines.CoroutineScope get() = host.scope ?: viewModelScope

    internal var clock: () -> Long = { System.currentTimeMillis() }
    internal var newId: () -> String = { UUID.randomUUID().toString() }
    /** After InferenceEngine.stop(), how long to wait for the runtime's Stopped event before cancelling. */
    internal var stopGraceMs: Long = 5_000L

    private val selectedId = MutableStateFlow<String?>(null)
    private val _resolved = MutableStateFlow(false)
    /** False until the initial conversation (explicit or most recent) has been resolved. */
    val resolved: StateFlow<Boolean> = _resolved.asStateFlow()

    val engineState: StateFlow<EngineState> = session.engineState

    val backendStatus: StateFlow<List<BackendStatus>> = session.backendStatus

    val settings: StateFlow<AppSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** null until the library has emitted once. */
    val models: StateFlow<List<ModelEntry>?> =
        library.models.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val conversationList: StateFlow<List<ConversationSummary>> =
        combine(conversations.conversations, library.models) { list, lib -> summarize(list, lib) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val current: StateFlow<Conversation?> = selectedId
        .flatMapLatest { id -> if (id == null) flowOf(null) else conversations.observe(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val selectedConversationId: StateFlow<String?> = selectedId.asStateFlow()

    private val _streaming = host.streaming
    val streaming: StateFlow<StreamingMessage?> = _streaming.asStateFlow()

    private val _generating = host.generating
    val generating: StateFlow<Boolean> = _generating.asStateFlow()

    private val _loadInFlight = MutableStateFlow(false)
    val loadInFlight: StateFlow<Boolean> = _loadInFlight.asStateFlow()

    private val _events = Channel<ChatEvent>(Channel.BUFFERED)
    val events: Flow<ChatEvent> = _events.receiveAsFlow()

    /** Per-model overrides (remembered backend, model default params / system prompt). */
    val modelSettings: StateFlow<Map<String, ModelSettings>> =
        modelSettingsRepository.all.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val deviceProfile: Result<DeviceProfile> by lazy { runCatching { deviceProbe.profile() } }

    /** Compatibility of each library model with this device (for the switcher's verdicts). */
    private val compatibility: StateFlow<Map<String, ModelCompatibility>> = library.models
        .map { list -> list.associate { it.id to evaluate(it) } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Rows of the model quick switcher. */
    val switcherRows: StateFlow<List<SwitcherRow>> = combine(
        library.models, compatibility, modelSettings, settingsRepository.settings,
        combine(engine.state, current) { e, c -> e to c?.modelId },
    ) { models, compat, perModel, global, (engineState, chatModelId) ->
        buildSwitcherRows(models, compat, perModel, global.preferredBackend, engineState, chatModelId)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _switch = MutableStateFlow<SwitchUi>(SwitchUi.Idle)
    val switchUi: StateFlow<SwitchUi> = _switch.asStateFlow()

    // ---- Attachments --------------------------------------------------------------------

    /** Image / audio support of the loaded model (null when nothing is loaded). */
    val attachmentSupport: StateFlow<AttachmentSupport?> =
        combine(engine.state, library.models) { state, lib -> resolveAttachmentSupport(state, lib) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Unsent attachments per conversation id. */
    private val pendingByConversation = MutableStateFlow<Map<String, List<Attachment>>>(emptyMap())

    /** Unsent attachments of the selected conversation. */
    val pendingAttachments: StateFlow<List<Attachment>> =
        combine(selectedId, pendingByConversation) { id, map -> id?.let { map[it] }.orEmpty() }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val importsInFlight = MutableStateFlow(0)
    val importing: StateFlow<Boolean> = importsInFlight
        .map { it > 0 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _recording = MutableStateFlow<RecordingUi>(RecordingUi.Idle)
    val recording: StateFlow<RecordingUi> = _recording.asStateFlow()

    internal var recorderFactory: () -> PcmRecorder = { AudioRecordPcmRecorder() }
    internal var recordingDispatcher: CoroutineDispatcher = Dispatchers.IO
    private var recordingJob: Job? = null
    private var recordingStop = AtomicBoolean(false)

    private val maxImages: Int get() = (settings.value ?: AppSettings()).maxNumImages.coerceIn(MaxImagesRange)

    /** Shows [text] in the snackbar (used by the screen for permission / picker outcomes). */
    fun notify(text: String) {
        _events.trySend(ChatEvent.Message(text))
    }

    /** Imports images picked with the photo picker (content:// uri strings) into the selected chat's pending list. */
    fun addImages(uris: List<String>) {
        val id = selectedId.value ?: return
        val max = maxImages
        val (take, dropped) = limitToSlots(uris, remainingImageSlots(pendingFor(id), max))
        if (dropped > 0) notify(maxImagesMessage(max, dropped))
        if (take.isEmpty()) return
        importAttachments(id, take.map { uri -> suspend { attachmentStore.importImage(uri) } })
    }

    /** Imports a photo the camera wrote to [file] (the file is deleted afterwards). */
    fun addCameraCapture(file: File) {
        val id = selectedId.value ?: run { file.delete(); return }
        if (remainingImageSlots(pendingFor(id), maxImages) == 0) {
            file.delete()
            notify(maxImagesMessage(maxImages, 1))
            return
        }
        importAttachments(id, listOf(suspend { attachmentStore.importCameraCapture(file) }))
    }

    /** Removes an unsent attachment and deletes its file. */
    fun removePending(attachment: Attachment) {
        val id = selectedId.value ?: return
        pendingByConversation.update { map -> map + (id to map[id].orEmpty().filterNot { it.id == attachment.id }) }
        viewModelScope.launch { runCatching { attachmentStore.delete(attachment) } }
    }

    /** Starts recording from the microphone (RECORD_AUDIO must already be granted). Stops by itself at 30 s. */
    fun startRecording() {
        val id = selectedId.value ?: return
        if (recordingJob != null) return
        val stop = AtomicBoolean(false)
        recordingStop = stop
        _recording.value = RecordingUi.Recording(0L, 0f)
        recordingJob = viewModelScope.launch {
            try {
                val maxSamples = (MAX_RECORDING_MS * AUDIO_SAMPLE_RATE_HZ / 1000).toInt()
                val samples = withContext(recordingDispatcher) {
                    recorderFactory().record(maxSamples, shouldStop = { stop.get() }) { count, level ->
                        _recording.value = RecordingUi.Recording(pcmDurationMs(count), level)
                    }
                }
                _recording.value = RecordingUi.Saving
                if (samples.isEmpty()) {
                    notify("No audio was recorded.")
                } else {
                    val attachment = attachmentStore.saveAudio(samples, pcmDurationMs(samples.size))
                    addToPending(id, listOf(attachment))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                notify("Recording failed: ${t.message ?: t::class.java.simpleName}")
            } finally {
                _recording.value = RecordingUi.Idle
                recordingJob = null
            }
        }
    }

    /** Stops recording and keeps the clip as a pending attachment. */
    fun stopRecording() {
        recordingStop.set(true)
    }

    /** Stops recording and discards the audio. */
    fun cancelRecording() {
        recordingJob?.cancel()
    }

    private fun pendingFor(id: String): List<Attachment> = pendingByConversation.value[id].orEmpty()

    private fun importAttachments(conversationId: String, jobs: List<suspend () -> Attachment>) {
        importsInFlight.update { it + 1 }
        viewModelScope.launch {
            try {
                for (job in jobs) {
                    try {
                        addToPending(conversationId, listOf(job()))
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        notify("Could not add the image: ${t.message ?: t::class.java.simpleName}")
                    }
                }
            } finally {
                importsInFlight.update { it - 1 }
            }
        }
    }

    private suspend fun addToPending(conversationId: String, incoming: List<Attachment>) {
        var rejected: List<Attachment> = emptyList()
        pendingByConversation.update { map ->
            val result = addPending(map[conversationId].orEmpty(), incoming, maxImages)
            rejected = result.rejected
            map + (conversationId to result.pending)
        }
        if (rejected.isNotEmpty()) {
            notify(maxImagesMessage(maxImages, rejected.size))
            rejected.forEach { runCatching { attachmentStore.delete(it) } }
        }
    }

    private var generationJob: Job?
        get() = host.job
        set(value) { host.job = value }
    private var stopRequested: Boolean
        get() = host.stopRequested
        set(value) { host.stopRequested = value }

    /** Binds the screen's route argument. null => most recent conversation, or the "New chat" state. */
    fun bind(conversationId: String?) {
        if (conversationId != null) {
            selectedId.value = conversationId
            _resolved.value = true
            return
        }
        if (selectedId.value != null) {
            _resolved.value = true
            return
        }
        viewModelScope.launch {
            val latest = conversations.conversations.first().maxByOrNull { it.updatedAtEpochMs }
            if (selectedId.value == null) selectedId.value = latest?.id
            _resolved.value = true
        }
    }

    fun select(id: String) {
        selectedId.value = id
        _events.trySend(ChatEvent.OpenConversation(id))
    }

    /**
     * New conversation. Its model is the open chat's model (if still in the library), else the loaded
     * model, else the persisted selection; params and system prompt are that model's defaults.
     */
    fun newChat() {
        viewModelScope.launch {
            val libraryIds = library.models.first().map { it.id }.toSet()
            val chatModel = current.value?.modelId?.takeIf { it in libraryIds }
            val modelId = newChatModelId(chatModel, engine.state.value, session.activeModel.first()?.id)
            createChat(modelId)
        }
    }

    private suspend fun createChat(modelId: String?): Conversation {
        val s = settingsRepository.settings.first()
        val perModel = modelId?.let { modelSettingsRepository.observe(it).first() }
        val created = conversations.create(modelId, effectiveParams(s, perModel), effectiveSystemPrompt(s, perModel))
        selectedId.value = created.id
        _events.send(ChatEvent.OpenConversation(created.id))
        return created
    }

    fun rename(id: String, title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val c = conversations.observe(id).first() ?: return@launch
            conversations.upsert(c.copy(title = trimmed))
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            if (_streaming.value?.conversationId == id) {
                generationJob?.cancel()
                generationJob?.join()
            }
            conversations.delete(id)
            val unsent = pendingFor(id)
            pendingByConversation.update { it - id }
            unsent.forEach { runCatching { attachmentStore.delete(it) } }
            if (selectedId.value == id) {
                val next = conversations.conversations.first()
                    .filter { it.id != id }
                    .maxByOrNull { it.updatedAtEpochMs }
                selectedId.value = next?.id
                if (next != null) _events.send(ChatEvent.OpenConversation(next.id))
            }
        }
    }

    /** Saves sampler params + system prompt on the conversation. The engine rebuilds the native conversation from history. */
    fun saveParams(params: GenerationParams, systemPrompt: String) {
        val id = selectedId.value ?: return
        viewModelScope.launch {
            val c = conversations.observe(id).first() ?: return@launch
            conversations.upsert(c.copy(params = params.validated(), systemPrompt = systemPrompt))
        }
    }

    /** Saves [params] / [systemPrompt] as the defaults for new chats with [modelId] (not this chat). */
    fun saveModelDefaults(modelId: String, params: GenerationParams, systemPrompt: String) {
        viewModelScope.launch {
            modelSettingsRepository.update(modelId) { it.copy(params = params.validated(), systemPrompt = systemPrompt) }
            _events.send(ChatEvent.Message("Saved as defaults for new chats with this model."))
        }
    }

    /** Drops the model's own generation defaults; new chats use the global defaults from Settings again. */
    fun resetModelDefaults(modelId: String) {
        viewModelScope.launch {
            modelSettingsRepository.update(modelId) { it.copy(params = null, systemPrompt = null) }
            _events.send(ChatEvent.Message("Model defaults reset to the global defaults."))
        }
    }

    /** Backend a plain "Load" uses for [modelId]: its remembered backend, else the global preference. */
    fun loadBackendFor(modelId: String): BackendKind? {
        val global = settings.value ?: return null
        return effectiveBackend(global, modelSettings.value[modelId])
    }

    /**
     * Explicitly loads the conversation's own model with its remembered backend (else the global
     * preference). Never switches backends on failure.
     */
    fun loadConversationModel() {
        val modelId = current.value?.modelId ?: return
        if (_loadInFlight.value) return
        _loadInFlight.value = true
        viewModelScope.launch {
            try {
                val result = session.loadModel(modelId, null)
                if (result is EngineState.Failed) {
                    _events.send(ChatEvent.Message("Load failed on ${result.backend.name}: ${result.message}"))
                }
            } finally {
                _loadInFlight.value = false
            }
        }
    }

    // ---- Model quick switcher ----------------------------------------------------------

    /**
     * Unloads the current model and loads [modelId] with exactly [backend] (or only binds the chat if
     * it is already Ready on that backend). On success the chat is bound per [target]; on failure the
     * runtime's message is shown and no other main backend is tried (on the NPU the engine may retry with
     * changed image/audio encoders, which it reports as EngineState.Ready.encoderFallback).
     */
    fun switchModel(modelId: String, backend: BackendKind?, target: SwitchTarget) {
        val row = switcherRows.value.firstOrNull { it.entry.id == modelId }
        val plan = planSwitch(row, backend, engine.state.value, _generating.value, _loadInFlight.value)
        if (plan is SwitchPlan.Blocked) {
            _events.trySend(ChatEvent.Message(plan.reason))
            return
        }
        val chosen = backend!!
        _loadInFlight.value = true
        viewModelScope.launch {
            try {
                if (plan == SwitchPlan.Reload) {
                    if (engine.state.value != EngineState.Idle) {
                        _switch.value = SwitchUi.Unloading(modelId, chosen)
                        session.unload()
                    }
                    _switch.value = SwitchUi.Loading(modelId, chosen)
                    when (val result = session.loadModel(modelId, chosen)) {
                        is EngineState.Ready -> Unit
                        is EngineState.Failed -> {
                            _switch.value = SwitchUi.Failed(modelId, result.backend, result.message)
                            return@launch
                        }
                        else -> {
                            _switch.value = SwitchUi.Failed(modelId, chosen, "The engine did not become ready (state: ${result::class.simpleName}).")
                            return@launch
                        }
                    }
                }
                val conversationId = bindAfterSwitch(modelId, target)
                _switch.value = SwitchUi.Succeeded(modelId, chosen, conversationId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _switch.value = SwitchUi.Failed(modelId, chosen, t.message ?: t::class.java.simpleName)
            } finally {
                _loadInFlight.value = false
            }
        }
    }

    /** Clears a finished switch result (when the sheet is closed or reopened). */
    fun clearSwitchResult() {
        _switch.update { if (it is SwitchUi.Succeeded || it is SwitchUi.Failed) SwitchUi.Idle else it }
    }

    private suspend fun bindAfterSwitch(modelId: String, target: SwitchTarget): String? {
        val id = selectedId.value
        val existing = id?.let { conversations.observe(it).first() }
        return if (target == SwitchTarget.THIS_CHAT && existing != null) {
            if (existing.modelId != modelId) conversations.upsert(existing.copy(modelId = modelId))
            existing.id
        } else {
            createChat(modelId).id
        }
    }

    private fun evaluate(entry: ModelEntry): ModelCompatibility {
        val profile = deviceProfile.getOrElse { e ->
            return ModelCompatibility(null, "Device probe failed: ${e.message ?: e::class.java.simpleName}")
        }
        return runCatching { checker.evaluate(entry, profile) }.fold(
            onSuccess = { ModelCompatibility(it, null) },
            onFailure = { ModelCompatibility(null, "Compatibility check failed: ${it.message ?: it::class.java.simpleName}") },
        )
    }

    /** Explicitly re-assigns this conversation to the model that is currently loaded. */
    fun useLoadedModel() {
        val ready = engine.state.value as? EngineState.Ready ?: return
        val id = selectedId.value ?: return
        if (_generating.value) return
        viewModelScope.launch {
            val c = conversations.observe(id).first() ?: return@launch
            conversations.upsert(c.copy(modelId = ready.modelId))
        }
    }

    /** Starts a generation. Returns true if accepted (the caller then clears its input). */
    fun send(text: String): Boolean {
        val conversation = current.value
        val state = engine.state.value
        val attachments = conversation?.let { pendingFor(it.id) }.orEmpty()
        val block = sendBlock(
            conversation, state, _generating.value, text,
            hasAttachments = attachments.isNotEmpty(),
            attachmentsBusy = importsInFlight.value > 0 || _recording.value != RecordingUi.Idle,
            unsupportedAttachments = unsupportedKinds(attachments, resolveAttachmentSupport(state, models.value)).isNotEmpty(),
        )
        if (block != null) return false
        val ready = state as EngineState.Ready
        // The attachments now belong to the USER message.
        pendingByConversation.update { it - conversation!!.id }
        _generating.value = true
        stopRequested = false
        host.conversationTitle = conversation!!.title
        host.stopper = { stop() }
        generationJob = runScope.launch {
            try {
                runGeneration(conversation!!, text.trim(), ready, attachments)
            } finally {
                _generating.value = false
                _streaming.value = null
                generationJob = null
            }
        }
        return true
    }

    /** Asks the runtime to stop; cancels the job if no terminal event arrives within [stopGraceMs]. */
    fun stop() {
        val job = generationJob ?: return
        stopRequested = true
        engine.stop()
        runScope.launch {
            delay(stopGraceMs)
            if (job.isActive) job.cancel()
        }
    }

    private suspend fun runGeneration(
        base: Conversation,
        text: String,
        ready: EngineState.Ready,
        attachments: List<Attachment> = emptyList(),
    ) {
        val now = clock()
        val userMessage = ChatMessage(
            id = newId(), role = ChatRole.USER, text = text, createdAtEpochMs = now, attachments = attachments,
        )
        val isFirstUserMessage = base.messages.none { it.role == ChatRole.USER }
        val title = if (text.isNotBlank()) deriveTitle(text) else attachmentTitle(attachments)
        val withUser = base.copy(
            modelId = base.modelId ?: ready.modelId,
            title = if (isFirstUserMessage) title else base.title,
            messages = base.messages + userMessage,
            updatedAtEpochMs = now,
        )
        conversations.upsert(withUser)

        val messageId = newId()
        val startedAt = clock()
        _streaming.value = StreamingMessage(base.id, messageId, "", startedAt)
        var acc = GenerationAccumulator()
        try {
            engine.generate(withUser).collect { event ->
                acc = acc.apply(event)
                val live = acc.text
                _streaming.update { it?.copy(text = live) }
            }
            acc = acc.interrupted(stoppedByUser = stopRequested, reason = null)
        } catch (ce: CancellationException) {
            acc = acc.interrupted(stoppedByUser = true, reason = null)
            withContext(NonCancellable) { finish(base.id, messageId, startedAt, acc, ready) }
            throw ce
        } catch (t: Throwable) {
            acc = acc.interrupted(stoppedByUser = false, reason = t.message ?: t::class.java.simpleName)
        }
        finish(base.id, messageId, startedAt, acc, ready)
    }

    private suspend fun finish(
        conversationId: String,
        messageId: String,
        startedAt: Long,
        acc: GenerationAccumulator,
        ready: EngineState.Ready,
    ) {
        val message = acc.toMessage(messageId, startedAt)
        try {
            // Re-read so renames/param edits made meanwhile are kept. A deleted conversation is not resurrected.
            val latest = conversations.observe(conversationId).first()
            if (latest != null && latest.messages.none { it.id == message.id }) {
                conversations.upsert(latest.copy(messages = latest.messages + message, updatedAtEpochMs = clock()))
            }
            // The saved message replaces the placeholder (same id); clear it now rather than when the job ends.
            _streaming.update { if (it?.messageId == messageId) null else it }
            val modelName = library.get(ready.modelId)?.displayName ?: ready.modelId
            generationRecord(newId(), clock(), ready.modelId, modelName, ready.backend, acc)?.let { perfLog.add(it) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            _events.trySend(ChatEvent.Message("Could not save the reply: ${t.message ?: t::class.java.simpleName}"))
        }
    }
}
