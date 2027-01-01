package com.modelstudio.mobile

import androidx.test.platform.app.InstrumentationRegistry
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class PtyDeviceTest {
    @Test fun controllingTerminalResizeInputAndExit() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val script = File.createTempFile("pty", ".sh", app.cacheDir)
        try {
            script.writeText("""
                test -t 0 && test -t 1 && test -t 2 || exit 9
                read -r value
                stty size
                echo "received:${'$'}value"
            """.trimIndent())
            val process = ProcessBuilder(File(app.applicationInfo.nativeLibraryDir,"libstudio_pty.so").path,
                script.path).redirectErrorStream(true).start()
            try {
                val input = DataOutputStream(process.outputStream)
                input.writeShort(0)
                input.writeShort(36)
                input.writeShort(96)
                val text = "demo\n".toByteArray()
                input.writeShort(text.size)
                input.write(text)
                input.flush()
                assertTrue(process.waitFor(8,TimeUnit.SECONDS))
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(output, 0, process.exitValue())
                assertTrue(output,output.contains("36 96"))
                assertTrue(output,output.contains("received:demo"))
            } finally { process.destroyForcibly() }
        } finally { script.delete() }
    }

    @Test fun packagedTerminalAssetsAreAvailableOffline() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        listOf("index.html","terminal.js","xterm.js","xterm.css","addon-fit.js").forEach {
            assets.open("pty/$it").use { input -> assertTrue(input.read() >= 0) }
        }
    }
}
