package com.modelstudio.mobile.runtime

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import com.modelstudio.mobile.StudioApplication

internal class AutomationAlarm(private val context: Context) {
    fun charging(): Boolean = runCatching {
        context.getSystemService(BatteryManager::class.java)?.isCharging == true
    }.getOrDefault(false)

    fun network(): String = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching "none"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching "none"
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) "none"
        else if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) "unmetered"
        else "any"
    }.getOrDefault("none")

    // Only the next trigger is registered. Claims are persisted by the scheduler, never in an Intent.
    fun set(next: Long?) {
        val alarms = requireNotNull(context.getSystemService(AlarmManager::class.java))
        val wake = Intent(context, AutomationReceiver::class.java).setAction(ACTION_DUE)
        val pending = PendingIntent.getBroadcast(context, 74, wake, PendingIntent.FLAG_IMMUTABLE)
        if (next == null) alarms.cancel(pending)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
    }

    companion object { const val ACTION_DUE = "com.modelstudio.mobile.DUE" }
}

class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext as StudioApplication
        if (action != AutomationAlarm.ACTION_DUE &&
            !java.io.File(app.noBackupFilesDir, "automations-v1.json").isFile) return
        val pending = goAsync()
        val changed = action == Intent.ACTION_TIMEZONE_CHANGED || action == Intent.ACTION_TIME_CHANGED
        runCatching<kotlinx.coroutines.Job> { app.engine.wakeAutomations(changed) }
            .onSuccess { it.invokeOnCompletion { pending.finish() } }
            .onFailure { pending.finish() }
    }
}
