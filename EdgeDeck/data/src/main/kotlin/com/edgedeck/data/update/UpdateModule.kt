package com.edgedeck.data.update

import com.edgedeck.domain.UpdatePreferencesRepository
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import java.io.File

/**
 * In-app updates from GitHub Releases. Requires `androidContext()` and an [UpdateConfig]
 * (provided by `com.edgedeck.app.feature.update.updateUiModule` from BuildConfig).
 * APKs are downloaded to `filesDir/updates/` (the FileProvider path "updates").
 */
val updateModule = module {
    single<UpdatePreferencesRepository> {
        UpdatePreferencesStore(UpdatePreferencesStore.createDataStore(androidContext()))
    }
    single { ApkInspector(androidContext()) }
    single {
        val config = get<UpdateConfig>()
        UpdateManager(
            client = GitHubReleaseClient(config.repository, config.userAgent),
            downloader = ApkDownloader(File(androidContext().filesDir, "updates"), config.userAgent),
            inspector = get(),
            preferencesRepository = get(),
        )
    }
}
