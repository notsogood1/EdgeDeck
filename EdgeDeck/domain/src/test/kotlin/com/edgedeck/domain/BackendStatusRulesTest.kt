package com.edgedeck.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendStatusRulesTest {
    private fun status(
        kind: BackendKind,
        device: DeviceProfile? = device(),
        model: ModelEntry? = entry(),
        state: EngineState = EngineState.Idle,
        telemetry: List<TelemetryConfirmation> = emptyList(),
        bench: Boolean = true,
        activity: List<InferenceActivity> = emptyList(),
        errors: Map<BackendKind, String> = emptyMap(),
        tpu: List<TpuTelemetry> = emptyList(),
    ) = BackendStatusRules.compute(device, model, state, telemetry, bench, activity, errors, tpu).single { it.kind == kind }

    private val npuModel = entry(inspection(backends = listOf(BackendKind.NPU), npuBrand = "GOOGLE_TENSOR", soc = "Tensor_G5"))

    @Test fun available() {
        assertTrue(status(BackendKind.CPU).available is Evidence.Yes)
        assertTrue(status(BackendKind.CPU, device = device(abis = listOf("x86_64"))).available is Evidence.No)
        assertTrue(status(BackendKind.GPU).available is Evidence.Yes)
        assertTrue(status(BackendKind.GPU, device = device(openCl = null)).available is Evidence.Unknown)
        assertTrue(status(BackendKind.GPU, device = device(openCl = false)).available is Evidence.No)
        assertTrue(status(BackendKind.NPU).available is Evidence.Yes)
        assertTrue(status(BackendKind.NPU, device = device(edgeTpu = null)).available is Evidence.Unknown)
        assertTrue(status(BackendKind.NPU, device = device(dispatch = false)).available is Evidence.No)
        // Qualcomm device: the Qualcomm runtime facts decide (Tensor dispatch presence is irrelevant).
        assertTrue(status(BackendKind.NPU, device = device(socManufacturer = "QTI", socModel = "SM8650", npuRuntime = qualcommFacts(missing = QNN_V81_LIBS))).available is Evidence.No)
        assertTrue(status(BackendKind.NPU, device = device(socManufacturer = "QTI", socModel = "SM8650")).available is Evidence.Unknown)
        assertTrue(status(BackendKind.NPU, device = device(socManufacturer = "Mediatek", socModel = "MT6991")).available is Evidence.No)
        assertTrue(status(BackendKind.CPU, device = null).available is Evidence.Unknown)
    }

    @Test fun supported() {
        assertTrue(status(BackendKind.CPU, model = null).supported is Evidence.Unknown)
        assertTrue(status(BackendKind.CPU).supported is Evidence.Yes)
        assertTrue(status(BackendKind.NPU).supported is Evidence.No)
        assertTrue(status(BackendKind.NPU, model = npuModel).supported is Evidence.Yes)
        assertTrue(status(BackendKind.NPU, model = npuModel, device = device(socModel = "Tensor G4")).supported is Evidence.No)
        assertTrue(status(BackendKind.CPU, model = entry(inspection = null, error = "x")).supported is Evidence.Unknown)
    }

    @Test fun initialized() {
        val ready = EngineState.Ready("m1", BackendKind.GPU, 1200, Metric.Unavailable("n/a"))
        assertTrue(status(BackendKind.GPU, state = ready).initialized is Evidence.Yes)
        assertTrue(status(BackendKind.CPU, state = ready).initialized is Evidence.No)
        val failed = EngineState.Failed("m1", BackendKind.NPU, "dispatch init failed")
        val ev = status(BackendKind.NPU, state = failed).initialized
        assertTrue(ev is Evidence.No && "dispatch init failed" in ev.detail)
        assertTrue(status(BackendKind.NPU, state = EngineState.Loading("m1", BackendKind.NPU)).initialized is Evidence.Unknown)
        assertTrue(status(BackendKind.CPU).initialized is Evidence.No)
    }

    @Test fun telemetry() {
        val t = TelemetryConfirmation("m1", BackendKind.GPU, 42, 18.5)
        val yes = status(BackendKind.GPU, telemetry = listOf(t)).telemetryConfirmed
        assertTrue(yes is Evidence.Yes && "per-op" in yes.detail && "42" in yes.detail)
        assertTrue(status(BackendKind.CPU, telemetry = listOf(t)).telemetryConfirmed is Evidence.No)
        assertTrue(status(BackendKind.GPU, telemetry = listOf(t.copy(decodeTokens = 0))).telemetryConfirmed is Evidence.No)
        assertTrue(status(BackendKind.GPU, telemetry = listOf(t.copy(modelId = "other"))).telemetryConfirmed is Evidence.No)
        assertTrue(status(BackendKind.GPU, bench = false).telemetryConfirmed is Evidence.Unknown)
    }

    @Test fun npuTelemetryIsNotTpuProof() {
        val t = TelemetryConfirmation("m1", BackendKind.NPU, 10, 20.0)
        val ev = status(BackendKind.NPU, model = npuModel, telemetry = listOf(t)).telemetryConfirmed
        assertTrue(ev is Evidence.Yes && "not proof" in ev.detail)
    }

    @Test fun inferenceActive() {
        val a = InferenceActivity("m1", BackendKind.CPU)
        assertTrue(status(BackendKind.CPU, activity = listOf(a)).inferenceActive is Evidence.Yes)
        assertTrue(status(BackendKind.GPU, activity = listOf(a)).inferenceActive is Evidence.No)
        assertTrue(status(BackendKind.CPU, activity = listOf(a.copy(modelId = "x"))).inferenceActive is Evidence.No)
    }

    @Test fun errorFromFailedInitOrGeneration() {
        val failed = EngineState.Failed("m1", BackendKind.NPU, "dispatch")
        val s1 = status(BackendKind.NPU, state = failed)
        assertTrue(s1.error!!.contains("dispatch"))
        assertEquals(BackendState.ERROR, s1.state)
        assertTrue(status(BackendKind.GPU, errors = mapOf(BackendKind.GPU to "oom")).error!!.contains("oom"))
        assertNull(status(BackendKind.CPU, errors = mapOf(BackendKind.GPU to "oom")).error)
    }

    @Test fun ladderTopsOutAtTelemetryConfirmedWithTpuHooksAsDetail() {
        val ready = EngineState.Ready("m1", BackendKind.NPU, 100, Metric.Unavailable("n/a"))
        val t = listOf(TelemetryConfirmation("m1", BackendKind.NPU, 10, 20.0))
        val a = listOf(InferenceActivity("m1", BackendKind.NPU))
        val tpu = listOf(TpuTelemetry("m1", 105.0, 20.681, 0L))

        val noTpu = status(BackendKind.NPU, model = npuModel, state = ready, telemetry = t, activity = a)
        assertEquals(BackendState.TELEMETRY_CONFIRMED, noTpu.state)
        val noTpuEv = noTpu.telemetryConfirmed
        assertTrue(noTpuEv is Evidence.Yes && "No Google Tensor TPU hook metrics" in noTpuEv.detail)

        val withTpu = status(BackendKind.NPU, model = npuModel, state = ready, telemetry = t, activity = a, tpu = tpu)
        assertEquals(BackendState.TELEMETRY_CONFIRMED, withTpu.state)
        val ev = withTpu.telemetryConfirmed
        assertTrue(ev is Evidence.Yes && "105.0 us" in ev.detail && "20.681 uJ" in ev.detail)

        // Hook dumps for another model or without values are not quoted.
        val other = status(BackendKind.NPU, model = npuModel, state = ready, telemetry = t, tpu = listOf(TpuTelemetry("x", 1.0, 1.0, 0L)))
        assertTrue("No Google Tensor TPU hook metrics" in other.telemetryConfirmed.detail)
        val empty = status(BackendKind.NPU, model = npuModel, state = ready, telemetry = t, tpu = listOf(TpuTelemetry("m1", null, null, 0L)))
        assertTrue("No Google Tensor TPU hook metrics" in empty.telemetryConfirmed.detail)

        // Hook metrics alone never confirm telemetry.
        assertTrue(status(BackendKind.NPU, model = npuModel, tpu = tpu).telemetryConfirmed is Evidence.No)
    }

    @Test fun ladderOrder() {
        assertEquals(
            listOf("Unavailable", "Available", "Supported", "Initialized", "Inference active", "Telemetry confirmed", "Error"),
            BackendState.entries.map { it.label },
        )
        val cpuTelemetry = listOf(TelemetryConfirmation("m1", BackendKind.CPU, 10, 20.0))
        assertEquals(BackendState.TELEMETRY_CONFIRMED, status(BackendKind.CPU, telemetry = cpuTelemetry).state)
    }
}
