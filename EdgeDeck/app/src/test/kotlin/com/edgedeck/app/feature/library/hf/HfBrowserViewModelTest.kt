package com.edgedeck.app.feature.library.hf

import com.edgedeck.domain.HfDownloadProgress
import com.edgedeck.domain.HfDownloads
import com.edgedeck.domain.HfFileKey
import com.edgedeck.domain.HfModelDetails
import com.edgedeck.domain.HfModelFile
import com.edgedeck.domain.HfModelSummary
import com.edgedeck.domain.HfPendingDownload
import com.edgedeck.domain.HfSort
import com.edgedeck.domain.HuggingFaceCatalog
import com.edgedeck.domain.HuggingFaceException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HfBrowserViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    private class FakeCatalog : HuggingFaceCatalog {
        val searches = mutableListOf<Triple<String, HfSort, String?>>()
        val detailCalls = mutableListOf<String>()
        var searchError: String? = null
        var results: List<HfModelSummary> = emptyList()
        val details = mutableMapOf<String, HfModelDetails>()

        override suspend fun search(query: String, sort: HfSort, author: String?): List<HfModelSummary> {
            searches += Triple(query, sort, author)
            searchError?.let { throw HuggingFaceException(it) }
            return results
        }

        override suspend fun details(repoId: String): HfModelDetails {
            detailCalls += repoId
            return details[repoId] ?: throw HuggingFaceException("HTTP 404 from huggingface.co for $repoId: Repository not found")
        }
    }

    private class FakeDownloads : HfDownloads {
        override val progress = MutableStateFlow<Map<HfFileKey, HfDownloadProgress>>(emptyMap())
        override val pending = MutableStateFlow<List<HfPendingDownload>>(emptyList())
        val started = mutableListOf<Pair<String, HfModelFile>>()
        var busy = false

        override fun start(repoId: String, file: HfModelFile): Boolean {
            if (busy) return false
            started += repoId to file
            return true
        }
        override fun cancel(key: HfFileKey) = Unit
        override fun discard(key: HfFileKey) = Unit
        override fun dismiss(key: HfFileKey) = Unit
    }

    private val catalog = FakeCatalog()
    private val downloads = FakeDownloads()

    private fun summary(id: String, files: List<String> = listOf("m.litertlm")) =
        HfModelSummary(id, id.substringBefore('/'), 10, 2, null, null, files)

    private fun details(id: String) =
        HfModelDetails(id, null, null, null, null, null, null, listOf(HfModelFile("m.litertlm", 100, "a".repeat(64))))

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun `default listing is litert-lm by downloads and details load for repos with files`() = runTest(dispatcher) {
        catalog.results = listOf(summary("a/one"), summary("a/two", files = emptyList()))
        catalog.details["a/one"] = details("a/one")
        val vm = HfBrowserViewModel(catalog, downloads)
        advanceUntilIdle()

        assertEquals(listOf(Triple("", HfSort.DOWNLOADS, null)), catalog.searches)
        assertEquals(catalog.results, (vm.ui.value.listing as Listing.Loaded).results)
        assertEquals(listOf("a/one"), catalog.detailCalls)
        assertEquals(details("a/one"), (vm.ui.value.details["a/one"] as DetailsLoad.Loaded).details)
    }

    @Test fun `search passes author filter and sort`() = runTest(dispatcher) {
        val vm = HfBrowserViewModel(catalog, downloads)
        advanceUntilIdle()
        vm.onQueryChange("author:litert-community gemma")
        vm.search()
        vm.setSort(HfSort.LIKES)
        advanceUntilIdle()

        assertEquals(Triple("gemma", HfSort.LIKES, "litert-community"), catalog.searches.last())
    }

    @Test fun `errors are shown verbatim`() = runTest(dispatcher) {
        catalog.searchError = "Network error while contacting huggingface.co (UnknownHostException): Unable to resolve host"
        val vm = HfBrowserViewModel(catalog, downloads)
        advanceUntilIdle()
        assertEquals(Listing.Failed(catalog.searchError!!), vm.ui.value.listing)

        vm.openDetails("x/missing")
        advanceUntilIdle()
        assertEquals("x/missing", vm.ui.value.selectedRepoId)
        assertEquals(
            DetailsLoad.Failed("HTTP 404 from huggingface.co for x/missing: Repository not found"),
            vm.ui.value.details["x/missing"],
        )
    }

    @Test fun `download refused while another runs shows a notice`() = runTest(dispatcher) {
        val vm = HfBrowserViewModel(catalog, downloads)
        val file = HfModelFile("m.litertlm", 100, "a".repeat(64))
        vm.download("a/b", file)
        assertEquals(listOf("a/b" to file), downloads.started)
        assertNull(vm.notice.value)

        downloads.busy = true
        vm.download("a/c", file)
        assertTrue(vm.notice.value!!.startsWith("Another download is running"))
    }

    @Test fun `resume rebuilds the file from the pending record`() = runTest(dispatcher) {
        val vm = HfBrowserViewModel(catalog, downloads)
        vm.resume(HfPendingDownload(HfFileKey("a/b", "dir/m.litertlm"), "f".repeat(64), 1234, 100))
        assertEquals(listOf("a/b" to HfModelFile("dir/m.litertlm", 1234, "f".repeat(64))), downloads.started)
    }
}
