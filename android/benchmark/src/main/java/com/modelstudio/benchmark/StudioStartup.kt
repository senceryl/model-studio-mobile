package com.modelstudio.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TARGET = "com.modelstudio.mobile.profile"

@RunWith(AndroidJUnit4::class)
class StartupProfile {
    @get:Rule val profile = BaselineProfileRule()

    @Test fun launcher() = profile.collect(
        packageName = TARGET,
        includeInStartupProfile = true,
        filterPredicate = { it.contains("Lcom/modelstudio/mobile/") },
    ) {
        pressHome()
        startActivityAndWait()
    }
}

@RunWith(AndroidJUnit4::class)
class ColdStartup {
    @get:Rule val benchmark = MacrobenchmarkRule()

    @Test fun launch() = benchmark.measureRepeated(
        packageName = TARGET,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        startupMode = StartupMode.COLD,
        iterations = 5,
        setupBlock = { pressHome() },
    ) { startActivityAndWait() }
}
