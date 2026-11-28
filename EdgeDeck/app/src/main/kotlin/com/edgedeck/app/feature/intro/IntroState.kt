package com.edgedeck.app.feature.intro

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** App-wide visibility of the guide; Settings → About sets [visible] to reopen it. */
object IntroState {
    var visible by mutableStateOf(false)
}

/** Remembers that the guide was shown once (per-device convenience; losing it only re-shows the guide). */
class IntroPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("edgedeck_intro", Context.MODE_PRIVATE)

    fun seen(): Boolean = runCatching { prefs.getBoolean(KEY, false) }.getOrDefault(false)

    fun markSeen() {
        runCatching { prefs.edit().putBoolean(KEY, true).apply() }
    }

    private companion object {
        const val KEY = "seen_v1"
    }
}
