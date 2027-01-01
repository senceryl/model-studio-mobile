package com.modelstudio.mobile.runtime

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.modelstudio.mobile.engine.DeviceBudget

internal fun Context.teamWorkers(): Int {
    val memory = ActivityManager.MemoryInfo()
    val manager = getSystemService(ActivityManager::class.java)
    manager?.getMemoryInfo(memory)
    val power = getSystemService(PowerManager::class.java)
    return DeviceBudget(
        lowMemory = manager?.isLowRamDevice == true || memory.lowMemory || memory.availMem < 512L * 1024 * 1024,
        powerSave = power?.isPowerSaveMode == true,
        thermalPressure = Build.VERSION.SDK_INT >= 29 &&
            (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_MODERATE,
        processors = Runtime.getRuntime().availableProcessors(),
    ).workers
}
