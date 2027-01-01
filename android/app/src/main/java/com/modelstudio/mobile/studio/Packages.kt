package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

import com.modelstudio.mobile.runtime.EmbeddedTermuxManager
import java.io.*
import com.modelstudio.mobile.runtime.installText
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val AGY_MANIFEST_URL =
    "https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/android_arm64.json"
private const val AGY_ALLOWED_URL_PREFIX = "https://storage.googleapis.com/antigravity-public/"

internal data class Archive(
    val url: String, val hash: String, val entries: Map<String,String>,
    val maxBytes: Long = 300_000_000L, val digestAlgorithm: String = "SHA-512",
)
internal data class AgyManifest(val version: String, val archive: Archive)

internal fun hexSha512ToBase64(hex: String): String {
    val clean = hex.trim()
    require(clean.matches(Regex("[0-9a-fA-F]{128}"))) { uiText("Geçersiz SHA-512 özeti.") }
    val bytes = ByteArray(64) { i ->
        ((Character.digit(clean[i * 2], 16) shl 4) or Character.digit(clean[i * 2 + 1], 16)).toByte()
    }
    return Base64.getEncoder().encodeToString(bytes)
}

internal fun parseAgyManifest(rawJson: String): AgyManifest {
    val root = obj(rawJson) ?: error(uiText("Antigravity manifest yanıtı okunamadı."))
    val version = root.str("version").trim()
    val url = root.str("url").trim()
    val sha512 = root.str("sha512").trim()
    require(version.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}"))) {
        uiText("Antigravity manifest yanıtı okunamadı.")
    }
    require(url.startsWith(AGY_ALLOWED_URL_PREFIX) && url.none { it.isWhitespace() || it.isISOControl() }) {
        uiText("Antigravity paket adresi doğrulanamadı.")
    }
    val hashB64 = hexSha512ToBase64(sha512)
    return AgyManifest(
        version = version,
        archive = Archive(url = url, hash = hashB64, entries = mapOf("antigravity" to "bin/agy")),
    )
}
private const val vendor = "package/vendor/aarch64-unknown-linux-musl/"
internal val packages = mapOf(
    Agent.OPENCODE to Archive(
        "https://registry.npmjs.org/opencode-linux-arm64/-/opencode-linux-arm64-1.19.6.tgz",
        "WnlZe6BgxKMeauniWrfiKNSq2tkz4FGwAdsBMeN5WPwsxURVu6Qm2eQuv1SvmJYGEmNKxyVfX3m1worvcP+c9Q==",
        mapOf("package/bin/opencode" to "bin/opencode")),
    Agent.CODEX to Archive(
        "https://registry.npmjs.org/@openai/codex/-/codex-0.177.4-linux-arm64.tgz",
        "vjnkpPe0ZsQRgJSin3gjQ7pxkwXwjNKl6JCVna1aATurelz76ezktRGvjhkZY+T8GK/bGsjFiBgVAtOXt1nM1Q==",
        listOf("bin/codex","bin/codex-code-mode-host","codex-resources/bwrap","codex-path/rg").associateBy { vendor + it }),
    Agent.CLAUDE to Archive(
        "https://registry.npmjs.org/@anthropic-ai/claude-code-linux-arm64/-/claude-code-linux-arm64-2.1.346.tgz",
        "iQs5/P0ZcPgI3pkT8wN3m1eQFGrIO9YotOAGJic7Zsx5YNJzMxi2oBroNsj1SJgcY7f2nyQeDj5T/qaYw+lYcA==",
        mapOf("package/claude" to "bin/claude"))
)

// Only unpack regular files named in our pinned manifest. Never use an archive path as output.
internal fun extractCli(file: File, spec: Archive, dest: File, verifyActive: ()->Unit = {}) {
    check(matchesArchive(file,spec,verifyActive)) { uiText("Paket özeti doğrulanamadı.") }
    val buf = ByteArray(131072)
    val needed = spec.entries.toMutableMap()
    DataInputStream(GZIPInputStream(file.inputStream().buffered(),65536)).use { stream ->
        val header = ByteArray(512)
        while (needed.isNotEmpty()) {
            try {
                stream.readFully(header)
            } catch (_: EOFException) {
                break
            }
            if (header.all { it == 0.toByte() }) break
            val rawName = String(header,0,100,Charsets.US_ASCII).substringBefore('\u0000')
            val name = rawName.removePrefix("./")
            val sizeText = String(header,124,12,Charsets.US_ASCII).trim('\u0000',' ')
            val size = if (sizeText.isEmpty()) 0L else sizeText.toLong(8)
            require(size in 0..500000000)
            val out = (needed.remove(rawName) ?: needed.remove(name))?.let { path ->
                require(header[156].toInt() in listOf(0,48))
                File(dest,path).apply { parentFile?.mkdirs() }
            }
            var left = size
            out?.outputStream().use { target ->
                while (left > 0) {
                    val count = minOf(left,buf.size.toLong()).toInt()
                    verifyActive()
                    stream.readFully(buf,0,count)
                    target?.write(buf,0,count)
                    left -= count
                }
            }
            if (out != null) {
                check(size > 0 && out.length() == size)
                check(out.setExecutable(true,true) || out.canExecute())
            }
            stream.readFully(buf,0,((512-size%512)%512).toInt())
        }
        check(needed.isEmpty()) { uiText("Arşiv içinde beklenen ikili bulunamadı.") }
    }
}

internal fun cliCompatibility(a:Agent, sdk:Int) =
    if(a in setOf(Agent.CLAUDE,Agent.OPENCODE) && sdk<=28) "export JSC_useJIT=0; " else ""

private val installMutex = Mutex()

internal fun checkInstallSpace(bytes: Long, cached: Boolean, agy: Boolean) {
    val minimum = if (agy) (if (cached) 350000000L else 550000000L)
        else (if (cached) 410000000L else 590000000L)
    check(bytes > minimum) { uiText("Kurulum için {0} MB üzerinde boş alan gerekli.", minimum / 1000000L) }
}

internal class Packages(
    private val term: EmbeddedTermuxManager,
    private val manifestSource: (suspend () -> String)? = null,
    private val ctlEnv: () -> Map<String, String> = { emptyMap() },
) {
    private val base = File(term.appDataDir,"files/engines")
    val prootBinDir = File(term.appDataDir, "files/proot-bin")
    fun accountDir(a: Agent) = File(base,"accounts/"+a.name)
    fun home(a: Agent) = File(base,a.name.lowercase())
    private val cache = PackageCache(File(base,"archives"))
    private val manifestClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private fun slot(a:Agent) = CliSlot(home(a),packages.getValue(a))
    fun installedAgyBinary(): File? = localAgy(home(Agent.AGY))
    fun installedAgyVersion(): String =
        runCatching { File(home(Agent.AGY), "version.txt").takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim().orEmpty() }.getOrDefault("")
    fun ready(a: Agent) = if (a == Agent.AGY) {
        installedAgyBinary() != null
    } else {
        term.prootBinary.canExecute() && term.prootLoaderBinary.isFile &&
            term.isUbuntuInstalled() && slot(a).ready()
    }
    fun progress(a: Agent): String {
        if (a == Agent.AGY) {
            val ver = installedAgyVersion()
            return when {
                ready(a) -> if (ver.isNotBlank()) "v$ver · " + uiText("Sürüm kontrolü geçti") else uiText("Sürüm kontrolü geçti")
                else -> uiText("Yerel CLI kurulmadı")
            }
        }
        val spec = packages.getValue(a)
        return when {
            ready(a) -> uiText("Sürüm kontrolü geçti")
            cache.file(spec).isFile -> uiText("Arşiv cihazda · çevrimdışı onarılabilir")
            cache.partial(spec).length()>0 -> uiText("Yarım indirme · {0} MB", cache.partial(spec).length()/1048576)
            else -> uiText("Yerel CLI kurulmadı")
        }
    }
    private fun certificates(dest: File) {
        val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val encoder = Base64.getMimeEncoder(64, byteArrayOf(10))
        dest.bufferedWriter().use { writer ->
            store.aliases().asSequence().filter { it.startsWith("system:") }.forEach {
                val cert = store.getCertificate(it) ?: return@forEach
                writer.appendLine("-----BEGIN CERTIFICATE-----")
                writer.appendLine(encoder.encodeToString(cert.encoded))
                writer.appendLine("-----END CERTIFICATE-----")
            }
        }
        check(dest.length() > 0) { uiText("Sistem sertifikaları okunamadı.") }
    }
    private suspend fun fetchAgyManifest(status: (String) -> Unit): AgyManifest = withContext(Dispatchers.IO) {
        status(uiText("Antigravity sürüm bilgisi alınıyor…"))
        manifestSource?.let { return@withContext parseAgyManifest(it()) }
        val call = manifestClient.newCall(Request.Builder().url(AGY_MANIFEST_URL).build())
        coroutineScope {
            val cancel = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                call.execute().use { response ->
                    check(response.isSuccessful) { uiText("İndirme hatası • HTTP ") + response.code }
                    val raw = requireNotNull(response.body).string()
                    parseAgyManifest(raw)
                }
            } finally {
                cancel.cancel()
            }
        }
    }

    private suspend fun obtainArchive(spec: Archive, agy: Boolean, status: (String) -> Unit): File {
        fun space(cached: Boolean) = checkInstallSpace(base.usableSpace, cached, agy)
        val archive = cache.obtain(spec, ::space, status)
        space(true)
        return archive
    }

    private suspend fun installAntigravity(status: (String) -> Unit): String = withContext(Dispatchers.IO) {
        base.mkdirs()
        installedAgyBinary()
        val manifest = fetchAgyManifest(status)
        val spec = manifest.archive
        val slot = CliSlot(home(Agent.AGY), spec)
        slot.recover()

        suspend fun probe(dir: File): String {
            status(uiText("{0} çalıştırılıyor • --version", Agent.AGY.title))
            val bin = File(dir, "bin/agy")
            val pb = ProcessBuilder(bin.absolutePath, "--version").directory(dir).redirectErrorStream(false)
            pb.environment()["HOME"] = term.homeDir.apply { mkdirs() }.absolutePath
            pb.environment()["TMPDIR"] = File(term.appDataDir, "files/tmp").apply { mkdirs() }.absolutePath
            val result = withTimeoutOrNull(60000L) {
                runCli(pb, null).trim()
            } ?: error(uiText("{0} başlatma zaman aşımı. Arşiv korundu.", Agent.AGY.title))
            check(result.isNotBlank()) { uiText("Beklenen CLI sürümü alınamadı • {0}", manifest.version) }
            return result.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120) ?: "v${manifest.version}"
        }

        if (slot.verified()) {
            val result = try { probe(slot.root) } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            if (result != null) {
                runCatching { installText(File(slot.root, "version.txt"),manifest.version) }
                return@withContext result
            }
        }
        com.modelstudio.mobile.runtime.UbuntuArchive.discard(slot.stage)
        val archive = obtainArchive(spec, true, status)
        try {
            status(uiText("Arşiv açılıyor…"))
            extractCli(archive, spec, slot.stage) { ensureActive() }
            certificates(File(slot.stage, "ca.pem"))
            val version = probe(slot.stage)
            ensureActive()
            installText(File(slot.stage, "version.txt"),manifest.version)
            ensureActive()
            slot.activate()
            version
        } finally {
            com.modelstudio.mobile.runtime.UbuntuArchive.discard(slot.stage)
        }
    }

    suspend fun install(a: Agent, status: (String)->Unit): String = installMutex.withLock {
        installLocked(a,status)
    }

    private suspend fun installLocked(a: Agent, status: (String)->Unit): String = withContext(Dispatchers.IO) {
        if (a == Agent.AGY) return@withContext installAntigravity(status)
        val spec = packages.getValue(a)
        base.mkdirs()
        val slot = slot(a)
        slot.recover()
        check(term.prootBinary.canExecute() && term.prootLoaderBinary.isFile) {
            uiText("APK içindeki PRoot çalıştırılamıyor. ARM64 paketini kontrol edin.")
        }
        status(uiText("Ubuntu ARM64 hazırlanıyor…"))
        term.ensureProotLibSymlinks()
        if (!term.isUbuntuInstalled()) {
            val res = term.installUbuntuDistro()
            check(res.exitCode == 0 && term.isUbuntuInstalled()) { res.output.takeLast(300) }
        }
        ensureActive()
        val account = accountDir(a).apply { mkdirs() }
        File(account,".codex").mkdirs()
        suspend fun probe(dir:File): String {
            status(uiText("{0} çalıştırılıyor • --version", a.title))
            val result = withTimeoutOrNull(90000L) {
                runCli(command(a,dir,account,listOf("--version"),false),null).trim()
            } ?: error(uiText("{0} başlatma zaman aşımı. Arşiv korundu.", a.title))
            val expected = when(a) { Agent.CODEX -> "0.177.4"; Agent.OPENCODE -> "1.19.6"; else -> "2.1.346" }
            check(result.contains(expected)) { uiText("Beklenen CLI sürümü alınamadı • {0}", expected) }
            return result.take(120)
        }
        if (slot.verified()) {
            val result = try { probe(slot.root) } catch (e:CancellationException) {throw e}
                catch (_:Exception) { null }
            if (result!=null) return@withContext result
        }
        com.modelstudio.mobile.runtime.UbuntuArchive.discard(slot.stage)
        val archive = obtainArchive(spec, false, status)
        try {
            status(uiText("Arşiv açılıyor…"))
            extractCli(archive,spec,slot.stage) { ensureActive() }
            certificates(File(slot.stage,"ca.pem"))
            val version = probe(slot.stage)
            ensureActive()
            slot.activate()
            version
        } finally {
            com.modelstudio.mobile.runtime.UbuntuArchive.discard(slot.stage)
        }
    }

    fun launch(a: Agent, cwd: File, args: List<String>, tty: Boolean = false): ProcessBuilder {
        check(ready(a)) { uiText("{0} için önce kurulumu tamamlayın.", a.title) }
        return command(a,home(a),cwd,args,tty)
    }

    fun ensureProotControlBinaries(): File {
        prootBinDir.mkdirs()
        writeProotEndpointWrapper(
            file = File(prootBinDir, "browser-ctl"),
            name = "browser-ctl",
            endpoint = "/browser-ctl",
            usage = "Usage: browser-ctl <open|eval|click|type|dom|text|screenshot|console> [args...]",
            timeoutSec = 20,
        )
        writeProotEndpointWrapper(
            file = File(prootBinDir, "device-ctl"),
            name = "device-ctl",
            endpoint = "/device-ctl",
            usage = "Usage: device-ctl <status|exec|screenshot|tap|swipe|text|key|ui-tree|install> [args...]",
            timeoutSec = 65,
        )
        writeProotEndpointWrapper(
            file = File(prootBinDir, "schedule-ctl"),
            name = "schedule-ctl",
            endpoint = "/schedule-ctl",
            usage = "Usage: schedule-ctl <list|history|create|update|pause|resume|delete> [args...]",
            timeoutSec = 20,
        )
        writeProotXdgOpen(prootBinDir)
        return prootBinDir
    }

    private fun writeProotXdgOpen(prootBinDir: File) {
        val d = '$'
        val xdgOpen = File(prootBinDir, "xdg-open")
        val xdgOpenScript = buildString {
            appendLine("#!/bin/sh")
            appendLine("TARGET=\"${d}1\"")
            appendLine("if [ -z \"${d}TARGET\" ]; then")
            appendLine("  exit 1")
            appendLine("fi")
            appendLine("if [ -z \"${d}AGY_CTL_PORT\" ] || [ -z \"${d}AGY_CTL_TOKEN\" ]; then")
            appendLine("  exit 1")
            appendLine("fi")
            appendLine("URL=\"http://127.0.0.1:${d}{AGY_CTL_PORT}/open-url\"")
            appendLine("if command -v curl >/dev/null 2>&1; then")
            appendLine("  printf '%s' \"${d}TARGET\" | curl -sS --noproxy '*' --max-time 10 -X POST \\")
            appendLine("    -H \"X-Agy-Token: ${d}{AGY_CTL_TOKEN}\" \\")
            appendLine("    -H 'Content-Type: text/plain; charset=utf-8' \\")
            appendLine("    --data-binary @- \"${d}URL\" >/dev/null 2>&1")
            appendLine("  exit ${d}?")
            appendLine("fi")
            appendLine("if command -v python3 >/dev/null 2>&1; then")
            appendLine("  python3 -c 'import os,sys,urllib.request; req=urllib.request.Request(sys.argv[1], data=sys.argv[2].encode(\"utf-8\"), headers={\"X-Agy-Token\": os.environ[\"AGY_CTL_TOKEN\"], \"Content-Type\": \"text/plain; charset=utf-8\"}); urllib.request.urlopen(req, timeout=10).read()' \"${d}URL\" \"${d}TARGET\" >/dev/null 2>&1")
            appendLine("  exit ${d}?")
            appendLine("fi")
            appendLine("/bin/bash -c '")
            appendLine("  exec 3<>/dev/tcp/127.0.0.1/'\"${d}AGY_CTL_PORT\"' || exit 1")
            appendLine("  BODY=\"${d}1\"")
            appendLine("  LEN=${d}(printf \"%s\" \"${d}BODY\" | wc -c | tr -d \" \")")
            appendLine("  printf \"POST /open-url HTTP/1.1\\r\\nHost: 127.0.0.1\\r\\nX-Agy-Token: %s\\r\\nContent-Type: text/plain; charset=utf-8\\r\\nContent-Length: %s\\r\\nConnection: close\\r\\n\\r\\n%s\" \"${d}AGY_CTL_TOKEN\" \"${d}LEN\" \"${d}BODY\" >&3")
            appendLine("  cat <&3 >/dev/null 2>&1")
            appendLine("  exec 3>&-")
            appendLine("' -- \"${d}TARGET\"")
        }
        runCatching {
            if (!xdgOpen.isFile || xdgOpen.readText(Charsets.UTF_8) != xdgOpenScript) {
                xdgOpen.writeText(xdgOpenScript, Charsets.UTF_8)
            }
            xdgOpen.setExecutable(true, false)
        }
    }

    private fun writeProotEndpointWrapper(
        file: File,
        name: String,
        endpoint: String,
        usage: String,
        timeoutSec: Int,
    ) {
        val d = '$'
        val script = buildString {
            appendLine("#!/bin/sh")
            appendLine("if [ -z \"${d}AGY_CTL_PORT\" ] || [ -z \"${d}AGY_CTL_TOKEN\" ]; then")
            appendLine("  echo '$name: AGY_CTL_PORT/AGY_CTL_TOKEN is not configured' >&2")
            appendLine("  exit 1")
            appendLine("fi")
            appendLine("if [ ${d}# -lt 1 ]; then")
            appendLine("  echo '$usage' >&2")
            appendLine("  exit 1")
            appendLine("fi")
            appendLine("PAYLOAD=''")
            appendLine("FIRST=1")
            appendLine("for ARG in \"${d}@\"; do")
            appendLine("  if [ \"${d}FIRST\" -eq 1 ]; then")
            appendLine("    PAYLOAD=\"${d}ARG\"")
            appendLine("    FIRST=0")
            appendLine("  else")
            appendLine("    PAYLOAD=\"${d}{PAYLOAD}")
            appendLine("${d}{ARG}\"")
            appendLine("  fi")
            appendLine("done")
            appendLine("CTL_CWD=\"${d}{PWD:-${d}(pwd 2>/dev/null || true)}\"")
            appendLine("URL=\"http://127.0.0.1:${d}{AGY_CTL_PORT}$endpoint\"")
            appendLine("if command -v curl >/dev/null 2>&1; then")
            appendLine("  RESP=${d}(printf '%s' \"${d}PAYLOAD\" | curl -sS --noproxy '*' --max-time $timeoutSec -w '\\n%{http_code}' -X POST \\")
            appendLine("    -H \"X-Agy-Token: ${d}{AGY_CTL_TOKEN}\" \\")
            appendLine("    -H \"X-Agy-Cwd: ${d}{CTL_CWD}\" \\")
            appendLine("    -H 'Content-Type: text/plain; charset=utf-8' \\")
            appendLine("    --data-binary @- \"${d}URL\") || exit ${d}?")
            appendLine("  CODE=${d}(printf '%s\\n' \"${d}RESP\" | tail -n 1)")
            appendLine("  BODY=${d}(printf '%s\\n' \"${d}RESP\" | sed '${d}d')")
            appendLine("  if [ -n \"${d}BODY\" ]; then printf '%s\\n' \"${d}BODY\"; fi")
            appendLine("  case \"${d}CODE\" in 2??) exit 0 ;; *) exit 1 ;; esac")
            appendLine("fi")
            appendLine("if command -v python3 >/dev/null 2>&1; then")
            appendLine("  printf '%s' \"${d}PAYLOAD\" | python3 -c 'import os,sys,urllib.request,urllib.error; data=sys.stdin.buffer.read(); req=urllib.request.Request(sys.argv[1], data=data, headers={\"X-Agy-Token\": os.environ[\"AGY_CTL_TOKEN\"], \"X-Agy-Cwd\": os.getcwd(), \"Content-Type\": \"text/plain; charset=utf-8\"});")
            appendLine("try:")
            appendLine("  resp=urllib.request.urlopen(req, timeout=$timeoutSec)")
            appendLine("  sys.stdout.buffer.write(resp.read())")
            appendLine("except urllib.error.HTTPError as e:")
            appendLine("  sys.stdout.buffer.write(e.read())")
            appendLine("  sys.exit(1)' \"${d}URL\"")
            appendLine("  exit ${d}?")
            appendLine("fi")
            appendLine("/bin/bash -c '")
            appendLine("  exec 3<>/dev/tcp/127.0.0.1/'\"${d}AGY_CTL_PORT\"' || exit 1")
            appendLine("  BODY=\"${d}1\"")
            appendLine("  CWD=\"${d}2\"")
            appendLine("  LEN=${d}(printf \"%s\" \"${d}BODY\" | wc -c | tr -d \" \")")
            appendLine("  printf \"POST $endpoint HTTP/1.1\\r\\nHost: 127.0.0.1\\r\\nX-Agy-Token: %s\\r\\nX-Agy-Cwd: %s\\r\\nContent-Type: text/plain; charset=utf-8\\r\\nContent-Length: %s\\r\\nConnection: close\\r\\n\\r\\n%s\" \"${d}AGY_CTL_TOKEN\" \"${d}CWD\" \"${d}LEN\" \"${d}BODY\" >&3")
            appendLine("  CR=${d}(printf \"\\r\")")
            appendLine("  IN_BODY=0")
            appendLine("  STATUS_OK=0")
            appendLine("  LINE_NO=0")
            appendLine("  while IFS= read -r line || [ -n \"${d}line\" ]; do")
            appendLine("    line=\"${d}{line%\"${d}CR\"}\"")
            appendLine("    if [ \"${d}LINE_NO\" -eq 0 ]; then")
            appendLine("      case \"${d}line\" in *\" 200 \"*|*\" 200\") STATUS_OK=1 ;; esac")
            appendLine("      LINE_NO=1")
            appendLine("    elif [ \"${d}IN_BODY\" -eq 0 ]; then")
            appendLine("      [ -z \"${d}line\" ] && IN_BODY=1")
            appendLine("    else")
            appendLine("      printf \"%s\\n\" \"${d}line\"")
            appendLine("    fi")
            appendLine("  done <&3")
            appendLine("  exec 3>&-")
            appendLine("  [ \"${d}STATUS_OK\" -eq 1 ] && exit 0 || exit 1")
            appendLine("' -- \"${d}PAYLOAD\" \"${d}CTL_CWD\"")
        }
        runCatching {
            if (!file.isFile || file.readText(Charsets.UTF_8) != script) {
                file.writeText(script, Charsets.UTF_8)
            }
            file.setExecutable(true, false)
        }
    }

    fun hasNativePty(): Boolean = term.studioPtyBinary.canExecute()

    private fun command(a: Agent, folder:File, cwd:File, args:List<String>, tty:Boolean): ProcessBuilder {
        val extras = term.buildEnvExtras() + ctlEnv()
        val pBin = ensureProotControlBinaries().absolutePath
        val dir = folder.absolutePath
        val program = File(folder,"bin/"+a.name.lowercase()).absolutePath
        val account = accountDir(a).apply { mkdirs() }
        val env = "test \"\$AGY_IN_UBUNTU_PROOT\" = 1 || { echo 'Ubuntu başlatılamadı' >&2; exit 126; }; " +
            "export CODEX_HOME=$account/.codex XDG_CONFIG_HOME=$account/.config XDG_CACHE_HOME=$account/.cache XDG_DATA_HOME=$account/.local/share XDG_STATE_HOME=$account/.local/state HOME=$account " +
            "BROWSER=$pBin/xdg-open PATH=$pBin:$dir/bin:$dir/codex-path:\$PATH " +
            "SSL_CERT_FILE=$dir/ca.pem NODE_EXTRA_CA_CERTS=$dir/ca.pem TERM=xterm-256color DISABLE_AUTOUPDATER=1; " +
            cliCompatibility(a,android.os.Build.VERSION.SDK_INT)
        if (tty) require(args.all { it.matches(Regex("[a-z-]+")) || (a == Agent.OPENCODE && validOpenCodeModel(it)) })
        val cmd = if (tty && hasNativePty()) {
            // Allocate a real host PTY via libstudio_pty.so before entering PRoot so
            // Claude and OpenCode (MS_APP_UID=1) never fail glibc grantpt()/chown().
            listOf(
                term.studioPtyBinary.absolutePath,
                "/system/bin/sh",
                term.ubuntuShScript.absolutePath,
                "-c",
                env + "exec $program \"\$@\"",
                "studio",
            ) + args
        } else {
            val extra = args.joinToString(" ")
            val command = if (tty) "if /usr/bin/script -qec true /dev/null </dev/null >/dev/null 2>&1; then " +
                "exec /usr/bin/script -qefc 'stty rows 32 cols 120; exec $program $extra' /dev/null; " +
                "else echo 'PTY açılamadı. Sınırlı metin oturumu kullanılıyor.'; exec $program $extra; fi"
                else "exec $program \"\$@\""
            listOf("/system/bin/sh",term.ubuntuShScript.absolutePath,"-c",env+command,"studio") + if (tty) emptyList() else args
        }
        return ProcessBuilder(cmd).directory(cwd).apply {
            environment().putAll(extras)
            if (a == Agent.CLAUDE || a == Agent.OPENCODE) environment()["MS_APP_UID"] = "1"
            else environment().remove("MS_APP_UID")
            environment().remove("AGY_IN_TERMUX_PROOT")
            environment().remove("AGY_IN_UBUNTU_PROOT")
        }
    }
}
