package com.edgedeck.app

import android.app.Application
import android.os.Build
import android.util.Log
import com.edgedeck.app.di.appModule
import com.edgedeck.app.feature.libraryChatModule
import com.edgedeck.data.attachments.AttachmentStore
import com.edgedeck.data.attachments.attachmentModule
import com.edgedeck.app.feature.live.liveModule
import kotlinx.coroutines.flow.first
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
        // Backend labels depend on the SoC vendor (Tensor / Snapdragon); Build.SOC_* are constants.
        DeviceSocHolder.soc = SocCatalog.identify(Build.SOC_MANUFACTURER.orEmpty(), Build.SOC_MODEL.orEmpty())
        startKoin {
            androidContext(this@EdgeDeckApp)
            modules(dataModule, attachmentModule, modelSettingsModule, inferenceModule, appModule, libraryChatModule, updateModule, updateUiModule, huggingFaceModule, huggingFaceUiModule, liveModule)
        }
        // Update check at launch only if the user opted in (no-op otherwise).
        get<UpdateManager>().checkOnLaunchIfEnabled()
        // Library recovery: remove partial imports from a killed process, re-adopt orphaned model files.
        val library = get<ModelLibraryRepository>() as? DataStoreModelLibraryRepository
        if (library != null) {
            appScope.launch {
                runCatching { library.recover() }
                    .onSuccess { if (it.removedPartials + it.adoptedOrphans + it.removedDuplicates > 0) Log.i(TAG, "Library recovery: $it") }
                    .onFailure { Log.w(TAG, "Library recovery failed", it) }
                // Entries inspected before vision/audio detection (v0.4.0) or NPU-compiled section detection
                // (v0.4.2) existed are re-inspected once so those facts come from the model file.
                runCatching {
                    library.models.first().filter { it.inspection != null && (it.inspection?.modalities == null || it.inspection?.npuCompiledSections == null) }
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

    private companion object {
        const val TAG = "EdgeDeck"
    }
}
