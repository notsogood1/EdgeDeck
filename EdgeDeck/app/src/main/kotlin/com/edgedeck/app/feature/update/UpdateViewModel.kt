package com.edgedeck.app.feature.update

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.edgedeck.data.update.UpdateManager
import com.edgedeck.data.update.UpdateState
import com.edgedeck.domain.UpdatePreferences
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.io.File

/** Thin UI adapter over the app-scoped [UpdateManager] (downloads continue if Settings is left). */
class UpdateViewModel(private val manager: UpdateManager) : ViewModel() {

    val state: StateFlow<UpdateState> = manager.state

    /** null until read from disk. */
    val preferences: StateFlow<UpdatePreferences?> = manager.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        // No-op unless the user enabled "Check on launch"; runs at most once per process.
        manager.checkOnLaunchIfEnabled()
    }

    fun check() = manager.check()
    fun download() = manager.download()
    fun cancelDownload() = manager.cancelDownload()
    fun discardDownload() = manager.discardDownload()
    fun setCheckOnLaunch(enabled: Boolean) = manager.setCheckOnLaunch(enabled)
    fun setIncludePrereleases(enabled: Boolean) = manager.setIncludePrereleases(enabled)
    fun verifiedApk(): File? = manager.verifiedApk()
}
