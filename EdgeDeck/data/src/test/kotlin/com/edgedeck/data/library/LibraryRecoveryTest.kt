package com.edgedeck.data.library

import com.edgedeck.data.repository.DataStoreSessionStateRepository
import com.edgedeck.data.store.LibraryState
import com.edgedeck.data.store.SessionState
import com.edgedeck.data.testing.InMemoryDataStore
import com.edgedeck.domain.ModelEntry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

class LibraryRecoveryTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun sha(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun removesPartialsAdoptsOrphansAndDropsDuplicates() = runTest {
        val dir = temp.newFolder("models")
        val files = DirectoryModelFileStore(dir) { Long.MAX_VALUE }
        val knownBytes = byteArrayOf(1, 2, 3)
        val known = files.modelFile("known").apply { writeBytes(knownBytes) }
        val partial = files.partFile("killed").apply { writeBytes(byteArrayOf(9)) }
        val orphanBytes = byteArrayOf(4, 5, 6, 7)
        val orphan = files.modelFile("orphan").apply { writeBytes(orphanBytes) }
        val duplicate = files.modelFile("dup").apply { writeBytes(knownBytes) }

        val knownEntry = ModelEntry(
            id = "known", displayName = "Known", sourceName = "known.litertlm",
            filePath = known.absolutePath, sizeBytes = 3, sha256 = sha(knownBytes), importedAtEpochMs = 1,
        )
        val store = InMemoryDataStore(LibraryState(listOf(knownEntry)))
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val inspector = FakeInspector(Result.failure(IllegalStateException("not a litertlm")))
        val session = DataStoreSessionStateRepository(InMemoryDataStore(SessionState()))
        val importer = ModelImporter(FakeDocumentSource("x.litertlm", null, ByteArray(1)), files, inspector, store, dispatcher)
        val repo = DataStoreModelLibraryRepository(store, importer, inspector, session, dispatcher, files) { 42L }

        val report = repo.recover()

        assertEquals(DataStoreModelLibraryRepository.RecoveryReport(1, 1, 1), report)
        assertFalse(partial.exists())
        assertFalse(duplicate.exists())
        assertTrue(known.exists())
        val models = store.data.first().models
        assertEquals(2, models.size)
        val adopted = models.single { it.id == "orphan" }
        assertEquals(orphan.absolutePath, adopted.filePath)
        assertEquals(sha(orphanBytes), adopted.sha256)
        assertEquals(4L, adopted.sizeBytes)
        assertEquals(42L, adopted.importedAtEpochMs)
        assertNull(adopted.inspection)
        assertEquals("not a litertlm", adopted.inspectionError)
    }

    @Test
    fun noFileStoreMeansNothingToRecover() = runTest {
        val store = InMemoryDataStore(LibraryState())
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val inspector = FakeInspector(Result.failure(IllegalStateException()))
        val session = DataStoreSessionStateRepository(InMemoryDataStore(SessionState()))
        val importer = ModelImporter(
            FakeDocumentSource("x.litertlm", null, ByteArray(1)),
            DirectoryModelFileStore(temp.root) { Long.MAX_VALUE }, inspector, store, dispatcher,
        )
        val repo = DataStoreModelLibraryRepository(store, importer, inspector, session, dispatcher)
        assertEquals(DataStoreModelLibraryRepository.RecoveryReport(0, 0, 0), repo.recover())
    }
}
