package com.modelstudio.mobile

import android.app.Application
import androidx.test.platform.app.InstrumentationRegistry
import com.modelstudio.mobile.runtime.googleMethod
import com.modelstudio.mobile.runtime.needsSignIn
import com.modelstudio.mobile.studio.Agent
import com.modelstudio.mobile.studio.PackageCache
import com.modelstudio.mobile.studio.Packages
import com.modelstudio.mobile.studio.matchesArchive
import com.modelstudio.mobile.studio.parseAgyManifest
import com.modelstudio.mobile.viewmodel.StudioContainer
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** No browser login or chat request. Exercises a clean install in the disposable review package only. */
class AntigravityDeviceTest {
    @Test fun installAndStartRealArm64Acp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val fixtures = instrumentation.context.assets
        val required = InstrumentationRegistry.getArguments().getString("requireAgy") == "true"
        if (!required) assumeTrue("Supply -PdeviceFixtures for ARM64", "agy-test.json" in fixtures.list("").orEmpty())
        check(app.packageName == "com.modelstudio.mobile.review")
        val raw = fixtures.open("agy-test.json").bufferedReader().use { it.readText() }
        val manifest = parseAgyManifest(raw)
        val cache = File(app.filesDir, "engines/archives").apply { mkdirs() }
        val archive = PackageCache(cache).file(manifest.archive)
        fixtures.open("agy-test.tgz").use { input -> archive.outputStream().use { input.copyTo(it, 131072) } }
        assertTrue(matchesArchive(archive, manifest.archive) {})
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val graph = StudioContainer(app, scope)
        val runtime = graph.runtime
        val packages = Packages(graph.termuxManager, manifestSource = { raw })
        try {
            runBlocking(Dispatchers.IO) {
                val version = packages.install(Agent.AGY) {}
                assertTrue("Unexpected CLI version", version.contains(manifest.version))
                assertTrue(runtime.isBinaryReady())
                assertTrue(packages.ready(Agent.AGY))
                assertFalse(runtime.agy.hasSavedOAuthToken())
                val init = runtime.agy.ensureAcpStarted(scope).jsonObject
                assertEquals(1, init.getValue("protocolVersion").jsonPrimitive.int)
                assertNotNull(googleMethod(init))
                assertTrue(runtime.agy.isAcpProcessAlive())
                val failure = runCatching { runtime.agy.newSession(scope, runtime.projectsDir.path) }.exceptionOrNull()
                if (failure != null && !failure.needsSignIn()) throw failure
                assertTrue("Expected the signed-out ACP state", failure?.needsSignIn() == true)
                assertFalse(runtime.agy.hasSavedOAuthToken())
                runtime.agy.stopAcp()
                assertFalse(runtime.agy.isAcpProcessAlive())
                runtime.agy.ensureAcpStarted(scope)
                assertTrue(runtime.agy.isAcpProcessAlive())
            }
        } finally {
            runtime.agy.stopAcp()
            graph.controlServer.stop()
            scope.cancel()
        }
    }
}
