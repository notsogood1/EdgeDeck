package com.edgedeck.app.feature.library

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
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.InMemoryModelSettingsRepository
import com.edgedeck.domain.ModelSettings
import com.edgedeck.domain.Verdict
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryModelSettingsTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var library: TestLibrary
    private lateinit var conversations: TestConversations
    private lateinit var modelSettings: InMemoryModelSettingsRepository
    private lateinit var engine: TestEngine
    private lateinit var vm: LibraryViewModel

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        library = TestLibrary(listOf(testEntry("a"), testEntry("b")))
        conversations = TestConversations()
        modelSettings = InMemoryModelSettingsRepository()
        engine = TestEngine()
        val settings = TestSettings(AppSettings(preferredBackend = BackendKind.GPU, defaultSystemPrompt = "global"))
        val session = SessionController(
            engine, library, settings, TestSessionState(), TestPerfLog(),
            scope = CoroutineScope(dispatcher), modelSettings = modelSettings,
        )
        vm = LibraryViewModel(library, conversations, settings, TestChecker(), TestProbe(), session, modelSettings)
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun report(npu: Verdict) = CompatibilityReport(
        Verdict.COMPATIBLE,
        mapOf(BackendKind.CPU to Verdict.COMPATIBLE, BackendKind.GPU to Verdict.COMPATIBLE, BackendKind.NPU to npu),
        emptyList(),
    )

    @Test fun `picker defaults to the remembered backend when it is usable`() {
        val item = ModelItem(testEntry("a"), report(Verdict.COMPATIBLE), null, rememberedBackend = BackendKind.NPU)
        assertEquals(BackendKind.NPU, item.loadPickerDefault(BackendKind.GPU))
    }

    @Test fun `picker falls back to the global preference when nothing usable is remembered`() {
        val incompatible = ModelItem(testEntry("a"), report(Verdict.INCOMPATIBLE), null, rememberedBackend = BackendKind.NPU)
        assertEquals(BackendKind.GPU, incompatible.loadPickerDefault(BackendKind.GPU))
        val none = ModelItem(testEntry("a"), report(Verdict.COMPATIBLE), null)
        assertEquals(BackendKind.CPU, none.loadPickerDefault(BackendKind.CPU))
    }

    @Test fun `successful explicit load remembers the backend`() = runTest(dispatcher) {
        vm.load("a", BackendKind.NPU)
        advanceUntilIdle()
        assertEquals(BackendKind.NPU, modelSettings.observe("a").first()?.backend)
    }

    @Test fun `start chat uses the model's own defaults`() = runTest(dispatcher) {
        val params = GenerationParams(temperature = 0.2, topK = 5)
        modelSettings.update("a") { ModelSettings("a", params = params, systemPrompt = "model prompt") }
        vm.startChat("a")
        vm.startChat("b")
        advanceUntilIdle()
        val (first, second) = conversations.state.value
        assertEquals(params, first.params)
        assertEquals("model prompt", first.systemPrompt)
        assertEquals(GenerationParams(), second.params)
        assertEquals("global", second.systemPrompt)
    }

    @Test fun `deleting a model drops its settings`() = runTest(dispatcher) {
        modelSettings.update("a") { it.copy(backend = BackendKind.GPU) }
        vm.delete("a")
        advanceUntilIdle()
        assertNull(modelSettings.observe("a").first())
    }
}
