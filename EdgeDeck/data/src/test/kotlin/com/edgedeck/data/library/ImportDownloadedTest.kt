package com.edgedeck.data.library

import com.edgedeck.data.hf.HfDownloadRecord
import com.edgedeck.data.hf.HfDownloadRecords
import com.edgedeck.data.hf.HfDownloadsState
import com.edgedeck.data.repository.DataStoreSessionStateRepository
import com.edgedeck.data.store.LibraryState
import com.edgedeck.data.store.SessionState
import com.edgedeck.data.testing.InMemoryDataStore
import com.edgedeck.domain.ImportState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random

/** [ModelImporter.importLocalFile] via [DataStoreModelLibraryRepository.importDownloaded], and recovery of tracked parts. */
class ImportDownloadedTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val modelsDir: File by lazy { temp.newFolder("models") }
    private val files by lazy { DirectoryModelFileStore(modelsDir) { Long.MAX_VALUE } }
    private val library = InMemoryDataStore(LibraryState())
    private val inspector = FakeInspector(Result.success(TestInspection))
    private var ids = 0

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun TestScope.repo(keepPartial: suspend (File) -> Boolean = { false }): DataStoreModelLibraryRepository {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val importer = ModelImporter(
            documents = FakeDocumentSource("unused.litertlm", null, ByteArray(0)),
            files = files,
            inspector = inspector,
            library = library,
            ioDispatcher = dispatcher,
            clock = { 9L },
            newId = { "id-${++ids}" },
        )
        return DataStoreModelLibraryRepository(
            store = library,
            importer = importer,
            inspector = inspector,
            session = DataStoreSessionStateRepository(InMemoryDataStore(SessionState())),
            ioDispatcher = dispatcher,
            files = files,
            keepPartial = keepPartial,
        )
    }

    private fun downloaded(bytes: ByteArray): File = files.partFile("download").apply { writeBytes(bytes) }

    @Test
    fun importsMovedFileThroughTheSharedPipeline() = runTest {
        val data = Random(1).nextBytes(2 * (1 shl 20) + 3)
        val source = downloaded(data)
        val states = repo().importDownloaded(source.absolutePath, "Gemma G5", "gemma_G5.litertlm", sha256(data)).toList()

        assertEquals(listOf(ImportState.Verifying, ImportState.Inspecting), states.dropLast(1))
        val entry = (states.last() as ImportState.Done).entry
        assertEquals("Gemma G5", entry.displayName)
        assertEquals("gemma_G5.litertlm", entry.sourceName)
        assertEquals(sha256(data), entry.sha256)
        assertEquals(data.size.toLong(), entry.sizeBytes)
        assertEquals(TestInspection, entry.inspection)
        assertFalse(source.exists())
        assertEquals(listOf("id-1.litertlm"), modelsDir.list()!!.sorted())
        assertEquals(listOf(entry), library.data.first().models)
    }

    @Test
    fun hashMismatchFailsAndDeletesTheFile() = runTest {
        val data = Random(2).nextBytes(4096)
        val source = downloaded(data)
        val states = repo().importDownloaded(source.absolutePath, "m", "m.litertlm", "0".repeat(64)).toList()

        val failed = states.last() as ImportState.Failed
        assertTrue(failed.message, failed.message.startsWith("SHA-256 mismatch"))
        assertTrue(modelsDir.list()!!.isEmpty())
        assertTrue(library.data.first().models.isEmpty())
    }

    @Test
    fun duplicateIsRejectedAndRemoved() = runTest {
        val data = Random(3).nextBytes(4096)
        val repo = repo()
        repo.importDownloaded(downloaded(data).absolutePath, "a", "a.litertlm", sha256(data)).toList()
        val states = repo.importDownloaded(downloaded(data).absolutePath, "b", "b.litertlm", sha256(data)).toList()

        val failed = states.last() as ImportState.Failed
        assertTrue(failed.message, failed.message.contains("already imported"))
        assertEquals(1, modelsDir.list()!!.size)
        assertEquals(1, library.data.first().models.size)
    }

    @Test
    fun rejectsNonLitertlmNames() = runTest {
        val source = downloaded(byteArrayOf(1, 2, 3))
        val failed = repo().importDownloaded(source.absolutePath, "x", "x.task", null).toList().last() as ImportState.Failed
        assertTrue(failed.message.contains(".litertlm"))
        assertFalse(source.exists())
    }

    @Test
    fun recoveryKeepsTrackedDownloadPartsOnly() = runTest {
        val records = HfDownloadRecords(InMemoryDataStore(HfDownloadsState()), files)
        records.upsert(HfDownloadRecord("tracked", "a/b", "m.litertlm", "0".repeat(64), 10L, 3L, 1L, 1L))
        val tracked = files.partFile("tracked").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val stale = files.partFile("killed-import").apply { writeBytes(byteArrayOf(4)) }

        val report = repo(keepPartial = records::isTrackedPart).recover()

        assertEquals(1, report.removedPartials)
        assertTrue(tracked.exists())
        assertFalse(stale.exists())
    }
}
