package com.edgedeck.app.work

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
import androidx.core.content.ContextCompat
import com.edgedeck.app.MainActivity
import com.edgedeck.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Foreground service that keeps EdgeDeck's process alive while a download, an import or a generation runs after the
 * user leaves the app (or turns the screen off). It does no work itself: the work runs in the app scope
 * ([BackgroundWork]); this service only shows the progress notification with a Cancel action and holds a partial
 * wake lock (plus a Wi-Fi lock during downloads). It stops itself as soon as nothing is active.
 *
 * Types: dataSync for downloads/imports, specialUse ("on-device LLM inference") for a generation.
 */
class WorkService : Service() {
    private val work: BackgroundWork by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var currentTypes = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            Log.i(TAG, "Cancel from notification")
            work.cancelAll()
        }
        val items = work.items.value
        if (!promote(items)) return START_NOT_STICKY
        if (watcher == null) {
            watcher = scope.launch {
                work.items.collectLatest { list ->
                    if (list.isEmpty()) {
                        stopSelfNow()
                    } else {
                        promote(list)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    /** Starts or updates the foreground notification; false if the service had to stop instead. */
    private fun promote(items: List<WorkItem>): Boolean {
        if (items.isEmpty()) {
            stopSelfNow(); return false
        }
        val types = typesFor(items)
        val notification = notification(items)
        try {
            if (types != currentTypes) {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, types)
                currentTypes = types
            } else {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            // e.g. ForegroundServiceStartNotAllowedException when started from the background.
            Log.w(TAG, "Could not run in the foreground; work continues only while the app is open", t)
            stopSelfNow(); return false
        }
        holdLocks(downloading = items.any { it.kind == WorkItem.Kind.DOWNLOAD })
        return true
    }

    private fun typesFor(items: List<WorkItem>): Int {
        var t = 0
        if (items.any { it.kind != WorkItem.Kind.GENERATION }) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        if (items.any { it.kind == WorkItem.Kind.GENERATION }) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        return t
    }

    private fun notification(items: List<WorkItem>): Notification {
        val first = items.first()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, WorkService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = if (items.size == 1) first.detail else items.joinToString(" · ") { it.title }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (items.size == 1) first.title else "${items.size} tasks running")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(items.joinToString("\n") { "${it.title} — ${it.detail}" }))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, cancelLabel(items), cancel)
            .apply {
                val f = first.fraction
                if (f != null) setProgress(1000, (f * 1000).toInt(), false) else setProgress(0, 0, true)
            }
            .build()
    }

    private fun cancelLabel(items: List<WorkItem>): String = when {
        items.size > 1 -> "Cancel all"
        items.first().kind == WorkItem.Kind.DOWNLOAD -> "Cancel (keep partial)"
        items.first().kind == WorkItem.Kind.GENERATION -> "Stop"
        else -> "Cancel"
    }

    private fun holdLocks(downloading: Boolean) {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EdgeDeck:work")
                .apply { setReferenceCounted(false); acquire(WAKE_LOCK_MAX_MS) }
        }
        if (downloading && wifiLock == null) {
            @Suppress("DEPRECATION")
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "EdgeDeck:download")
                .apply { setReferenceCounted(false); acquire() }
        } else if (!downloading) {
            wifiLock?.takeIf { it.isHeld }?.release(); wifiLock = null
        }
    }

    private fun releaseLocks() {
        wakeLock?.takeIf { it.isHeld }?.release(); wakeLock = null
        wifiLock?.takeIf { it.isHeld }?.release(); wifiLock = null
    }

    private fun stopSelfNow() {
        releaseLocks()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        currentTypes = 0
        stopSelf()
    }

    /** Android 15+: dataSync has a daily time limit. Pause downloads (partial kept) and stop cleanly. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service time limit reached (type $fgsType); pausing work")
        work.cancelAll()
        stopSelfNow()
    }

    override fun onDestroy() {
        releaseLocks()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "EdgeDeckWork"
        const val CHANNEL_ID = "background_work"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_CANCEL = "com.edgedeck.app.work.CANCEL"
        /** Safety cap; the lock is released as soon as the work ends. */
        private const val WAKE_LOCK_MAX_MS = 6L * 60 * 60 * 1000

        fun createChannel(context: Context) {
            val channel = NotificationChannel(CHANNEL_ID, "Downloads, imports and replies", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress of work that keeps running when you leave EdgeDeck"
                setShowBadge(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        /** Starts the service while the app is visible (when work begins). Failure is logged, never thrown. */
        fun ensureRunning(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, WorkService::class.java))
            } catch (t: Throwable) {
                Log.w(TAG, "Could not start the foreground service", t)
            }
        }
    }
}
