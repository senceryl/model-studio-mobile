package com.antigravity.mobile.studio

import com.antigravity.mobile.runtime.UbuntuArchive
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody

class InstallerTest {
    @get:Rule val temp = TemporaryFolder()
    private val content = ByteArray(260000) { (it*31).toByte() }
    private val spec = Archive("https://example.invalid/cli",Base64.getEncoder().encodeToString(
        MessageDigest.getInstance("SHA-512").digest(content)),mapOf("file" to "bin/codex"))
    private val hits = AtomicInteger()
    private fun cache(response:(Request)->Pair<Int,ByteArray>) = PackageCache(temp.root,
        OkHttpClient.Builder().addInterceptor { chain ->
            hits.incrementAndGet()
            val req=chain.request()
            val (code,body)=response(req)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("test")
                .apply { if(code==206) header("Content-Range","bytes "+(content.size-body.size)+"-259999/260000") }
                .body(body.toResponseBody()).build()
        }.build())
    @Test fun legacyAndroidJitWorkaroundIsScoped() {
        assertEquals("export JSC_useJIT=0; ",cliCompatibility(Agent.CLAUDE,26))
        assertEquals("",cliCompatibility(Agent.CLAUDE,29))
        assertEquals("",cliCompatibility(Agent.CODEX,26))
    }
    @Test fun restartWithoutNetwork() = runBlocking {
        cache { 200 to content }.obtain(spec){}
        val f=cache { error("offline") }.obtain(spec){}
        assertArrayEquals(content,f.readBytes())
        assertEquals(1,hits.get())
    }
    @Test fun resumeAfterConnectionLoss() = runBlocking {
        val c=cache {
            assertEquals("bytes=190000-",it.header("Range"))
            206 to content.copyOfRange(190000,content.size)
        }
        c.partial(spec).writeBytes(content.copyOf(190000))
        assertArrayEquals(content,c.obtain(spec){}.readBytes())
    }
    @Test fun interruptedTransferPreserved() = runBlocking {
        val c=cache { throw java.io.IOException("offline") }
        c.partial(spec).writeBytes(content.copyOf(5000))
        assertTrue(runCatching {c.obtain(spec){}}.isFailure)
        assertEquals(5000L,c.partial(spec).length())
    }
    @Test fun rangeIgnoredDoesNotAppend() = runBlocking {
        val c=cache { 200 to content }
        c.partial(spec).writeBytes(content.copyOf(456))
        assertArrayEquals(content,c.obtain(spec){}.readBytes())
    }
    @Test fun outdatedPartial416() = runBlocking {
        val c=cache { if (it.header("Range")!=null) 416 to byteArrayOf() else 200 to content }
        c.partial(spec).writeBytes(content+1.toByte())
        assertArrayEquals(content,c.obtain(spec){}.readBytes())
        assertEquals(2,hits.get())
    }
    @Test fun completePartialPromotedOffline() = runBlocking {
        val c=cache { error("network") }
        c.partial(spec).writeBytes(content)
        assertArrayEquals(content,c.obtain(spec){}.readBytes())
    }
    @Test fun corruptCacheAndBadDownload() = runBlocking {
        val c=cache { 200 to byteArrayOf(1) }
        c.file(spec).writeText("corrupt")
        assertTrue(runCatching {c.obtain(spec){}}.isFailure)
        assertFalse(c.file(spec).exists())
        assertFalse(c.partial(spec).exists())
    }
    @Test fun concurrentInstallRequestsDownloadOnce() = runBlocking {
        val c=cache {200 to content}
        List(4) { async(Dispatchers.IO) { c.obtain(spec){} } }.awaitAll()
        assertEquals(1,hits.get())
    }
    @Test fun invalidRangeRejected() = runBlocking {
        val c=cache {206 to content}
        c.partial(spec).writeText("prefix")
        assertTrue(runCatching {c.obtain(spec){}}.isFailure)
        assertEquals("prefix",c.partial(spec).readText())
    }
    @Test fun receiptDetectsDamageAndRecoversInterruptedSwap() {
        val slot=CliSlot(File(temp.root,"codex"),spec)
        val cli=File(slot.stage,"bin/codex")
        requireNotNull(cli.parentFile).mkdirs()
        cli.writeText("CLI")
        cli.setExecutable(true)
        assertFalse(slot.verified(slot.stage))
        File(slot.stage,"ca.pem").writeText("cert")
        slot.activate()
        assertTrue(slot.verified())
        assertTrue(slot.root.renameTo(File(temp.root,"codex.previous")))
        slot.recover()
        assertTrue(slot.verified())
        assertFalse(CliSlot(slot.root,spec.copy(hash="upgrade")).verified())
        File(slot.root,"bin/codex").writeText("broken")
        assertFalse(slot.verified())
    }
    @Test fun packagedUbuntuExtractsWithoutTermux() {
        val file=File("src/main/assets/ubuntu-arm64.tgz")
        // The public source distribution excludes third-party runtime archives.
        org.junit.Assume.assumeTrue("Requires the local Ubuntu ARM64 runtime",file.isFile)
        val links=mutableMapOf<String,String>()
        val root=File(temp.root,"rootfs")
        UbuntuArchive.extract({file.inputStream()},root,{ f,path -> links[f.relativeTo(root).invariantSeparatorsPath]=path })
        assertEquals("usr/bin",links["bin"])
        assertTrue(links.containsKey("usr/lib/ld-linux-aarch64.so.1"))
        assertTrue(File(root,"usr/bin/uncompress").length()>0)
        assertTrue(File(root,"usr/bin/script").length()>0)
        UbuntuArchive.discard(root)
        assertFalse(root.exists())
    }
    @Test fun forkDoesNotCopyPendingActionsOrPermissions() {
        val room=Room("first","demo",paid=true,team=true,pending="pay",attached=setOf("notes.txt"),
            messages=listOf(Entry("Sen","before"),Entry("Agent","after")))
        val fork=room.fork("second",0)
        assertEquals(1,fork.messages.size)
        assertEquals("before",fork.messages.first().text)
        assertFalse(fork.paid || fork.team)
        assertTrue(fork.pending.isEmpty() && fork.attached.isEmpty())
        assertEquals(2,room.messages.size)
    }

    @Test fun ubuntuCorruptionRejectedBeforeWriting() {
        val root=File(temp.root,"rootfs")
        assertTrue(runCatching { UbuntuArchive.extract({content.inputStream()},root,{_,_->}) }.isFailure)
        assertFalse(root.exists())
    }

    @Test fun antigravityManifestValidatesOriginAndSha512AndExtractsTar() {
        val binBytes = "AGY_BINARY_PAYLOAD".toByteArray()
        val tgz = temp.newFile("agy.tar.gz")
        java.util.zip.GZIPOutputStream(tgz.outputStream()).use { gz ->
            val hdr = ByteArray(512)
            val nameBytes = "./antigravity".toByteArray(Charsets.US_ASCII)
            System.arraycopy(nameBytes, 0, hdr, 0, nameBytes.size)
            val octalSize = "%011o".format(binBytes.size).toByteArray(Charsets.US_ASCII)
            System.arraycopy(octalSize, 0, hdr, 124, octalSize.size)
            hdr[156] = '0'.code.toByte()
            gz.write(hdr)
            gz.write(binBytes)
            val pad = (512 - (binBytes.size % 512)) % 512
            if (pad > 0) gz.write(ByteArray(pad))
            gz.write(ByteArray(1024))
        }
        val shaHex = MessageDigest.getInstance("SHA-512").digest(tgz.readBytes())
            .joinToString("") { "%02x".format(it) }
        val manifestJson = """{"version":"1.6.1","url":"https://storage.googleapis.com/antigravity-public/antigravity-cli/1.6.1/android-arm/cli_android_arm64.tar.gz","sha512":"$shaHex"}"""
        val parsed = parseAgyManifest(manifestJson)
        assertEquals("1.6.1", parsed.version)
        assertEquals(hexSha512ToBase64(shaHex), parsed.archive.hash)

        val dest = temp.newFolder("agy-extract")
        extractCli(tgz, parsed.archive, dest)
        val extracted = File(dest, "bin/agy")
        assertTrue(extracted.isFile)
        assertArrayEquals(binBytes, extracted.readBytes())

        assertTrue(runCatching { parseAgyManifest("""{"version":"1.6.1","url":"https://evil.example/cli.tar.gz","sha512":"$shaHex"}""") }.isFailure)
        assertTrue(runCatching { parseAgyManifest("""{"version":"1.6.1","url":"http://storage.googleapis.com/antigravity-public/a.tar.gz","sha512":"$shaHex"}""") }.isFailure)
        assertTrue(runCatching { parseAgyManifest("""{"version":"1.6.1","url":"https://storage.googleapis.com/antigravity-public/a.tar.gz","sha512":"short"}""") }.isFailure)
        assertTrue(runCatching { parseAgyManifest("""{"version":"../bad","url":"https://storage.googleapis.com/antigravity-public/a.tar.gz","sha512":"$shaHex"}""") }.isFailure)
    }
}
