package com.edgedeck.app.server

import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val apiServerModule = module {
    single { ApiTokenStore(androidContext()) }
    single { OpenAiApiController(androidContext(), get(), get(), get(), get()) }
}
