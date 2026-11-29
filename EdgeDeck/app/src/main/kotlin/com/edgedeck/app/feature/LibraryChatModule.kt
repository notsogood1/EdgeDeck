package com.edgedeck.app.feature

import com.edgedeck.app.feature.chat.ChatViewModel
import com.edgedeck.app.feature.library.LibraryViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/** Library + Chat ViewModels. Needs dataModule, inferenceModule and appModule (SessionController). */
val libraryChatModule = module {
    viewModel { LibraryViewModel(get(), get(), get(), get(), get(), get(), get(), imports = get()) }
    viewModel { ChatViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), host = get()) }
}
