package com.edgedeck.data.update

import com.edgedeck.domain.UpdatePreferencesRepository
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/**
 * Update check against GitHub Releases (no download/install). Requires `androidContext()` and an
 * [UpdateConfig] (provided by `com.edgedeck.app.feature.update.updateUiModule` from BuildConfig).
 */
val updateModule = module {
    single<UpdatePreferencesRepository> {
        UpdatePreferencesStore(UpdatePreferencesStore.createDataStore(androidContext()))
    }
    single {
        val config = get<UpdateConfig>()
        UpdateManager(
            client = GitHubReleaseClient(config.repository, config.userAgent),
            preferencesRepository = get(),
            installed = config.installed,
        )
    }
}
