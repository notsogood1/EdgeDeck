package com.edgedeck.data.repository

import androidx.datastore.core.DataStore
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.SettingsRepository
import kotlinx.coroutines.flow.Flow

/** [SettingsRepository] persisted in a DataStore; a missing or corrupt file yields defaults. */
class DataStoreSettingsRepository(private val store: DataStore<AppSettings>) : SettingsRepository {

    override val settings: Flow<AppSettings> = store.data

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.updateData { transform(it) }
    }
}
