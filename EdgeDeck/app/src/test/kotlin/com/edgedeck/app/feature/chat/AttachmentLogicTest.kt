package com.edgedeck.app.feature.chat

import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.Metric
import com.edgedeck.domain.ModalitySupport
import com.edgedeck.domain.ModelInspection
import com.edgedeck.app.feature.testEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

fun inspection(vision: Boolean = false, audio: Boolean = false, modalities: ModalitySupport? = null) = ModelInspection(
    modelType = "LLM", supportedBackends = listOf(BackendKind.CPU), npuBrand = null, npuSocName = null,
    maxContextTokens = null, minRuntimeVersion = null, textInput = true, visionInput = vision, audioInput = audio,
    supportsThinking = null, defaultTemperature = null, defaultTopK = null, defaultTopP = null, modalities = modalities,
)

fun img(id: String) = Attachment(id, AttachmentKind.IMAGE, "/a/$id.jpg", "image/jpeg", 1)
fun aud(id: String, ms: Long = 1000) = Attachment(id, AttachmentKind.AUDIO, "/a/$id.wav", "audio/wav", 1, durationMs = ms)

class AttachmentLogicTest {
    private val ready = EngineState.Ready("m", BackendKind.GPU, 1, Metric.Unavailable("t"))

    @Test fun `modalities drive the buttons and notes carry the evidence`() {
        val support = resolveAttachmentSupport(
            "m",
            inspection(modalities = ModalitySupport(vision = true, audio = false, visionEvidence = "ModelInfo: VISION", audioEvidence = "no tf_lite_audio_encoder section")),
        )
        val b = attachmentButtons(support)
        assertTrue(b.photo)
        assertTrue(b.camera)
        assertFalse(b.mic)
        assertEquals(1, b.notes.size)
        assertTrue(b.notes[0].contains("no audio encoder"))
        assertTrue(b.notes[0].contains("no tf_lite_audio_encoder section"))
    }

    @Test fun `modalities win over the ModelInfo flags`() {
        val support = resolveAttachmentSupport("m", inspection(vision = true, audio = true, modalities = ModalitySupport(false, false, "v", "a")))
        val b = attachmentButtons(support)
        assertFalse(b.any)
        assertEquals(2, b.notes.size)
    }

    @Test fun `falls back to visionInput and audioInput`() {
        val b = attachmentButtons(resolveAttachmentSupport("m", inspection(vision = false, audio = true)))
        assertFalse(b.photo)
        assertFalse(b.camera)
        assertTrue(b.mic)
        assertTrue(b.notes.single().contains("LiteRT-LM ModelInfo vision input: no"))
    }

    @Test fun `camera hidden without camera hardware`() {
        val b = attachmentButtons(resolveAttachmentSupport("m", inspection(vision = true)), hasCamera = false)
        assertTrue(b.photo)
        assertFalse(b.camera)
    }

    @Test fun `nothing loaded shows nothing, uninspected model explains why`() {
        assertEquals(AttachmentButtons.None, attachmentButtons(null))
        assertNull(resolveAttachmentSupport(EngineState.Idle, listOf(testEntry("m"))))
        val uninspected = attachmentButtons(resolveAttachmentSupport(ready, listOf(testEntry("m"))))
        assertFalse(uninspected.any)
        assertTrue(uninspected.notes.single().contains("not been inspected"))
    }

    @Test fun `support follows the loaded model from the library`() {
        val lib = listOf(testEntry("m").copy(inspection = inspection(vision = true)))
        val s = resolveAttachmentSupport(ready, lib)!!
        assertEquals("m", s.modelId)
        assertTrue(s.vision.supported)
        assertFalse(s.audio.supported)
    }

    @Test fun `max images enforcement`() {
        assertEquals(4, remainingImageSlots(emptyList(), 4))
        assertEquals(1, remainingImageSlots(listOf(img("1"), img("2"), img("3"), aud("x")), 4))
        assertEquals(0, remainingImageSlots(listOf(img("1"), img("2")), 2))
        // Settings value is clamped to 1..8.
        assertEquals(8, remainingImageSlots(emptyList(), 50))
        assertEquals(1, remainingImageSlots(emptyList(), 0))

        assertEquals(listOf("a", "b") to 1, limitToSlots(listOf("a", "b", "c"), 2))
        assertEquals(emptyList<String>() to 2, limitToSlots(listOf("a", "b"), 0))

        val added = addPending(listOf(img("1")), listOf(img("2"), aud("a"), img("3")), maxImages = 2)
        assertEquals(listOf("1", "2", "a"), added.pending.map { it.id })
        assertEquals(listOf("3"), added.rejected.map { it.id })
    }

    @Test fun `unsupported pending kinds`() {
        val visionOnly = resolveAttachmentSupport("m", inspection(vision = true))
        assertEquals(emptySet<AttachmentKind>(), unsupportedKinds(listOf(img("1")), visionOnly))
        assertEquals(setOf(AttachmentKind.AUDIO), unsupportedKinds(listOf(img("1"), aud("a")), visionOnly))
        assertEquals(setOf(AttachmentKind.IMAGE), unsupportedKinds(listOf(img("1")), null))
    }

    @Test fun `titles and durations`() {
        assertEquals("Photo", attachmentTitle(listOf(img("1"))))
        assertEquals("2 photos + Audio clip", attachmentTitle(listOf(img("1"), img("2"), aud("a"))))
        assertEquals("0:00", formatClipDuration(0))
        assertEquals("0:07", formatClipDuration(7_900))
        assertEquals("0:30", formatClipDuration(MAX_RECORDING_MS))
        assertEquals("1:05", formatClipDuration(65_000))
    }

    @Test fun `pcm level`() {
        assertEquals(0f, pcmLevel(ShortArray(10)), 0f)
        assertEquals(0f, pcmLevel(ShortArray(0)), 0f)
        assertEquals(1f, pcmLevel(ShortArray(4) { Short.MIN_VALUE }), 1e-6f)
        assertEquals(0.5f, pcmLevel(ShortArray(4) { 16384.toShort() }), 1e-4f)
    }

    @Test fun `npu text-only fallback disables image and mic buttons with a reason`() {
        val m = ModalitySupport(vision = true, audio = true, visionEvidence = "v", audioEvidence = "a")
        val fb = com.edgedeck.domain.EncoderFallback(
            changes = listOf("Images and audio off, text only"), originalError = "E1",
            attempts = listOf("vision encoder NPU, audio encoder NPU" to "E1"), textOnly = true, visionOff = true, audioOff = true,
        )
        val textOnly = EngineState.Ready("m", BackendKind.NPU, 1, Metric.Unavailable("t"), encoderFallback = fb)
        val support = resolveAttachmentSupport(textOnly, listOf(testEntry("m").copy(inspection = inspection(modalities = m))))!!
        assertFalse(support.supports(AttachmentKind.IMAGE))
        assertFalse(support.supports(AttachmentKind.AUDIO))
        val b = attachmentButtons(support)
        assertTrue(b.photo && b.mic)                        // still shown...
        assertFalse(b.photoEnabled || b.cameraEnabled || b.micEnabled) // ...but disabled
        assertTrue(b.notes.any { it.contains("first NPU attempt failed") })
        // Without a fallback nothing changes.
        val normal = resolveAttachmentSupport(ready, listOf(testEntry("m").copy(inspection = inspection(modalities = m))))!!
        assertTrue(normal.supports(AttachmentKind.IMAGE))
    }
}
