package com.edgedeck.app.feature.live

import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.PerformanceRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveControllerTest {

    private class Env(scope: CoroutineScope, messages: List<com.edgedeck.domain.ChatMessage> = emptyList()) {
        val engine = LiveFakeEngine()
        val conversations = LiveFakeConversations(listOf(Conversation("c1", "New chat", "m1", 0, 0, messages = messages)))
        val perf = LiveFakePerfLog()
        val speaker = FakeSpeaker()
        val media = FakeMediaStore()
        var frame: CapturedFrame? = CapturedFrame(ByteArray(10), 1024, 768, 0)
        private var ids = 0
        val controller = LiveController(
            engine = engine,
            conversations = conversations,
            perfLog = perf,
            speaker = speaker,
            media = media,
            frames = { frame },
            scope = scope,
            modelName = { "Model $it" },
            clock = { 1_000L },
            newId = { "id${ids++}" },
        ).apply { conversationId = "c1" }

        fun conv() = conversations.get("c1")
    }

    private fun TestScope.env() = Env(backgroundScope)

    @Test fun voiceTurnStreamsSpeaksSentencesAndPersists() = runTest {
        val e = env()
        e.controller.onPcm(utterance())
        runCurrent()

        // USER message: exact empty text, the voice as an audio attachment, sent to the engine.
        val user = e.conv().messages.single()
        assertEquals(ChatRole.USER, user.role)
        assertEquals("", user.text)
        assertEquals(listOf(AttachmentKind.AUDIO), user.attachments.map { it.kind })
        assertEquals(LIVE_VOICE_TITLE, e.conv().title)
        assertEquals(1, e.engine.generated.size)
        assertEquals(user, e.engine.generated.single().messages.last())
        assertEquals(LivePhase.THINKING, e.controller.state.value.phase)
        assertNotNull(e.controller.state.value.user?.audioMs)

        e.engine.events.send(GenerationEvent.Token("Hello there. How"))
        runCurrent()
        assertEquals(listOf("Hello there."), e.speaker.spoken)
        assertEquals("Hello there. How", e.controller.state.value.reply)
        assertEquals(LivePhase.RESPONDING, e.controller.state.value.phase)

        e.engine.events.send(GenerationEvent.Token(" are you?"))
        e.engine.events.send(GenerationEvent.Completed(testStats))
        runCurrent()
        assertEquals(listOf("Hello there.", "How are you?"), e.speaker.spoken)

        val model = e.conv().messages.last()
        assertEquals(ChatRole.MODEL, model.role)
        assertEquals("Hello there. How are you?", model.text)
        assertEquals(testStats, model.stats)
        assertFalse(model.stopped)
        val record = e.perf.records.value.single()
        assertEquals(PerformanceRecord.Kind.GENERATION, record.kind)
        assertEquals("Model m1", record.modelName)
        assertTrue(e.controller.state.value.replyStats!!.contains("120 ms"))

        // The turn stays in RESPONDING until speech has played out.
        assertEquals(LivePhase.RESPONDING, e.controller.state.value.phase)
        e.speaker.finish()
        runCurrent()
        assertEquals(LivePhase.IDLE, e.controller.state.value.phase)
        assertEquals(1, e.controller.state.value.completedTurns)
    }

    @Test fun cameraFrameIsAttachedBeforeTheAudio() = runTest {
        val e = env()
        e.controller.attachCameraFrame = true
        e.controller.onPcm(utterance())
        runCurrent()
        val user = e.conv().messages.single()
        assertEquals(listOf(AttachmentKind.IMAGE, AttachmentKind.AUDIO), user.attachments.map { it.kind })
        assertEquals(1024, user.attachments.first().widthPx)
        assertEquals(true, e.controller.state.value.user?.withImage)
    }

    @Test fun noFrameMeansNoImageAttachment() = runTest {
        val e = env()
        e.controller.attachCameraFrame = true
        e.frame = null
        e.controller.onPcm(utterance())
        runCurrent()
        assertEquals(listOf(AttachmentKind.AUDIO), e.conv().messages.single().attachments.map { it.kind })
        assertEquals(false, e.controller.state.value.user?.withImage)
    }

    @Test fun bargeInStopsSpeechAndGenerationAndStartsTheNextTurn() = runTest {
        val e = env()
        e.controller.onPcm(utterance())
        runCurrent()
        e.engine.events.send(GenerationEvent.Token("First sentence. Second"))
        runCurrent()
        assertTrue(e.speaker.speaking.value)

        // The user talks over the reply.
        e.controller.onPcm(tone(300))
        runCurrent()
        assertEquals(1, e.speaker.stops)
        assertEquals(1, e.engine.stops)

        // The runtime's Stopped event was persisted as a stopped MODEL message with its partial text.
        val model = e.conv().messages.last()
        assertEquals(ChatRole.MODEL, model.role)
        assertTrue(model.stopped)
        assertEquals("First sentence. Second", model.text)
        assertEquals(listOf("First sentence."), e.speaker.spoken)

        // The interrupting speech becomes the next turn once the user pauses.
        e.controller.onPcm(noise(900, seed = 5L))
        runCurrent()
        assertEquals(2, e.engine.generated.size)
        assertEquals(
            listOf(ChatRole.USER, ChatRole.MODEL, ChatRole.USER),
            e.conv().messages.map { it.role },
        )
    }

    @Test fun lateTokensAfterBargeInAreNotSpoken() = runTest {
        val e = env()
        e.engine.onStop = null // runtime is slow to acknowledge the stop
        e.controller.onPcm(utterance())
        runCurrent()
        e.engine.events.send(GenerationEvent.Token("One. "))
        runCurrent()
        e.controller.onPcm(tone(300))
        runCurrent()
        e.engine.events.send(GenerationEvent.Token("Two. Three. "))
        e.engine.events.send(GenerationEvent.Stopped(testStats))
        runCurrent()
        assertEquals(listOf("One."), e.speaker.spoken)
        assertEquals("One. Two. Three. ", e.conv().messages.last().text)
        assertTrue(e.conv().messages.last().stopped)
    }

    @Test fun withBargeInOffSpeechDuringTheReplyIsIgnored() = runTest {
        val e = env()
        e.controller.bargeInEnabled = false
        e.controller.onPcm(utterance())
        runCurrent()
        e.engine.events.send(GenerationEvent.Token("Talking now. "))
        runCurrent()
        e.controller.onPcm(pcm(tone(500), noise(900)))
        runCurrent()
        assertEquals(0, e.speaker.stops)
        assertEquals(0, e.engine.stops)
        assertEquals(1, e.engine.generated.size)
        assertEquals(0f, e.controller.state.value.level)
    }

    @Test fun speechWhileThinkingDoesNotInterrupt() = runTest {
        val e = env()
        e.controller.onPcm(utterance())
        runCurrent()
        assertEquals(LivePhase.THINKING, e.controller.state.value.phase)
        e.controller.onPcm(pcm(tone(500), noise(900)))
        runCurrent()
        assertEquals(0, e.engine.stops)
        assertEquals(1, e.engine.generated.size)
    }

    @Test fun nothingIsSentWhenNoModelIsReady() = runTest {
        val e = env()
        e.engine.state.value = EngineState.Idle
        e.controller.onPcm(utterance())
        runCurrent()
        assertTrue(e.conv().messages.isEmpty())
        assertEquals(0, e.engine.generated.size)
        assertTrue(e.controller.state.value.notice!!.contains("No model is loaded"))
        assertEquals(LivePhase.IDLE, e.controller.state.value.phase)
    }

    @Test fun nothingIsSentForAnotherModelsConversation() = runTest {
        val e = env()
        e.engine.state.value = EngineState.Ready("other", com.edgedeck.domain.BackendKind.GPU, 1, com.edgedeck.domain.Metric.Unavailable("x"))
        e.controller.onPcm(utterance())
        runCurrent()
        assertTrue(e.conv().messages.isEmpty())
        assertEquals(0, e.engine.generated.size)
    }

    @Test fun typedQuestionGoesWithTheCameraFrame() = runTest {
        val e = env()
        e.controller.attachCameraFrame = true
        assertFalse(e.controller.submitText("   "))
        assertTrue(e.controller.submitText("What is this?"))
        runCurrent()
        val user = e.conv().messages.single()
        assertEquals("What is this?", user.text)
        assertEquals(listOf(AttachmentKind.IMAGE), user.attachments.map { it.kind })
        assertEquals("What is this?", e.conv().title)
        assertEquals("What is this?", e.controller.state.value.user?.text)
    }

    @Test fun runtimeErrorIsPersistedAndNotSpoken() = runTest {
        val e = env()
        e.controller.onPcm(utterance())
        runCurrent()
        e.engine.events.send(GenerationEvent.Error("boom"))
        runCurrent()
        val model = e.conv().messages.last()
        assertEquals("boom", model.error)
        assertTrue(e.speaker.spoken.isEmpty())
        assertEquals("boom", e.perf.records.value.single().error)
        assertEquals(LivePhase.IDLE, e.controller.state.value.phase)
    }

    @Test fun pauseStopsEverything() = runTest {
        val e = env()
        e.controller.onPcm(utterance())
        runCurrent()
        e.engine.events.send(GenerationEvent.Token("Hi. "))
        runCurrent()
        e.controller.pause()
        runCurrent()
        assertEquals(1, e.speaker.stops)
        assertEquals(1, e.engine.stops)
        assertTrue(e.conv().messages.last().stopped)
        assertFalse(e.controller.state.value.listening)
    }
}
