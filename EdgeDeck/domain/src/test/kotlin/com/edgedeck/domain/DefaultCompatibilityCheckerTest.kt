package com.edgedeck.domain

import com.edgedeck.domain.CompatibilityReport.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultCompatibilityCheckerTest {
    private val checker = DefaultCompatibilityChecker()

    @Test fun noInspectionIsUnknownWithError() {
        val r = checker.evaluate(entry(inspection = null, error = "bad header"), device())
        assertEquals(Verdict.UNKNOWN, r.overall)
        assertTrue(r.perBackend.values.all { it == Verdict.UNKNOWN })
        assertTrue(r.findings.any { "bad header" in it.message })
    }

    @Test fun cpuGpuModelCompatible() {
        val r = checker.evaluate(entry(), device())
        assertEquals(Verdict.COMPATIBLE, r.overall)
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.CPU])
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.GPU])
        assertEquals(Verdict.INCOMPATIBLE, r.perBackend[BackendKind.NPU])
    }

    @Test fun embeddingModelIsIncompatible() {
        val r = checker.evaluate(entry(inspection(modelType = "EMBEDDING")), device())
        assertEquals(Verdict.INCOMPATIBLE, r.overall)
        assertTrue(r.findings.any { it.severity == Severity.BLOCKER && "EMBEDDING" in it.message })
    }

    @Test fun noTextInputIsIncompatible() {
        assertEquals(Verdict.INCOMPATIBLE, checker.evaluate(entry(inspection(text = false)), device()).overall)
    }

    @Test fun npuMatchingSocIsCompatible() {
        val e = entry(inspection(backends = listOf(BackendKind.NPU), npuBrand = "GOOGLE_TENSOR", soc = "Tensor_G5"))
        val r = checker.evaluate(e, device(socModel = "Tensor G5"))
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.NPU])
        assertEquals(Verdict.INCOMPATIBLE, r.perBackend[BackendKind.CPU])
        assertEquals(Verdict.COMPATIBLE, r.overall)
    }

    @Test fun npuSocMismatchReportsBothNames() {
        val e = entry(inspection(backends = listOf(BackendKind.NPU), soc = "Tensor_G4"))
        val r = checker.evaluate(e, device(socModel = "Tensor G5"))
        assertEquals(Verdict.INCOMPATIBLE, r.perBackend[BackendKind.NPU])
        assertEquals(Verdict.INCOMPATIBLE, r.overall)
        assertTrue(r.findings.any { "Tensor_G4" in it.message && "Tensor G5" in it.message })
    }

    @Test fun npuWithoutSocNameIsUnknown() {
        val e = entry(inspection(backends = listOf(BackendKind.NPU), soc = null))
        assertEquals(Verdict.UNKNOWN, checker.evaluate(e, device()).perBackend[BackendKind.NPU])
    }

    @Test fun npuOtherBrandIsIncompatible() {
        val e = entry(inspection(backends = listOf(BackendKind.NPU), npuBrand = "OTHER_VENDOR", soc = "Tensor_G5"))
        assertEquals(Verdict.INCOMPATIBLE, checker.evaluate(e, device()).perBackend[BackendKind.NPU])
    }

    @Test fun npuMissingDispatchLibIsIncompatible() {
        val e = entry(inspection(backends = listOf(BackendKind.NPU), soc = "Tensor_G5"))
        assertEquals(Verdict.INCOMPATIBLE, checker.evaluate(e, device(dispatch = false)).perBackend[BackendKind.NPU])
    }

    @Test fun npuMissingVendorLibIsWarning() {
        val e = entry(inspection(backends = listOf(BackendKind.NPU), soc = "Tensor_G5"))
        assertEquals(Verdict.COMPATIBLE_WITH_WARNINGS, checker.evaluate(e, device(edgeTpu = false)).perBackend[BackendKind.NPU])
    }

    @Test fun gpuWithoutOpenClIsWarning() {
        val r = checker.evaluate(entry(), device(openCl = false))
        assertEquals(Verdict.COMPATIBLE_WITH_WARNINGS, r.perBackend[BackendKind.GPU])
        assertEquals(Verdict.COMPATIBLE, r.overall)
    }

    @Test fun newerMinRuntimeBlocks() {
        val r = checker.evaluate(entry(inspection(minRuntime = "0.19.0")), device())
        assertEquals(Verdict.INCOMPATIBLE, r.overall)
        assertTrue(r.perBackend.values.all { it == Verdict.INCOMPATIBLE })
    }

    @Test fun equalOrOlderMinRuntimeOk() {
        assertEquals(Verdict.COMPATIBLE, checker.evaluate(entry(inspection(minRuntime = "0.18.1")), device()).overall)
        assertEquals(Verdict.COMPATIBLE, checker.evaluate(entry(inspection(minRuntime = "0.9")), device()).overall)
    }

    @Test fun unparseableMinRuntimeWarns() {
        val r = checker.evaluate(entry(inspection(minRuntime = "abc")), device())
        assertEquals(Verdict.COMPATIBLE_WITH_WARNINGS, r.overall)
    }

    @Test fun ramWarningAndBlocker() {
        val ram = 10_000L
        assertEquals(Verdict.COMPATIBLE_WITH_WARNINGS, checker.evaluate(entry(size = 7_000), device(totalRam = ram)).overall)
        assertEquals(Verdict.INCOMPATIBLE, checker.evaluate(entry(size = 9_500), device(totalRam = ram)).overall)
        assertEquals(Verdict.COMPATIBLE, checker.evaluate(entry(size = 5_000), device(totalRam = ram)).overall)
    }

    @Test fun nonArm64Blocks() {
        val r = checker.evaluate(entry(), device(abis = listOf("x86_64")))
        assertEquals(Verdict.INCOMPATIBLE, r.overall)
        val r2 = checker.evaluate(entry(inspection = null), device(abis = listOf("x86_64")))
        assertEquals(Verdict.INCOMPATIBLE, r2.overall)
    }
}
