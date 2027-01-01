package com.modelstudio.mobile.studio

import com.modelstudio.mobile.runtime.UbuntuArchive
import com.modelstudio.mobile.runtime.InstallTree
import com.modelstudio.mobile.runtime.installText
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

    @Test fun cacheOnlyGetsLowerThresholdAfterHashCheck() = runBlocking {
        val c = cache { error("network") }
        c.file(spec).writeText("invalid")
        assertTrue(runCatching {
            c.obtain(spec, { checkInstallSpace(420000000L,it,false) }) {}
        }.isFailure)
        assertEquals(0,hits.get())
        c.partial(spec).writeBytes(content)
        assertArrayEquals(content,c.obtain(spec, { checkInstallSpace(420000000L,it,false) }) {}.readBytes())
        assertEquals(0,hits.get())
    }

    @Test fun spaceThresholdsStayStrict() {
        for (agy in listOf(true,false)) for (cached in listOf(true,false)) {
            val threshold = if (agy) (if (cached) 350000000L else 550000000L)
                else (if (cached) 410000000L else 590000000L)
            assertTrue(runCatching { checkInstallSpace(threshold,cached,agy) }.isFailure)
            checkInstallSpace(threshold+1,cached,agy)
        }
    }

    @Test fun ignoredRangeWithBadFullBodyKeepsPrefix() = runBlocking {
        val c = cache { 200 to byteArrayOf(1,2,3) }
        val prefix = content.copyOf(300)
        c.partial(spec).writeBytes(prefix)
        assertTrue(runCatching { c.obtain(spec) {} }.isFailure)
        assertArrayEquals(prefix,c.partial(spec).readBytes())
        assertFalse(c.file(spec).exists())
    }

    @Test fun partialRangeThenCompleteWithoutRestart() = runBlocking {
        val c = PackageCache(temp.root, OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val start = req.header("Range")!!.removePrefix("bytes=").removeSuffix("-").toInt()
            val end = if (start == 10) 999 else content.lastIndex
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(206).message("range")
                .header("Content-Range","bytes $start-$end/${content.size}")
                .body(content.copyOfRange(start,end+1).toResponseBody()).build()
        }.build())
        c.partial(spec).writeBytes(content.copyOf(10))
        assertTrue(runCatching { c.obtain(spec) {} }.isFailure)
        assertEquals(1000L,c.partial(spec).length())
        assertArrayEquals(content,c.obtain(spec) {}.readBytes())
    }

    @Test fun wrapperFullDiskCannotTruncateExistingScript() {
        val script = temp.newFile()
        script.writeText("working")
        assertTrue(runCatching {
            installText(script,"new",true) { throw java.io.IOException("ENOSPC") }
        }.isFailure)
        assertEquals("working",script.readText())
        assertEquals(1,temp.root.listFiles()!!.size)
        installText(script,"new",true)
        assertTrue(script.canExecute())
        assertEquals("new",script.readText())
    }

    @Test fun failedUbuntuReceiptRestoresOldTreeAndAllowsRetry() {
        val live = temp.newFolder("rootfs")
        val previous = File(temp.root,"previous")
        val stage = temp.newFolder("staging")
        fun ready(dir: File) = File(dir,"bash").isFile
        File(live,"bash").writeText("old")
        File(stage,"bash").writeText("new")
        val receipt = temp.newFile("ready").apply { writeText("old") }
        assertTrue(runCatching {
            InstallTree.activate(live,previous,stage,::ready) {
                installText(receipt,"new") { throw java.io.IOException("ENOSPC") }
            }
        }.isFailure)
        assertEquals("old",File(live,"bash").readText())
        assertEquals("old",receipt.readText())
        InstallTree.activate(live,previous,stage,::ready) { installText(receipt,"new") }
        assertEquals("new",File(live,"bash").readText())
        assertEquals("new",receipt.readText())
    }

    private fun stagedSlot(name: String, archive: Archive = spec): CliSlot {
        val slot = CliSlot(File(temp.root,name), archive)
        val bin = File(slot.stage,archive.entries.values.single())
        bin.parentFile!!.mkdirs()
        bin.writeText("working")
        bin.setExecutable(true)
        File(slot.stage,"ca.pem").writeText("certificate")
        return slot
    }

    @Test fun incompleteUpdateCannotReplaceVerifiedCli() {
        val slot = stagedSlot("codex")
        slot.activate()
        stagedSlot("codex")
        File(slot.stage,"ca.pem").writeText("")
        assertTrue(runCatching { slot.activate() }.isFailure)
        assertTrue(slot.ready())
        assertEquals("working",File(slot.root,"bin/codex").readText())
    }

    @Test fun startupRestoresPreviousWhenCurrentReceiptDamaged() {
        val slot = stagedSlot("codex")
        slot.activate()
        assertTrue(slot.root.renameTo(File(temp.root,"codex.previous")))
        slot.root.mkdirs()
        File(slot.root,"verified.txt").writeText("bad")
        assertTrue(slot.ready())
        assertTrue(slot.verified())
    }

    @Test fun dynamicAgyRecoversOfflineAndRejectsBrokenReceipt() {
        val slot = stagedSlot("agy",spec.copy(entries=mapOf("antigravity" to "bin/agy")))
        slot.activate()
        assertTrue(slot.root.renameTo(File(temp.root,"agy.previous")))
        assertEquals("working",localAgy(slot.root)?.readText())
        File(slot.root,"verified.txt").writeText("bad")
        assertNull(localAgy(slot.root))
    }

    @Test fun cancellationDuringSwapRestoresWorkingCli() {
        val root = temp.newFolder("live")
        val stage = temp.newFolder("stage")
        val old = File(temp.root,"old")
        File(root,"app").writeText("old")
        File(stage,"app").writeText("new")
        val failure = runCatching {
            InstallTree.activate(root,old,stage,{ File(it,"app").isFile }) { throw CancellationException() }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals("old",File(root,"app").readText())
    }
}
