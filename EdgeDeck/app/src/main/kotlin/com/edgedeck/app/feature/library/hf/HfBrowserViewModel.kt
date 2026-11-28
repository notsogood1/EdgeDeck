package com.edgedeck.app.feature.library.hf

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Result of the repository listing. */
sealed interface Listing {
    data object Loading : Listing
    data class Loaded(val results: List<HfModelSummary>) : Listing
    data class Failed(val message: String) : Listing
}

/** Per-repository details state. */
sealed interface DetailsLoad {
    data object Loading : DetailsLoad
    data class Loaded(val details: HfModelDetails) : DetailsLoad
    data class Failed(val message: String) : DetailsLoad
}

data class HfBrowserUi(
    val queryText: String = "",
    val sort: HfSort = HfSort.DOWNLOADS,
    val listing: Listing = Listing.Loading,
    val details: Map<String, DetailsLoad> = emptyMap(),
    val selectedRepoId: String? = null,
)

/**
 * Hugging Face tab. The default listing (`litert-lm`, most downloads) loads when the tab is first
 * opened; details (file sizes) are fetched for listed repositories, four at a time.
 */
class HfBrowserViewModel(
    private val catalog: HuggingFaceCatalog,
    private val downloads: HfDownloads,
) : ViewModel() {

    private val _ui = MutableStateFlow(HfBrowserUi())
    val ui: StateFlow<HfBrowserUi> = _ui.asStateFlow()

    val progress: StateFlow<Map<HfFileKey, HfDownloadProgress>> = downloads.progress

    val pending: StateFlow<List<HfPendingDownload>> =
        downloads.pending.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Set when Download was refused because another download is running. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private var searchJob: Job? = null
    private val detailJobs = mutableMapOf<String, Job>()
    private val detailPermits = Semaphore(DETAIL_CONCURRENCY)

    init {
        search()
    }

    fun onQueryChange(text: String) {
        _ui.update { it.copy(queryText = text) }
    }

    fun setSort(sort: HfSort) {
        if (_ui.value.sort == sort) return
        _ui.update { it.copy(sort = sort) }
        search()
    }

    fun search() {
        searchJob?.cancel()
        val state = _ui.value
        _ui.update { it.copy(listing = Listing.Loading) }
        searchJob = viewModelScope.launch {
            val query = parseHfQuery(state.queryText)
            val listing = try {
                Listing.Loaded(catalog.search(query.text, state.sort, query.author))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Listing.Failed(e.userMessage())
            }
            _ui.update { it.copy(listing = listing) }
            if (listing is Listing.Loaded) {
                listing.results.filter { it.litertlmFiles.isNotEmpty() }.forEach { loadDetails(it.id, force = false) }
            }
        }
    }

    fun openDetails(repoId: String) {
        _ui.update { it.copy(selectedRepoId = repoId) }
        loadDetails(repoId, force = false)
    }

    fun retryDetails(repoId: String) = loadDetails(repoId, force = true)

    fun closeDetails() {
        _ui.update { it.copy(selectedRepoId = null) }
    }

    private fun loadDetails(repoId: String, force: Boolean) {
        val current = _ui.value.details[repoId]
        if (!force && (current is DetailsLoad.Loaded || detailJobs[repoId]?.isActive == true)) return
        detailJobs[repoId]?.cancel()
        _ui.update { it.copy(details = it.details + (repoId to DetailsLoad.Loading)) }
        detailJobs[repoId] = viewModelScope.launch {
            val result = detailPermits.withPermit {
                try {
                    DetailsLoad.Loaded(catalog.details(repoId))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DetailsLoad.Failed(e.userMessage())
                }
            }
            _ui.update { it.copy(details = it.details + (repoId to result)) }
        }
    }

    fun download(repoId: String, file: HfModelFile) {
        _notice.value = if (downloads.start(repoId, file)) {
            null
        } else {
            "Another download is running. Wait for it to finish or cancel it first."
        }
    }

    /** Resumes a pending download without reloading its repository. */
    fun resume(pending: HfPendingDownload) {
        download(
            pending.key.repoId,
            HfModelFile(path = pending.key.path, sizeBytes = pending.expectedSizeBytes, sha256 = pending.expectedSha256),
        )
    }

    fun cancel(key: HfFileKey) = downloads.cancel(key)

    fun discard(key: HfFileKey) = downloads.discard(key)

    fun dismiss(key: HfFileKey) = downloads.dismiss(key)

    fun clearNotice() {
        _notice.value = null
    }

    private fun Exception.userMessage(): String = when (this) {
        is HuggingFaceException -> message ?: "Hugging Face request failed."
        else -> message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName
    }

    private companion object {
        const val DETAIL_CONCURRENCY = 4
    }
}
