package com.edgedeck.app.feature.home

import com.edgedeck.app.model
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.DeviceProfile
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.Metric
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.PerformanceRecord
import com.edgedeck.domain.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStateTest {
    private val profile = DeviceProfile(
        manufacturer = "Google", model = "Pixel 10", socManufacturer = "Google", socModel = "Tensor G5",
        sdkInt = 37, supportedAbis = listOf("arm64-v8a"), totalRamBytes = 12_000_000_000,
        npuDispatchLibraryPresent = true, vendorEdgeTpuLibraryPresent = null, openClLibraryPresent = true,
        runtimeVersion = "0.18.1",
    )
    private val models = listOf(model("a", size = 1_000), model("b", size = 2_000))

    private fun report(npu: Verdict) = CompatibilityReport(
        overall = Verdict.COMPATIBLE,
        perBackend = mapOf(BackendKind.CPU to Verdict.COMPATIBLE, BackendKind.NPU to npu),
        findings = listOf(CompatibilityReport.Finding(CompatibilityReport.Severity.BLOCKER, "Not compiled for Tensor G5")),
    )

    private fun build(
        engine: EngineState = EngineState.Idle,
        active: ModelEntry? = null,
        list: List<ModelEntry> = models,
        settings: AppSettings = AppSettings(),
        records: List<PerformanceRecord> = emptyList(),
        device: DeviceInfo = DeviceInfo.Loaded(profile),
        selection: HomeSelection = HomeSelection(),
        evaluate: (ModelEntry, DeviceProfile) -> CompatibilityReport = { _, _ -> report(Verdict.INCOMPATIBLE) },
    ) = buildHomeState(engine, emptyList(), active, list, settings, records, device, selection, evaluate)

    @Test fun emptyLibraryBlocksLoading() {
        val s = build(list = emptyList())
        assertNull(s.selectedModel)
        assertFalse(s.canLoad)
        assertEquals(0, s.libraryCount)
        assertEquals(0L, s.libraryTotalBytes)
    }

    @Test fun summaryAndDefaultSelection() {
        val s = build(active = models[1])
        assertEquals("b", s.selectedModel?.id)
        assertEquals(2, s.libraryCount)
        assertEquals(3_000L, s.libraryTotalBytes)
        assertEquals(BackendKind.CPU, s.selectedBackend)
        assertTrue(s.canLoad)
    }

    @Test fun explicitSelectionWinsOverSettings() {
        val s = build(selection = HomeSelection("a", BackendKind.GPU), settings = AppSettings(preferredBackend = BackendKind.CPU))
        assertEquals("a", s.selectedModel?.id)
        assertEquals(BackendKind.GPU, s.selectedBackend)
    }

    @Test fun incompatibleNpuIsDisabledWithReasonButNotSwitched() {
        val s = build(selection = HomeSelection(backend = BackendKind.NPU))
        assertEquals(BackendKind.NPU, s.selectedBackend)
        assertEquals(Verdict.INCOMPATIBLE, s.verdict?.verdict)
        assertFalse(s.canLoad)
        assertNotNull(s.loadBlockedReason)
        assertEquals(1, s.verdict?.findings?.size)
    }

    @Test fun unknownVerdictWhileDeviceLoadingDoesNotBlock() {
        val s = build(device = DeviceInfo.Loading, selection = HomeSelection(backend = BackendKind.NPU))
        assertNull(s.verdict?.verdict)
        assertTrue(s.canLoad)
    }

    @Test fun checkerFailureIsReportedNotThrown() {
        val s = build(evaluate = { _, _ -> error("bad") })
        assertNull(s.verdict?.verdict)
        assertTrue(s.verdict?.unavailableReason!!.contains("bad"))
    }

    @Test fun loadingAndAlreadyLoadedBlock() {
        assertFalse(build(engine = EngineState.Loading("a", BackendKind.CPU)).canLoad)
        val ready = EngineState.Ready("a", BackendKind.CPU, 10, Metric.Unavailable("off"))
        val s = build(engine = ready, active = models[0])
        assertFalse(s.canLoad)
        assertTrue(s.canUnload)
        assertEquals("Model a", s.engineModelName)
        // Same model on another backend is an explicit new load.
        assertTrue(build(engine = ready, active = models[0], selection = HomeSelection(backend = BackendKind.GPU)).canLoad)
    }

    @Test fun failedStateKeepsRealMessage() {
        val s = build(engine = EngineState.Failed("a", BackendKind.NPU, "dlopen failed"))
        assertEquals("Failed on NPU", s.engine.headline())
        assertTrue(s.canUnload)
    }

    @Test fun lastGenerationIsNewestGenerationRecord() {
        fun rec(id: String, t: Long, kind: PerformanceRecord.Kind, gen: Boolean = true) = PerformanceRecord(
            id = id, epochMs = t, modelId = "a", modelName = "A", backend = BackendKind.CPU, kind = kind,
            generation = if (gen) GenerationStats(BackendKind.CPU) else null,
        )
        val records = listOf(
            rec("1", 1, PerformanceRecord.Kind.GENERATION),
            rec("2", 3, PerformanceRecord.Kind.GENERATION),
            rec("3", 5, PerformanceRecord.Kind.LOAD, gen = false),
        )
        assertEquals("2", lastGenerationRecord(records)?.id)
        assertNull(lastGenerationRecord(emptyList()))
    }
}
