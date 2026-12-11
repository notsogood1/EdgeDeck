package com.edgedeck.domain

import com.edgedeck.domain.CompatibilityReport.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NpuTargetCompatibilityTest {
    private val checker = DefaultCompatibilityChecker()

    @Test fun pixel10TensorG5RemainsTheNpuTarget() {
        val model = entry(
            inspection(
                backends = listOf(BackendKind.CPU, BackendKind.GPU, BackendKind.NPU),
                npuBrand = "GOOGLE_TENSOR",
                soc = "Tensor_G5",
            ),
        )
        val report = checker.evaluate(model, device())
        assertEquals(Verdict.COMPATIBLE, report.perBackend[BackendKind.NPU])
        assertTrue(BackendStatusRules.available(BackendKind.NPU, device()) is Evidence.Yes)
    }

    @Test fun nonTensorNpuIsExplicitlyUnsupported() {
        val model = entry(
            inspection(
                backends = listOf(BackendKind.CPU, BackendKind.GPU, BackendKind.NPU),
                npuBrand = "OTHER_VENDOR",
                soc = "Other_Soc",
            ),
        )
        val report = checker.evaluate(model, unsupportedDevice("Other_Soc"))
        assertEquals(Verdict.INCOMPATIBLE, report.perBackend[BackendKind.NPU])
        assertTrue(report.findings.any {
            it.severity == Severity.BLOCKER && "Pixel 10 (Google Tensor G5)" in it.message
        })
        val available = BackendStatusRules.available(BackendKind.NPU, unsupportedDevice())
        assertTrue(available is Evidence.No && "not bundled" in available.detail)
    }

    @Test fun onlyTensorG5ModelTargetsAreCompatibleOnTheCurrentNpu() {
        val differentTensor = entry(
            inspection(
                backends = listOf(BackendKind.NPU),
                npuBrand = "GOOGLE_TENSOR",
                soc = "Tensor_G4",
            ),
        )
        assertEquals(Verdict.INCOMPATIBLE, checker.evaluate(differentTensor, device()).perBackend[BackendKind.NPU])
    }
}
