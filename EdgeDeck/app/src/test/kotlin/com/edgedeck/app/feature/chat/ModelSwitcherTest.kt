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
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendState
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.Evidence
import com.edgedeck.domain.GenerationParams
import com.edgedeck.domain.InMemoryModelSettingsRepository
import com.edgedeck.domain.Metric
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Pure switcher logic. */
class ModelSwitcherLogicTest {
    private val a = testEntry("a", "Alpha").copy(importedAtEpochMs = 1)
    private val b = testEntry("b", "Beta").copy(importedAtEpochMs = 2)
    private val npuIncompatible = CompatibilityReport(
        Verdict.COMPATIBLE_WITH_WARNINGS,
        mapOf(BackendKind.CPU to Verdict.COMPATIBLE, BackendKind.GPU to Verdict.COMPATIBLE, BackendKind.NPU to Verdict.INCOMPATIBLE),
        emptyList(),
    )
    private val ready = EngineState.Ready("a", BackendKind.GPU, 10, Metric.Unavailable("x"))

    private fun rows(
        perModel: Map<String, ModelSettings> = emptyMap(),
        engine: EngineState = ready,
        compat: Map<String, ModelCompatibility> = mapOf("a" to ModelCompatibility(npuIncompatible, null)),
    ) = buildSwitcherRows(listOf(a, b), compat, perModel, BackendKind.CPU, engine, chatModelId = "b")

    @Test fun rowsMarkLoadedChatModelAndRememberedBackend() {
        val r = rows(perModel = mapOf("b" to ModelSettings("b", backend = BackendKind.NPU)))
        assertEquals(listOf("b", "a"), r.map { it.entry.id })
        val (beta, alpha) = r
        assertEquals(BackendKind.GPU, alpha.loadedBackend)
        assertTrue(alpha.loaded)
        assertFalse(beta.loaded)
        assertTrue(beta.isChatModel)
        assertEquals(BackendKind.NPU, beta.rememberedBackend)
        assertEquals(BackendKind.NPU, beta.defaultBackend)
        assertEquals(BackendKind.CPU, alpha.defaultBackend)
    }

    @Test fun incompatibleRememberedBackendIsNotPreselected() {
        val alpha = rows(perModel = mapOf("a" to ModelSettings("a", backend = BackendKind.NPU))).single { it.entry.id == "a" }
        assertEquals(BackendKind.NPU, alpha.rememberedBackend)
        assertEquals(BackendKind.CPU, alpha.defaultBackend)
        assertEquals(Verdict.INCOMPATIBLE, alpha.choice(BackendKind.NPU)?.verdict)
    }

    @Test fun compatibilityErrorIsCarried() {
        val r = rows(compat = mapOf("a" to ModelCompatibility(null, "Device probe failed: x"))).single { it.entry.id == "a" }
        assertEquals("Device probe failed: x", r.compatibilityError)
        assertNull(r.choice(BackendKind.CPU)?.verdict)
    }

    @Test fun planRules() {
        val (beta, alpha) = rows()
        assertEquals(SwitchPlan.Reload, planSwitch(beta, BackendKind.CPU, ready, generating = false, loadInFlight = false))
        assertEquals(SwitchPlan.BindOnly, planSwitch(alpha, BackendKind.GPU, ready, generating = false, loadInFlight = false))
        assertEquals(SwitchPlan.Reload, planSwitch(alpha, BackendKind.CPU, ready, generating = false, loadInFlight = false))
        assertTrue(planSwitch(alpha, BackendKind.NPU, ready, false, false) is SwitchPlan.Blocked)
        assertTrue(planSwitch(beta, BackendKind.CPU, ready, generating = true, loadInFlight = false) is SwitchPlan.Blocked)
        assertTrue(planSwitch(beta, BackendKind.CPU, ready, generating = false, loadInFlight = true) is SwitchPlan.Blocked)
        assertTrue(planSwitch(beta, BackendKind.CPU, EngineState.Loading("a", BackendKind.GPU), false, false) is SwitchPlan.Blocked)
        assertTrue(planSwitch(null, BackendKind.CPU, ready, false, false) is SwitchPlan.Blocked)
        assertTrue(planSwitch(beta, null, ready, false, false) is SwitchPlan.Blocked)
    }

    @Test fun chipShowsModelAndBackendState() {
        val name: (String) -> String = { if (it == "a") "Alpha" else it }
        assertEquals(ModelChip("No model", "Tap to load", busy = false, error = false), modelChip(EngineState.Idle, emptyList(), name))
        val loading = modelChip(EngineState.Loading("a", BackendKind.NPU), emptyList(), name)
        assertEquals("Alpha", loading.title)
        assertEquals("TPU·NPU · Loading", loading.subtitle)
        assertTrue(loading.busy)

        val yes = Evidence.Yes("y")
        val confirmed = BackendStatus(BackendKind.GPU, yes, yes, yes, yes, inferenceActive = yes)
        assertEquals(BackendState.TELEMETRY_CONFIRMED, confirmed.state)
        assertEquals("GPU · Telemetry confirmed", modelChip(ready, listOf(confirmed), name).subtitle)

        val failed = modelChip(EngineState.Failed("a", BackendKind.NPU, "dispatch"), emptyList(), name)
        assertEquals("TPU·NPU · Failed", failed.subtitle)
        assertTrue(failed.error)
    }

    @Test fun newChatModelPrefersTheOpenChatsModel() {
        assertEquals("b", newChatModelId("b", ready, "c"))
        assertEquals("a", newChatModelId(null, ready, "c"))
        assertEquals("c", newChatModelId(null, EngineState.Idle, "c"))
        assertNull(newChatModelId(null, EngineState.Idle, null))
    }

    @Test fun defaultsSource() {
        assertEquals(ModelDefaultsSource.GLOBAL, modelDefaultsSource(null))
        assertEquals(ModelDefaultsSource.GLOBAL, modelDefaultsSource(ModelSettings("a", backend = BackendKind.GPU)))
        assertEquals(ModelDefaultsSource.MODEL, modelDefaultsSource(ModelSettings("a", systemPrompt = "")))
    }
}

/** ChatViewModel switching, model defaults and new-chat defaults. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatModelSwitchTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var engine: TestEngine
    private lateinit var conversations: TestConversations
    private lateinit var modelSettings: InMemoryModelSettingsRepository
    private lateinit var vm: ChatViewModel

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        engine = TestEngine()
        engine.state.value = EngineState.Ready("a", BackendKind.GPU, 100, Metric.Unavailable("test"))
        conversations = TestConversations(listOf(Conversation("c1", "Chat", "a", 0, 0, params = GenerationParams(temperature = 0.3))))
        modelSettings = InMemoryModelSettingsRepository()
        val library = TestLibrary(listOf(testEntry("a", "Alpha"), testEntry("b", "Beta")))
        val settings = TestSettings(AppSettings(preferredBackend = BackendKind.CPU, defaultSystemPrompt = "global"))
        val session = SessionController(
            engine, library, settings, TestSessionState(), TestPerfLog(),
            scope = CoroutineScope(dispatcher), modelSettings = modelSettings,
        )
        vm = ChatViewModel(conversations, library, settings, TestPerfLog(), engine, session, modelSettings, TestChecker(), TestProbe(), TestAttachmentStore())
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test fun `switch unloads, loads exactly the chosen backend, binds this chat and remembers it`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        vm.switchModel("b", BackendKind.NPU, SwitchTarget.THIS_CHAT)
        advanceUntilIdle()

        assertEquals(1, engine.unloads)
        assertEquals(listOf("b" to BackendKind.NPU), engine.loads)
        assertEquals(SwitchUi.Succeeded("b", BackendKind.NPU, "c1"), vm.switchUi.value)
        val chat = conversations.get("c1")!!
        assertEquals("b", chat.modelId)
        assertEquals(0.3, chat.params.temperature, 0.0) // the chat keeps its own params
        assertEquals(BackendKind.NPU, modelSettings.observe("b").first()?.backend)
        assertFalse(vm.loadInFlight.value)
    }

    @Test fun `failed switch shows the runtime error, keeps the chat and never tries another backend`() = runTest(dispatcher) {
        engine.loadResult = { m, b -> EngineState.Failed(m.id, b, "NPU dispatch library not found") }
        vm.bind("c1")
        advanceUntilIdle()
        vm.switchModel("b", BackendKind.NPU, SwitchTarget.THIS_CHAT)
        advanceUntilIdle()

        assertEquals(listOf("b" to BackendKind.NPU), engine.loads)
        assertEquals(SwitchUi.Failed("b", BackendKind.NPU, "NPU dispatch library not found"), vm.switchUi.value)
        assertEquals(EngineState.Failed("b", BackendKind.NPU, "NPU dispatch library not found"), vm.engineState.value)
        assertEquals("a", conversations.get("c1")!!.modelId)
        assertNull(modelSettings.observe("b").first())
    }

    @Test fun `switch to new chat creates it with the model's defaults`() = runTest(dispatcher) {
        val params = GenerationParams(temperature = 1.1, topK = 7)
        modelSettings.update("b") { ModelSettings("b", params = params, systemPrompt = "beta prompt") }
        vm.bind("c1")
        advanceUntilIdle()
        vm.switchModel("b", BackendKind.CPU, SwitchTarget.NEW_CHAT)
        advanceUntilIdle()

        val created = conversations.state.value.single { it.id != "c1" }
        assertEquals("b", created.modelId)
        assertEquals(params, created.params)
        assertEquals("beta prompt", created.systemPrompt)
        assertEquals("a", conversations.get("c1")!!.modelId)
        assertEquals(created.id, vm.selectedConversationId.value)
        assertEquals(SwitchUi.Succeeded("b", BackendKind.CPU, created.id), vm.switchUi.value)
    }

    @Test fun `already loaded on the same backend only binds the chat`() = runTest(dispatcher) {
        conversations.upsert(Conversation("c2", "Other", "b", 0, 0))
        vm.bind("c2")
        advanceUntilIdle()
        vm.switchModel("a", BackendKind.GPU, SwitchTarget.THIS_CHAT)
        advanceUntilIdle()

        assertEquals(0, engine.unloads)
        assertTrue(engine.loads.isEmpty())
        assertEquals("a", conversations.get("c2")!!.modelId)
    }

    @Test fun `switch to a model missing from the library is refused`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        vm.switchModel("zzz", BackendKind.CPU, SwitchTarget.THIS_CHAT)
        advanceUntilIdle()
        assertTrue(engine.loads.isEmpty())
        assertEquals(SwitchUi.Idle, vm.switchUi.value)
    }

    @Test fun `new chat defaults to the open chat's model and its defaults`() = runTest(dispatcher) {
        conversations.upsert(Conversation("c2", "Beta chat", "b", 0, 0))
        modelSettings.update("b") { ModelSettings("b", systemPrompt = "beta prompt") }
        vm.bind("c2")
        advanceUntilIdle()
        vm.newChat()
        advanceUntilIdle()

        val created = conversations.state.value.single { it.id != "c1" && it.id != "c2" }
        assertEquals("b", created.modelId) // not the loaded model "a"
        assertEquals("beta prompt", created.systemPrompt)
    }

    @Test fun `model defaults are saved on the model, not on the chat, and can be reset`() = runTest(dispatcher) {
        vm.bind("c1")
        advanceUntilIdle()
        val params = GenerationParams(temperature = 0.9, topK = 3000)
        vm.saveModelDefaults("a", params, "alpha prompt")
        advanceUntilIdle()

        val saved = modelSettings.observe("a").first()!!
        assertEquals(params.validated(), saved.params)
        assertEquals("alpha prompt", saved.systemPrompt)
        assertEquals(0.3, conversations.get("c1")!!.params.temperature, 0.0)

        vm.resetModelDefaults("a")
        advanceUntilIdle()
        assertNull(modelSettings.observe("a").first())
    }

    @Test fun `plain load uses the remembered backend and does not overwrite it`() = runTest(dispatcher) {
        modelSettings.update("b") { it.copy(backend = BackendKind.NPU) }
        conversations.upsert(Conversation("c2", "Beta chat", "b", 0, 0))
        vm.bind("c2")
        advanceUntilIdle()
        assertEquals(BackendKind.NPU, vm.loadBackendFor("b"))
        assertEquals(BackendKind.CPU, vm.loadBackendFor("a"))
        vm.loadConversationModel()
        advanceUntilIdle()
        assertEquals(listOf("b" to BackendKind.NPU), engine.loads)
        assertEquals(BackendKind.NPU, modelSettings.observe("b").first()?.backend)
    }
}
