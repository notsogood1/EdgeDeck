package com.edgedeck.app.work

import com.edgedeck.app.feature.chat.StreamingMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Owns the chat generation that is running, outside any single ChatViewModel. With an app-lifetime [scope] the
 * generation keeps going when the chat screen or the activity goes away (the foreground service keeps the process
 * alive), and a new ChatViewModel picks up the live state. [scope] null = run in the ViewModel's own scope (tests).
 */
class GenerationHost(val scope: CoroutineScope? = null) {
    val generating = MutableStateFlow(false)
    val streaming = MutableStateFlow<StreamingMessage?>(null)
    /** Title of the conversation being answered, for the notification. */
    @Volatile var conversationTitle: String? = null
    @Volatile var job: Job? = null
    @Volatile var stopRequested = false
    /** Set by the ChatViewModel that started the run, so the notification's Cancel can stop it. */
    @Volatile var stopper: (() -> Unit)? = null

    fun stop() { stopper?.invoke() }
}
