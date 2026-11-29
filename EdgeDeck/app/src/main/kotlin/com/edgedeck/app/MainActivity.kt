package com.edgedeck.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.feature.intro.IntroPrefs
import com.edgedeck.app.feature.intro.IntroScreen
import com.edgedeck.app.feature.intro.IntroState
import com.edgedeck.app.ui.EdgeDeckNavHost
import com.edgedeck.app.ui.theme.EdgeDeckTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The design is always black: light system-bar icons on a transparent bar.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val introPrefs = IntroPrefs(this)
        // First launch: show the "How to use EdgeDeck" guide once; Settings → About reopens it.
        if (savedInstanceState == null && !introPrefs.seen()) IntroState.visible = true
        setContent {
            EdgeDeckTheme {
                EdgeDeckNavHost()
                val engine = org.koin.compose.koinInject<com.edgedeck.domain.InferenceEngine>()
                val engineState by engine.state.collectAsStateWithLifecycle()
                com.edgedeck.app.ui.components.EncoderFallbackDialog(engineState)
                if (IntroState.visible) {
                    IntroScreen(onDone = {
                        introPrefs.markSeen()
                        IntroState.visible = false
                    })
                }
            }
        }
    }
}
