package com.edgedeck.app.work

import android.util.Log
import com.edgedeck.app.session.SessionController
import com.edgedeck.app.server.ApiServerState
import com.edgedeck.app.server.OpenAiApiController
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Pure decision for the background idle unload (issue #4), unit-tested. */
object IdleUnloadRule {
    /** Delay in ms before unloading, or null = do not schedule an unload now. */
    fun delayMs(
        inForeground: Boolean,
        workActive: Boolean,
        modelLoaded: Boolean,
        unloadAfterMinutes: Int?,
        apiServerActive: Boolean = false,
    ): Long? = when {
        inForeground || workActive || apiServerActive || !modelLoaded -> null
        unloadAfterMinutes == null || unloadAfterMinutes <= 0 -> null
        else -> unloadAfterMinutes * 60_000L
    }
}

/**
 * Opt-in only (default Never): frees the loaded model after the app has been in the background for the time chosen in
 * Settings → "Unload model in the background", and only while no download, import or generation is running.
 * By default nothing is unloaded when the user leaves the app.
 */
class IdleUnloader(
    private val session: SessionController,
    private val work: BackgroundWork,
    private val settings: SettingsRepository,
    private val apiServer: OpenAiApiController,
    private val scope: CoroutineScope,
) {
    private val foreground = MutableStateFlow(true)
    private val _lastUnloadReason = MutableStateFlow<String?>(null)
    /** Set after an idle unload so the app can tell the user why the model is no longer loaded. */
    val lastUnloadReason: StateFlow<String?> = _lastUnloadReason

    fun setForeground(value: Boolean) { foreground.value = value }
    fun clearReason() { _lastUnloadReason.value = null }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        scope.launch {
            combine(foreground, work.items, session.engineState, settings.settings, apiServer.state) { fg, items, engine, s, server ->
                IdleUnloadRule.delayMs(
                    inForeground = fg,
                    workActive = items.isNotEmpty(),
                    modelLoaded = engine is EngineState.Ready,
                    unloadAfterMinutes = s.backgroundUnloadMinutes,
                    apiServerActive = server is ApiServerState.Starting || server is ApiServerState.Running,
                )
            }.distinctUntilChanged().collectLatest { wait ->
                if (wait == null) return@collectLatest
                delay(wait)
                val minutes = wait / 60_000
                Log.i(TAG, "Unloading the model after $minutes min in the background with no work running")
                session.unload()
                _lastUnloadReason.value = "The model was unloaded after $minutes min in the background with nothing running " +
                    "(Settings → Unload model in the background). Load it again to continue."
            }
        }
    }

    private companion object { const val TAG = "EdgeDeckIdle" }
}
