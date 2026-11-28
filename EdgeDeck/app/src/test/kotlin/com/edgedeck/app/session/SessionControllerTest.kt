package com.edgedeck.app.session

import com.edgedeck.app.FakeEngine
import com.edgedeck.app.FakeLibrary
import com.edgedeck.app.FakePerfLog
import com.edgedeck.app.FakeSession
import com.edgedeck.app.FakeSettings
import com.edgedeck.app.model
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.Metric
import com.edgedeck.domain.MetricSource
import com.edgedeck.domain.PerformanceRecord
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionControllerTest {
    private val engine = FakeEngine()
    private val library = FakeLibrary(listOf(model("a", "Alpha"), model("b", "Beta")))
    private val settings = FakeSettings(AppSettings(preferredBackend = BackendKind.GPU))
    private val session = FakeSession()
    private val perfLog = FakePerfLog()

    private fun TestScope.controller() = SessionController(
        engine, library, settings, session, perfLog,
        scope = backgroundScope,
        clock = { 42L },
        newId = { "id-1" },
    )

    @Test fun nullBackendUsesPreferredFromSettings() = runTest {
        controller().loadModel("a")
        assertEquals(listOf("a" to BackendKind.GPU), engine.loads)
        assertEquals(settings.settings.value, engine.lastSettings)
    }

    @Test fun successRecordsLoadAndSetsActiveModel() = runTest {
        engine.result = { m, b -> EngineState.Ready(m.id, b, 1234, Metric.Measured(0.9, MetricSource.RUNTIME)) }
        val c = controller()
        val state = c.loadModel("b", BackendKind.NPU)

        assertTrue(state is EngineState.Ready)
        assertEquals("b", session.activeModelId.value)
        assertEquals("Beta", c.activeModel.first()?.displayName)
        val record = perfLog.records.value.single()
        assertEquals(PerformanceRecord.Kind.LOAD, record.kind)
        assertEquals(BackendKind.NPU, record.backend)
        assertEquals(1234L, record.loadWallMs)
        assertEquals(0.9, record.runtimeInitSec!!, 0.0)
        assertEquals("id-1", record.id)
        assertEquals(42L, record.epochMs)
        assertEquals("Beta", record.modelName)
    }

    @Test fun unavailableRuntimeInitIsStoredAsNullNotZero() = runTest {
        controller().loadModel("a", BackendKind.CPU)
        assertNull(perfLog.records.value.single().runtimeInitSec)
    }

    @Test fun failureIsRecordedAndNeverRetriedOnAnotherBackend() = runTest {
        engine.result = { m, b -> EngineState.Failed(m.id, b, "NPU dispatch library not found") }
        val state = controller().loadModel("a", BackendKind.NPU)

        assertEquals(EngineState.Failed("a", BackendKind.NPU, "NPU dispatch library not found"), state)
        assertEquals(listOf("a" to BackendKind.NPU), engine.loads)
        assertNull(session.activeModelId.value)
        val record = perfLog.records.value.single()
        assertEquals(PerformanceRecord.Kind.LOAD_FAILED, record.kind)
        assertEquals("NPU dispatch library not found", record.error)
    }

    @Test fun engineExceptionBecomesFailedState() = runTest {
        engine.result = { _, _ -> throw IllegalStateException("boom") }
        val state = controller().loadModel("a", BackendKind.GPU)
        assertEquals(EngineState.Failed("a", BackendKind.GPU, "boom"), state)
        assertEquals(1, engine.loads.size)
        assertEquals(PerformanceRecord.Kind.LOAD_FAILED, perfLog.records.value.single().kind)
    }

    @Test fun missingModelFailsWithoutCallingEngine() = runTest {
        val state = controller().loadModel("zzz", BackendKind.CPU)
        assertTrue(state is EngineState.Failed)
        assertTrue(engine.loads.isEmpty())
        assertEquals(PerformanceRecord.Kind.LOAD_FAILED, perfLog.records.value.single().kind)
    }

    @Test fun unloadDelegatesAndKeepsSelection() = runTest {
        val c = controller()
        c.loadModel("a")
        c.unload()
        assertEquals(1, engine.unloads)
        assertEquals(EngineState.Idle, c.engineState.value)
        assertEquals("a", session.activeModelId.value)
    }

    @Test fun activeModelIsNullWhenEntryDeleted() = runTest {
        val c = controller()
        c.loadModel("a")
        library.delete("a")
        assertNull(c.activeModel.first())
    }
}
