package com.edgedeck.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

/**
 * Per-model overrides of [AppSettings]. Every field is optional: null means "use the global
 * setting". Only fields that map to a real LiteRT-LM 0.20.0 option (or to EdgeDeck's own chat
 * defaults) exist here.
 */
@Serializable
data class ModelSettings(
    val modelId: String,
    /** Backend remembered after the last successful explicit load of this model. */
    val backend: BackendKind? = null,
    /** Generation defaults for new chats with this model. */
    val params: GenerationParams? = null,
    /** System prompt default for new chats with this model. */
    val systemPrompt: String? = null,
    /** Backend.CPU(numOfThreads) override. */
    val cpuThreads: Int? = null,
    /** EngineConfig.maxNumTokens override. */
    val maxNumTokens: Int? = null,
) {
    /** True when nothing is overridden (the entry can be dropped). */
    val isEmpty: Boolean
        get() = backend == null && params == null && systemPrompt == null && cpuThreads == null && maxNumTokens == null
}

/** Persistence of [ModelSettings], keyed by model id. */
interface ModelSettingsRepository {
    val all: Flow<Map<String, ModelSettings>>
    fun observe(modelId: String): Flow<ModelSettings?>

    /**
     * Applies [transform] to the stored settings (or an empty `ModelSettings(modelId)`). The result's
     * modelId is forced to [modelId]; a result with no overrides removes the entry.
     */
    suspend fun update(modelId: String, transform: (ModelSettings) -> ModelSettings)
    suspend fun remove(modelId: String)
}

/**
 * The settings that apply to [perModel]'s model: each per-model field that is set replaces the
 * global one; null fields fall back to [global]. Global-only options (cache dir, benchmark, log
 * severity, Tensor hooks) always come from [global].
 */
fun effectiveSettings(global: AppSettings, perModel: ModelSettings?): AppSettings {
    if (perModel == null) return global
    return global.copy(
        preferredBackend = perModel.backend ?: global.preferredBackend,
        cpuThreads = perModel.cpuThreads ?: global.cpuThreads,
        maxNumTokens = perModel.maxNumTokens ?: global.maxNumTokens,
        defaultParams = perModel.params ?: global.defaultParams,
        defaultSystemPrompt = perModel.systemPrompt ?: global.defaultSystemPrompt,
    )
}

/** Backend for a load: an explicit choice wins, then the model's remembered backend, then the global preference. */
fun effectiveBackend(global: AppSettings, perModel: ModelSettings?, explicit: BackendKind? = null): BackendKind =
    explicit ?: perModel?.backend ?: global.preferredBackend

/** Generation defaults for a new chat with the model (validated). */
fun effectiveParams(global: AppSettings, perModel: ModelSettings?): GenerationParams =
    (perModel?.params ?: global.defaultParams).validated()

/** System prompt default for a new chat with the model. */
fun effectiveSystemPrompt(global: AppSettings, perModel: ModelSettings?): String =
    perModel?.systemPrompt ?: global.defaultSystemPrompt

/** Applies a repository-style update to a map of settings (shared by implementations). */
fun Map<String, ModelSettings>.updatedWith(
    modelId: String,
    transform: (ModelSettings) -> ModelSettings,
): Map<String, ModelSettings> {
    val next = transform(this[modelId] ?: ModelSettings(modelId)).copy(modelId = modelId)
    return if (next.isEmpty) this - modelId else this + (modelId to next)
}

/**
 * Process-memory [ModelSettingsRepository]. Used where no persistent store is wired (and in tests);
 * values are lost when the process ends.
 */
class InMemoryModelSettingsRepository(initial: Map<String, ModelSettings> = emptyMap()) : ModelSettingsRepository {
    private val state = MutableStateFlow(initial)
    override val all: Flow<Map<String, ModelSettings>> = state

    override fun observe(modelId: String): Flow<ModelSettings?> = state.map { it[modelId] }.distinctUntilChanged()

    override suspend fun update(modelId: String, transform: (ModelSettings) -> ModelSettings) {
        state.update { it.updatedWith(modelId, transform) }
    }

    override suspend fun remove(modelId: String) {
        state.update { it - modelId }
    }
}
