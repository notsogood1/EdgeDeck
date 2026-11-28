package com.edgedeck.app.feature

import com.edgedeck.data.attachments.AttachmentStore
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.CompatibilityChecker
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.ConversationRepository
import com.edgedeck.domain.DeviceProbe
import com.edgedeck.domain.DeviceProfile
import com.edgedeck.domain.DeviceSnapshot
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.ImportState
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.Metric
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.PerformanceRecord
import com.edgedeck.domain.SessionStateRepository
import com.edgedeck.domain.SettingsRepository
import com.edgedeck.domain.Verdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import java.io.File

fun testEntry(id: String, name: String = "Model $id") = ModelEntry(
    id = id,
    displayName = name,
    sourceName = "$id.litertlm",
    filePath = "/data/models/$id.litertlm",
    sizeBytes = 2_000_000L,
    sha256 = "abcdef0123456789abcdef",
    importedAtEpochMs = 1_000L,
)

/** Engine whose generation events are pushed by the test through [events]. */
class TestEngine : InferenceEngine {
    override val state = MutableStateFlow<EngineState>(EngineState.Idle)
    override val backendStatus = MutableStateFlow<List<BackendStatus>>(emptyList())
    val events = Channel<GenerationEvent>(Channel.UNLIMITED)
    val generated = mutableListOf<Conversation>()
    var stopCalls = 0
    var onStop: () -> Unit = {}
    var generationCancelled = false
    val loads = mutableListOf<Pair<String, BackendKind>>()
    var unloads = 0
    /** Result of the next loads; defaults to Ready on the requested backend. */
    var loadResult: (ModelEntry, BackendKind) -> EngineState = { model, backend ->
        EngineState.Ready(model.id, backend, 10L, Metric.Unavailable("test"))
    }

    override suspend fun load(model: ModelEntry, backend: BackendKind, settings: AppSettings): EngineState {
        loads += model.id to backend
        return loadResult(model, backend).also { state.value = it }
    }

    override suspend fun unload() {
        unloads++
        state.value = EngineState.Idle
    }

    override fun generate(conversation: Conversation): Flow<GenerationEvent> = flow {
        generated += conversation
        // Like the real engine: the stream ends after a terminal event.
        emitAll(events.receiveAsFlow().transformWhile { emit(it); it is GenerationEvent.Token })
    }.onCompletion { cause -> if (cause is CancellationException) generationCancelled = true }

    override fun stop() {
        stopCalls++
        onStop()
    }
}

class TestLibrary(initial: List<ModelEntry> = emptyList()) : ModelLibraryRepository {
    override val models = MutableStateFlow(initial)
    val importedUris = mutableListOf<String>()
    var importCancelled = false
    var importFlow: (String) -> Flow<ImportState> = { _ -> emptyImport() }
    val importEvents = Channel<ImportState>(Channel.UNLIMITED)

    private fun emptyImport(): Flow<ImportState> = flow { emitAll(importEvents.receiveAsFlow()) }

    override fun import(uri: String): Flow<ImportState> {
        importedUris += uri
        return importFlow(uri).onCompletion { cause -> if (cause is CancellationException) importCancelled = true }
    }

    override suspend fun rename(id: String, displayName: String) =
        models.update { list -> list.map { if (it.id == id) it.copy(displayName = displayName) else it } }

    override suspend fun delete(id: String) = models.update { list -> list.filterNot { it.id == id } }
    override suspend fun reinspect(id: String): ModelEntry? = get(id)
    override suspend fun get(id: String): ModelEntry? = models.value.firstOrNull { it.id == id }
}

class TestConversations(initial: List<Conversation> = emptyList()) : ConversationRepository {
    val state = MutableStateFlow(initial)
    private var counter = 0
    override val conversations: Flow<List<Conversation>> = state

    override fun observe(id: String): Flow<Conversation?> = state.map { list -> list.firstOrNull { it.id == id } }

    override suspend fun create(modelId: String?, params: GenerationParams, systemPrompt: String): Conversation {
        counter++
        val c = Conversation(
            id = "new-$counter",
            title = "New chat",
            modelId = modelId,
            createdAtEpochMs = 0L,
            updatedAtEpochMs = 0L,
            params = params,
            systemPrompt = systemPrompt,
        )
        state.update { it + c }
        return c
    }

    override suspend fun upsert(conversation: Conversation) = state.update { list ->
        if (list.any { it.id == conversation.id }) list.map { if (it.id == conversation.id) conversation else it }
        else list + conversation
    }

    override suspend fun delete(id: String) = state.update { list -> list.filterNot { it.id == id } }

    fun get(id: String): Conversation? = state.value.firstOrNull { it.id == id }
}

class TestSettings(initial: AppSettings = AppSettings()) : SettingsRepository {
    override val settings = MutableStateFlow(initial)
    override suspend fun update(transform: (AppSettings) -> AppSettings) = settings.update(transform)
}

class TestSessionState : SessionStateRepository {
    override val activeModelId = MutableStateFlow<String?>(null)
    override suspend fun setActiveModel(id: String?) {
        activeModelId.value = id
    }
}

class TestPerfLog : PerformanceLogRepository {
    override val records = MutableStateFlow<List<PerformanceRecord>>(emptyList())
    override suspend fun add(record: PerformanceRecord) = records.update { it + record }
    override suspend fun clear() {
        records.value = emptyList()
    }
}

class TestChecker(
    var report: CompatibilityReport = CompatibilityReport(
        Verdict.COMPATIBLE,
        BackendKind.entries.associateWith { Verdict.COMPATIBLE },
        emptyList(),
    ),
) : CompatibilityChecker {
    override fun evaluate(entry: ModelEntry, device: DeviceProfile): CompatibilityReport = report
}

class TestProbe : DeviceProbe {
    override fun profile(): DeviceProfile = DeviceProfile(
        manufacturer = "Google",
        model = "Pixel 10",
        socManufacturer = "Google",
        socModel = "Tensor G5",
        sdkInt = 37,
        supportedAbis = listOf("arm64-v8a"),
        totalRamBytes = 12L * 1024 * 1024 * 1024,
        npuDispatchLibraryPresent = true,
        vendorEdgeTpuLibraryPresent = null,
        openClLibraryPresent = null,
        runtimeVersion = "0.20.0",
    )

    override fun snapshot(): DeviceSnapshot = DeviceSnapshot(
        appPssKb = Metric.Unavailable("test"),
        nativeHeapAllocatedBytes = Metric.Unavailable("test"),
        availRamBytes = Metric.Unavailable("test"),
        lowMemory = Metric.Unavailable("test"),
        thermalStatus = Metric.Unavailable("test"),
        thermalHeadroom = Metric.Unavailable("test"),
        batteryTempC = Metric.Unavailable("test"),
    )
}

/** In-memory [AttachmentStore]: records imports and deletions, writes no files. */
class TestAttachmentStore : AttachmentStore {
    private var n = 0
    val deleted = mutableListOf<Attachment>()
    var failImports = false

    private fun image(source: String) = Attachment(
        id = "img-${++n}", kind = AttachmentKind.IMAGE, filePath = "/files/attachments/img-$n.jpg",
        mimeType = "image/jpeg", sizeBytes = 100, widthPx = 1536, heightPx = 1152, source = source,
    )

    override suspend fun importImage(uri: String, source: String): Attachment {
        if (failImports) throw java.io.IOException("decode failed")
        return image(source)
    }

    override suspend fun importCameraCapture(file: File, source: String): Attachment = image(source)

    override suspend fun saveAudio(samples: ShortArray, durationMs: Long, source: String): Attachment = Attachment(
        id = "aud-${++n}", kind = AttachmentKind.AUDIO, filePath = "/files/attachments/aud-$n.wav",
        mimeType = "audio/wav", sizeBytes = 44L + samples.size * 2, durationMs = durationMs, source = source,
    )

    override suspend fun saveAudio(pcm16le: ByteArray, durationMs: Long, source: String): Attachment =
        saveAudio(ShortArray(pcm16le.size / 2), durationMs, source)

    override suspend fun delete(attachment: Attachment) {
        deleted += attachment
    }

    override suspend fun cleanupUnreferenced(): Int = 0
}
