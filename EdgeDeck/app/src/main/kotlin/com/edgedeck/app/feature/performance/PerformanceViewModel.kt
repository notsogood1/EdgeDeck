package com.edgedeck.app.feature.performance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.edgedeck.app.session.SessionController
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.DeviceProbe
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.PerformanceLogRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PerformanceViewModel(
    private val probe: DeviceProbe,
    private val perfLog: PerformanceLogRepository,
    session: SessionController,
) : ViewModel() {

    val engineState: StateFlow<EngineState> = session.engineState
    val backendStatus: StateFlow<List<BackendStatus>> = session.backendStatus

    val uiState: StateFlow<PerformanceUiState> = perfLog.records
        .map(::buildPerformanceState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PerformanceUiState())

    /**
     * Polled once per second only while collected; collectAsStateWithLifecycle stops
     * collection when the screen is not visible, and WhileSubscribed(0) stops polling.
     */
    val snapshot: StateFlow<SnapshotState> = flow {
        while (true) {
            emit(
                runCatching { probe.snapshot() }.fold(
                    onSuccess = { SnapshotState.Live(it) },
                    onFailure = { SnapshotState.Failed(it.message ?: it::class.java.simpleName) },
                ),
            )
            delay(POLL_INTERVAL_MS)
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(0), SnapshotState.Reading)

    fun clearHistory() {
        viewModelScope.launch { perfLog.clear() }
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1_000L
    }
}
