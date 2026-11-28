package com.edgedeck.app.session

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.PerformanceRecord
import com.edgedeck.domain.SessionStateRepository
import com.edgedeck.domain.SettingsRepository
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * App-wide owner of the model session (Koin single). Loads and unloads run on an
 * application scope, so leaving a screen never cancels a native engine init halfway.
 *
 * The controller measures nothing itself: the engine reports `loadWallMs` and the runtime
 * init time. It never retries another backend: a failed init is returned and logged as is.
 */
class SessionController(
    private val engine: InferenceEngine,
    private val library: ModelLibraryRepository,
    private val settings: SettingsRepository,
    private val session: SessionStateRepository,
    private val perfLog: PerformanceLogRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    val engineState: StateFlow<EngineState> = engine.state
    val backendStatus: StateFlow<List<BackendStatus>> = engine.backendStatus

    /** The persisted selected model, resolved against the library (null if it was deleted). */
    val activeModel: Flow<ModelEntry?> =
        combine(session.activeModelId, library.models) { id, models ->
            id?.let { wanted -> models.firstOrNull { it.id == wanted } }
        }.distinctUntilChanged()

    private val mutex = Mutex()

    /** backend null => settings.preferredBackend. Records LOAD / LOAD_FAILED in perfLog. Never retries another backend. */
    suspend fun loadModel(modelId: String, backend: BackendKind? = null): EngineState =
        scope.async { mutex.withLock { load(modelId, backend) } }.await()

    suspend fun unload() {
        scope.async { mutex.withLock { engine.unload() } }.await()
    }

    private suspend fun load(modelId: String, backend: BackendKind?): EngineState {
        val appSettings = settings.settings.first()
        val requested = backend ?: appSettings.preferredBackend
        val entry = library.get(modelId)
        if (entry == null) {
            val failed = EngineState.Failed(modelId, requested, "Model is not in the library (id $modelId).")
            record(modelId, modelId, requested, PerformanceRecord.Kind.LOAD_FAILED, error = failed.message)
            return failed
        }
        val result = try {
            engine.load(entry, requested, appSettings)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            EngineState.Failed(modelId, requested, t.message ?: t::class.java.simpleName)
        }
        when (result) {
            is EngineState.Ready -> {
                record(
                    entry.id, entry.displayName, result.backend, PerformanceRecord.Kind.LOAD,
                    loadWallMs = result.loadWallMs,
                    runtimeInitSec = result.runtimeInitSec.valueOrNull,
                )
                session.setActiveModel(entry.id)
            }
            is EngineState.Failed -> record(
                entry.id, entry.displayName, result.backend, PerformanceRecord.Kind.LOAD_FAILED,
                error = result.message,
            )
            is EngineState.Idle, is EngineState.Loading -> Unit
        }
        return result
    }

    private suspend fun record(
        modelId: String,
        modelName: String,
        backend: BackendKind,
        kind: PerformanceRecord.Kind,
        loadWallMs: Long? = null,
        runtimeInitSec: Double? = null,
        error: String? = null,
    ) {
        perfLog.add(
            PerformanceRecord(
                id = newId(),
                epochMs = clock(),
                modelId = modelId,
                modelName = modelName,
                backend = backend,
                kind = kind,
                loadWallMs = loadWallMs,
                runtimeInitSec = runtimeInitSec,
                error = error,
            ),
        )
    }
}
