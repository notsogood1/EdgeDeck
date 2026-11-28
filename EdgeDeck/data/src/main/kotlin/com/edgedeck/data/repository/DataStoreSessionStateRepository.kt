package com.edgedeck.data.repository

import androidx.datastore.core.DataStore
import com.edgedeck.data.store.SessionState
import com.edgedeck.domain.SessionStateRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** [SessionStateRepository] persisted in a DataStore. */
class DataStoreSessionStateRepository(private val store: DataStore<SessionState>) : SessionStateRepository {

    override val activeModelId: Flow<String?> = store.data.map { it.activeModelId }.distinctUntilChanged()

    override suspend fun setActiveModel(id: String?) {
        store.updateData { it.copy(activeModelId = id) }
    }
}
