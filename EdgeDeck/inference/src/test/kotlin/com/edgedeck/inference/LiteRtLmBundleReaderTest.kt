package com.edgedeck.inference

import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ModelInspection
import com.edgedeck.domain.NpuSocSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    // ---- section list (model_type) and modality evidence

    private fun resource(name: String): File =
        File(requireNotNull(javaClass.classLoader?.getResource("fixtures/$name")) { "fixture $name missing" }.toURI())

    @Test fun readsSectionModelTypesFromStampFixture() {
        assertEquals(listOf("tf_lite_prefill_decode"), LiteRtLmBundleReader.readSectionModelTypes(fixture()))
        val sections = LiteRtLmBundleReader.readSections(fixture())!!
        assertEquals(1, sections.size)
        assertEquals(3, sections[0].dataType)
    }

    /** Built by tools/make_multimodal_fixture.py with litert_lm_builder. */
    @Test fun readsMultimodalSectionTypes() {
        assertEquals(
            listOf(
                "tf_lite_prefill_decode", "tf_lite_vision_encoder", "tf_lite_vision_adapter",
                "tf_lite_audio_encoder_hw", "tf_lite_audio_adapter",
            ),
            LiteRtLmBundleReader.readSectionModelTypes(resource("sections_multimodal.litertlm")),
        )
        // No LiteRtStamp in these sections.
        assertNull(LiteRtLmBundleReader.readBuildStamp(resource("sections_multimodal.litertlm")))
    }

    @Test fun sectionListNullForNonContainers() {
        val junk = temp.newFile("junk2.litertlm").apply { writeBytes(ByteArray(64) { it.toByte() }) }
        assertNull(LiteRtLmBundleReader.readSectionModelTypes(junk))
        val truncated = temp.newFile("cut2.litertlm").apply { writeBytes(fixture().readBytes().copyOf(200)) }
        assertNull(LiteRtLmBundleReader.readSectionModelTypes(truncated))
        assertNull(LiteRtLmBundleReader.readSectionModelTypes(File(temp.root, "missing.litertlm")))
    }

    @Test fun modalityFromModelInfoWithSectionEvidence() {
        val types = LiteRtLmBundleReader.readSectionModelTypes(resource("sections_multimodal.litertlm"))
        val m = ModalityResolution.resolve(infoVision = true, infoAudio = true, sectionTypes = types)
        assertTrue(m.vision); assertTrue(m.audio)
        assertTrue(m.visionEvidence, m.visionEvidence.startsWith(ModalityResolution.MODEL_INFO))
        assertTrue(m.visionEvidence.contains("tf_lite_vision_encoder, tf_lite_vision_adapter"))
        assertTrue(m.audioEvidence.contains("tf_lite_audio_encoder_hw, tf_lite_audio_adapter"))
    }

    @Test fun modalityFallsBackToSectionsAndMarksSource() {
        val types = listOf("tf_lite_prefill_decode", "tf_lite_vision_encoder", "tf_lite_audio_adapter")
        val m = ModalityResolution.resolve(infoVision = false, infoAudio = false, sectionTypes = types)
        assertTrue(m.vision)
        assertTrue(m.visionEvidence, m.visionEvidence.startsWith("Bundle sections (fallback"))
        // An adapter without an encoder is not audio support.
        assertFalse(m.audio)
        assertTrue(m.audioEvidence.contains("no audio encoder section"))
    }

    @Test fun modalityTextOnlyAndUnreadableSections() {
        val textOnly = ModalityResolution.resolve(false, false, listOf("tf_lite_prefill_decode"))
        assertFalse(textOnly.vision); assertFalse(textOnly.audio)
        val unreadable = ModalityResolution.resolve(false, true, null)
        assertFalse(unreadable.vision)
        assertTrue(unreadable.visionEvidence.contains("unreadable"))
        assertTrue(unreadable.audio)
        assertTrue(unreadable.audioEvidence.contains("unreadable"))
    }

    @Test fun modalityApplyKeepsInputFlagsConsistent() {
        val base = inspection()
        val applied = ModalityResolution.apply(base, listOf("tf_lite_vision_encoder", "tf_lite_audio_encoder"))
        assertTrue(applied.visionInput); assertTrue(applied.audioInput)
        assertEquals(applied.visionInput, applied.modalities!!.vision)
        assertEquals(applied.audioInput, applied.modalities!!.audio)
        val none = ModalityResolution.apply(base, emptyList())
        assertFalse(none.visionInput); assertFalse(none.audioInput)
        assertFalse(none.modalities!!.vision)
    }

    /** Runs only where the official bundle is present (set EDGEDECK_G5_BUNDLE or use ~/edgedeck/inspect). */
    @Test fun officialTensorG5BundleListsVisionAndAudioSections() {
        val path = System.getenv("EDGEDECK_G5_BUNDLE")
            ?: "${System.getProperty("user.home")}/edgedeck/inspect/gemma-4-E2B-it_Google_Tensor_G5.litertlm"
        val file = File(path)
        assumeTrue("official bundle not present", file.isFile)
        val types = LiteRtLmBundleReader.readSectionModelTypes(file)!!
        for (t in listOf("tf_lite_prefill_decode", "tf_lite_vision_encoder", "tf_lite_vision_adapter",
            "tf_lite_audio_encoder_hw", "tf_lite_audio_adapter")) {
            assertTrue("$t missing from $types", t in types)
        }
        val m = ModalityResolution.resolve(false, false, types)
        assertTrue(m.vision); assertTrue(m.audio)
    }

    @Test fun npuCompiledSectionsOfPlainFixturesAreEmptyAndJunkIsNull() {
        assertEquals(emptyList<String>(), LiteRtLmBundleReader.readNpuCompiledSections(resource("sections_multimodal.litertlm")))
        val junk = temp.newFile("junk3.litertlm").apply { writeBytes(ByteArray(64) { it.toByte() }) }
        assertNull(LiteRtLmBundleReader.readNpuCompiledSections(junk))
    }

    /** Runs only where the official bundle is present; matches a per-section DISPATCH_OP byte count of the file. */
    @Test fun officialTensorG5BundleOnlyDecoderIsNpuCompiled() {
        val path = System.getenv("EDGEDECK_G5_BUNDLE")
            ?: "${System.getProperty("user.home")}/edgedeck/inspect/gemma-4-E2B-it_Google_Tensor_G5.litertlm"
        val file = File(path)
        assumeTrue("official bundle not present", file.isFile)
        assertEquals(
            listOf("tf_lite_prefill_decode", "tf_lite_mtp_drafter", "tf_lite_vision_encoder", "tf_lite_audio_encoder_hw", "tf_lite_audio_adapter"),
            LiteRtLmBundleReader.readNpuCompiledSections(file),
        )
    }

    /** Code scanning alert #2: the reader never allocates more than its caps for stamps and strings. */
    @Test fun stampAndStringCapsAreSmall() {
        assertTrue(LiteRtLmBundleReader.MAX_STAMP_BYTES in 250..4096)
        assertTrue(LiteRtLmBundleReader.MAX_STRING_BYTES <= 4096)
        // A real container still reads normally with the caps in place.
        assertEquals("Tensor_G5", LiteRtLmBundleReader.readBuildStamp(fixture())?.socModel)
        assertEquals(listOf("tf_lite_prefill_decode"), LiteRtLmBundleReader.readSectionModelTypes(fixture()))
    }
}
