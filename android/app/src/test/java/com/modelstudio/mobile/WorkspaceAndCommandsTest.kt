package com.modelstudio.mobile

import com.modelstudio.mobile.data.WorkspaceContextStore
import com.modelstudio.mobile.runtime.DevicePrivilegeEngine
import com.modelstudio.mobile.runtime.StudioRuntime
import com.modelstudio.mobile.runtime.EmbeddedTermuxManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceAndCommandsTest {
    @Test
    fun protectedPathsCannotBeDeleted() {
        val home = "/data/user/0/com.modelstudio.mobile/files/home"
        val projects = "$home/projects"

        assertTrue(StudioRuntime.isProtectedPath("/", home, projects))
        assertTrue(StudioRuntime.isProtectedPath("/sdcard", home, projects))
        assertTrue(StudioRuntime.isProtectedPath("/storage/emulated/0", home, projects))
        assertTrue(StudioRuntime.isProtectedPath(home, home, projects))
        assertTrue(StudioRuntime.isProtectedPath(projects, home, projects))
        assertTrue(StudioRuntime.isProtectedPath("/sdcard/Download", home, projects))

        assertFalse(StudioRuntime.isProtectedPath("$projects/my-web-app", home, projects))
        assertFalse(StudioRuntime.isProtectedPath("$projects/my-web-app/index.html", home, projects))
    }

    @Test
    fun workspaceContextStoreRemapOnRenameAndDelete() {
        val oldPath = "/data/user/0/com.modelstudio.mobile/files/home/projects/app-one"
        val newPath = "/data/user/0/com.modelstudio.mobile/files/home/projects/app-renamed"
        val initial = WorkspaceContextStore(
            workspaceLastSession = mapOf(oldPath to "sess-1", "/other" to "sess-2"),
            sessionToWorkspace = mapOf("sess-1" to oldPath, "sess-2" to "/other"),
            defaultWorkspace = oldPath,
            customWorkspaces = listOf(oldPath, "/other"),
        )

        val renamed = StudioRuntime.remapWorkspaceContextStore(initial, oldPath, newPath)
        assertEquals("sess-1", renamed.workspaceLastSession[newPath])
        assertNull(renamed.workspaceLastSession[oldPath])
        assertEquals(newPath, renamed.sessionToWorkspace["sess-1"])
        assertEquals(newPath, renamed.defaultWorkspace)
        assertTrue(newPath in renamed.customWorkspaces)
        assertFalse(oldPath in renamed.customWorkspaces)

        val deleted = StudioRuntime.remapWorkspaceContextStore(renamed, newPath, null)
        assertNull(deleted.workspaceLastSession[newPath])
        assertNull(deleted.sessionToWorkspace["sess-1"])
        assertEquals("", deleted.defaultWorkspace)
        assertFalse(newPath in deleted.customWorkspaces)
        assertEquals("sess-2", deleted.workspaceLastSession["/other"])
    }

    @Test
    fun builtinSlashCommandCatalogCompleteAndUnique() {
        val cmds = StudioRuntime.BUILTIN_SLASH_COMMANDS
        assertTrue("Expected at least 42 slash commands, got ${cmds.size}", cmds.size >= 42)
        val uniqueNames = cmds.map { it.command.lowercase() }.toSet()
        assertEquals("Duplicate slash commands found", cmds.size, uniqueNames.size)

        val required = listOf(
            "/model", "/effort", "/mode", "/plan", "/fast", "/goal", "/boost",
            "/teamwork", "/office", "/wakelock", "/remote-control",
            "/browser", "/preview", "/proot", "/termux", "/rename", "/delete",
            "/export", "/copy", "/status", "/doctor", "/help", "/files",
            "/projects", "/diff", "/git", "/resume", "/history",
            "/btw", "/artifact", "/codesearch", "/tasks", "/rewind", "/fork",
            "/add-dir", "/voice", "/changelog",
        )
        required.forEach { expected ->
            assertTrue("Missing command $expected", expected in uniqueNames)
        }

        val byCmd = cmds.associateBy { it.command.lowercase() }
        assertEquals("open_office", byCmd["/office"]?.uiAction)
        assertEquals("send_prompt", byCmd["/teamwork"]?.uiAction)
        assertEquals("toggle_wakelock", byCmd["/wakelock"]?.uiAction)
        assertFalse("/remote" in byCmd)
        assertEquals("open_btw", byCmd["/btw"]?.uiAction)
        assertEquals("open_codesearch", byCmd["/codesearch"]?.uiAction)
        assertEquals("open_artifacts", byCmd["/artifact"]?.uiAction)
        assertEquals("start_voice", byCmd["/voice"]?.uiAction)
        assertEquals("fork_session", byCmd["/fork"]?.uiAction)
        assertEquals("open_rewind", byCmd["/rewind"]?.uiAction)
        assertEquals("open_tasks", byCmd["/tasks"]?.uiAction)
        assertEquals("open_add_dir", byCmd["/add-dir"]?.uiAction)
        assertEquals("open_changelog", byCmd["/changelog"]?.uiAction)
        assertEquals("open_automations", byCmd["/schedule"]?.uiAction)
        assertEquals("open_handoff", byCmd["/handoff"]?.uiAction)
        assertEquals("git_checkpoint", byCmd["/checkpoint"]?.uiAction)

        // Unsupported / desktop-only commands must not appear on mobile
        listOf(
            "/swarm", "/swarm board", "/automation",
            "/sandbox", "/exit", "/quit", "/keybindings", "/statusline", "/title", "/open", "/feedback",
        ).forEach { unsupportedCmd ->
            assertFalse("Unsupported command $unsupportedCmd must not be in mobile catalog", unsupportedCmd in uniqueNames)
        }
        assertTrue("chrome-devtools" in StudioRuntime.MOBILE_UNSUPPORTED_SKILLS)
        assertTrue("android-device-hub" in StudioRuntime.MOBILE_UNSUPPORTED_SKILLS)
    }

    @Test
    fun termuxWrapperScriptIncludesApexBindAndOmitsLinkerconfig() {
        val script = EmbeddedTermuxManager.buildTermuxWrapperScript(
            prootBinPath = "/data/app/pkg/lib/arm64/libproot.so",
            prootLoaderPath = "/data/app/pkg/lib/arm64/libproot_loader.so",
            prootLibDirPath = "/data/user/0/com.modelstudio.mobile/files/termux/proot_lib",
            rootfsDirPath = "/data/user/0/com.modelstudio.mobile/files/termux/rootfs",
            usrDirPath = "/data/user/0/com.modelstudio.mobile/files/termux/usr",
            homeDirPath = "/data/user/0/com.modelstudio.mobile/files/home",
            tmpDirPath = "/data/user/0/com.modelstudio.mobile/files/termux/tmp",
            binDirPath = "/data/user/0/com.modelstudio.mobile/files/bin",
            appDataDirPath = "/data/user/0/com.modelstudio.mobile",
            packageName = "com.modelstudio.mobile",
            nativeLibDirPath = "/data/app/pkg/lib/arm64",
            readyFilePath = "/data/user/0/com.modelstudio.mobile/files/termux/.bootstrap_ready_v2",
            extractingFilePath = "/data/user/0/com.modelstudio.mobile/files/termux/.bootstrap_extracting",
            hostSystemBinds = listOf("/system", "/vendor", "/apex", "/dev", "/proc", "/sys", "/sdcard", "/storage"),
        )
        assertTrue(script.contains("-b '/apex'"))
        assertTrue(script.contains("-b '/dev'"))
        assertTrue(script.contains("-b '/sdcard'"))
        assertFalse(script.contains("-b '/linkerconfig'"))
    }

    @Test
    fun ubuntuWrapperScriptUsesDirectPRootWithGuardsAndFallback() {
        val script = EmbeddedTermuxManager.buildUbuntuWrapperScript(
            prootBinPath = "/data/app/pkg/lib/arm64/libproot.so",
            prootLoaderPath = "/data/app/pkg/lib/arm64/libproot_loader.so",
            prootLibDirPath = "/data/user/0/com.modelstudio.mobile/files/termux/proot_lib",
            ubuntuRootfsPath = "/data/user/0/com.modelstudio.mobile/files/ubuntu/rootfs",
            ubuntuReadyFilePath = "/data/user/0/com.modelstudio.mobile/files/ubuntu/.ubuntu_ready_v1",
            procStubsDirPath = "/data/user/0/com.modelstudio.mobile/files/ubuntu/proc_stubs",
            tmpDirPath = "/data/user/0/com.modelstudio.mobile/files/termux/tmp",
            homeDirPath = "/data/user/0/com.modelstudio.mobile/files/home",
            appDataDirPath = "/data/user/0/com.modelstudio.mobile",
            termuxShPath = "/data/user/0/com.modelstudio.mobile/files/bin/termux-sh",
            hostBinds = listOf("/sdcard", "/storage"),
        )
        assertTrue(script.startsWith("#!/system/bin/sh\n"))
        assertTrue(script.contains("PROOT_BIN='/data/app/pkg/lib/arm64/libproot.so'"))
        assertTrue(script.contains("FAKE_ROOT=-0"))
        assertTrue(script.contains("if [ \"\$MS_APP_UID\" = '1' ]; then FAKE_ROOT=''; GUEST_USER=android; fi"))
        assertTrue(script.contains("exec \"\$PROOT_BIN\" --link2symlink \$FAKE_ROOT -r \"\$UBUNTU_ROOTFS\""))
        assertTrue(script.contains("AGY_IN_TERMUX_PROOT"))
        assertTrue(script.contains("AGY_IN_UBUNTU_PROOT"))
        assertTrue(script.contains("-b '/sdcard'"))
        assertTrue(script.contains("exec \"\$TERMUX_SH\" \"\$@\""))
        assertFalse("Wrapper must NOT reference proot-distro", script.contains("proot-distro"))
    }

    @Test
    fun parseLatestUbuntuArm64FilenamePicksHighestPatchVersion() {
        val sampleSha256Sums = """
            aaa111 *ubuntu-base-24.04-base-arm64.tar.gz
            bbb222 *ubuntu-base-24.04.1-base-amd64.tar.gz
            ccc333 *ubuntu-base-24.04.2-base-arm64.tar.gz
            ddd444 *ubuntu-base-24.04.10-base-arm64.tar.gz
            eee555 *ubuntu-base-24.04.5-base-armhf.tar.gz
            fff666 *ubuntu-base-24.04.5-base-arm64.tar.gz
        """.trimIndent()

        assertEquals(
            "ubuntu-base-24.04.10-base-arm64.tar.gz",
            EmbeddedTermuxManager.parseLatestUbuntuArm64Filename(sampleSha256Sums),
        )
        assertEquals(
            "ubuntu-base-24.04-base-arm64.tar.gz",
            EmbeddedTermuxManager.parseLatestUbuntuArm64Filename("1234 *ubuntu-base-24.04-base-arm64.tar.gz"),
        )
        assertNull(EmbeddedTermuxManager.parseLatestUbuntuArm64Filename("1234 *ubuntu-base-24.04.5-base-amd64.tar.gz"))
    }

    @Test
    fun pcAdbGrantCommandIncludesPhantomProcessKillerFix() {
        val cmd = DevicePrivilegeEngine.buildPcAdbGrantCommandForPackage("com.modelstudio.mobile")
        assertTrue(cmd.contains("dumpsys deviceidle whitelist +com.modelstudio.mobile"))
        assertTrue(cmd.contains("RUN_IN_BACKGROUND allow"))
        assertTrue(cmd.contains("RUN_ANY_IN_BACKGROUND allow"))
        assertTrue(cmd.contains("max_phantom_processes 2147483647"))
        assertTrue(cmd.contains("settings_enable_monitor_phantom_procs false"))
    }
}
