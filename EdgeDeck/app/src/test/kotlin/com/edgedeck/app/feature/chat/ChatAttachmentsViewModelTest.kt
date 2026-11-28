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
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.InMemoryModelSettingsRepository
import com.edgedeck.domain.Metric
import com.edgedeck.domain.ModalitySupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ChatAttachmentsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var engine: TestEngine
    private lateinit var conversations: TestConversations
    private lateinit var library: TestLibrary
    private lateinit var settings: TestSettings
    private lateinit var store: TestAttachmentStore
    private lateinit var vm: ChatViewModel

    private val visionModel = testEntry("m1").copy(
        inspection = inspection(modalities = ModalitySupport(vision = true, audio = true, visionEvidence = "v", audioEvidence = "a")),
    )

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        engine = TestEngine()
        engine.state.value = EngineState.Ready("m1", BackendKind.GPU, 100, Metric.Unavailable("test"))
        conversations = TestConversations(listOf(Conversation("c1", "New chat", "m1", 0, 0)))
        library = TestLibrary(listOf(visionModel))
        settings = TestSettings(AppSettings(maxNumImages = 2))
        store = TestAttachmentStore()
        val session = SessionController(engine, library, settings, TestSessionState(), TestPerfLog())
        vm = ChatViewModel(
            conversations, library, settings, TestPerfLog(), engine, session,
            InMemoryModelSettingsRepository(), TestChecker(), TestProbe(), store,
        )
        var t = 1_000L
        vm.clock = { t++ }
        var n = 0
        vm.newId = { "id-${n++}" }
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test fun `buttons follow the loaded model`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        val b = attachmentButtons(vm.attachmentSupport.value)
        assertTrue(b.photo && b.camera && b.mic)

        library.models.value = listOf(testEntry("m1").copy(inspection = inspection(vision = false, audio = false)))
        advanceUntilIdle()
        assertFalse(attachmentButtons(vm.attachmentSupport.value).any)

        engine.state.value = EngineState.Idle
        advanceUntilIdle()
        assertEquals(null, vm.attachmentSupport.value)
    }

    @Test fun `send with attachments persists them on the user message, text kept as typed`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        vm.addImages(listOf("content://picker/1", "content://picker/2"))
        advanceUntilIdle()
        assertEquals(2, vm.pendingAttachments.value.size)

        assertTrue(vm.send(""))
        advanceUntilIdle()

        val user = conversations.get("c1")!!.messages.single()
        assertEquals(ChatRole.USER, user.role)
        assertEquals("", user.text)
        assertEquals(listOf("img-1", "img-2"), user.attachments.map { it.id })
        assertEquals("2 photos", conversations.get("c1")!!.title)
        // The engine gets the same message (inference builds Contents from it).
        assertEquals(user.attachments, engine.generated.single().messages.single().attachments)
        assertTrue(vm.pendingAttachments.value.isEmpty())
        assertTrue(store.deleted.isEmpty())
    }

    @Test fun `empty send without attachments is refused`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        assertFalse(vm.send("  "))
    }

    @Test fun `max images per turn is enforced`() = runTest(dispatcher) {
        val messages = mutableListOf<ChatEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.toList(messages) }
        vm.bind("c1")
        advanceUntilIdle()

        vm.addImages(listOf("content://1", "content://2", "content://3"))
        advanceUntilIdle()
        assertEquals(2, vm.pendingAttachments.value.size)
        assertTrue(messages.any { it is ChatEvent.Message && it.text.contains("Up to 2 images") })

        val capture = File.createTempFile("cap", ".jpg")
        vm.addCameraCapture(capture)
        advanceUntilIdle()
        assertEquals(2, vm.pendingAttachments.value.size)
        assertFalse("rejected capture is deleted", capture.exists())
    }

    @Test fun `removing a pending attachment deletes its file`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        vm.addImages(listOf("content://1"))
        advanceUntilIdle()
        val a = vm.pendingAttachments.value.single()
        vm.removePending(a)
        advanceUntilIdle()
        assertTrue(vm.pendingAttachments.value.isEmpty())
        assertEquals(listOf(a), store.deleted)
    }

    @Test fun `send is blocked when the loaded model cannot take a pending attachment`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        vm.addImages(listOf("content://1"))
        advanceUntilIdle()
        library.models.value = listOf(testEntry("m1").copy(inspection = inspection(vision = false)))
        advanceUntilIdle()
        assertFalse(vm.send("what is this?"))
        assertEquals(1, vm.pendingAttachments.value.size)
    }

    @Test fun `recorded audio becomes a pending clip`() = runTest(dispatcher) {
        vm.recordingDispatcher = dispatcher
        vm.recorderFactory = {
            object : PcmRecorder {
                override suspend fun record(maxSamples: Int, shouldStop: () -> Boolean, onProgress: (Int, Float) -> Unit): ShortArray {
                    onProgress(16_000, 0.5f)
                    return ShortArray(16_000)
                }
            }
        }
        vm.bind("c1")
        advanceUntilIdle()
        vm.startRecording()
        advanceUntilIdle()
        val clip = vm.pendingAttachments.value.single()
        assertEquals(AttachmentKind.AUDIO, clip.kind)
        assertEquals(1000L, clip.durationMs)
        assertEquals(RecordingUi.Idle, vm.recording.value)
    }

    @Test fun `deleting a conversation drops and deletes its unsent attachments`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        vm.addImages(listOf("content://1"))
        advanceUntilIdle()
        val a = vm.pendingAttachments.value.single()
        vm.delete("c1")
        advanceUntilIdle()
        assertEquals(listOf(a), store.deleted)
    }
}
