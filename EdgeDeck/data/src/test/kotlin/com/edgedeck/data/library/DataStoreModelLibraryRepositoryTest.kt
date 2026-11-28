package com.edgedeck.data.library

import com.edgedeck.data.repository.DataStoreSessionStateRepository
import com.edgedeck.data.store.LibraryState
import com.edgedeck.data.store.SessionState
import com.edgedeck.data.testing.InMemoryDataStore
import com.edgedeck.domain.ModelEntry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataStoreModelLibraryRepositoryTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val inspector = FakeInspector(Result.success(TestInspection))
    private val session = DataStoreSessionStateRepository(InMemoryDataStore(SessionState()))

    private fun entry(id: String, file: File, importedAt: Long) = ModelEntry(
        id = id,
        displayName = id,
        sourceName = "$id.litertlm",
        filePath = file.absolutePath,
        sizeBytes = file.length(),
        sha256 = "sha-$id",
        importedAtEpochMs = importedAt,
    )

    private fun TestScope.repository(vararg entries: ModelEntry): DataStoreModelLibraryRepository {
        val store = InMemoryDataStore(LibraryState(entries.toList()))
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val importer = ModelImporter(
            documents = FakeDocumentSource("x.litertlm", null, ByteArray(1)),
            files = DirectoryModelFileStore(temp.root) { Long.MAX_VALUE },
            inspector = inspector,
            library = store,
            ioDispatcher = dispatcher,
        )
        return DataStoreModelLibraryRepository(store, importer, inspector, session, dispatcher)
    }

    private fun modelFile(name: String) = temp.newFile(name).apply { writeBytes(byteArrayOf(1, 2, 3)) }

    @Test
    fun modelsAreListedNewestFirst() = runTest {
        val repo = repository(entry("old", modelFile("old"), 1), entry("new", modelFile("new"), 2))
        assertEquals(listOf("new", "old"), repo.models.first().map { it.id })
    }

    @Test
    fun deleteRemovesFileMetadataAndActiveModel() = runTest {
        val file = modelFile("a")
        val repo = repository(entry("a", file, 1))
        session.setActiveModel("a")

        repo.delete("a")

        assertFalse(file.exists())
        assertNull(repo.get("a"))
        assertNull(session.activeModelId.first())
    }

    @Test
    fun deleteKeepsOtherActiveModel() = runTest {
        val repo = repository(entry("a", modelFile("a"), 1), entry("b", modelFile("b"), 2))
        session.setActiveModel("b")

        repo.delete("a")

        assertEquals("b", session.activeModelId.first())
    }

    @Test
    fun renameTrimsAndIgnoresBlank() = runTest {
        val repo = repository(entry("a", modelFile("a"), 1))
        repo.rename("a", "  Gemma  ")
        repo.rename("a", "   ")
        assertEquals("Gemma", repo.get("a")?.displayName)
    }

    @Test
    fun reinspectReplacesInspectionResult() = runTest {
        val repo = repository(entry("a", modelFile("a"), 1).copy(inspectionError = "old error"))

        val updated = repo.reinspect("a")

        assertEquals(TestInspection, updated?.inspection)
        assertNull(updated?.inspectionError)
        assertEquals(updated, repo.get("a"))
    }

    @Test
    fun reinspectReportsMissingFile() = runTest {
        val repo = repository(entry("a", File(temp.root, "missing"), 1))

        val updated = repo.reinspect("a")

        assertNull(updated?.inspection)
        assertEquals("The model file is missing from app storage.", updated?.inspectionError)
        assertEquals(0, inspector.inspectedPaths.size)
    }
}
