package com.edgedeck.data.repository

import com.edgedeck.data.store.PerformanceLogState
import com.edgedeck.data.store.SessionState
import com.edgedeck.data.testing.InMemoryDataStore
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.PerformanceRecord
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SimpleRepositoriesTest {

    private fun record(id: Int) = PerformanceRecord(
        id = "r$id",
        epochMs = id.toLong(),
        modelId = "m",
        modelName = "Model",
        backend = BackendKind.CPU,
        kind = PerformanceRecord.Kind.GENERATION,
    )

    @Test
    fun performanceLogKeepsNewestWithinCapacity() = runTest {
        val log = DataStorePerformanceLogRepository(InMemoryDataStore(PerformanceLogState()), capacity = 3)
        (1..5).forEach { log.add(record(it)) }

        assertEquals(listOf("r5", "r4", "r3"), log.records.first().map { it.id })

        log.clear()
        assertEquals(emptyList<PerformanceRecord>(), log.records.first())
    }

    @Test
    fun performanceLogDefaultCapacityIs500() = runTest {
        val log = DataStorePerformanceLogRepository(InMemoryDataStore(PerformanceLogState()))
        (1..510).forEach { log.add(record(it)) }

        val records = log.records.first()
        assertEquals(500, records.size)
        assertEquals("r510", records.first().id)
        assertEquals("r11", records.last().id)
    }

    @Test
    fun settingsUpdateAppliesTransform() = runTest {
        val repo = DataStoreSettingsRepository(InMemoryDataStore(AppSettings()))
        repo.update { it.copy(preferredBackend = BackendKind.GPU, cpuThreads = 6) }

        val settings = repo.settings.first()
        assertEquals(BackendKind.GPU, settings.preferredBackend)
        assertEquals(6, settings.cpuThreads)
    }

    @Test
    fun sessionStoresActiveModel() = runTest {
        val repo = DataStoreSessionStateRepository(InMemoryDataStore(SessionState()))
        assertNull(repo.activeModelId.first())
        repo.setActiveModel("m1")
        assertEquals("m1", repo.activeModelId.first())
        repo.setActiveModel(null)
        assertNull(repo.activeModelId.first())
    }
}
