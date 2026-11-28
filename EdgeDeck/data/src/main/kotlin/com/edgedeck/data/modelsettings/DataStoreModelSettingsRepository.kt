package com.edgedeck.data.modelsettings

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.edgedeck.data.store.JsonStoreSerializer
import com.edgedeck.domain.ModelSettings
import com.edgedeck.domain.ModelSettingsRepository
import com.edgedeck.domain.updatedWith
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.io.File

/** Persisted per-model settings, keyed by model id. */
@Serializable
data class ModelSettingsState(val models: Map<String, ModelSettings> = emptyMap())

/** File name inside `filesDir/datastore/`. */
const val MODEL_SETTINGS_FILE = "model_settings.json"

/**
 * JSON DataStore for [ModelSettingsState] at [file]. A missing file reads as empty; an unreadable
 * file is replaced by an empty state (same policy as the other EdgeDeck stores).
 * Exactly one instance may exist per file and process.
 */
fun createModelSettingsDataStore(file: File, scope: CoroutineScope): DataStore<ModelSettingsState> =
    DataStoreFactory.create(
        serializer = JsonStoreSerializer(ModelSettingsState.serializer(), ModelSettingsState()),
        corruptionHandler = ReplaceFileCorruptionHandler { ModelSettingsState() },
        scope = scope,
        produceFile = {
            file.parentFile?.mkdirs()
            file
        },
    )

/** [ModelSettingsRepository] persisted in a DataStore. */
class DataStoreModelSettingsRepository(private val store: DataStore<ModelSettingsState>) : ModelSettingsRepository {

    override val all: Flow<Map<String, ModelSettings>> = store.data.map { it.models }.distinctUntilChanged()

    override fun observe(modelId: String): Flow<ModelSettings?> = all.map { it[modelId] }.distinctUntilChanged()

    override suspend fun update(modelId: String, transform: (ModelSettings) -> ModelSettings) {
        store.updateData { it.copy(models = it.models.updatedWith(modelId, transform)) }
    }

    override suspend fun remove(modelId: String) {
        store.updateData { state ->
            if (modelId in state.models) state.copy(models = state.models - modelId) else state
        }
    }
}
