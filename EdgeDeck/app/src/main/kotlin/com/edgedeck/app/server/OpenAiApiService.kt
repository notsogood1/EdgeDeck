package com.edgedeck.app.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.edgedeck.app.MainActivity
import com.edgedeck.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/** User-started foreground service that keeps the authenticated HTTP API reachable until stopped. */
class OpenAiApiService : Service() {
    private val api: OpenAiApiController by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var startJob: Job? = null
    private var listenerWatcher: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var promoted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServer()
                return START_NOT_STICKY
            }
            ACTION_START -> startServer()
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun startServer() {
        if (startJob?.isActive == true) return
        if (!promote()) {
            api.reportFailure("Android did not allow the API foreground service to start. Check app notification and battery settings.")
            stopSelf()
            return
        }
        startJob = scope.launch {
            try {
                api.startListening()
                holdLocks()
                updateNotification("Listening on port ${OpenAiApiController.PORT}")
                listenerWatcher = scope.launch {
                    api.state.collect { state ->
                        if (state is ApiServerState.Failed) stopServer(preserveFailure = true)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "API server failed to start", t)
                api.reportFailure(t.message?.take(180) ?: "The API server could not start.")
                stopServer(preserveFailure = true)
            }
        }
    }

    private fun promote(): Boolean = try {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification("Starting the API server…"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        promoted = true
        true
    } catch (t: Throwable) {
        Log.w(TAG, "Could not enter foreground for the API server", t)
        false
    }

    private fun holdLocks() {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EdgeDeck:api-server")
                .apply { setReferenceCounted(false); acquire() }
        }
        if (wifiLock == null) {
            @Suppress("DEPRECATION")
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "EdgeDeck:api-server")
                .apply { setReferenceCounted(false); acquire() }
        }
    }

    private fun notification(detail: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, OpenAiApiService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("EdgeDeck API server is on")
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$detail. The phone is kept awake while serving requests; stop the server when finished to save battery."))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, "Stop server", stop)
            .build()
    }

    private fun updateNotification(detail: String) {
        if (promoted) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(detail))
    }

    private fun stopServer(preserveFailure: Boolean = false) {
        startJob?.cancel()
        startJob = null
        listenerWatcher?.cancel()
        listenerWatcher = null
        api.stopListening(preserveFailure)
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        wifiLock?.takeIf { it.isHeld }?.release()
        wifiLock = null
        if (promoted) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        promoted = false
        stopSelf()
    }

    override fun onDestroy() {
        api.stopListening(preserveFailure = api.state.value is ApiServerState.Failed)
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        internal const val ACTION_START = "com.edgedeck.app.server.START"
        internal const val ACTION_STOP = "com.edgedeck.app.server.STOP"
        private const val TAG = "EdgeDeckApi"
        private const val CHANNEL_ID = "api_server"
        private const val NOTIFICATION_ID = 43

        fun createChannel(context: Context) {
            val channel = NotificationChannel(CHANNEL_ID, "OpenAI-compatible API server", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows when the manually started local model API is available"
                setShowBadge(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
