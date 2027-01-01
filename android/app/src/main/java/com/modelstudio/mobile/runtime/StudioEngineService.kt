package com.modelstudio.mobile.runtime

import com.modelstudio.mobile.uiText

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.modelstudio.mobile.MainActivity
import com.modelstudio.mobile.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Foreground Service with toggleable CPU Partial WakeLock that keeps the app process, embedded
 * libagy.so ACP server, Termux PRoot commands, and loopback proxy/OAuth callback alive even when
 * the screen turns off or the user switches to other apps.
 */
class StudioEngineService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastStatusText: String = DEFAULT_STATUS_TEXT
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wakeRenewTask = object : Runnable {
        override fun run() {
            if (isRunning && preferredHoldWakeLock) {
                acquireLocks()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_ALL) {
            (application as com.modelstudio.mobile.StudioApplication).stopRunningEngine()
        }
        if (intent == null || intent.action == ACTION_STOP_ALL || intent.action == ACTION_STOP) {
            isRunning = false
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val holdWakeLock = if (intent.hasExtra(EXTRA_HOLD_WAKELOCK)) {
            intent.getBooleanExtra(EXTRA_HOLD_WAKELOCK, true).also {
                preferredHoldWakeLock = it
            }
        } else {
            preferredHoldWakeLock
        }

        val incomingStatus = intent.getStringExtra(EXTRA_STATUS)?.takeIf { it.isNotBlank() }
        if (incomingStatus != null) {
            lastStatusText = incomingStatus
        }

        isRunning = true
        if (holdWakeLock) {
            acquireLocks()
        } else {
            releaseLocks()
        }

        val displayStatus = if (holdWakeLock) {
            lastStatusText
        } else {
            uiText("{0} (WakeLock kapalı)", lastStatusText)
        }

        ensureChannel()
        val notification = buildNotification(displayStatus)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        .onFailure {
            isRunning = false
            releaseLocks()
            _failure.value = true
            stopSelf(startId)
        }.onSuccess { _failure.value = false }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        releaseLocks()
        super.onDestroy()
    }

    private fun acquireLocks() {
        var acquiredWake = false
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return@runCatching
            val wl = wakeLock ?: pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "ModelStudioMobile::EngineWakeLock",
            ).apply {
                setReferenceCounted(false)
                wakeLock = this
            }
            // Renew 2-hour bounded WakeLock on each start/turn so agent jobs don't stall in Doze
            wl.acquire(2 * 60 * 60 * 1000L)
            acquiredWake = wl.isHeld
        }
        runCatching {
            val wm = applicationContext.getSystemService(WifiManager::class.java) ?: return@runCatching
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            val lock = wifiLock ?: wm.createWifiLock(mode, "ModelStudioMobile::WifiLock").apply {
                setReferenceCounted(false)
                wifiLock = this
            }
            if (!lock.isHeld) lock.acquire()
        }
        isWakeLockHeld = acquiredWake
        _wakeLockState.value = acquiredWake
        mainHandler.removeCallbacks(wakeRenewTask)
        if (acquiredWake && isRunning && preferredHoldWakeLock) {
            // Periodically renew the 2-hour WakeLock every 45 minutes so multi-hour builds never stall in Doze.
            mainHandler.postDelayed(wakeRenewTask, 45 * 60 * 1000L)
        }
    }

    private fun releaseLocks() {
        mainHandler.removeCallbacks(wakeRenewTask)
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }
        runCatching {
            wifiLock?.let { if (it.isHeld) it.release() }
            wifiLock = null
        }
        isWakeLockHeld = false
        _wakeLockState.value = false
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Model Studio",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = uiText("Model Studio kurulumlarını ve açık oturumları arka planda korur")
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(this, 0, openIntent, piFlags)
        val stopIntent = Intent(this, StudioEngineService::class.java).apply { action = ACTION_STOP_ALL }
        val stopPendingIntent = PendingIntent.getService(this, 1, stopIntent, piFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_model_studio)
            .setContentTitle("Model Studio")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .addAction(0, uiText("Durdur"), stopPendingIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "antigravity_engine"
        private const val NOTIFICATION_ID = 47820
        private const val ACTION_START = "com.modelstudio.mobile.ACTION_START_ENGINE"
        private const val ACTION_STOP_ALL = "com.modelstudio.mobile.ACTION_STOP_ALL"
        private const val ACTION_STOP = "com.modelstudio.mobile.ACTION_STOP_ENGINE"
        private const val ACTION_SET_WAKELOCK = "com.modelstudio.mobile.ACTION_SET_WAKELOCK"
        private const val EXTRA_STATUS = "status"
        const val EXTRA_HOLD_WAKELOCK = "hold_wakelock"
        private const val DEFAULT_STATUS_TEXT = "Proje oturumu etkin"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isWakeLockHeld: Boolean = false
            private set

        @Volatile
        private var preferredHoldWakeLock: Boolean = true

        private val _failure = MutableStateFlow(false)
        val failure = _failure.asStateFlow()
        private val _wakeLockState = MutableStateFlow(false)
        val wakeLockHeldFlow: StateFlow<Boolean> = _wakeLockState.asStateFlow()

        private val starts = ServiceStarts()

        @Synchronized fun start(context: Context, status: String? = null, holdWakeLock: Boolean? = null): Long {
            val ticket = starts.begin()
            if (holdWakeLock != null) {
                preferredHoldWakeLock = holdWakeLock
            }
            val intent = Intent(context, StudioEngineService::class.java).apply {
                action = ACTION_START
                if (!status.isNullOrBlank()) putExtra(EXTRA_STATUS, status)
                putExtra(EXTRA_HOLD_WAKELOCK, preferredHoldWakeLock)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { _failure.value = true }
            return ticket
        }

        @Synchronized fun releaseTemporary(context: Context, ticket: Long?) {
            if (ticket != null && starts.release(ticket)) stop(context)
        }

        fun setWakeLockEnabled(context: Context, enabled: Boolean) {
            preferredHoldWakeLock = enabled
            if (!isRunning) {
                isWakeLockHeld = false
                _wakeLockState.value = false
                return
            }
            val intent = Intent(context, StudioEngineService::class.java).apply {
                action = ACTION_SET_WAKELOCK
                putExtra(EXTRA_HOLD_WAKELOCK, enabled)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { _failure.value = true }
        }

        fun stop(context: Context) {
            val intent = Intent(context, StudioEngineService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}

/** A login or installer may release only the foreground start it acquired. */
internal class ServiceStarts {
    private var generation = 0L
    @Synchronized fun begin(): Long = ++generation
    @Synchronized fun release(ticket: Long): Boolean {
        if (ticket != generation) return false
        generation++
        return true
    }
}
