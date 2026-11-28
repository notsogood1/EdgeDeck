package com.edgedeck.data.library

import com.edgedeck.data.store.LibraryState
import com.edgedeck.data.testing.InMemoryDataStore
import com.edgedeck.domain.ImportState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random

class ModelImporterTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val library = InMemoryDataStore(LibraryState())
    private val inspector = FakeInspector(Result.success(TestInspection))
    private val modelsDir: File by lazy { temp.newFolder("models") }
    private var freeBytes = Long.MAX_VALUE
    private var ids = 0

    private fun TestScope.importer(source: DocumentSource, nanoTime: () -> Long = { 0L }) = ModelImporter(
        documents = source,
        files = DirectoryModelFileStore(modelsDir) { freeBytes },
        inspector = inspector,
        library = library,
        ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        clock = { 1_000L },
        nanoTime = nanoTime,
        newId = { "id-${++ids}" },
    )

    private fun bytes(size: Int) = Random(42).nextBytes(size)

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun storedFiles(): List<String> = modelsDir.listFiles().orEmpty().map { it.name }.sorted()

    @Test
    fun importCopiesHashesAndSavesEntry() = runTest {
        val data = bytes(10 * MIB)
        val states = importer(FakeDocumentSource("Gemma 3n.litertlm", data.size.toLong(), data))
            .import(URI).toList()

        val progress = states.filterIsInstance<ImportState.Copying>()
        assertEquals(listOf(0L, 4L * MIB, 8L * MIB, 10L * MIB), progress.map { it.bytesCopied })
        assertTrue(progress.all { it.totalBytes == data.size.toLong() })
        assertEquals(listOf(ImportState.Verifying, ImportState.Inspecting), states.drop(progress.size).dropLast(1))

        val entry = (states.last() as ImportState.Done).entry
        assertEquals(sha256(data), entry.sha256)
        assertEquals(data.size.toLong(), entry.sizeBytes)
        assertEquals("Gemma 3n", entry.displayName)
        assertEquals("Gemma 3n.litertlm", entry.sourceName)
        assertEquals(TestInspection, entry.inspection)
        assertNull(entry.inspectionError)
        assertEquals(listOf("id-1.litertlm"), storedFiles())
        assertTrue(File(entry.filePath).readBytes().contentEquals(data))
        assertEquals(listOf(entry), library.data.first().models)
    }

    @Test
    fun progressIsAlsoEmittedByElapsedTime() = runTest {
        val data = bytes(3 * MIB)
        var now = 0L
        val states = importer(FakeDocumentSource("m.litertlm", null, data)) { now.also { now += 300_000_000L } }
            .import(URI).toList()

        val progress = states.filterIsInstance<ImportState.Copying>()
        assertEquals(listOf(0L, 1L * MIB, 2L * MIB, 3L * MIB), progress.map { it.bytesCopied })
        assertTrue(progress.all { it.totalBytes == null })
        assertTrue(states.last() is ImportState.Done)
    }

    @Test
    fun wrongExtensionIsRejectedWithoutReading() = runTest {
        val source = FakeDocumentSource("model.gguf", 10, bytes(10))
        val states = importer(source).import(URI).toList()

        val failed = states.single() as ImportState.Failed
        assertTrue(failed.message.contains(".litertlm"))
        assertEquals(0, source.openCount)
        assertEquals(emptyList<String>(), storedFiles())
    }

    @Test
    fun missingNameIsRejected() = runTest {
        val states = importer(FakeDocumentSource(null, 10, bytes(10))).import(URI).toList()
        assertTrue(states.single() is ImportState.Failed)
    }

    @Test
    fun insufficientFreeSpaceIsRejected() = runTest {
        freeBytes = 1 * MIB.toLong()
        val source = FakeDocumentSource("m.litertlm", 2L * MIB, bytes(2 * MIB))
        val failed = importer(source).import(URI).toList().single() as ImportState.Failed

        assertTrue(failed.message.startsWith("Not enough free storage"))
        assertEquals(0, source.openCount)
    }

    @Test
    fun sizeMismatchWithProviderFailsAndCleansUp() = runTest {
        val data = bytes(MIB)
        val states = importer(FakeDocumentSource("m.litertlm", 2L * MIB, data)).import(URI).toList()

        assertTrue(states.last() is ImportState.Failed)
        assertEquals(emptyList<String>(), storedFiles())
        assertTrue(library.data.first().models.isEmpty())
    }

    @Test
    fun emptyFileFails() = runTest {
        val states = importer(FakeDocumentSource("m.litertlm", null, ByteArray(0))).import(URI).toList()

        assertEquals("The selected file is empty.", (states.last() as ImportState.Failed).message)
        assertEquals(emptyList<String>(), storedFiles())
    }

    @Test
    fun duplicateIsRejectedAndCopyDeleted() = runTest {
        val data = bytes(2 * MIB)
        val first = importer(FakeDocumentSource("a.litertlm", null, data)).import(URI).toList().last()
        val second = importer(FakeDocumentSource("b.litertlm", null, data)).import(URI).toList().last()

        assertTrue(first is ImportState.Done)
        val failed = second as ImportState.Failed
        assertTrue(failed.message.contains("already imported as \"a\""))
        assertEquals(listOf("id-1.litertlm"), storedFiles())
        assertEquals(1, library.data.first().models.size)
        assertEquals(1, inspector.inspectedPaths.size)
    }

    @Test
    fun inspectorFailureIsStoredAsInspectionError() = runTest {
        inspector.result = Result.failure(IllegalStateException("unsupported container"))
        val done = importer(FakeDocumentSource("m.litertlm", null, bytes(MIB))).import(URI).toList().last()

        val entry = (done as ImportState.Done).entry
        assertNull(entry.inspection)
        assertEquals("unsupported container", entry.inspectionError)
        assertEquals(listOf(entry), library.data.first().models)
    }

    @Test
    fun cancellingCollectionDeletesPartialFile() = runTest {
        var reads = 0
        lateinit var job: Job
        val source = FakeDocumentSource("m.litertlm", 8L * MIB, bytes(8 * MIB)) {
            if (++reads == 3) job.cancel()
        }
        val subject = importer(source)
        val states = mutableListOf<ImportState>()

        job = launch { subject.import(URI).collect { states += it } }
        job.join()

        assertTrue(job.isCancelled)
        assertFalse(states.any { it is ImportState.Done || it is ImportState.Verifying })
        assertEquals(emptyList<String>(), storedFiles())
        assertTrue(library.data.first().models.isEmpty())
        assertTrue(inspector.inspectedPaths.isEmpty())
    }

    private companion object {
        const val MIB = 1 shl 20
        const val URI = "content://provider/document/1"
    }
}
