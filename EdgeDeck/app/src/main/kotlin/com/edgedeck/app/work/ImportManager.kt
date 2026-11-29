package com.edgedeck.app.work

import com.edgedeck.app.feature.library.ImportPhase
import com.edgedeck.app.feature.library.ImportUi
import com.edgedeck.app.feature.library.toImportUi
import com.edgedeck.domain.ModelLibraryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Runs a model import (copy from a picked document, verify, inspect) in [scope]. In the app that is the
 * application scope, so the import keeps going when the Library screen or the activity goes away; the
 * foreground service keeps the process alive while it runs. One import at a time.
 */
class ImportManager(private val library: ModelLibraryRepository, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<ImportUi?>(null)
    val state: StateFlow<ImportUi?> = _state.asStateFlow()

    /** Display name of the document being imported, for the notification. */
    @Volatile var label: String? = null
        private set

    private var job: Job? = null

    val running: Boolean get() = job?.isActive == true

    fun start(uri: String, displayName: String? = null) {
        if (job?.isActive == true) return
        label = displayName ?: uri.substringAfterLast('/').substringAfterLast("%2F").ifBlank { "model" }
        _state.value = ImportUi.Running(ImportPhase.Starting)
        job = scope.launch {
            try {
                var terminal = false
                library.import(uri).collect { s ->
                    val ui = s.toImportUi(_state.value)
                    _state.value = ui
                    if (ui.isTerminal) terminal = true
                }
                if (!terminal) _state.value = ImportUi.Failed("Import ended without a result from the repository.")
            } catch (ce: CancellationException) {
                markCancelled()
                throw ce
            } catch (t: Throwable) {
                _state.value = ImportUi.Failed(t.message ?: t::class.java.simpleName)
            }
        }
    }

    /** Cancels the import; the repository removes partial files when its flow is cancelled. */
    fun cancel() {
        val j = job ?: return
        j.cancel()
        markCancelled()
    }

    fun dismiss() {
        _state.update { if (it is ImportUi.Running) it else null }
    }

    private fun markCancelled() {
        _state.update { if (it is ImportUi.Running) ImportUi.Cancelled else it }
    }
}
