package com.edgedeck.app.di

import com.edgedeck.app.feature.home.HomeViewModel
import com.edgedeck.app.feature.performance.PerformanceViewModel
import com.edgedeck.app.feature.settings.SettingsViewModel
import com.edgedeck.app.session.SessionController
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val appModule = module {
    single { SessionController(get(), get(), get(), get(), get(), modelSettings = get()) }
    viewModelOf(::HomeViewModel)
    viewModelOf(::PerformanceViewModel)
    viewModelOf(::SettingsViewModel)
}
