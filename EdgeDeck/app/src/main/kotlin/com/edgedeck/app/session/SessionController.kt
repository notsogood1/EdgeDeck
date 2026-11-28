package com.edgedeck.app.session

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.InMemoryModelSettingsRepository
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.ModelSettingsRepository
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.PerformanceRecord
import com.edgedeck.domain.SessionStateRepository
import com.edgedeck.domain.SettingsRepository
import com.edgedeck.domain.effectiveBackend
import com.edgedeck.domain.effectiveSettings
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
 *
 * Per-model settings: the backend is the explicit argument, else the model's remembered backend,
 * else the global preference; the engine gets [effectiveSettings] (per-model overrides on top of
 * the global settings). A backend chosen explicitly is remembered for the model only after the
 * engine reports Ready with it.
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
    /** Per-model overrides. Defaults to a process-memory store; the app binds the persistent one. */
    private val modelSettings: ModelSettingsRepository = InMemoryModelSettingsRepository(),
) {
    val engineState: StateFlow<EngineState> = engine.state
    val backendStatus: StateFlow<List<BackendStatus>> = engine.backendStatus

    /** The persisted selected model, resolved against the library (null if it was deleted). */
    val activeModel: Flow<ModelEntry?> =
        combine(session.activeModelId, library.models) { id, models ->
            id?.let { wanted -> models.firstOrNull { it.id == wanted } }
        }.distinctUntilChanged()

    private val mutex = Mutex()

    /**
     * backend null => the model's remembered backend, else settings.preferredBackend. Records LOAD /
     * LOAD_FAILED in perfLog. Never retries another backend. An explicit [backend] is remembered for
     * the model only when the load succeeds.
     */
    suspend fun loadModel(modelId: String, backend: BackendKind? = null): EngineState =
        scope.async { mutex.withLock { load(modelId, backend) } }.await()

    suspend fun unload() {
        scope.async { mutex.withLock { engine.unload() } }.await()
    }

    private suspend fun load(modelId: String, backend: BackendKind?): EngineState {
        val global = settings.settings.first()
        val perModel = modelSettings.observe(modelId).first()
        val requested = effectiveBackend(global, perModel, backend)
        val appSettings = effectiveSettings(global, perModel)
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
                if (backend != null) rememberBackend(entry.id, result.backend)
            }
            is EngineState.Failed -> record(
                entry.id, entry.displayName, result.backend, PerformanceRecord.Kind.LOAD_FAILED,
                error = result.message,
            )
            is EngineState.Idle, is EngineState.Loading -> Unit
        }
        return result
    }

    /** Persisting the preference must not turn a successful load into a failure. */
    private suspend fun rememberBackend(modelId: String, backend: BackendKind) {
        try {
            modelSettings.update(modelId) { it.copy(backend = backend) }
        } catch (c: CancellationException) {
            throw c
        } catch (ignored: Throwable) {
            // The engine is loaded; only the remembered default could not be stored.
        }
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
