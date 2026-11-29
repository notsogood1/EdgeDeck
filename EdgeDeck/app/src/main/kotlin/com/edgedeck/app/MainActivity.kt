package com.edgedeck.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
                BackgroundWorkPrompts()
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

/**
 * App-wide prompts: the notification permission (asked once when background work first starts, so its progress
 * notification can show), the crash report from the last run, and why the model was unloaded in the background.
 */
@androidx.compose.runtime.Composable
private fun BackgroundWorkPrompts() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val work = org.koin.compose.koinInject<com.edgedeck.app.work.BackgroundWork>()
    val crashLog = org.koin.compose.koinInject<com.edgedeck.app.crash.CrashLog>()
    val idle = org.koin.compose.koinInject<com.edgedeck.app.work.IdleUnloader>()
    val items by work.items.collectAsStateWithLifecycle()
    val unseen by crashLog.unseen.collectAsStateWithLifecycle()
    val unloadReason by idle.lastUnloadReason.collectAsStateWithLifecycle()

    val permission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    var asked by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(items.isNotEmpty()) {
        if (items.isNotEmpty() && !asked && android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            asked = true
            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    if (unseen.isNotEmpty()) {
        com.edgedeck.app.crash.CrashReportsDialog(
            reports = unseen,
            title = "EdgeDeck closed unexpectedly",
            onDismiss = { crashLog.markSeen() },
        )
    } else if (unloadReason != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { idle.clearReason() },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { idle.clearReason() }) { androidx.compose.material3.Text("OK") } },
            title = { androidx.compose.material3.Text("Model unloaded") },
            text = { androidx.compose.material3.Text(unloadReason!!) },
        )
    }
}
