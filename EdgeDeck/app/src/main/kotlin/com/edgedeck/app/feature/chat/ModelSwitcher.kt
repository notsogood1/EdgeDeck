package com.edgedeck.app.feature.chat

import com.edgedeck.app.feature.library.BackendChoice
import com.edgedeck.app.feature.library.backendChoices
import com.edgedeck.app.feature.library.rememberedBackendChoice
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendState
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelSettings

/* Pure logic of the Chat model quick switcher (unit-tested, no Android/Compose). */

/** Short backend label for compact UI (chip, selector). */
fun shortBackendName(kind: BackendKind): String = when (kind) {
    BackendKind.CPU -> "CPU"
    BackendKind.GPU -> "GPU"
    BackendKind.NPU -> "TPU·NPU"
}

/** Compatibility of one library model, or why it could not be evaluated. */
data class ModelCompatibility(val report: CompatibilityReport?, val error: String?)

/** One model in the switcher sheet. */
data class SwitcherRow(
    val entry: ModelEntry,
    val choices: List<BackendChoice>,
    /** Backend remembered after the last successful explicit load (null = never). */
    val rememberedBackend: BackendKind?,
    /** Initial backend selection: remembered if usable, else the global preference, else first usable. */
    val defaultBackend: BackendKind?,
    /** Why compatibility is missing (probe/checker failed); null when evaluated or not yet known. */
    val compatibilityError: String?,
    /** Backend the engine is Ready with for this model; null if this model is not loaded. */
    val loadedBackend: BackendKind?,
    /** True when this is the open conversation's model. */
    val isChatModel: Boolean,
) {
    val loaded: Boolean get() = loadedBackend != null
    fun choice(kind: BackendKind): BackendChoice? = choices.firstOrNull { it.kind == kind }
}

fun buildSwitcherRows(
    models: List<ModelEntry>,
    compatibility: Map<String, ModelCompatibility>,
    perModel: Map<String, ModelSettings>,
    globalPreferred: BackendKind?,
    engine: EngineState,
    chatModelId: String?,
): List<SwitcherRow> {
    val ready = engine as? EngineState.Ready
    return models.sortedByDescending { it.importedAtEpochMs }.map { entry ->
        val compat = compatibility[entry.id]
        val choices = backendChoices(compat?.report)
        val remembered = perModel[entry.id]?.backend
        SwitcherRow(
            entry = entry,
            choices = choices,
            rememberedBackend = remembered,
            defaultBackend = rememberedBackendChoice(choices, remembered, globalPreferred),
            compatibilityError = compat?.error,
            loadedBackend = ready?.takeIf { it.modelId == entry.id }?.backend,
            isChatModel = entry.id == chatModelId,
        )
    }
}

/** Where the selected model goes after a successful switch. */
enum class SwitchTarget {
    /** Re-bind the open conversation to the new model (its history and params are kept). */
    THIS_CHAT,
    /** Create a new conversation with the model's defaults. */
    NEW_CHAT,
}

/** What pressing "Switch" will do. */
sealed interface SwitchPlan {
    data class Blocked(val reason: String) : SwitchPlan
    /** The model is already Ready on this backend: no reload, only bind the chat. */
    data object BindOnly : SwitchPlan
    /** Unload whatever is loaded, then load exactly the selected backend. */
    data object Reload : SwitchPlan
}

fun planSwitch(
    row: SwitcherRow?,
    backend: BackendKind?,
    engine: EngineState,
    generating: Boolean,
    loadInFlight: Boolean,
): SwitchPlan {
    if (row == null) return SwitchPlan.Blocked("This model is no longer in the library.")
    if (backend == null) return SwitchPlan.Blocked("No backend can be used for this model on this device.")
    if (generating) return SwitchPlan.Blocked("Stop the current generation before switching models.")
    if (loadInFlight || engine is EngineState.Loading) return SwitchPlan.Blocked("A model is loading; wait for it to finish.")
    val choice = row.choice(backend)
    if (choice != null && !choice.enabled) {
        return SwitchPlan.Blocked(choice.note ?: "${shortBackendName(backend)} is incompatible with this model on this device.")
    }
    return if (row.loadedBackend == backend) SwitchPlan.BindOnly else SwitchPlan.Reload
}

/** Progress of a switch, shown in the sheet next to the live EngineState. */
sealed interface SwitchUi {
    data object Idle : SwitchUi
    data class Unloading(val modelId: String, val backend: BackendKind) : SwitchUi
    data class Loading(val modelId: String, val backend: BackendKind) : SwitchUi
    data class Succeeded(val modelId: String, val backend: BackendKind, val conversationId: String?) : SwitchUi
    /** The load failed with the runtime's message. No other backend was tried. */
    data class Failed(val modelId: String, val backend: BackendKind, val message: String) : SwitchUi
}

/** Compact top-bar chip text: the loaded model and its backend state. */
data class ModelChip(val title: String, val subtitle: String, val busy: Boolean, val error: Boolean)

fun modelChip(engine: EngineState, statuses: List<BackendStatus>, modelName: (String) -> String): ModelChip {
    fun stateOf(kind: BackendKind): BackendState? = statuses.firstOrNull { it.kind == kind }?.state
    return when (engine) {
        EngineState.Idle -> ModelChip("No model", "Tap to load", busy = false, error = false)
        is EngineState.Loading -> ModelChip(modelName(engine.modelId), "${shortBackendName(engine.backend)} · Loading", busy = true, error = false)
        is EngineState.Ready -> {
            val state = stateOf(engine.backend)?.label ?: BackendState.INITIALIZED.label
            ModelChip(modelName(engine.modelId), "${shortBackendName(engine.backend)} · $state", busy = false, error = stateOf(engine.backend) == BackendState.ERROR)
        }
        is EngineState.Failed -> ModelChip(modelName(engine.modelId), "${shortBackendName(engine.backend)} · Failed", busy = false, error = true)
    }
}

/** Where the "Model defaults" shown in the parameters sheet come from. */
enum class ModelDefaultsSource { MODEL, GLOBAL }

fun modelDefaultsSource(perModel: ModelSettings?): ModelDefaultsSource =
    if (perModel?.params != null || perModel?.systemPrompt != null) ModelDefaultsSource.MODEL else ModelDefaultsSource.GLOBAL

/** Model for a new chat: the open chat's model, else the loaded one, else the persisted selection. */
fun newChatModelId(currentChatModelId: String?, engine: EngineState, activeModelId: String?): String? =
    currentChatModelId ?: (engine as? EngineState.Ready)?.modelId ?: activeModelId
