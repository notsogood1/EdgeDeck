package com.edgedeck.app

import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.ImportState
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.PerformanceRecord
import com.edgedeck.domain.SessionStateRepository
import com.edgedeck.domain.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update

fun model(id: String, name: String = "Model $id", size: Long = 1_000_000) = ModelEntry(
    id = id, displayName = name, sourceName = "$id.litertlm", filePath = "/data/$id.litertlm",
    sizeBytes = size, sha256 = "00", importedAtEpochMs = 0,
)

class FakeEngine : InferenceEngine {
    override val state = MutableStateFlow<EngineState>(EngineState.Idle)
    override val backendStatus: StateFlow<List<BackendStatus>> = MutableStateFlow(emptyList())
    val loads = mutableListOf<Pair<String, BackendKind>>()
    var lastSettings: AppSettings? = null
    var result: (ModelEntry, BackendKind) -> EngineState = { m, b ->
        EngineState.Ready(m.id, b, 1500, com.edgedeck.domain.Metric.Unavailable("off"))
    }
    var unloads = 0

    override suspend fun load(model: ModelEntry, backend: BackendKind, settings: AppSettings): EngineState {
        loads += model.id to backend
        lastSettings = settings
        return result(model, backend).also { state.value = it }
    }

    override suspend fun unload() {
        unloads++
        state.value = EngineState.Idle
    }

    override fun generate(conversation: Conversation): Flow<GenerationEvent> = emptyFlow()
    override fun stop() = Unit
}

class FakeLibrary(initial: List<ModelEntry> = emptyList()) : ModelLibraryRepository {
    override val models = MutableStateFlow(initial)
    override fun import(uri: String): Flow<ImportState> = emptyFlow()
    override suspend fun rename(id: String, displayName: String) = Unit
    override suspend fun delete(id: String) = models.update { list -> list.filterNot { it.id == id } }
    override suspend fun reinspect(id: String): ModelEntry? = get(id)
    override suspend fun get(id: String): ModelEntry? = models.value.firstOrNull { it.id == id }
}

class FakeSettings(initial: AppSettings = AppSettings()) : SettingsRepository {
    override val settings = MutableStateFlow(initial)
    override suspend fun update(transform: (AppSettings) -> AppSettings) = settings.update(transform)
}

class FakeSession : SessionStateRepository {
    override val activeModelId = MutableStateFlow<String?>(null)
    override suspend fun setActiveModel(id: String?) { activeModelId.value = id }
}

class FakePerfLog : PerformanceLogRepository {
    override val records = MutableStateFlow<List<PerformanceRecord>>(emptyList())
    override suspend fun add(record: PerformanceRecord) = records.update { it + record }
    override suspend fun clear() { records.value = emptyList() }
}
