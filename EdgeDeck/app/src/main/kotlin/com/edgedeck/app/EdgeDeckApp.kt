package com.edgedeck.app

import android.app.Application
import android.os.Build
import android.util.Log
import com.edgedeck.app.di.appModule
import com.edgedeck.app.feature.libraryChatModule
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
import org.koin.core.context.startKoin

class EdgeDeckApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Backend labels depend on the SoC vendor (Tensor / Snapdragon); Build.SOC_* are constants.
        DeviceSocHolder.soc = SocCatalog.identify(Build.SOC_MANUFACTURER.orEmpty(), Build.SOC_MODEL.orEmpty())
        startKoin {
            androidContext(this@EdgeDeckApp)
            modules(dataModule, modelSettingsModule, inferenceModule, appModule, libraryChatModule, updateModule, updateUiModule, huggingFaceModule, huggingFaceUiModule)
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
            }
        }
    }

    private companion object {
        const val TAG = "EdgeDeck"
    }
}
