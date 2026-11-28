package com.edgedeck.app.feature.chat

import com.edgedeck.app.feature.TestAttachmentStore
import com.edgedeck.app.feature.TestChecker
import com.edgedeck.app.feature.TestConversations
import com.edgedeck.app.feature.TestEngine
import com.edgedeck.app.feature.TestLibrary
import com.edgedeck.app.feature.TestPerfLog
import com.edgedeck.app.feature.TestProbe
import com.edgedeck.app.feature.TestSessionState
import com.edgedeck.app.feature.TestSettings
import com.edgedeck.app.feature.testEntry
import com.edgedeck.app.session.SessionController
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationEvent
import com.edgedeck.domain.GenerationStats
import com.edgedeck.domain.InMemoryModelSettingsRepository
import com.edgedeck.domain.Metric
import com.edgedeck.domain.PerformanceRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    private lateinit var engine: TestEngine
    private lateinit var conversations: TestConversations
    private lateinit var perfLog: TestPerfLog
    private lateinit var vm: ChatViewModel

    private val stats = GenerationStats(
        backend = BackendKind.GPU,
        wallTtftMs = 150,
        runtimeDecodeTokens = 2,
        runtimeDecodeTokPerSec = 12.5,
        streamedChunks = 2,
    )

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        engine = TestEngine()
        engine.state.value = EngineState.Ready("m1", BackendKind.GPU, 100, Metric.Unavailable("test"))
        conversations = TestConversations(listOf(Conversation("c1", "New chat", "m1", 0, 0)))
        perfLog = TestPerfLog()
        val library = TestLibrary(listOf(testEntry("m1", "Gemma Test")))
        val settings = TestSettings()
        val session = SessionController(engine, library, settings, TestSessionState(), perfLog)
        vm = ChatViewModel(
            conversations, library, settings, perfLog, engine, session,
            InMemoryModelSettingsRepository(), TestChecker(), TestProbe(), TestAttachmentStore(),
        )
        var t = 1_000L
        vm.clock = { t++ }
        var n = 0
        vm.newId = { "id-${n++}" }
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test fun `streams tokens live, persists once on completion, records perf and titles chat`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        assertTrue(vm.send("What is the capital of France?"))
        advanceUntilIdle()

        // User message persisted before generation, conversation titled from it.
        val afterSend = conversations.get("c1")!!
        assertEquals(1, afterSend.messages.size)
        assertEquals(ChatRole.USER, afterSend.messages[0].role)
        assertEquals("What is the capital of France?", afterSend.title)
        assertEquals(afterSend.messages, engine.generated.single().messages)
        assertTrue(vm.generating.value)

        engine.events.send(GenerationEvent.Token("Par"))
        engine.events.send(GenerationEvent.Token("is"))
        advanceUntilIdle()
        assertEquals("Paris", vm.streaming.value?.text)
        // Not persisted per token.
        assertEquals(1, conversations.get("c1")!!.messages.size)

        engine.events.send(GenerationEvent.Completed(stats))
        engine.events.close()
        advanceUntilIdle()

        val done = conversations.get("c1")!!
        assertEquals(2, done.messages.size)
        val reply = done.messages[1]
        assertEquals(ChatRole.MODEL, reply.role)
        assertEquals("Paris", reply.text)
        assertEquals(stats, reply.stats)
        assertFalse(reply.stopped)
        assertNull(reply.error)
        assertNull(vm.streaming.value)
        assertFalse(vm.generating.value)

        val record = perfLog.records.value.single()
        assertEquals(PerformanceRecord.Kind.GENERATION, record.kind)
        assertEquals(stats, record.generation)
        assertEquals(BackendKind.GPU, record.backend)
        assertEquals("m1", record.modelId)
        assertEquals("Gemma Test", record.modelName)
    }

    @Test fun `title is only derived from the first user message`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        vm.send("First question")
        advanceUntilIdle()
        engine.events.send(GenerationEvent.Completed(stats))
        advanceUntilIdle()
        assertEquals("First question", conversations.get("c1")!!.title)

        assertTrue(vm.send("Second question"))
        advanceUntilIdle()
        engine.events.send(GenerationEvent.Completed(stats))
        advanceUntilIdle()
        assertEquals("First question", conversations.get("c1")!!.title)
        assertEquals(4, conversations.get("c1")!!.messages.size)
    }

    @Test fun `stop asks the engine and stores the Stopped stats`() = runTest(dispatcher) {
        engine.onStop = {
            engine.events.trySend(GenerationEvent.Stopped(stats))
            engine.events.close()
        }
        vm.bind("c1")
        advanceUntilIdle()
        vm.send("Tell me a long story")
        advanceUntilIdle()
        engine.events.send(GenerationEvent.Token("Once upon"))
        advanceUntilIdle()

        vm.stop()
        advanceUntilIdle()

        assertEquals(1, engine.stopCalls)
        val reply = conversations.get("c1")!!.messages.last()
        assertEquals("Once upon", reply.text)
        assertTrue(reply.stopped)
        assertEquals(stats, reply.stats)
        assertEquals(stats, perfLog.records.value.single().generation)
        assertFalse(vm.generating.value)
        assertFalse(engine.generationCancelled)
    }

    @Test fun `stop cancels the job when the runtime never reports Stopped`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        vm.send("Hi")
        advanceUntilIdle()
        engine.events.send(GenerationEvent.Token("Hel"))
        advanceUntilIdle()

        vm.stop()
        advanceTimeBy(vm.stopGraceMs + 1)
        advanceUntilIdle()

        assertTrue(engine.generationCancelled)
        val reply = conversations.get("c1")!!.messages.last()
        assertEquals(ChatRole.MODEL, reply.role)
        assertEquals("Hel", reply.text)
        assertTrue(reply.stopped)
        assertNull(reply.stats)
        // No stats and no error: nothing real to record.
        assertTrue(perfLog.records.value.isEmpty())
        assertFalse(vm.generating.value)
    }

    @Test fun `error is stored on the message without fake text`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        vm.send("Hi")
        advanceUntilIdle()
        engine.events.send(GenerationEvent.Error("Native conversation failed"))
        engine.events.close()
        advanceUntilIdle()

        val reply = conversations.get("c1")!!.messages.last()
        assertEquals(ChatRole.MODEL, reply.role)
        assertEquals("", reply.text)
        assertEquals("Native conversation failed", reply.error)
        assertNull(reply.stats)
        val record = perfLog.records.value.single()
        assertEquals("Native conversation failed", record.error)
        assertNull(record.generation)
    }

    @Test fun `send is refused when the engine is not ready or another model is loaded`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        engine.state.value = EngineState.Idle
        assertFalse(vm.send("Hi"))
        engine.state.value = EngineState.Ready("other", BackendKind.CPU, 1, Metric.Unavailable("x"))
        assertFalse(vm.send("Hi"))
        engine.state.value = EngineState.Ready("m1", BackendKind.CPU, 1, Metric.Unavailable("x"))
        assertFalse(vm.send("   "))
        advanceUntilIdle()
        assertTrue(engine.generated.isEmpty())
        assertTrue(conversations.get("c1")!!.messages.isEmpty())
    }

    @Test fun `bind null opens the most recent conversation`() = runTest(dispatcher) {
        conversations.upsert(Conversation("c2", "Later", "m1", 0, 50))
        vm.bind(null)
        advanceUntilIdle()
        assertEquals("c2", vm.current.value?.id)
        assertTrue(vm.resolved.value)
    }
}
