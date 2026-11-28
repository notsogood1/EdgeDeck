package com.edgedeck.app

import android.app.Application
import android.util.Log
import com.edgedeck.app.di.appModule
import com.edgedeck.app.feature.libraryChatModule
import com.edgedeck.data.di.dataModule
import com.edgedeck.data.library.DataStoreModelLibraryRepository
import com.edgedeck.domain.ModelLibraryRepository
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
        startKoin {
            androidContext(this@EdgeDeckApp)
            modules(dataModule, inferenceModule, appModule, libraryChatModule)
        }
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
