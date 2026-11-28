package com.edgedeck.app.feature.live

import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

/**
 * Live mode ViewModel. Needs androidContext (Application), dataModule, modelSettingsModule,
 * inferenceModule and appModule (SessionController).
 */
val liveModule = module {
    viewModelOf(::LiveViewModel)
}
