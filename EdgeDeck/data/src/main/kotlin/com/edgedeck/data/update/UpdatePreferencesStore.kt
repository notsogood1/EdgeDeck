package com.edgedeck.data.update

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.edgedeck.data.store.JsonStoreSerializer
import com.edgedeck.domain.UpdatePreferences
import com.edgedeck.domain.UpdatePreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import java.io.File

/** Update preferences in their own JSON DataStore (`filesDir/datastore/updates.json`), separate from AppSettings. */
class UpdatePreferencesStore(private val store: DataStore<UpdatePreferences>) : UpdatePreferencesRepository {
    override val preferences: Flow<UpdatePreferences> = store.data

    override suspend fun update(transform: (UpdatePreferences) -> UpdatePreferences) {
        store.updateData { transform(it) }
    }

    companion object {
        /** Creates the DataStore; bind as a Koin single (one instance per file per process). */
        fun createDataStore(context: Context): DataStore<UpdatePreferences> = DataStoreFactory.create(
            serializer = JsonStoreSerializer(UpdatePreferences.serializer(), UpdatePreferences()),
            corruptionHandler = ReplaceFileCorruptionHandler { UpdatePreferences() },
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            produceFile = {
                File(context.applicationContext.filesDir, "datastore").also { it.mkdirs() }.let { File(it, "updates.json") }
            },
        )
    }
}
