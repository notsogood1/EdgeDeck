package com.edgedeck.data.repository

import androidx.datastore.core.DataStore
import com.edgedeck.data.store.PerformanceLogState
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.PerformanceRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [PerformanceLogRepository] persisted in a DataStore. Records are kept newest first and
 * capped at [capacity]; the oldest are dropped when the cap is exceeded.
 */
class DataStorePerformanceLogRepository(
    private val store: DataStore<PerformanceLogState>,
    private val capacity: Int = DEFAULT_CAPACITY,
) : PerformanceLogRepository {

    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    override val records: Flow<List<PerformanceRecord>> = store.data.map { it.records }

    override suspend fun add(record: PerformanceRecord) {
        store.updateData { state ->
            val merged = (state.records.filterNot { it.id == record.id } + record)
                .sortedByDescending { it.epochMs }
                .take(capacity)
            state.copy(records = merged)
        }
    }

    override suspend fun clear() {
        store.updateData { PerformanceLogState() }
    }

    companion object {
        /** Default number of records retained. */
        const val DEFAULT_CAPACITY = 500
    }
}
