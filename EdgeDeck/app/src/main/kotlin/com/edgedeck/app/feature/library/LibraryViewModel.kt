package com.edgedeck.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.edgedeck.app.session.SessionController
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.CompatibilityChecker
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.ConversationRepository
import com.edgedeck.domain.DeviceProbe
import com.edgedeck.domain.DeviceProfile
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.ModelSettingsRepository
import com.edgedeck.domain.SettingsRepository
import com.edgedeck.domain.effectiveParams
import com.edgedeck.domain.effectiveSystemPrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A library entry plus its compatibility evaluation against this device. */
data class ModelItem(
    val entry: ModelEntry,
    val report: CompatibilityReport?,
    /** Why [report] is missing (device probe or checker threw). */
    val reportError: String?,
    /** Backend remembered after the last successful explicit load of this model (null = none). */
    val rememberedBackend: BackendKind? = null,
) {
    val backendChoices: List<BackendChoice> get() = backendChoices(report)

    /** Initial selection for the Load picker: remembered backend, else [globalPreferred], else first usable. */
    fun loadPickerDefault(globalPreferred: BackendKind?): BackendKind? =
        rememberedBackendChoice(backendChoices, rememberedBackend, globalPreferred)
}

/**
 * Picker default: [remembered] if that choice is enabled, else [preferred] if enabled, else the first
 * enabled choice, else null. Only a UI preselection; loading always uses exactly what the user picks.
 */
fun rememberedBackendChoice(choices: List<BackendChoice>, remembered: BackendKind?, preferred: BackendKind?): BackendKind? =
    choices.firstOrNull { it.kind == remembered && it.enabled }?.kind ?: defaultBackendChoice(choices, preferred)

class LibraryViewModel(
    private val library: ModelLibraryRepository,
    private val conversations: ConversationRepository,
    private val settingsRepository: SettingsRepository,
    private val checker: CompatibilityChecker,
    private val deviceProbe: DeviceProbe,
    private val session: SessionController,
    private val modelSettings: ModelSettingsRepository,
) : ViewModel() {

    private val deviceProfile: Result<DeviceProfile> by lazy { runCatching { deviceProbe.profile() } }

    /** Device the compatibility checks run against (null while not yet probed or if probing failed). */
    val device: StateFlow<DeviceProfile?> = library.models
        .map { deviceProfile.getOrNull() }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** null until the library has emitted (avoids flashing the empty state). */
    val models: StateFlow<List<ModelItem>?> = library.models
        .map { list -> list.sortedByDescending { it.importedAtEpochMs }.map(::evaluate) }
        .flowOn(Dispatchers.Default)
        .combine(modelSettings.all) { items, perModel ->
            items.map { it.copy(rememberedBackend = perModel[it.entry.id]?.backend) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val engineState: StateFlow<EngineState> = session.engineState

    /** Engine-reported backend ladder (for the engine's current/last model on this device). */
    val backendStatus: StateFlow<List<BackendStatus>> = session.backendStatus

    val activeModel: StateFlow<ModelEntry?> =
        session.activeModel.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val settings: StateFlow<AppSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _import = MutableStateFlow<ImportUi?>(null)
    val importUi: StateFlow<ImportUi?> = _import.asStateFlow()

    private val _reinspecting = MutableStateFlow<Set<String>>(emptySet())
    val reinspecting: StateFlow<Set<String>> = _reinspecting.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private val _openChat = Channel<String>(Channel.BUFFERED)
    /** Conversation ids to navigate to after "Start chat". */
    val openChat: Flow<String> = _openChat.receiveAsFlow()

    private var importJob: Job? = null

    private fun evaluate(entry: ModelEntry): ModelItem {
        val profile = deviceProfile.getOrElse { e ->
            return ModelItem(entry, null, "Device probe failed: ${e.message ?: e::class.java.simpleName}")
        }
        return runCatching { checker.evaluate(entry, profile) }.fold(
            onSuccess = { ModelItem(entry, it, null) },
            onFailure = { ModelItem(entry, null, "Compatibility check failed: ${it.message ?: it::class.java.simpleName}") },
        )
    }

    // ---- Import -------------------------------------------------------------------------

    fun startImport(uri: String) {
        if (importJob?.isActive == true) return
        _import.value = ImportUi.Running(ImportPhase.Starting)
        importJob = viewModelScope.launch {
            try {
                var terminal = false
                library.import(uri).collect { state ->
                    val ui = state.toImportUi(_import.value)
                    _import.value = ui
                    if (ui.isTerminal) terminal = true
                }
                if (!terminal) _import.value = ImportUi.Failed("Import ended without a result from the repository.")
            } catch (ce: CancellationException) {
                markCancelled()
                throw ce
            } catch (t: Throwable) {
                _import.value = ImportUi.Failed(t.message ?: t::class.java.simpleName)
            }
        }
    }

    /** Cancels the import job; the repository removes partial files when its flow is cancelled. */
    fun cancelImport() {
        val job = importJob ?: return
        job.cancel()
        markCancelled()
    }

    private fun markCancelled() {
        _import.update { if (it is ImportUi.Running) ImportUi.Cancelled else it }
    }

    fun dismissImportResult() {
        _import.update { if (it is ImportUi.Running) it else null }
    }

    // ---- Engine -------------------------------------------------------------------------

    /**
     * Loads with exactly [backend]. A failure is reported as-is; no other backend is tried. On success
     * the SessionController remembers [backend] for this model (the picker's next default).
     */
    fun load(modelId: String, backend: BackendKind) {
        viewModelScope.launch {
            val result = session.loadModel(modelId, backend)
            if (result is EngineState.Failed) {
                _messages.send("Load failed on ${result.backend.name}: ${result.message}")
            }
        }
    }

    fun unload() {
        viewModelScope.launch { session.unload() }
    }

    // ---- Entries ------------------------------------------------------------------------

    /** New conversation with the model's own defaults (per-model settings over the global ones). */
    fun startChat(modelId: String) {
        viewModelScope.launch {
            val s = settingsRepository.settings.first()
            val perModel = modelSettings.observe(modelId).first()
            val created = conversations.create(modelId, effectiveParams(s, perModel), effectiveSystemPrompt(s, perModel))
            _openChat.send(created.id)
        }
    }

    fun rename(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { library.rename(id, trimmed) }
    }

    fun reinspect(id: String) {
        if (id in _reinspecting.value) return
        _reinspecting.update { it + id }
        viewModelScope.launch {
            try {
                val updated = library.reinspect(id)
                _messages.send(
                    when {
                        updated == null -> "Model not found in the library."
                        updated.inspectionError != null -> "Inspection failed: ${updated.inspectionError}"
                        else -> "Re-inspected ${updated.displayName}."
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _messages.send("Inspection failed: ${t.message ?: t::class.java.simpleName}")
            } finally {
                _reinspecting.update { it - id }
            }
        }
    }

    /** Removes the app-private model file and its metadata. Unloads it first if it is loaded. */
    fun delete(id: String) {
        viewModelScope.launch {
            when (val state = session.engineState.value) {
                is EngineState.Loading -> if (state.modelId == id) {
                    _messages.send("Wait for loading to finish before deleting this model.")
                    return@launch
                }
                is EngineState.Ready -> if (state.modelId == id) session.unload()
                else -> Unit
            }
            val name = library.get(id)?.displayName ?: "model"
            try {
                library.delete(id)
                modelSettings.remove(id)
                _messages.send("Deleted $name.")
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _messages.send("Delete failed: ${t.message ?: t::class.java.simpleName}")
            }
        }
    }
}
