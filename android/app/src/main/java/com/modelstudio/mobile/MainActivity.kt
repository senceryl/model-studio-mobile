package com.modelstudio.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.modelstudio.mobile.ui.home.StudioApp
import com.modelstudio.mobile.ui.theme.StudioTheme
import com.modelstudio.mobile.viewmodel.IdeViewModel
import rikka.shizuku.Shizuku

class MainActivity : FragmentActivity() {
    private val viewModel: IdeViewModel get() = (application as StudioApplication).engine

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
        viewModel.biometricGuard.attachActivity(this)
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }

        // Request POST_NOTIFICATIONS on Android 13+ so Foreground Service keeps engine alive in background
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }

        viewModel.bootstrapUnifiedStudio()
        if (savedInstanceState == null && intent?.action == QUICK_INPUT) viewModel.focusComposer()

        setContent {
            val initialScheme = remember(viewModel) { viewModel.currentColorScheme() }
            val scheme by remember(viewModel) { viewModel.uiState.map { it.config.settings.colorScheme }.distinctUntilChanged() }
                .collectAsStateWithLifecycle(initialScheme)
            val useDarkBars = com.modelstudio.mobile.ui.theme.studioDarkMode(scheme)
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
            StudioTheme(colorSchemeName = scheme) {
                val pending by viewModel.setupPending.collectAsStateWithLifecycle()
                if (pending) com.modelstudio.mobile.ui.auth.FirstAccessScreen(viewModel, viewModel.uiState.collectAsStateWithLifecycle().value)
                else StudioApp(viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == QUICK_INPUT) viewModel.focusComposer()
    }

    override fun onResume() {
        super.onResume()
        viewModel.privilegeEngine.attachActivity(this)
        viewModel.biometricGuard.attachActivity(this)
        if (viewModel.setupPending.value) {
            viewModel.checkPcAdb()
            return
        }
        viewModel.recheckPrivileges(silent = true)
        viewModel.refreshLocalState(force = false)
    }

    override fun onStart() {
        super.onStart()
        viewModel.screenVisible(true)
    }

    override fun onStop() {
        if (!isChangingConfigurations) viewModel.screenVisible(false)
        super.onStop()
    }

    override fun onDestroy() {
        viewModel.privilegeEngine.detachActivity(this)
        viewModel.biometricGuard.detachActivity(this)
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
        super.onDestroy()
    }
}
