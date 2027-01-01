package com.modelstudio.mobile

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.modelstudio.mobile.viewmodel.IdeViewModel
import com.modelstudio.mobile.viewmodel.StudioContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioStartupRobolectricTest {
    @Test
    fun ideViewModelConstructsCleanlyOnMainImmediateDispatcher() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val container = StudioContainer(app, scope)
            val viewModel = IdeViewModel(container)
            assertNotNull(viewModel.uiState.value)
            assertNotNull(viewModel.setupPending.value)
            assertNotNull(viewModel.currentColorScheme())
            assertNotNull(viewModel.currentVisibleState())
            viewModel.checkPcAdb()
            viewModel.recheckPrivileges(silent = true)
            val handoff = viewModel.exportSessionHandoff()
            assertTrue(handoff.contains("schemaVersion"))
        } finally {
            scope.cancel()
        }
    }
}
