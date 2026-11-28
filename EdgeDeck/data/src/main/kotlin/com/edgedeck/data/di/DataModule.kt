package com.edgedeck.data.di

import com.edgedeck.data.hf.HfDownloadRecords
import com.edgedeck.data.library.ContentResolverDocumentSource
import com.edgedeck.data.library.DataStoreModelLibraryRepository
import com.edgedeck.data.library.ModelImporter
import com.edgedeck.data.library.androidModelFileStore
import com.edgedeck.data.repository.DataStoreConversationRepository
import com.edgedeck.data.repository.DataStorePerformanceLogRepository
import com.edgedeck.data.repository.DataStoreSessionStateRepository
import com.edgedeck.data.repository.DataStoreSettingsRepository
import com.edgedeck.data.store.EdgeDeckDataStores
import com.edgedeck.domain.ConversationRepository
import com.edgedeck.domain.ModelLibraryRepository
import com.edgedeck.domain.PerformanceLogRepository
import com.edgedeck.domain.SessionStateRepository
import com.edgedeck.domain.SettingsRepository
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/**
 * Koin bindings for persistence and model import. Requires `androidContext()` and a
 * [com.edgedeck.domain.ModelInspector] (provided by `inferenceModule`).
 */
val dataModule = module {
    single { EdgeDeckDataStores(androidContext()) }

    single<SettingsRepository> { DataStoreSettingsRepository(get<EdgeDeckDataStores>().settings) }
    single<SessionStateRepository> { DataStoreSessionStateRepository(get<EdgeDeckDataStores>().session) }
    single<ConversationRepository> { DataStoreConversationRepository(get<EdgeDeckDataStores>().conversations) }
    single<PerformanceLogRepository> { DataStorePerformanceLogRepository(get<EdgeDeckDataStores>().performanceLog) }

    single<ModelLibraryRepository> {
        val stores = get<EdgeDeckDataStores>()
        val modelFiles = androidModelFileStore(androidContext())
        DataStoreModelLibraryRepository(
            store = stores.library,
            importer = ModelImporter(
                documents = ContentResolverDocumentSource(androidContext().contentResolver),
                files = modelFiles,
                inspector = get(),
                library = stores.library,
            ),
            inspector = get(),
            session = get(),
            files = modelFiles,
            // Keep partial files of tracked Hugging Face downloads (huggingFaceModule, if loaded).
            keepPartial = run {
                val koin = getKoin()
                val keep: suspend (java.io.File) -> Boolean = { file ->
                    koin.getOrNull<HfDownloadRecords>()?.isTrackedPart(file) == true
                }
                keep
            },
        )
    }
}
