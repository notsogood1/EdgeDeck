package com.edgedeck.domain

import com.edgedeck.domain.CompatibilityReport.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verdicts and backend evidence on a US Galaxy S26 (SM8850), plus regression checks for the Tensor G5 path. */
class QualcommCompatibilityTest {
    private val checker = DefaultCompatibilityChecker()

    private val tensorG5Model = entry(
        inspection(
            backends = listOf(BackendKind.CPU, BackendKind.GPU, BackendKind.NPU),
            npuBrand = "GOOGLE_TENSOR", soc = "Tensor_G5", socSource = NpuSocSource.LITERT_BUILD_STAMP,
        ),
    )
    private val sm8750Model = entry(
        inspection(
            backends = listOf(BackendKind.CPU, BackendKind.GPU, BackendKind.NPU),
            npuBrand = "QUALCOMM", soc = "sm8750", socSource = NpuSocSource.FILE_NAME_FALLBACK,
        ),
    )
    private val sm8750NpuOnly = entry(inspection(backends = listOf(BackendKind.NPU), npuBrand = "QUALCOMM", soc = "sm8750"))
    /** SoC as in litert-community/Gemma3-1B-IT `Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm`. */
    private val sm8850Model = entry(inspection(backends = listOf(BackendKind.NPU), npuBrand = "QUALCOMM", soc = "sm8850"))

    private fun npuStatus(device: DeviceProfile, model: ModelEntry?) =
        BackendStatusRules.compute(device, model, EngineState.Idle, emptyList(), true).single { it.kind == BackendKind.NPU }

    // ---- Compatibility verdicts ---------------------------------------------------------------

    @Test fun tensorModelOnS26() {
        val r = checker.evaluate(tensorG5Model, s26())
        assertEquals(Verdict.INCOMPATIBLE, r.perBackend[BackendKind.NPU])
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.CPU])
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.GPU])
        assertTrue(r.findings.any { it.severity == Severity.BLOCKER && "Tensor_G5" in it.message && "SM8850" in it.message })
    }

    @Test fun sm8750ModelOnS26IsIncompatibleOnNpuButUsableOnCpuGpu() {
        val r = checker.evaluate(sm8750Model, s26())
        assertEquals(Verdict.INCOMPATIBLE, r.perBackend[BackendKind.NPU])
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.CPU])
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.GPU])
        val blocker = r.findings.single { it.severity == Severity.BLOCKER }.message
        assertTrue(blocker, "sm8750" in blocker && "SM8850" in blocker)
        assertTrue(blocker, "Hexagon V79" in blocker && "Hexagon V81" in blocker)
        assertTrue(blocker, "AOT-compiled for SM8850 is required" in blocker)
        assertTrue(blocker, "does not apply to LiteRT-LM LLM bundles" in blocker)
        assertFalse(blocker, "published" in blocker)
    }

    @Test fun sm8750NpuOnlyModelOnS26IsIncompatibleOverall() {
        assertEquals(Verdict.INCOMPATIBLE, checker.evaluate(sm8750NpuOnly, s26()).overall)
    }

    @Test fun sm8850ModelWithQnnLibs() {
        val r = checker.evaluate(sm8850Model, s26())
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.NPU])
        assertEquals(Verdict.COMPATIBLE, r.overall)
    }

    @Test fun sm8850ModelWithoutQnnLibs() {
        val r = checker.evaluate(sm8850Model, s26(npuRuntime = qualcommFacts(missing = QNN_V81_LIBS)))
        assertEquals(Verdict.INCOMPATIBLE, r.perBackend[BackendKind.NPU])
        val blockers = r.findings.filter { it.severity == Severity.BLOCKER }.map { it.message }
        assertTrue(blockers.toString(), blockers.any { "Qualcomm QNN runtime (libQnnHtp.so) is not bundled in this build" in it })
        assertTrue(blockers.any { "libQnnSystem.so" in it })
        assertTrue(blockers.any { "libQnnHtpV81Skel.so" in it })
    }

    @Test fun sm8850ModelVariants() {
        val noDispatch = checker.evaluate(sm8850Model, s26(npuRuntime = qualcommFacts(dispatch = false)))
        assertEquals(Verdict.INCOMPATIBLE, noDispatch.perBackend[BackendKind.NPU])
        assertTrue(noDispatch.findings.any { "libLiteRtDispatch_Qualcomm.so" in it.message })
        assertEquals(Verdict.UNKNOWN, checker.evaluate(sm8850Model, s26(npuRuntime = null)).perBackend[BackendKind.NPU])
        assertEquals(
            Verdict.COMPATIBLE_WITH_WARNINGS,
            checker.evaluate(sm8850Model, s26(npuRuntime = qualcommFacts(fastRpc = false))).perBackend[BackendKind.NPU],
        )
        assertEquals(Verdict.COMPATIBLE, checker.evaluate(sm8850Model, s26(npuRuntime = qualcommFacts(fastRpc = null))).perBackend[BackendKind.NPU])
        // Model SoC written as "Qualcomm_SM8850" still matches.
        val alt = entry(inspection(backends = listOf(BackendKind.NPU), npuBrand = "QUALCOMM", soc = "Qualcomm_SM8850"))
        assertEquals(Verdict.COMPATIBLE, checker.evaluate(alt, s26()).perBackend[BackendKind.NPU])
    }

    @Test fun genericCpuGpuModelOnS26() {
        val r = checker.evaluate(entry(), s26())
        assertEquals(Verdict.COMPATIBLE, r.overall)
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.CPU])
        assertEquals(Verdict.COMPATIBLE, r.perBackend[BackendKind.GPU])
        assertEquals(Verdict.INCOMPATIBLE, r.perBackend[BackendKind.NPU])
        assertEquals(Verdict.COMPATIBLE_WITH_WARNINGS, checker.evaluate(entry(), s26(openCl = false)).perBackend[BackendKind.GPU])
    }

    @Test fun npuWithoutSocNameOnS26IsUnknownAndNamesRequiredSoc() {
        val r = checker.evaluate(entry(inspection(backends = listOf(BackendKind.NPU), npuBrand = "QUALCOMM")), s26())
        assertEquals(Verdict.UNKNOWN, r.perBackend[BackendKind.NPU])
        assertTrue(r.findings.any { "SM8850 is required" in it.message })
    }

    @Test fun unknownHexagonIsUnknown() {
        val m = entry(inspection(backends = listOf(BackendKind.NPU), npuBrand = "QUALCOMM", soc = "SM9999"))
        val d = s26(socModel = "SM9999", npuRuntime = qualcommFacts(hexagon = null))
        assertEquals(Verdict.UNKNOWN, checker.evaluate(m, d).perBackend[BackendKind.NPU])
    }

    @Test fun qualcommModelOnTensorStaysIncompatibleWithBothNames() {
        val r = checker.evaluate(sm8750NpuOnly, device())
        assertEquals(Verdict.INCOMPATIBLE, r.perBackend[BackendKind.NPU])
        assertTrue(r.findings.any { "QUALCOMM" in it.message && "sm8750" in it.message && "Tensor G5" in it.message })
    }

    // ---- Tensor G5 regression: verdicts unchanged ---------------------------------------------

    @Test fun tensorG5VerdictsUnchanged() {
        val pixel = device()
        val npu = entry(inspection(backends = listOf(BackendKind.NPU), npuBrand = "GOOGLE_TENSOR", soc = "Tensor_G5"))
        assertEquals(Verdict.COMPATIBLE, checker.evaluate(npu, pixel).perBackend[BackendKind.NPU])
        assertEquals(Verdict.COMPATIBLE, checker.evaluate(tensorG5Model, pixel).overall)
        assertEquals(Verdict.INCOMPATIBLE, checker.evaluate(npu, device(socModel = "Tensor G4")).perBackend[BackendKind.NPU])
        assertEquals(Verdict.INCOMPATIBLE, checker.evaluate(npu, device(dispatch = false)).perBackend[BackendKind.NPU])
        assertEquals(Verdict.COMPATIBLE_WITH_WARNINGS, checker.evaluate(npu, device(edgeTpu = false)).perBackend[BackendKind.NPU])
        assertEquals(Verdict.COMPATIBLE, checker.evaluate(npu, device(edgeTpu = null)).perBackend[BackendKind.NPU])
        assertEquals(Verdict.UNKNOWN, checker.evaluate(entry(inspection(backends = listOf(BackendKind.NPU))), pixel).perBackend[BackendKind.NPU])
        // Qualcomm facts on a Tensor device are ignored by the Tensor rules.
        assertEquals(
            Verdict.COMPATIBLE,
            checker.evaluate(npu, device(npuRuntime = qualcommFacts(missing = QNN_V81_LIBS))).perBackend[BackendKind.NPU],
        )
    }

    @Test fun tensorG5BackendEvidenceUnchanged() {
        val pixel = device()
        val npu = entry(inspection(backends = listOf(BackendKind.NPU), npuBrand = "GOOGLE_TENSOR", soc = "Tensor_G5"))
        val s = npuStatus(pixel, npu)
        assertTrue(s.available is Evidence.Yes)
        assertEquals(
            "Google Tensor SoC (SOC_MANUFACTURER=\"Google\", SOC_MODEL=\"Tensor G5\"), dispatch library in APK, vendor libedgetpu_litert.so present.",
            s.available.detail,
        )
        assertTrue(s.supported is Evidence.Yes)
        assertTrue(npuStatus(device(socModel = "Tensor G4"), npu).supported is Evidence.No)
    }

    // ---- Backend evidence on the S26 ----------------------------------------------------------

    @Test fun s26NpuAvailability() {
        val yes = npuStatus(s26(), null).available
        assertTrue(yes is Evidence.Yes)
        assertTrue(yes.detail, "Snapdragon 8 Elite Gen 5" in yes.detail && "Hexagon V81" in yes.detail && "libQnnHtpV81Skel.so" in yes.detail)

        val noQnn = npuStatus(s26(npuRuntime = qualcommFacts(missing = listOf("libQnnHtp.so", "libQnnSystem.so"))), null).available
        assertTrue(noQnn is Evidence.No)
        assertTrue(noQnn.detail, "Qualcomm QNN runtime (libQnnHtp.so) is not bundled in this build" in noQnn.detail)
        assertTrue("libQnnSystem.so" in noQnn.detail)

        val noDispatch = npuStatus(s26(npuRuntime = qualcommFacts(dispatch = false)), null).available
        assertTrue(noDispatch is Evidence.No && "libLiteRtDispatch_Qualcomm.so" in noDispatch.detail)

        val noFastRpc = npuStatus(s26(npuRuntime = qualcommFacts(fastRpc = false)), null).available
        assertTrue(noFastRpc is Evidence.No && "libcdsprpc.so" in noFastRpc.detail)

        assertTrue(npuStatus(s26(npuRuntime = qualcommFacts(fastRpc = null)), null).available is Evidence.Unknown)
        assertTrue(npuStatus(s26(npuRuntime = null), null).available is Evidence.Unknown)

        val v69 = npuStatus(
            s26(socModel = "SM8450", npuRuntime = qualcommFacts(hexagon = HexagonVersion.V69, missing = listOf("libQnnHtpV69Stub.so", "libQnnHtpV69Skel.so"))),
            null,
        ).available
        assertTrue(v69 is Evidence.No && "V73, V75, V79 and V81" in v69.detail)

        val unknownSoc = npuStatus(s26(socModel = "SM9999", npuRuntime = qualcommFacts(hexagon = null)), null).available
        assertTrue(unknownSoc is Evidence.No && "not in EdgeDeck's SoC catalog" in unknownSoc.detail)
    }

    @Test fun s26NpuSupportedByModel() {
        val tensor = npuStatus(s26(), tensorG5Model).supported
        assertTrue(tensor is Evidence.No)
        assertTrue(tensor.detail, "Google Tensor" in tensor.detail && "Tensor_G5" in tensor.detail && "SM8850" in tensor.detail)
        assertTrue(tensor.detail, NpuSocSource.LITERT_BUILD_STAMP.label in tensor.detail)

        val sm8750 = npuStatus(s26(), sm8750Model).supported
        assertTrue(sm8750 is Evidence.No)
        assertTrue(sm8750.detail, NpuSocSource.FILE_NAME_FALLBACK.label in sm8750.detail)
        assertTrue(sm8750.detail, "Hexagon V79" in sm8750.detail && "AOT-compiled for SM8850 is required" in sm8750.detail)

        assertTrue(npuStatus(s26(), sm8850Model).supported is Evidence.Yes)
        assertTrue(npuStatus(s26(), entry()).supported is Evidence.No)
    }

    @Test fun s26GpuEvidenceMentionsAdreno() {
        val gpu = BackendStatusRules.compute(s26(), null, EngineState.Idle, emptyList(), true).single { it.kind == BackendKind.GPU }
        assertTrue(gpu.available is Evidence.Yes && "Adreno" in gpu.available.detail)
        val pixelGpu = BackendStatusRules.compute(device(), null, EngineState.Idle, emptyList(), true).single { it.kind == BackendKind.GPU }
        assertFalse("Adreno" in pixelGpu.available.detail)
    }
}
