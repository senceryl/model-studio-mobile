package com.modelstudio.mobile

import androidx.test.platform.app.InstrumentationRegistry
import com.modelstudio.mobile.studio.LocalAssistant
import com.modelstudio.mobile.studio.OfflineModel
import com.modelstudio.mobile.studio.PackageCache
import com.modelstudio.mobile.studio.matchesArchive
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Optional offline test. Both immutable fixtures must already be in the review app's cache. */
class OfflineAssistantDeviceTest {
    @Test fun pinnedRuntimeAndWeightsAnswerWithoutDownloading() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("offlineModel") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        check(app.packageName == "com.modelstudio.mobile.review")
        val assistant = LocalAssistant(app)
        val root = File(app.noBackupFilesDir, "local-inference")
        val cache = PackageCache(File(root, "download"))
        assertTrue(assistant.supported)
        listOf(OfflineModel.runtime, OfflineModel.model).forEach { spec ->
            assertTrue(matchesArchive(cache.file(spec), spec) {})
        }
        runBlocking(Dispatchers.IO) {
            try {
                assistant.install {}
                assertTrue(assistant.ready())
                val result = assistant.answer("Reply with exactly one number. What is 2 plus 2?")
                assertTrue("Local response was empty", result.isNotBlank())
                assertTrue("Expected four, received ${result.take(100)}", result.contains("4") || result.contains("four", true))
                assertFalse(root.listFiles().orEmpty().any { it.name.startsWith("question-") })
            } finally {
                assistant.remove()
            }
            assertFalse(assistant.ready())
        }
    }
}
