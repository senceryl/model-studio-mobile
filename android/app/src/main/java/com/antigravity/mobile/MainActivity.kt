package com.antigravity.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.antigravity.mobile.runtime.AntigravityEngineService
import com.antigravity.mobile.ui.home.AntigravityIdeApp
import com.antigravity.mobile.ui.theme.AntigravityTheme
import com.antigravity.mobile.viewmodel.IdeViewModel
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private val viewModel: IdeViewModel by viewModels()

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        viewModel.recheckPrivileges()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.recheckPrivileges()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.privilegeEngine.attachActivity(this)
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }

        // Request POST_NOTIFICATIONS on Android 13+ so Foreground Service keeps engine alive in background
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }

        viewModel.bootstrapUnifiedStudio()

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val scheme = uiState.config.settings.colorScheme.lowercase()
            val systemDark = isSystemInDarkTheme()
            val useDarkBars = when (scheme) {
                "light" -> false
                "dark", "tokyo night", "dracula" -> true
                else -> systemDark
            }
            DisposableEffect(useDarkBars) {
                enableEdgeToEdge(
                    statusBarStyle = if (useDarkBars) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (useDarkBars) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    },
                )
                onDispose {}
            }
            AntigravityTheme(colorSchemeName = uiState.config.settings.colorScheme) {
                val pending by viewModel.setupPending.collectAsStateWithLifecycle()
                if (pending) com.antigravity.mobile.ui.auth.FirstAccessScreen(viewModel, uiState)
                else AntigravityIdeApp(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.privilegeEngine.attachActivity(this)
        if (viewModel.setupPending.value) {
            viewModel.checkPcAdb()
            return
        }
        viewModel.recheckPrivileges(silent = true)
        viewModel.refreshLocalState(force = false)
    }

    override fun onDestroy() {
        viewModel.privilegeEngine.detachActivity(this)
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
        super.onDestroy()
    }
}
