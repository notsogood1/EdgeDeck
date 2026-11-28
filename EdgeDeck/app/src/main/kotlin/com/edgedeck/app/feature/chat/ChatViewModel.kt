package com.edgedeck.app.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.edgedeck.app.session.SessionController
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.ConversationRepository
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.SettingsRepository
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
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
) : ViewModel() {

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

    private val _streaming = MutableStateFlow<StreamingMessage?>(null)
    val streaming: StateFlow<StreamingMessage?> = _streaming.asStateFlow()

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating.asStateFlow()

    private val _loadInFlight = MutableStateFlow(false)
    val loadInFlight: StateFlow<Boolean> = _loadInFlight.asStateFlow()

    private val _events = Channel<ChatEvent>(Channel.BUFFERED)
    val events: Flow<ChatEvent> = _events.receiveAsFlow()

    private var generationJob: Job? = null
    @Volatile private var stopRequested = false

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

    fun newChat() {
        viewModelScope.launch {
            val s = settingsRepository.settings.first()
            val modelId = (engine.state.value as? EngineState.Ready)?.modelId ?: session.activeModel.first()?.id
            val created = conversations.create(modelId, s.defaultParams.validated(), s.defaultSystemPrompt)
            selectedId.value = created.id
            _events.send(ChatEvent.OpenConversation(created.id))
        }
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

    /** Explicitly loads the conversation's own model with the preferred backend. Never switches backends on failure. */
    fun loadConversationModel() {
        val modelId = current.value?.modelId ?: return
        if (_loadInFlight.value) return
        _loadInFlight.value = true
        viewModelScope.launch {
            try {
                val backend = settingsRepository.settings.first().preferredBackend
                val result = session.loadModel(modelId, backend)
                if (result is EngineState.Failed) {
                    _events.send(ChatEvent.Message("Load failed on ${result.backend.name}: ${result.message}"))
                }
            } finally {
                _loadInFlight.value = false
            }
        }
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
        if (sendBlock(conversation, state, _generating.value, text) != null) return false
        val ready = state as EngineState.Ready
        _generating.value = true
        stopRequested = false
        generationJob = viewModelScope.launch {
            try {
                runGeneration(conversation!!, text.trim(), ready)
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
        viewModelScope.launch {
            delay(stopGraceMs)
            if (job.isActive) job.cancel()
        }
    }

    private suspend fun runGeneration(base: Conversation, text: String, ready: EngineState.Ready) {
        val now = clock()
        val userMessage = ChatMessage(id = newId(), role = ChatRole.USER, text = text, createdAtEpochMs = now)
        val isFirstUserMessage = base.messages.none { it.role == ChatRole.USER }
        val withUser = base.copy(
            modelId = base.modelId ?: ready.modelId,
            title = if (isFirstUserMessage) deriveTitle(text) else base.title,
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
            if (latest != null) {
                conversations.upsert(latest.copy(messages = latest.messages + message, updatedAtEpochMs = clock()))
            }
            val modelName = library.get(ready.modelId)?.displayName ?: ready.modelId
            generationRecord(newId(), clock(), ready.modelId, modelName, ready.backend, acc)?.let { perfLog.add(it) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            _events.trySend(ChatEvent.Message("Could not save the reply: ${t.message ?: t::class.java.simpleName}"))
        }
    }
}
