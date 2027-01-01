package com.modelstudio.mobile.viewmodel

import android.app.Application
import com.modelstudio.mobile.runtime.AgentOfficeEngine
import com.modelstudio.mobile.runtime.CloudCodeQuotaClient
import com.modelstudio.mobile.runtime.DevicePrivilegeEngine
import com.modelstudio.mobile.runtime.EmbeddedControlServer
import com.modelstudio.mobile.runtime.EmbeddedTermuxManager
import com.modelstudio.mobile.runtime.OfficialRemoteControlManager
import com.modelstudio.mobile.runtime.StudioRuntime
import com.modelstudio.mobile.runtime.WirelessAdb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Typed application-scoped dependency graph owned by [com.modelstudio.mobile.StudioApplication].
 * Keeps object construction explicit, reflection-free (R8 safe), and injectable for tests.
 */
internal class StudioContainer(
    val application: Application,
    val scope: CoroutineScope,
    val privilegeEngine: DevicePrivilegeEngine = DevicePrivilegeEngine(application),
    val termuxManager: EmbeddedTermuxManager = EmbeddedTermuxManager(application),
    onOpenUrl: ((String) -> Unit)? = null,
) {
    @Volatile
    var openUrlDelegate: ((String) -> Unit)? = null

    val biometricGuard: com.modelstudio.mobile.runtime.BiometricPrivilegeGuard =
        privilegeEngine.guard

    val controlServer: EmbeddedControlServer = EmbeddedControlServer(
        scope = scope,
        privilegeEngine = privilegeEngine,
        context = application,
        onOpenUrl = { url ->
            scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) { (onOpenUrl ?: openUrlDelegate)?.invoke(url) }
        },
    )

    val runtime: StudioRuntime = StudioRuntime(
        context = application,
        controlServer = controlServer,
        privilegeEngine = privilegeEngine,
        termuxManager = termuxManager,
    )

    val quotaClient: CloudCodeQuotaClient = CloudCodeQuotaClient(
        cliDir = runtime.cliDir,
        dnsResolver = controlServer.dnsResolver,
    )

    val agentOfficeEngine: AgentOfficeEngine = AgentOfficeEngine(runtime)

    val officialRemoteManager: OfficialRemoteControlManager = OfficialRemoteControlManager(
        runtime = runtime,
        termux = termuxManager,
    )

    val wirelessAdb: WirelessAdb = WirelessAdb(
        context = application,
        termux = termuxManager,
        scope = scope,
        guard = biometricGuard,
    )

    private val alarm = com.modelstudio.mobile.runtime.AutomationAlarm(application)
    val automationScheduler: com.modelstudio.mobile.runtime.AutomationScheduler =
        com.modelstudio.mobile.runtime.AutomationScheduler(
            file = java.io.File(application.noBackupFilesDir, "automations-v1.json"),
            cipher = com.modelstudio.mobile.runtime.KeystoreMessageCipherFactory.create(
                "studio-automations-v1", java.io.File(application.noBackupFilesDir, "automations.key-present"),
            ),
            isCharging = alarm::charging,
            network = alarm::network,
            alarm = alarm::set,
            loadImmediately = false,
        )

    fun createViewModel(): IdeViewModel = IdeViewModel(this)
}
