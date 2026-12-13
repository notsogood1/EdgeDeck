package com.edgedeck.app

import android.app.Application
import android.os.Build
import android.util.Log
import com.edgedeck.app.di.appModule
import com.edgedeck.app.server.apiServerModule
import com.edgedeck.app.feature.libraryChatModule
import com.edgedeck.data.attachments.AttachmentStore
import com.edgedeck.data.attachments.attachmentModule
import com.edgedeck.app.feature.live.liveModule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import com.edgedeck.data.di.dataModule
import com.edgedeck.data.library.DataStoreModelLibraryRepository
import com.edgedeck.data.modelsettings.modelSettingsModule
import com.edgedeck.data.update.UpdateManager
import com.edgedeck.data.update.updateModule
import com.edgedeck.data.hf.huggingFaceModule
import com.edgedeck.app.feature.library.hf.huggingFaceUiModule
import com.edgedeck.app.feature.update.updateUiModule
import com.edgedeck.app.ui.components.DeviceSocHolder
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.SocCatalog
import com.edgedeck.inference.di.inferenceModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin

class EdgeDeckApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // First: record uncaught exceptions to a file shown on the next start.
        val crashLog = com.edgedeck.app.crash.CrashLog(this).also { it.installHandler() }
        // Backend labels name Tensor hardware only when the current SoC matches the bundled target.
        DeviceSocHolder.soc = SocCatalog.identify(Build.SOC_MANUFACTURER.orEmpty(), Build.SOC_MODEL.orEmpty())
        startKoin {
            androidContext(this@EdgeDeckApp)
            modules(dataModule, attachmentModule, modelSettingsModule, inferenceModule, appModule, libraryChatModule, updateModule, updateUiModule, huggingFaceModule, huggingFaceUiModule, liveModule,
                apiServerModule, com.edgedeck.app.work.workModule, org.koin.dsl.module { single { crashLog } })
        }
        appScope.launch { crashLog.collectExitReasons() }
        startBackgroundWork()
        // Update check at launch only if the user opted in (no-op otherwise).
        get<UpdateManager>().checkOnLaunchIfEnabled()
        // Library recovery: remove partial imports from a killed process, re-adopt orphaned model files.
        val library = get<ModelLibraryRepository>() as? DataStoreModelLibraryRepository
        if (library != null) {
            appScope.launch {
                runCatching { library.recover() }
                    .onSuccess { if (it.removedPartials + it.adoptedOrphans + it.removedDuplicates > 0) Log.i(TAG, "Library recovery: $it") }
                    .onFailure { Log.w(TAG, "Library recovery failed", it) }
                // Entries inspected before vision/audio detection (v0.4.0), NPU-section detection (v0.4.2),
                // or LiteRT-LM capability inspection existed are re-inspected so API capability fields are current.
                runCatching {
                    library.models.first().filter { entry ->
                        val inspection = entry.inspection
                        inspection != null && (
                            inspection.modalities == null || inspection.npuCompiledSections == null || inspection.webArtisanBuild == null ||
                                (inspection.modelType == "LLM" &&
                                    (inspection.supportsFunctionCalling == null || inspection.supportsSpeculativeDecoding == null))
                            )
                    }
                        .forEach { library.reinspect(it.id) }
                }.onFailure { Log.w(TAG, "Modality re-inspection failed", it) }
            }
        }
        // Attachment cleanup: delete chat media no conversation references (unsent picks from a killed process).
        // No-op unless attachmentModule is loaded.
        GlobalContext.get().getOrNull<AttachmentStore>()?.let { store ->
            appScope.launch {
                runCatching { store.cleanupUnreferenced() }
                    .onSuccess { if (it > 0) Log.i(TAG, "Attachment cleanup: removed $it unreferenced files") }
                    .onFailure { Log.w(TAG, "Attachment cleanup failed", it) }
            }
        }
    }

    /**
     * Downloads, imports and generations keep running when the user leaves the app: the foreground service is started
     * whenever work becomes active (always while the app is visible, since the user just started it). The idle unload
     * (issue #4) waits until nothing is running.
     */
    private fun startBackgroundWork() {
        com.edgedeck.app.work.WorkService.createChannel(this)
        val work = get<com.edgedeck.app.work.BackgroundWork>()
        val idle = get<com.edgedeck.app.work.IdleUnloader>()
        idle.start()
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onStart(owner: androidx.lifecycle.LifecycleOwner) = idle.setForeground(true)
            override fun onStop(owner: androidx.lifecycle.LifecycleOwner) = idle.setForeground(false)
        })
        kotlinx.coroutines.MainScope().launch {
            work.items.map { it.isNotEmpty() }.distinctUntilChanged().collect { active ->
                if (active) com.edgedeck.app.work.WorkService.ensureRunning(this@EdgeDeckApp)
            }
        }
    }

    private companion object {
        const val TAG = "EdgeDeck"
    }
}
