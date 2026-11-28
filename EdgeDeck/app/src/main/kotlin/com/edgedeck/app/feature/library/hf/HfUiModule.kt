package com.edgedeck.app.feature.library.hf

import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

/** Hugging Face browser ViewModel. Needs `huggingFaceModule` (data) for the catalog and downloads. */
val huggingFaceUiModule = module {
    viewModelOf(::HfBrowserViewModel)
}
