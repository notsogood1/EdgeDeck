package com.edgedeck.inference

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ModelInspection
import com.edgedeck.domain.NpuSocSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LiteRtLmBundleReaderTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun fixture(): File {
        val url = requireNotNull(javaClass.classLoader?.getResource("fixtures/stamp_tensor_g5.litertlm")) {
            "fixture missing (regenerate with tools/make_stamp_fixture.py)"
        }
        return File(url.toURI())
    }

    @Test fun readsStampFromBuilderMadeContainer() {
        val stamp = LiteRtLmBundleReader.readBuildStamp(fixture())
        assertEquals(LiteRtLmBundleReader.BuildStamp("Google", "Tensor_G5", 0), stamp)
    }

    @Test fun nonContainerAndTruncatedFilesYieldNull() {
        val junk = temp.newFile("junk.litertlm").apply { writeBytes(ByteArray(64) { it.toByte() }) }
        assertNull(LiteRtLmBundleReader.readBuildStamp(junk))
        val truncated = temp.newFile("cut.litertlm").apply { writeBytes(fixture().readBytes().copyOf(200)) }
        assertNull(LiteRtLmBundleReader.readBuildStamp(truncated))
        assertNull(LiteRtLmBundleReader.readBuildStamp(File(temp.root, "missing.litertlm")))
    }

    @Test fun parseStampLayout() {
        val bytes = ByteArray(250)
        "Google".toByteArray().copyInto(bytes, 0)
        "Tensor_G5".toByteArray().copyInto(bytes, 125)
        assertEquals("Google" to "Tensor_G5", LiteRtLmBundleReader.parseStamp(bytes))
        assertNull(LiteRtLmBundleReader.parseStamp(ByteArray(250)))           // empty fields
        assertNull(LiteRtLmBundleReader.parseStamp(ByteArray(100)))           // too short
        val binary = bytes.copyOf().also { it[126] = 0x01 }
        assertNull(LiteRtLmBundleReader.parseStamp(binary))                    // non-printable
    }

    @Test fun fileNameFallback() {
        assertEquals("Google" to "Tensor_G5", LiteRtLmBundleReader.socFromFileName("gemma-4-E2B-it_Google_Tensor_G5.litertlm"))
        assertEquals("Google" to "Tensor_G5", LiteRtLmBundleReader.socFromFileName("Gemma3-1B-IT_q8_ekv1280_Google_Tensor_G5.litertlm"))
        assertEquals("Google" to "Tensor_G6", LiteRtLmBundleReader.socFromFileName("x_google_tensor_g6.litertlm"))
        assertNull(LiteRtLmBundleReader.socFromFileName("gemma-4-E2B-it.litertlm"))
    }

    @Test fun qualcommFileNameFallback() {
        assertEquals("Qualcomm" to "SM8750", LiteRtLmBundleReader.socFromFileName("Gemma3-1B-IT_q4_ekv1280_sm8750.litertlm"))
        assertEquals("Qualcomm" to "SM8850", LiteRtLmBundleReader.socFromFileName("model_sm8850.litertlm"))
        assertEquals("Qualcomm" to "SM8750", LiteRtLmBundleReader.socFromFileName("model_SM8750_int4.litertlm"))
        assertEquals("Qualcomm" to "SM8850", LiteRtLmBundleReader.socFromFileName("gemma_Qualcomm_SM8850.litertlm"))
        assertEquals("Qualcomm" to "QCS8275", LiteRtLmBundleReader.socFromFileName("gemma-4-E2B-it_Qualcomm_QCS8275.litertlm"))
        // Not a SoC suffix.
        assertNull(LiteRtLmBundleReader.socFromFileName("model_sm88500.litertlm"))
        assertNull(LiteRtLmBundleReader.socFromFileName("smart8750.litertlm"))
    }

    @Test fun qualcommFileNameResolvesAsMarkedFallback() {
        val hint = LiteRtLmBundleReader.socFromFileName("Gemma3-1B-IT_q4_ekv1280_sm8750.litertlm")
        val resolved = SocResolution.apply(inspection(), null, hint)
        assertEquals("SM8750", resolved.npuSocName)
        assertEquals("QUALCOMM", resolved.npuBrand)
        assertEquals(NpuSocSource.FILE_NAME_FALLBACK, resolved.npuSocSource)
    }

    private fun inspection(soc: String? = null, brand: String? = null, source: NpuSocSource? = null) = ModelInspection(
        modelType = "LLM", supportedBackends = listOf(BackendKind.CPU, BackendKind.NPU),
        npuBrand = brand, npuSocName = soc, maxContextTokens = null, minRuntimeVersion = null,
        textInput = true, visionInput = false, audioInput = false, supportsThinking = null,
        defaultTemperature = null, defaultTopK = null, defaultTopP = null, npuSocSource = source,
    )

    @Test fun resolutionOrderModelInfoThenStampThenFileName() {
        val stamp = LiteRtLmBundleReader.BuildStamp("Google", "Tensor_G5", 0)
        val hint = "Google" to "Tensor_G9"

        val fromInfo = SocResolution.apply(inspection("Tensor_G5", "GOOGLE_TENSOR", NpuSocSource.MODEL_INFO), stamp, hint)
        assertEquals(NpuSocSource.MODEL_INFO, fromInfo.npuSocSource)

        val fromStamp = SocResolution.apply(inspection(), stamp, hint)
        assertEquals("Tensor_G5", fromStamp.npuSocName)
        assertEquals("GOOGLE_TENSOR", fromStamp.npuBrand)
        assertEquals(NpuSocSource.LITERT_BUILD_STAMP, fromStamp.npuSocSource)

        val fromName = SocResolution.apply(inspection(), null, hint)
        assertEquals("Tensor_G9", fromName.npuSocName)
        assertEquals(NpuSocSource.FILE_NAME_FALLBACK, fromName.npuSocSource)

        val none = SocResolution.apply(inspection(), null, null)
        assertNull(none.npuSocName)
        assertNull(none.npuSocSource)
    }

    /** Runs only where the official 3.2 GB bundle is present (set EDGEDECK_G5_BUNDLE or use ~/edgedeck/inspect). */
    @Test fun officialTensorG5BundleCarriesStamp() {
        val path = System.getenv("EDGEDECK_G5_BUNDLE")
            ?: "${System.getProperty("user.home")}/edgedeck/inspect/gemma-4-E2B-it_Google_Tensor_G5.litertlm"
        val file = File(path)
        assumeTrue("official bundle not present", file.isFile)
        val stamp = LiteRtLmBundleReader.readBuildStamp(file)
        assertEquals("Google", stamp?.socManufacturer)
        assertEquals("Tensor_G5", stamp?.socModel)
    }
}
