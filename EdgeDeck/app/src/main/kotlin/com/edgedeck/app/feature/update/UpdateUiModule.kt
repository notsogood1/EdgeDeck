package com.edgedeck.app.feature.update

import com.edgedeck.app.BuildConfig
import com.edgedeck.data.update.UpdateConfig
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

/** Updates UI. Load together with `com.edgedeck.data.update.updateModule` (which needs [UpdateConfig]). */
val updateUiModule = module {
    single { UpdateConfig(repository = BuildConfig.UPDATE_REPO, userAgent = "EdgeDeck/${BuildConfig.VERSION_NAME}") }
    viewModelOf(::UpdateViewModel)
}
