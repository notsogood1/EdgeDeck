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
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.CompatibilityReport
import com.edgedeck.domain.ImportState
import com.edgedeck.domain.InMemoryModelSettingsRepository
import com.edgedeck.domain.Verdict
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var library: TestLibrary
    private lateinit var vm: LibraryViewModel

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        library = TestLibrary()
        val engine = TestEngine()
        val settings = TestSettings()
        val perf = TestPerfLog()
        val session = SessionController(engine, library, settings, TestSessionState(), perf)
        vm = LibraryViewModel(library, TestConversations(), settings, TestChecker(), TestProbe(), session, InMemoryModelSettingsRepository())
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
    }

    // ---- pure mapping ----

    @Test fun `copying with known total gives determinate fraction`() {
        val ui = ImportState.Copying(50, 200).toImportUi(null) as ImportUi.Running
        assertEquals(ImportPhase.Copying, ui.phase)
        assertEquals(0.25f, ui.fraction!!, 0.0001f)
        assertEquals(25, ui.percent)
        assertEquals(50L, ui.bytesCopied)
        assertEquals(200L, ui.totalBytes)
    }

    @Test fun `copying with unknown or zero total is indeterminate`() {
        assertNull((ImportState.Copying(10, null).toImportUi(null) as ImportUi.Running).fraction)
        assertNull((ImportState.Copying(10, 0).toImportUi(null) as ImportUi.Running).fraction)
        assertNull((ImportState.Copying(10, null).toImportUi(null) as ImportUi.Running).percent)
        assertEquals(1f, copyFraction(300, 200)!!, 0f)
    }

    @Test fun `verifying and inspecting keep last byte counts but are indeterminate`() {
        val copying = ImportState.Copying(200, 200).toImportUi(null)
        val verifying = ImportState.Verifying.toImportUi(copying) as ImportUi.Running
        assertEquals(ImportPhase.Verifying, verifying.phase)
        assertEquals(200L, verifying.bytesCopied)
        assertNull(verifying.fraction)
        val inspecting = ImportState.Inspecting.toImportUi(verifying) as ImportUi.Running
        assertEquals(ImportPhase.Inspecting, inspecting.phase)
        assertEquals(200L, inspecting.totalBytes)
    }

    @Test fun `terminal states map to results`() {
        val entry = testEntry("a")
        assertEquals(ImportUi.Succeeded(entry), ImportState.Done(entry).toImportUi(null))
        assertEquals(ImportUi.Failed("Not a .litertlm file"), ImportState.Failed("Not a .litertlm file").toImportUi(null))
        assertTrue((ImportState.Failed("").toImportUi(null) as ImportUi.Failed).message.isNotBlank())
        assertEquals(ImportUi.Cancelled, ImportState.Cancelled.toImportUi(null))
    }

    // ---- ViewModel import job ----

    @Test fun `import progress is reflected in the ViewModel`() = runTest(dispatcher) {
        vm.startImport("content://docs/model.litertlm")
        assertEquals(ImportUi.Running(ImportPhase.Starting), vm.importUi.value)
        advanceUntilIdle()
        assertEquals(listOf("content://docs/model.litertlm"), library.importedUris)

        library.importEvents.send(ImportState.Copying(100, 400))
        advanceUntilIdle()
        val copying = vm.importUi.value as ImportUi.Running
        assertEquals(25, copying.percent)

        library.importEvents.send(ImportState.Verifying)
        advanceUntilIdle()
        assertEquals(ImportUi.Running(ImportPhase.Verifying, 100, 400, null), vm.importUi.value)

        val entry = testEntry("new")
        library.importEvents.send(ImportState.Done(entry))
        library.importEvents.close()
        advanceUntilIdle()
        assertEquals(ImportUi.Succeeded(entry), vm.importUi.value)

        vm.dismissImportResult()
        assertNull(vm.importUi.value)
    }

    @Test fun `cancel stops collection and reports cancelled`() = runTest(dispatcher) {
        vm.startImport("content://x")
        advanceUntilIdle()
        library.importEvents.send(ImportState.Copying(10, 1000))
        advanceUntilIdle()

        vm.cancelImport()
        advanceUntilIdle()

        assertEquals(ImportUi.Cancelled, vm.importUi.value)
        assertTrue(library.importCancelled)
        // A new import can start afterwards.
        vm.startImport("content://y")
        assertEquals(ImportUi.Running(ImportPhase.Starting), vm.importUi.value)
    }

    @Test fun `cancel before the job runs still reports cancelled`() = runTest(dispatcher) {
        vm.startImport("content://x")
        vm.cancelImport()
        advanceUntilIdle()
        assertEquals(ImportUi.Cancelled, vm.importUi.value)
    }

    @Test fun `exception from the repository becomes a failure`() = runTest(dispatcher) {
        library.importFlow = { flow { throw IOException("No space left on device") } }
        vm.startImport("content://x")
        advanceUntilIdle()
        assertEquals(ImportUi.Failed("No space left on device"), vm.importUi.value)
    }

    @Test fun `flow ending without a terminal state is a failure, not success`() = runTest(dispatcher) {
        library.importFlow = { flowOf(ImportState.Copying(1, 2)) }
        vm.startImport("content://x")
        advanceUntilIdle()
        assertTrue(vm.importUi.value is ImportUi.Failed)
    }

    // ---- backend picker ----

    @Test fun `incompatible backend is disabled with the specific blocker`() {
        val report = CompatibilityReport(
            overall = Verdict.COMPATIBLE_WITH_WARNINGS,
            perBackend = mapOf(
                BackendKind.CPU to Verdict.COMPATIBLE,
                BackendKind.GPU to Verdict.UNKNOWN,
                BackendKind.NPU to Verdict.INCOMPATIBLE,
            ),
            findings = listOf(
                CompatibilityReport.Finding(CompatibilityReport.Severity.BLOCKER, "Model has no NPU section for Tensor_G5"),
                CompatibilityReport.Finding(CompatibilityReport.Severity.INFO, "CPU always available"),
            ),
        )
        val choices = backendChoices(report)
        val npu = choices.first { it.kind == BackendKind.NPU }
        assertFalse(npu.enabled)
        assertEquals("Model has no NPU section for Tensor_G5", npu.note)
        assertTrue(choices.first { it.kind == BackendKind.GPU }.enabled)
        assertNull(choices.first { it.kind == BackendKind.CPU }.note)

        assertEquals(BackendKind.CPU, defaultBackendChoice(choices, BackendKind.NPU))
        assertEquals(BackendKind.GPU, defaultBackendChoice(choices, BackendKind.GPU))
    }

    @Test fun `no report leaves backends selectable with a caveat`() {
        val choices = backendChoices(null)
        assertTrue(choices.all { it.enabled && it.note != null && it.verdict == null })
    }
}
