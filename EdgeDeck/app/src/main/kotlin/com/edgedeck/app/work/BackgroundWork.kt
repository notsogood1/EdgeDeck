package com.edgedeck.app.work

import com.edgedeck.app.feature.library.ImportPhase
import com.edgedeck.app.feature.library.ImportUi
import com.edgedeck.app.feature.library.hf.fraction
import com.edgedeck.app.feature.library.hf.isRunning
import com.edgedeck.domain.HfDownloadProgress
import com.edgedeck.domain.HfDownloads
import com.edgedeck.domain.HfFileKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** One piece of work that must keep running when the user leaves the app. */
data class WorkItem(
    val kind: Kind,
    val title: String,
    val detail: String,
    /** 0..1, or null for indeterminate. */
    val fraction: Float?,
) {
    enum class Kind { DOWNLOAD, IMPORT, GENERATION }
}

/** Pure mapping from the three sources to [WorkItem]s (unit-tested). */
object WorkItems {
    fun of(
        downloads: Map<HfFileKey, HfDownloadProgress>,
        import: ImportUi?,
        importLabel: String?,
        generating: Boolean,
        conversationTitle: String?,
    ): List<WorkItem> = buildList {
        downloads.filterValues { it.isRunning() }.forEach { (key, p) ->
            val name = key.path.substringAfterLast('/')
            val detail = when (p) {
                is HfDownloadProgress.Downloading -> p.fraction()?.let { "${(it * 100).toInt()}%" } ?: "Downloading"
                is HfDownloadProgress.CheckingPartial -> "Checking partial file"
                HfDownloadProgress.Verifying -> "Verifying SHA-256"
                is HfDownloadProgress.Importing -> "Importing into the library"
                is HfDownloadProgress.Retrying -> "Connection lost · resuming in ${p.delaySeconds} s (retry ${p.attempt} of ${p.maxAttempts})"
                else -> "Preparing"
            }
            add(WorkItem(WorkItem.Kind.DOWNLOAD, "Downloading $name", detail, p.fraction()))
        }
        if (import is ImportUi.Running) {
            val frac = import.fraction
            add(WorkItem(WorkItem.Kind.IMPORT, "Importing ${importLabel ?: "model"}", import.phase.name.lowercase().replaceFirstChar { it.uppercase() }, frac))
        }
        if (generating) {
            add(WorkItem(WorkItem.Kind.GENERATION, "Generating a reply", conversationTitle?.let { "in \"$it\"" } ?: "", null))
        }
    }
}

/**
 * Everything that must survive leaving the app: Hugging Face downloads, a model import and a chat generation.
 * Drives the foreground service and gates the idle unload (issue #4).
 */
class BackgroundWork(
    private val downloads: HfDownloads,
    private val imports: ImportManager,
    private val generation: GenerationHost,
    scope: CoroutineScope,
) {
    val items: StateFlow<List<WorkItem>> = combine(downloads.progress, imports.state, generation.generating) { d, i, g ->
        WorkItems.of(d, i, imports.label, g, generation.conversationTitle)
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val active: Boolean get() = items.value.isNotEmpty()

    /** Notification "Cancel": pauses downloads (partial kept), cancels the import, stops the generation. */
    fun cancelAll() {
        downloads.progress.value.filterValues { it.isRunning() }.keys.forEach(downloads::cancel)
        imports.cancel()
        generation.stop()
    }
}
