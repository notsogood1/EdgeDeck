package com.edgedeck.app.feature.live

import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.Metric
import com.edgedeck.domain.ModalitySupport
import com.edgedeck.domain.ModelEntry
import com.edgedeck.domain.ModelInspection
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Locale
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveLogicTest {

    private fun entry(vision: Boolean, audio: Boolean, withModalities: Boolean = true) = ModelEntry(
        id = "m1", displayName = "M1", sourceName = "m1.litertlm", filePath = "/m1", sizeBytes = 1, sha256 = "0",
        importedAtEpochMs = 0,
        inspection = ModelInspection(
            modelType = "LLM", supportedBackends = listOf(BackendKind.CPU), npuBrand = null, npuSocName = null,
            maxContextTokens = null, minRuntimeVersion = null, textInput = true, visionInput = vision, audioInput = audio,
            supportsThinking = null, defaultTemperature = null, defaultTopK = null, defaultTopP = null,
            modalities = if (withModalities) ModalitySupport(vision, audio, "vision section", "audio section") else null,
        ),
    )

    private val ready = EngineState.Ready("m1", BackendKind.CPU, 1, Metric.Unavailable("x"))
    private val conv = Conversation("c1", "t", "m1", 0, 0)

    @Test fun capabilitiesComeFromModalitiesThenModelInfoFlags() {
        assertEquals(LiveCapabilities(true, false, "vision section", "audio section"), liveCapabilities(entry(true, false)))
        val fromFlags = liveCapabilities(entry(false, true, withModalities = false))
        assertEquals(false, fromFlags.vision)
        assertEquals(true, fromFlags.audio)
        val none = liveCapabilities(null)
        assertEquals(false, none.vision || none.audio)
    }

    @Test fun modeDependsOnModelAndPermissions() {
        val both = liveCapabilities(entry(true, true))
        assertEquals(LiveMode.VOICE_CAMERA, liveMode(both, micGranted = true, cameraGranted = true))
        assertEquals(LiveMode.VOICE, liveMode(both, micGranted = true, cameraGranted = false))
        assertEquals(LiveMode.CAMERA_TEXT, liveMode(both, micGranted = false, cameraGranted = true))
        assertEquals(LiveMode.NONE, liveMode(both, micGranted = false, cameraGranted = false))
        assertEquals(LiveMode.CAMERA_TEXT, liveMode(liveCapabilities(entry(true, false)), true, true))
        assertEquals(LiveMode.VOICE, liveMode(liveCapabilities(entry(false, true)), true, true))
    }

    @Test fun blocksExplainWhyLiveCannotRun() {
        val both = liveCapabilities(entry(true, true))
        assertEquals(LiveBlock.NoConversation, liveBlock(null, ready, both, LiveMode.VOICE))
        assertTrue(liveBlock(conv, EngineState.Idle, both, LiveMode.VOICE) is LiveBlock.EngineNotReady)
        assertEquals(LiveBlock.ModelMismatch("m1", "m2"), liveBlock(conv, ready.copy(modelId = "m2"), both, LiveMode.VOICE))
        val neither = liveCapabilities(entry(false, false))
        assertTrue(liveBlock(conv, ready, neither, LiveMode.NONE) is LiveBlock.Unsupported)
        assertTrue(liveBlock(conv, ready, both, LiveMode.NONE) is LiveBlock.PermissionsDenied)
        assertNull(liveBlock(conv, ready, both, LiveMode.VOICE_CAMERA))
        assertNull(liveBlock(conv.copy(modelId = null), ready, both, LiveMode.VOICE))
    }

    @Test fun notesSayWhatIsNotSent() {
        val visionOnly = liveCapabilities(entry(true, false))
        val notes = liveNotes(visionOnly, micGranted = true, cameraGranted = false)
        assertTrue(notes.any { it.contains("no audio input") })
        assertTrue(notes.any { it.contains("Camera permission") })
    }

    @Test fun replyAccumulatesLikeChat() {
        var r = LiveReply()
        r = r.apply(GenerationEvent.Token("Hi"))
        r = r.apply(GenerationEvent.Token(" there"))
        r = r.apply(GenerationEvent.Completed(testStats))
        r = r.apply(GenerationEvent.Token("ignored"))
        assertEquals("Hi there", r.text)
        assertEquals(2, r.chunks)
        assertEquals(testStats, r.stats)
        assertEquals(true, LiveReply(text = "x").interrupted(stoppedByUser = true, reason = null).stopped)
        assertTrue(liveStatsLine(testStats).contains("120 ms"))
        assertTrue(liveStatsLine(testStats).contains("decode (runtime) —"))
        assertNull(liveGenerationRecord("r", 0, "m1", "M1", BackendKind.CPU, LiveReply(text = "x", finished = true)))
    }

    @Test fun captionsAreHonestAboutWhatWasSent() {
        assertEquals("Voice sent to model as audio · 2.4 s · with camera frame", UserTurnCaption(null, 2400, true).describe())
        assertEquals("What is this?  (with camera frame)", UserTurnCaption("What is this?", null, true).describe())
        assertEquals(LIVE_VOICE_TITLE, liveTitle(""))
    }

    @Test fun offlineVoiceIsPreferred() {
        val us = Locale.US
        val voices = listOf(
            VoiceCandidate("net-hq", us, networkRequired = true, notInstalled = false, quality = 500),
            VoiceCandidate("local-lo", us, networkRequired = false, notInstalled = false, quality = 300),
            VoiceCandidate("local-hi", us, networkRequired = false, notInstalled = false, quality = 400),
            VoiceCandidate("local-missing", us, networkRequired = false, notInstalled = true, quality = 500),
            VoiceCandidate("gb-local", Locale.UK, networkRequired = false, notInstalled = false, quality = 500),
        )
        assertEquals("local-hi", pickOfflineVoice(voices, us)?.name)
        assertEquals("gb-local", pickOfflineVoice(voices.filter { it.locale != us || it.networkRequired }, us)?.name)
        assertNull(pickOfflineVoice(voices.filter { it.networkRequired }, us))
    }

    @Test fun imagesFitWithin1024OnTheLongEdge() {
        assertEquals(1024 to 768, fitWithin(4000, 3000))
        assertEquals(576 to 1024, fitWithin(1080, 1920))
        assertEquals(640 to 480, fitWithin(640, 480))
    }

    @Test fun wavHeaderIsPcm16Mono16k() {
        val pcmData = shortArrayOf(1, -2, 300, Short.MIN_VALUE)
        val bytes = wavBytes(pcmData, 16_000)
        assertEquals(44 + 8, bytes.size)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + 8, b.getInt(4))
        assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(bytes, 12, 4, Charsets.US_ASCII))
        assertEquals(16, b.getInt(16))
        assertEquals(1, b.getShort(20).toInt())
        assertEquals(1, b.getShort(22).toInt())
        assertEquals(16_000, b.getInt(24))
        assertEquals(32_000, b.getInt(28))
        assertEquals(2, b.getShort(32).toInt())
        assertEquals(16, b.getShort(34).toInt())
        assertEquals("data", String(bytes, 36, 4, Charsets.US_ASCII))
        assertEquals(8, b.getInt(40))
        assertEquals(1, b.getShort(44).toInt())
        assertEquals(-2, b.getShort(46).toInt())
        assertEquals(300, b.getShort(48).toInt())
        assertEquals(Short.MIN_VALUE, b.getShort(50))
    }

    @Test fun mediaStoreWritesIntoFilesDirAttachments() = runTest {
        val dir: File = Files.createTempDirectory("live").toFile()
        try {
            val store = FileLiveMediaStore(dir) { "x" }
            val audio = store.saveAudio(ShortArray(16_000), 16_000)
            assertEquals(AttachmentKind.AUDIO, audio.kind)
            assertEquals(File(dir, "attachments/live-x.wav").absolutePath, audio.filePath)
            assertEquals(44L + 32_000, audio.sizeBytes)
            assertEquals(1000L, audio.durationMs)
            assertEquals("audio/wav", audio.mimeType)
            val image = store.saveImage(CapturedFrame(byteArrayOf(1, 2, 3), 1024, 768, 0))
            assertEquals(AttachmentKind.IMAGE, image.kind)
            assertEquals(3L, image.sizeBytes)
            assertEquals(1024, image.widthPx)
            assertEquals(ATTACHMENT_SOURCE_LIVE, image.source)
            assertTrue(File(image.filePath).exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}

/** Code scanning alert #3: Live mode only speaks with a voice that reports it works offline. */
class TtsOfflineOnlyTest {
    @org.junit.Test fun onlineOrUnknownDefaultVoiceTurnsSpeechOff() {
        org.junit.Assert.assertTrue(TtsInfo.offlineOnly("Engine", "pkg", "v", "en-US", networkRequired = true) is TtsInfo.Unavailable)
        org.junit.Assert.assertTrue(TtsInfo.offlineOnly("Engine", "pkg", null, null, networkRequired = null) is TtsInfo.Unavailable)
        val ok = TtsInfo.offlineOnly("Engine", "pkg", "v", "en-US", networkRequired = false)
        org.junit.Assert.assertTrue(ok is TtsInfo.Ready && ok.networkRequired == false)
    }
}
