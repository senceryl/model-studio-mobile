package com.modelstudio.mobile

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.viewmodel.StudioContainer
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioRuntimeWorkflowTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val graph by lazy { StudioContainer(ApplicationProvider.getApplicationContext<Application>(), scope) }
    private val runtime get() = graph.runtime

    @After fun close() {
        runtime.agy.stopAcp()
        graph.controlServer.stop()
        scope.cancel()
    }

    @Test fun templateCreationNeverOverwritesAnExistingProjectOrAnAlias() {
        val web = runtime.createProjectWithTemplate("web app", "web").getOrThrow()
        val page = File(web, "index.html")
        assertTrue(page.readText().contains("style.css"))
        page.writeText("private edits")
        assertTrue(runtime.createProjectWithTemplate("web-app", "web").isFailure)
        assertEquals("private edits", page.readText())
        val python = runtime.createProjectWithTemplate("scripts", "python").getOrThrow()
        val node = runtime.createProjectWithTemplate("server", "node").getOrThrow()
        assertTrue(File(python, "main.py").isFile)
        assertTrue(File(node, "package.json").isFile)
        assertTrue(runtime.listWorkspaces().workspaces.containsAll(listOf(web.path, python.path, node.path)))
        assertTrue(runtime.listProjectSummaries().any { it.path == python.path })
        assertTrue(runtime.createProjectWithTemplate("..", "python").isFailure)
        val moved = runtime.renameProjectFolder(node.path, "server2").getOrThrow()
        assertTrue(File(moved, "index.js").isFile)
        assertTrue(runtime.renameProjectFolder(moved, web.name).isFailure)
        runtime.deleteProjectFolder(moved).getOrThrow()
        assertFalse(File(moved).exists())
        assertTrue(runtime.deleteProjectFolder(runtime.projectsDir.path).isFailure)
        assertTrue(page.isFile)
    }

    @Test fun createSearchAndSaveDetectsExternalChangesAndIgnoresBuildProducts() {
        val root = runtime.createProjectWithTemplate("notes", "empty").getOrThrow()
        val source = runtime.createFolder(root.path, "src").getOrThrow()
        val file = runtime.createTextFile(source.path, "Main.kt", "val needle = 2\n").getOrThrow()
        assertTrue(runtime.createTextFile(source.path, "Main.kt", "other").isFailure)
        assertTrue(runtime.createTextFile(source.path, "../other").isFailure)
        assertTrue(runtime.createFolder(root.path, "..").isFailure)
        assertTrue(runtime.createTextFile(runtime.cliDir.apply { mkdirs() }.path, "other").isFailure)
        assertTrue(runtime.listDirectory(source.path).items.any { it.name == "Main.kt" })
        val original = runtime.readTextFile(file.path)
        assertTrue(runtime.readTextFile(file.path, 4).truncated)
        val ignored = runtime.createFolder(root.path, "build").getOrThrow()
        runtime.createTextFile(ignored.path, "other.txt", "needle").getOrThrow()
        assertEquals(1, runtime.searchCodeInDirectories(listOf(root.path), "needle").size)
        assertTrue(runtime.searchCodeInDirectories(listOf(root.path), "  ").isEmpty())
        file.writeText("external")
        assertTrue(runtime.writeTextFile(file.path, "unsaved", original.content).isFailure)
        assertEquals("external", file.readText())
        runtime.writeTextFile(file.path, "new", "external").getOrThrow()
        assertEquals("new", file.readText())
        runtime.deleteFileOrFolder(source.path).getOrThrow()
        assertFalse(file.exists())
        assertTrue(runtime.deleteFileOrFolder(runtime.homeDir.path).isFailure)
    }

    @Test fun configWorkspaceAndSessionMetadataSurviveContainerRecreation() {
        val root = runtime.createProjectWithTemplate("archive", "empty").getOrThrow()
        runtime.updateConfig(buildJsonObject { put("colorScheme", "dracula"); put("notifications", false) })
        runtime.recordSessionWorkspace("test-session", root.path)
        val graph2 = StudioContainer(graph.application, scope)
        try {
            val restored = graph2.runtime
            assertEquals("dracula", restored.studioConfig().settings.colorScheme)
            val contexts = restored.readWorkspaceContextStore()
            assertEquals("test-session", contexts.workspaceLastSession[root.path])
            assertEquals(root.path, contexts.sessionToWorkspace["test-session"])
            assertEquals(contexts, restored.recordSessionWorkspace("", root.path))
            assertTrue(restored.isProtectedWorkspacePath(restored.homeDir.path))
            assertTrue(restored.isProtectedWorkspacePath(restored.cliDir.path))
            assertFalse(restored.isProtectedWorkspacePath(root.path))
        } finally { graph2.controlServer.stop() }
    }

    @Test fun workspaceSkillsAndArtifactsStayScopedToTheirDirectoryAndSession() {
        val root = runtime.createProjectWithTemplate("docs", "empty").getOrThrow()
        val skill = File(root, ".agents/skills/inspect/SKILL.md")
        skill.parentFile!!.mkdirs()
        skill.writeText("---\nname: inspect\ndescription: Inspect changes\n---\nReview the diff.")
        val found = runtime.scanSkills(root.path)
        assertTrue(found.any { it.name == "inspect" })
        assertFalse(runtime.scanSkills(null).any { it.name == "inspect" })
        assertTrue(runtime.buildCommandCatalog(found, root.path).any { it.command == "/inspect" })
        val plan = File(runtime.cliDir, "brain/session-1/implementation_plan.md")
        plan.parentFile!!.mkdirs()
        plan.writeText("plan")
        assertTrue(runtime.listArtifactsForSession("session-1", root.path).isNotEmpty())
        assertTrue(runtime.listArtifactsForSession("session-2", root.path).isEmpty())
    }

    @Test fun missingAntigravityBinaryDoesNotLeaveAnActiveSession() {
        assertFalse(runtime.isBinaryReady())
        val failure = runCatching { runBlocking { runtime.agy.ensureAcpStarted(scope) } }.exceptionOrNull()
        assertNotNull(failure)
        assertFalse(runtime.agy.isAcpProcessAlive())
        assertFalse(runtime.agy.hasSavedOAuthToken())
        assertFalse(runtime.agy.hasSession("stale"))
        runtime.agy.stopAcp()
        assertFalse(runtime.agy.isInitialized)
    }
}
