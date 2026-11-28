package com.edgedeck.domain

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSettingsTest {
    private val global = AppSettings(
        preferredBackend = BackendKind.GPU,
        cpuThreads = 4,
        maxNumTokens = 2048,
        useRuntimeCacheDir = false,
        runtimeBenchmarkEnabled = false,
        nativeLogSeverity = "WARNING",
        tensorTelemetryHooks = false,
        defaultParams = GenerationParams(temperature = 0.5),
        defaultSystemPrompt = "global prompt",
    )

    @Test fun noPerModelSettingsMeansGlobal() {
        assertSame(global, effectiveSettings(global, null))
        assertEquals(global, effectiveSettings(global, ModelSettings("m1")))
    }

    @Test fun setFieldsOverrideAndNullFieldsFallBack() {
        val params = GenerationParams(temperature = 1.2, topK = 10)
        val e = effectiveSettings(global, ModelSettings("m1", backend = BackendKind.NPU, params = params, cpuThreads = 8))
        assertEquals(BackendKind.NPU, e.preferredBackend)
        assertEquals(params, e.defaultParams)
        assertEquals(8, e.cpuThreads)
        assertEquals(2048, e.maxNumTokens)
        assertEquals("global prompt", e.defaultSystemPrompt)
    }

    @Test fun globalOnlyOptionsAlwaysComeFromGlobal() {
        val e = effectiveSettings(global, ModelSettings("m1", backend = BackendKind.CPU, maxNumTokens = 8192, systemPrompt = ""))
        assertEquals(false, e.useRuntimeCacheDir)
        assertEquals(false, e.runtimeBenchmarkEnabled)
        assertEquals("WARNING", e.nativeLogSeverity)
        assertEquals(false, e.tensorTelemetryHooks)
        assertEquals(8192, e.maxNumTokens)
        // An explicit blank prompt is an override, not "unset".
        assertEquals("", e.defaultSystemPrompt)
    }

    @Test fun backendPrecedenceIsExplicitThenRememberedThenGlobal() {
        val remembered = ModelSettings("m1", backend = BackendKind.NPU)
        assertEquals(BackendKind.CPU, effectiveBackend(global, remembered, BackendKind.CPU))
        assertEquals(BackendKind.NPU, effectiveBackend(global, remembered))
        assertEquals(BackendKind.GPU, effectiveBackend(global, null))
        assertEquals(BackendKind.GPU, effectiveBackend(global, ModelSettings("m1")))
    }

    @Test fun paramsAndPromptHelpers() {
        assertEquals(GenerationParams(temperature = 0.5), effectiveParams(global, null))
        assertEquals(2.0, effectiveParams(global, ModelSettings("m1", params = GenerationParams(temperature = 9.0))).temperature, 0.0)
        assertEquals("global prompt", effectiveSystemPrompt(global, null))
        assertEquals("model prompt", effectiveSystemPrompt(global, ModelSettings("m1", systemPrompt = "model prompt")))
    }

    @Test fun updatedWithForcesIdAndDropsEmptyEntries() {
        val start = mapOf("m1" to ModelSettings("m1", backend = BackendKind.GPU))
        val renamed = start.updatedWith("m2") { it.copy(modelId = "other", cpuThreads = 2) }
        assertEquals(ModelSettings("m2", cpuThreads = 2), renamed["m2"])
        assertNull(renamed["other"])
        val cleared = start.updatedWith("m1") { it.copy(backend = null) }
        assertTrue("m1" !in cleared)
    }

    @Test fun inMemoryRepository() = runTest {
        val repo = InMemoryModelSettingsRepository()
        assertNull(repo.observe("m1").first())
        repo.update("m1") { it.copy(backend = BackendKind.NPU) }
        repo.update("m1") { it.copy(systemPrompt = "hi") }
        assertEquals(ModelSettings("m1", backend = BackendKind.NPU, systemPrompt = "hi"), repo.observe("m1").first())
        assertEquals(setOf("m1"), repo.all.first().keys)
        repo.remove("m1")
        assertNull(repo.observe("m1").first())
    }
}
