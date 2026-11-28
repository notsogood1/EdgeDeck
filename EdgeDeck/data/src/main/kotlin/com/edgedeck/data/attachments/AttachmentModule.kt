package com.edgedeck.data.attachments

import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/**
 * Chat media storage. Requires `androidContext()` and a [com.edgedeck.domain.ConversationRepository]
 * (from `dataModule`).
 */
val attachmentModule = module {
    single<AttachmentStore> {
        AndroidAttachmentStore(
            contentResolver = androidContext().contentResolver,
            filesDir = androidContext().filesDir,
            conversations = get(),
        )
    }
}
