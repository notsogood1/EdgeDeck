package com.edgedeck.app.feature.live

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.edgedeck.app.session.SessionController
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.ConversationRepository
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.ModelSettingsRepository
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.SettingsRepository
import com.edgedeck.domain.effectiveParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Everything the Live screen renders besides the controller's turn state. */
data class LiveSetup(
    val conversation: Conversation?,
    val engine: EngineState,
    val model: ModelEntry?,
    val caps: LiveCapabilities,
    val micGranted: Boolean,
    val cameraGranted: Boolean,
) {
    val mode: LiveMode get() = liveMode(caps, micGranted, cameraGranted)
    val block: LiveBlock? get() = liveBlock(conversation, engine, caps, mode)
    val notes: List<String> get() = liveNotes(caps, micGranted, cameraGranted)
}

data class Permissions(val mic: Boolean = false, val camera: Boolean = false, val asked: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class)
class LiveViewModel(
    application: Application,
    private val conversations: ConversationRepository,
    private val library: ModelLibraryRepository,
    private val settingsRepository: SettingsRepository,
    private val modelSettingsRepository: ModelSettingsRepository,
    perfLog: PerformanceLogRepository,
    private val engine: InferenceEngine,
    session: SessionController,
) : ViewModel() {

    val speaker = AndroidTtsSpeaker(application)
    private val mic = AndroidMicSource(application)
    val frameGrabber = CameraFrameGrabber()

    /** Serial context: every controller call happens here (see LiveController). */
    private val loop = CoroutineScope(viewModelScope.coroutineContext + Dispatchers.Default.limitedParallelism(1))

    private val controller = LiveController(
        engine = engine,
        conversations = conversations,
        perfLog = perfLog,
        speaker = speaker,
        media = FileLiveMediaStore(application.filesDir),
        frames = frameGrabber,
        scope = loop,
        modelName = { id -> library.get(id)?.displayName ?: id },
    )

    val state: StateFlow<LiveState> = controller.state
    val ttsInfo: StateFlow<TtsInfo> = speaker.info
    val echoCancel: StateFlow<EchoCancelStatus> = mic.echoCancel

    private val conversationId = MutableStateFlow<String?>(null)
    val currentConversationId: StateFlow<String?> = conversationId.asStateFlow()

    private val _permissions = MutableStateFlow(Permissions())
    val permissions: StateFlow<Permissions> = _permissions.asStateFlow()

    private val _bargeIn = MutableStateFlow(true)
    val bargeIn: StateFlow<Boolean> = _bargeIn.asStateFlow()

    /** User's mic switch (the big indicator). */
    private val _micOn = MutableStateFlow(true)
    val micOn: StateFlow<Boolean> = _micOn.asStateFlow()

    private val _cameraOn = MutableStateFlow(true)
    val cameraOn: StateFlow<Boolean> = _cameraOn.asStateFlow()

    private val _frontCamera = MutableStateFlow(false)
    val frontCamera: StateFlow<Boolean> = _frontCamera.asStateFlow()

    private val _bindError = MutableStateFlow<String?>(null)
    val bindError: StateFlow<String?> = _bindError.asStateFlow()

    private var foreground = false
    private var bound = false

    private val conversation = conversationId
        .flatMapLatest { id -> if (id == null) flowOf(null) else conversations.observe(id) }

    private val activeModel = engine.state.map { s -> (s as? EngineState.Ready)?.modelId?.let { library.get(it) } }

    val setup: StateFlow<LiveSetup?> = combine(conversation, session.engineState, activeModel, _permissions) { c, e, m, p ->
        LiveSetup(c, e, m, liveCapabilities(m, e as? EngineState.Ready), p.mic, p.camera)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            setup.collect { applyMode() }
        }
    }

    /**
     * Binds the route argument. [NEW_LIVE_CONVERSATION] creates a conversation for the loaded model
     * with [LIVE_SYSTEM_PROMPT]; an id opens that conversation (its own system prompt is kept).
     */
    fun bind(routeConversationId: String) {
        if (bound) return
        bound = true
        if (routeConversationId != NEW_LIVE_CONVERSATION) {
            conversationId.value = routeConversationId
            return
        }
        viewModelScope.launch {
            try {
                val ready = engine.state.value as? EngineState.Ready
                val global = settingsRepository.settings.first()
                val perModel = ready?.let { modelSettingsRepository.observe(it.modelId).first() }
                val created = conversations.create(ready?.modelId, effectiveParams(global, perModel), LIVE_SYSTEM_PROMPT)
                conversations.upsert(created.copy(title = LIVE_VOICE_TITLE))
                conversationId.value = created.id
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _bindError.value = "Could not create a live conversation: ${t.message ?: t::class.java.simpleName}"
            }
        }
    }

    fun onPermissionsResult(mic: Boolean, camera: Boolean) {
        _permissions.value = Permissions(mic = mic, camera = camera, asked = true)
    }

    fun setBargeIn(enabled: Boolean) {
        _bargeIn.value = enabled
        loop.launch { controller.bargeInEnabled = enabled }
    }

    fun toggleMic() {
        _micOn.value = !_micOn.value
        applyMode()
    }

    fun setCameraOn(on: Boolean) {
        _cameraOn.value = on
        if (!on) frameGrabber.clear()
        applyMode()
    }

    fun flipCamera() {
        frameGrabber.clear()
        // Frames stay un-mirrored (as the world is) even though the front preview is mirrored, so text reads correctly.
        _frontCamera.value = !_frontCamera.value
    }

    fun askAboutCamera(text: String): Boolean {
        val s = setup.value ?: return false
        if (s.block != null || s.mode != LiveMode.CAMERA_TEXT) return false
        if (text.isBlank()) return false
        loop.launch { controller.submitText(text) }
        return true
    }

    /** Stop button: stops speech and the running generation. */
    fun interrupt() {
        loop.launch { controller.interrupt() }
    }

    fun onForeground() {
        foreground = true
        applyMode()
    }

    /** Background or leaving: mic, speech and generation stop; nothing records in background. */
    fun onBackground() {
        foreground = false
        frameGrabber.clear()
        loop.launch { controller.pause() }
    }

    /** Starts/stops the mic and camera attachment to match mode, switches and lifecycle. */
    private fun applyMode() {
        val s = setup.value
        val id = s?.conversation?.id
        val runnable = s != null && s.block == null
        val voice = runnable && (s!!.mode == LiveMode.VOICE || s.mode == LiveMode.VOICE_CAMERA)
        val camera = runnable && (s!!.mode == LiveMode.VOICE_CAMERA || s.mode == LiveMode.CAMERA_TEXT) && _cameraOn.value
        val listen = voice && foreground && _micOn.value
        loop.launch {
            controller.conversationId = id
            controller.attachCameraFrame = camera
            controller.bargeInEnabled = _bargeIn.value
            if (listen) controller.startListening(mic.frames()) else controller.stopListening()
        }
    }

    override fun onCleared() {
        controller.pause()
        speaker.shutdown()
        frameGrabber.clear()
        super.onCleared()
    }
}
