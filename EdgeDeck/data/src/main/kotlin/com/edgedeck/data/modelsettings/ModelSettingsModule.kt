package com.edgedeck.data.modelsettings

import com.edgedeck.domain.ModelSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import java.io.File

/**
 * Binds [ModelSettingsRepository] (single), stored in `filesDir/datastore/model_settings.json`.
 * Requires `androidContext()`. Independent of `dataModule`'s stores (its own file and DataStore).
 */
val modelSettingsModule = module {
    single<ModelSettingsRepository> {
        val file = File(File(androidContext().applicationContext.filesDir, "datastore"), MODEL_SETTINGS_FILE)
        DataStoreModelSettingsRepository(
            createModelSettingsDataStore(file, CoroutineScope(Dispatchers.IO + SupervisorJob())),
        )
    }
}
