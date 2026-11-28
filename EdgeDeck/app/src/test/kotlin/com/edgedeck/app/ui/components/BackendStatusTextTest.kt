package com.edgedeck.app.ui.components

import com.edgedeck.app.feature.performance.activeBackendStatus
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendState
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.Evidence
import com.edgedeck.domain.Metric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendStatusTextTest {
    private val yes = Evidence.Yes("ok")
    private val no = Evidence.No("no")

    // Old 5-argument constructor still compiles thanks to the new defaults.
    private fun status(kind: BackendKind = BackendKind.NPU, initialized: Evidence = no, error: String? = null) =
        BackendStatus(kind, yes, yes, initialized, no).let { if (error != null) it.copy(error = error) else it }

    @Test fun npuRowIsLabelledTpu() {
        assertEquals("TPU / NPU (Tensor)", backendDisplayName(BackendKind.NPU))
        assertEquals("CPU", backendDisplayName(BackendKind.CPU))
        assertEquals("TPU / NPU (Tensor): Supported", backendStateLine(status()))
    }

    @Test fun sixEvidenceRowsInLadderOrder() {
        val rows = backendEvidenceRows(status(initialized = yes))
        assertEquals(
            listOf("Available", "Supported by model", "Initialized", "Inference active", "Telemetry confirmed", "Physically verified"),
            rows.map { it.first },
        )
        assertEquals(BackendState.INITIALIZED, status(initialized = yes).state)
    }

    @Test fun physicalVerificationReadsNotVerifiedUntilYes() {
        val default = backendEvidenceRows(status()).last().second
        assertTrue(default is Evidence.No)
        assertEquals("$NOT_PHYSICALLY_VERIFIED.", default.detail)
        val unknown = physicalVerificationEvidence(Evidence.Unknown("TPU hook metrics missing"))
        assertTrue(unknown is Evidence.No)
        assertTrue(unknown.detail.startsWith(NOT_PHYSICALLY_VERIFIED))
        assertTrue(unknown.detail.contains("TPU hook metrics missing"))
        val verified = Evidence.Yes("Tensor G5 + hook metrics")
        assertEquals(verified, physicalVerificationEvidence(verified))
    }

    @Test fun errorTextOnlyInErrorState() {
        assertNull(backendErrorText(status()))
        val failed = status(error = "Dispatch library ABI mismatch")
        assertEquals(BackendState.ERROR, failed.state)
        assertEquals("Dispatch library ABI mismatch", backendErrorText(failed))
    }

    @Test fun activeBackendFollowsEngineState() {
        val list = listOf(status(BackendKind.CPU), status(BackendKind.NPU))
        assertNull(activeBackendStatus(EngineState.Idle, list))
        val ready = EngineState.Ready("m", BackendKind.NPU, 10, Metric.Unavailable("x"))
        assertEquals(BackendKind.NPU, activeBackendStatus(ready, list)?.kind)
        assertNull(activeBackendStatus(EngineState.Loading("m", BackendKind.GPU), list))
    }
}
