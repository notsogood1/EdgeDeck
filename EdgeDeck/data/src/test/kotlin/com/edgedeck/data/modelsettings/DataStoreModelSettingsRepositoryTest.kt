package com.edgedeck.data.modelsettings

import androidx.datastore.core.CorruptionException
import com.edgedeck.data.store.JsonStoreSerializer
import com.edgedeck.data.testing.InMemoryDataStore
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.ModelSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class DataStoreModelSettingsRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val full = ModelSettings(
        modelId = "m1",
        backend = BackendKind.NPU,
        params = GenerationParams(temperature = 0.3, topK = 12, topP = 0.9, seed = 7, maxOutputTokens = 512),
        systemPrompt = "Be terse.",
        cpuThreads = 6,
        maxNumTokens = 4096,
    )

    @Test fun updateObserveAndRemove() = runTest {
        val repo = DataStoreModelSettingsRepository(InMemoryDataStore(ModelSettingsState()))
        assertNull(repo.observe("m1").first())

        repo.update("m1") { it.copy(backend = BackendKind.GPU) }
        repo.update("m1") { it.copy(systemPrompt = "x") }
        repo.update("m2") { it.copy(cpuThreads = 2) }

        assertEquals(ModelSettings("m1", backend = BackendKind.GPU, systemPrompt = "x"), repo.observe("m1").first())
        assertEquals(setOf("m1", "m2"), repo.all.first().keys)

        repo.remove("m1")
        assertNull(repo.observe("m1").first())
        assertEquals(setOf("m2"), repo.all.first().keys)

        // Clearing every override drops the entry.
        repo.update("m2") { it.copy(cpuThreads = null) }
        assertTrue(repo.all.first().isEmpty())
    }

    @Test fun serializerRoundTrip() = runTest {
        val serializer = JsonStoreSerializer(ModelSettingsState.serializer(), ModelSettingsState())
        val state = ModelSettingsState(mapOf("m1" to full, "m2" to ModelSettings("m2", backend = BackendKind.CPU)))
        val out = ByteArrayOutputStream()
        serializer.writeTo(state, out)
        assertEquals(state, serializer.readFrom(ByteArrayInputStream(out.toByteArray())))
    }

    @Test(expected = CorruptionException::class)
    fun garbageIsReportedAsCorruption() = runTest {
        JsonStoreSerializer(ModelSettingsState.serializer(), ModelSettingsState())
            .readFrom(ByteArrayInputStream("{\"models\":{\"m1\":{\"modelId\":\"m1\",\"backend\":\"TPU9\"}}".encodeToByteArray()))
    }

    @Test fun fileStoreRoundTripsAcrossInstances() = runTest {
        val file = File(temp.root, "datastore/$MODEL_SETTINGS_FILE")
        val job1 = Job()
        val repo1 = DataStoreModelSettingsRepository(createModelSettingsDataStore(file, CoroutineScope(Dispatchers.IO + job1)))
        repo1.update("m1") { full }
        assertEquals(full, repo1.observe("m1").first())
        job1.cancelAndJoin() // DataStore allows one active instance per file.

        val job2 = Job()
        val repo2 = DataStoreModelSettingsRepository(createModelSettingsDataStore(file, CoroutineScope(Dispatchers.IO + job2)))
        assertEquals(full, repo2.observe("m1").first())
        job2.cancelAndJoin()
    }

    @Test fun corruptFileReadsAsEmpty() = runTest {
        val file = File(temp.root, "datastore/$MODEL_SETTINGS_FILE")
        file.parentFile!!.mkdirs()
        file.writeText("{not json")
        val job = Job()
        val repo = DataStoreModelSettingsRepository(createModelSettingsDataStore(file, CoroutineScope(Dispatchers.IO + job)))
        assertTrue(repo.all.first().isEmpty())
        repo.update("m1") { it.copy(backend = BackendKind.CPU) }
        assertEquals(BackendKind.CPU, repo.observe("m1").first()?.backend)
        job.cancelAndJoin()
    }
}
