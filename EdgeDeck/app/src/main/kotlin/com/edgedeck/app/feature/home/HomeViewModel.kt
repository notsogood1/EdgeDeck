package com.edgedeck.app.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.edgedeck.app.session.SessionController
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.CompatibilityChecker
import com.edgedeck.domain.DeviceProbe
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeViewModel(
    private val controller: SessionController,
    library: ModelLibraryRepository,
    settings: SettingsRepository,
    perfLog: PerformanceLogRepository,
    private val probe: DeviceProbe,
    private val checker: CompatibilityChecker,
) : ViewModel() {

    private val device = MutableStateFlow<DeviceInfo>(DeviceInfo.Loading)
    private val selection = MutableStateFlow(HomeSelection())

    val uiState: StateFlow<HomeUiState?> = combine(
        combine(controller.engineState, controller.backendStatus, ::Pair),
        combine(controller.activeModel, library.models, ::Pair),
        settings.settings,
        perfLog.records,
        combine(device, selection, ::Pair),
    ) { (engine, statuses), (active, models), appSettings, records, (deviceInfo, sel) ->
        buildHomeState(
            engine = engine,
            backendStatus = statuses,
            activeModel = active,
            models = models,
            settings = appSettings,
            records = records,
            device = deviceInfo,
            selection = sel,
            evaluate = checker::evaluate,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            device.value = withContext(Dispatchers.Default) {
                runCatching { probe.profile() }.fold(
                    onSuccess = { DeviceInfo.Loaded(it) },
                    onFailure = { DeviceInfo.Failed(it.message ?: it::class.java.simpleName) },
                )
            }
        }
    }

    fun selectModel(id: String) = selection.update { it.copy(modelId = id) }

    /** Explicit user choice; the app never switches backends on its own. */
    fun selectBackend(backend: BackendKind) = selection.update { it.copy(backend = backend) }

    fun load() {
        val state = uiState.value ?: return
        val model = state.selectedModel ?: return
        if (!state.canLoad) return
        viewModelScope.launch { controller.loadModel(model.id, state.selectedBackend) }
    }

    fun unload() {
        viewModelScope.launch { controller.unload() }
    }
}
