package com.edgedeck.data.hf

import com.edgedeck.data.library.DataStoreModelLibraryRepository
import com.edgedeck.data.library.DirectoryModelFileStore
import com.edgedeck.data.library.FakeDocumentSource
import com.edgedeck.data.library.FakeInspector
import com.edgedeck.data.library.ModelImporter
import com.edgedeck.data.library.TestInspection
import com.edgedeck.data.repository.DataStoreSessionStateRepository
import com.edgedeck.data.store.LibraryState
import com.edgedeck.data.store.SessionState
import com.edgedeck.data.testing.InMemoryDataStore
import com.edgedeck.domain.HF_GATED_MESSAGE
import com.edgedeck.domain.HfDownloadProgress
import com.edgedeck.domain.HfFileKey
import com.edgedeck.domain.HfModelFile
import com.edgedeck.domain.ImportState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.toList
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
import java.io.IOException
import java.security.MessageDigest
import kotlin.random.Random

class HfFileDownloaderTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val modelsDir: File by lazy { temp.newFolder("models") }
    private val files by lazy { DirectoryModelFileStore(modelsDir) { freeBytes } }
    private var freeBytes = Long.MAX_VALUE
    private val libraryStore = InMemoryDataStore(LibraryState())
    private val recordStore = InMemoryDataStore(HfDownloadsState())
    private val records by lazy { HfDownloadRecords(recordStore, files) }
    private var ids = 0

    private val data = Random(7).nextBytes(3 * MIB + 12_345)
    private val sha = sha256(data)
    private val file = HfModelFile("model_Google_Tensor_G5.litertlm", data.size.toLong(), sha)
    private val key = HfFileKey(REPO, file.path)

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun TestScope.downloader(transport: HttpTransport): HfFileDownloader {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val inspector = FakeInspector(Result.success(TestInspection))
        val importer = ModelImporter(
            documents = FakeDocumentSource("unused.litertlm", null, ByteArray(0)),
            files = files,
            inspector = inspector,
            library = libraryStore,
            ioDispatcher = dispatcher,
            clock = { 5L },
            newId = { "lib-${++ids}" },
        )
        val library = DataStoreModelLibraryRepository(
            store = libraryStore,
            importer = importer,
            inspector = inspector,
            session = DataStoreSessionStateRepository(InMemoryDataStore(SessionState())),
            ioDispatcher = dispatcher,
            files = files,
        )
        var now = 0L
        return HfFileDownloader(
            transport = transport,
            userAgent = "EdgeDeck/test",
            files = files,
            records = records,
            library = library,
            ioDispatcher = dispatcher,
            clock = { 1_000L },
            nanoTime = { now.also { now += 300_000_000L } },
            newId = { "dl-${++ids}" },
        )
    }

    private fun full(bytes: ByteArray = data) =
        FakeResponse(200, mapOf("Content-Length" to bytes.size.toString()), bytes)

    private fun partial(from: Int, bytes: ByteArray = data) = FakeResponse(
        206,
        mapOf("Content-Range" to "bytes $from-${bytes.size - 1}/${bytes.size}"),
        bytes.copyOfRange(from, bytes.size),
    )

    /** Creates a tracked partial download holding the first [n] bytes. */
    private suspend fun seedPartial(n: Int): File {
        val record = HfDownloadRecord("dl-seed", REPO, file.path, sha, data.size.toLong(), n.toLong(), 1L, 1L)
        records.upsert(record)
        return files.partFile(record.id).apply { writeBytes(data.copyOfRange(0, n)) }
    }

    private fun modelFiles() = modelsDir.listFiles().orEmpty().map { it.name }.sorted()

    @Test
    fun freshDownloadVerifiesAndImports() = runTest {
        val transport = FakeTransport { _, _ -> full() }
        val states = downloader(transport).download(REPO, file).toList()

        val done = states.last() as HfDownloadProgress.Done
        assertEquals(sha, done.entry.sha256)
        assertEquals(data.size.toLong(), done.entry.sizeBytes)
        assertEquals("model_Google_Tensor_G5", done.entry.displayName)
        assertEquals("model_Google_Tensor_G5.litertlm", done.entry.sourceName)
        assertTrue(File(done.entry.filePath).readBytes().contentEquals(data))
        assertEquals(listOf("lib-2.litertlm"), modelFiles())
        assertTrue(records.all().isEmpty())
        assertEquals(listOf(done.entry), libraryStore.data.first().models)

        val request = transport.requests.single()
        assertEquals("https://huggingface.co/acme/models/resolve/main/model_Google_Tensor_G5.litertlm", request.url)
        assertEquals("EdgeDeck/test", request.headers["User-Agent"])
        assertNull(request.headers["Range"])
        assertTrue(states.any { it is HfDownloadProgress.Verifying })
        val importing = states.filterIsInstance<HfDownloadProgress.Importing>().map { it.state }
        assertTrue(importing.contains(ImportState.Inspecting))
        val downloading = states.filterIsInstance<HfDownloadProgress.Downloading>()
        assertEquals(data.size.toLong(), downloading.last().bytesDone)
        assertTrue(downloading.all { it.totalBytes == data.size.toLong() })
    }

    @Test
    fun resumesWithRangeAfterRehashingThePartialFile() = runTest {
        seedPartial(MIB + 7)
        val transport = FakeTransport { _, _ -> partial(MIB + 7) }
        val states = downloader(transport).download(REPO, file).toList()

        assertEquals("bytes=${MIB + 7}-", transport.requests.single().headers["Range"])
        val checking = states.filterIsInstance<HfDownloadProgress.CheckingPartial>()
        assertEquals((MIB + 7).toLong(), checking.last().bytesHashed)
        val done = states.last() as HfDownloadProgress.Done
        assertEquals(sha, done.entry.sha256)
        assertTrue(File(done.entry.filePath).readBytes().contentEquals(data))
    }

    @Test
    fun serverIgnoringRangeRestartsFromZeroOnTheSameResponse() = runTest {
        seedPartial(2 * MIB)
        val transport = FakeTransport { _, _ -> full() }
        val done = downloader(transport).download(REPO, file).toList().last() as HfDownloadProgress.Done

        assertEquals(1, transport.requests.size)
        assertEquals(sha, done.entry.sha256)
        assertTrue(File(done.entry.filePath).readBytes().contentEquals(data))
    }

    @Test
    fun rangeNotSatisfiableDeletesPartialAndRestartsOnce() = runTest {
        seedPartial(MIB)
        val transport = FakeTransport { _, index -> if (index == 0) FakeResponse(416) else full() }
        val done = downloader(transport).download(REPO, file).toList().last() as HfDownloadProgress.Done

        assertEquals(2, transport.requests.size)
        assertEquals("bytes=$MIB-", transport.requests[0].headers["Range"])
        assertNull(transport.requests[1].headers["Range"])
        assertEquals(sha, done.entry.sha256)
    }

    @Test
    fun repeated416Fails() = runTest {
        seedPartial(MIB)
        val transport = FakeTransport { _, _ -> FakeResponse(416) }
        val failed = downloader(transport).download(REPO, file).toList().last() as HfDownloadProgress.Failed

        assertTrue(failed.message, failed.message.contains("416"))
        assertFalse(failed.partialKept)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun shaMismatchFailsAndDeletesThePartialFile() = runTest {
        val corrupted = data.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        val transport = FakeTransport { _, _ -> full(corrupted) }
        val failed = downloader(transport).download(REPO, file).toList().last() as HfDownloadProgress.Failed

        assertTrue(failed.message, failed.message.startsWith("SHA-256 mismatch"))
        assertTrue(failed.message.contains(sha))
        assertFalse(failed.partialKept)
        assertEquals(emptyList<String>(), modelFiles())
        assertTrue(records.all().isEmpty())
        assertTrue(libraryStore.data.first().models.isEmpty())
    }

    @Test
    fun droppedConnectionKeepsPartialAndResumes() = runTest {
        val cut = 2 * MIB + 100
        val first = FakeTransport { _, _ ->
            FakeResponse(200, mapOf("Content-Length" to data.size.toString()), data.copyOfRange(0, cut), IOException("reset"))
        }
        val failed = downloader(first).download(REPO, file).toList().last() as HfDownloadProgress.Failed
        assertTrue(failed.partialKept)
        assertTrue(failed.message, failed.message.contains("reset"))
        val record = records.find(REPO, file.path)!!
        assertEquals(cut.toLong(), record.bytesSoFar)
        assertEquals(cut.toLong(), files.partFile(record.id).length())
        // Startup recovery must keep a tracked partial download.
        assertTrue(records.isTrackedPart(files.partFile(record.id)))

        val second = FakeTransport { _, _ -> partial(cut) }
        val done = downloader(second).download(REPO, file).toList().last() as HfDownloadProgress.Done
        assertEquals("bytes=$cut-", second.requests.single().headers["Range"])
        assertEquals(sha, done.entry.sha256)
        assertTrue(records.all().isEmpty())
    }

    @Test
    fun cancellingKeepsThePartialFileAndRecord() = runTest {
        var job: Job? = null
        val transport = FakeTransport { _, _ ->
            FakeResponse(200, mapOf("Content-Length" to data.size.toString()), data) { delivered ->
                if (delivered >= MIB) job?.cancel()
            }
        }
        val dl = downloader(transport)
        val collecting = launch(UnconfinedTestDispatcher(testScheduler), start = CoroutineStart.LAZY) {
            dl.download(REPO, file).collect { }
        }
        job = collecting
        collecting.start()
        collecting.join()
        assertTrue(collecting.isCancelled)

        val record = records.find(REPO, file.path)!!
        val part = files.partFile(record.id)
        assertTrue(part.isFile)
        assertTrue(part.length() >= MIB)
        assertEquals(part.length(), record.bytesSoFar)
        assertEquals(part.length(), dl.bytesOnDisk(key))

        dl.discard(key)
        assertFalse(part.exists())
        assertNull(dl.bytesOnDisk(key))
    }

    @Test
    fun followsRedirectToCdn() = runTest {
        val transport = FakeTransport { request, _ ->
            if (request.url.startsWith("https://huggingface.co/")) {
                FakeResponse(302, mapOf("Location" to "https://cdn.example.org/blob?sig=1"))
            } else {
                full()
            }
        }
        val states = downloader(transport).download(REPO, file).toList()

        assertTrue(states.last() is HfDownloadProgress.Done)
        assertEquals("https://cdn.example.org/blob?sig=1", transport.requests[1].url)
        assertEquals("EdgeDeck/test", transport.requests[1].headers["User-Agent"])
    }

    @Test
    fun gatedRepositoryIsReportedNotFailedSilently() = runTest {
        val transport = FakeTransport { _, _ ->
            FakeResponse(401, mapOf("X-Error-Code" to "GatedRepo", "X-Error-Message" to "Access restricted"))
        }
        val failed = downloader(transport).download(REPO, file).toList().last() as HfDownloadProgress.Failed

        assertTrue(failed.message, failed.message.contains(HF_GATED_MESSAGE))
        assertFalse(failed.partialKept)
        // Nothing was downloaded, so nothing is left to resume.
        assertTrue(records.all().isEmpty())
        assertEquals(emptyList<String>(), modelFiles())
    }

    @Test
    fun httpErrorIsShownVerbatim() = runTest {
        val transport = FakeTransport { _, _ -> FakeResponse(503, bytes = """{"error":"Service Unavailable"}""".toByteArray()) }
        val failed = downloader(transport).download(REPO, file).toList().last() as HfDownloadProgress.Failed

        assertTrue(failed.message, failed.message.startsWith("HTTP 503 from huggingface.co"))
        assertTrue(failed.message.endsWith("Service Unavailable"))
    }

    @Test
    fun insufficientFreeSpaceFailsBeforeAnyRequest() = runTest {
        freeBytes = data.size.toLong() // less than size + 64 MiB headroom
        val transport = FakeTransport { _, _ -> full() }
        val failed = downloader(transport).download(REPO, file).toList().last() as HfDownloadProgress.Failed

        assertTrue(failed.message, failed.message.startsWith("Not enough free storage"))
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun fileWithoutPublishedHashIsRefused() = runTest {
        val transport = FakeTransport { _, _ -> full() }
        val failed = downloader(transport).download(REPO, file.copy(sha256 = null)).toList().last()
            as HfDownloadProgress.Failed

        assertTrue(failed.message.contains("could not be verified"))
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun parsesContentRange() {
        assertEquals(ContentRange(100, 199, 200), parseContentRange("bytes 100-199/200"))
        assertEquals(ContentRange(0, 9, null), parseContentRange("bytes 0-9/*"))
        assertNull(parseContentRange("bytes */200"))
        assertNull(parseContentRange("bytes 9-0/10"))
        assertNull(parseContentRange(null))
    }

    @Test
    fun speedNeedsAMeaningfulWindow() {
        assertNull(HfFileDownloader.speed(1_000, 100_000_000L))
        assertNull(HfFileDownloader.speed(0, 2_000_000_000L))
        assertEquals(500.0, HfFileDownloader.speed(1_000, 2_000_000_000L)!!, 0.0001)
    }

    private companion object {
        const val MIB = 1 shl 20
        const val REPO = "acme/models"
    }
}
