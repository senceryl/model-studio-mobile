package com.modelstudio.mobile.runtime

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import com.modelstudio.mobile.studio.readCliRecordsResilient
import com.modelstudio.mobile.studio.openCodeQuotaDenied
import com.modelstudio.mobile.studio.openCodeQuotaMessage
import com.modelstudio.mobile.uiText
import java.io.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class LaunchCli(
    val command: List<String>, val directory: String, val environment: Map<String, String>,
    val input: String, val agent: String, val wake: Boolean,
)

internal fun Context.cliRoot() = File(noBackupFilesDir, "cli-journal").apply { mkdirs() }
internal fun cliSocketName() = "modelstudio.cli.v2." + android.os.Process.myUid()
internal const val CLI_READY = 82
internal const val MAX_REQUEST = 32 * 1024 * 1024
internal val runFileName = Regex("[a-f0-9]{64}-[a-f0-9-]{36}")

private class CliChild {
    @Volatile var process: Process? = null
    @Volatile var group = 0
    @Volatile var cancelled = false
    @Volatile var awake = false

    fun cancel() {
        cancelled = true
        terminate()
    }

    fun terminate() {
        val p = process ?: return
        if (group > 1 && p.isAlive) runCatching { Os.kill(-group, OsConstants.SIGKILL) }
        if (p.isAlive) runCatching { p.destroyForcibly() }
    }
}

// Runs in :cli. The socket is a command channel only. No stream depends
// on a UI-owned pipe or on the UI process's loopback HTTP proxy.
class CliDaemon : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tasks = ConcurrentHashMap<String, CliChild>()
    private val clients = Semaphore(16)
    private val proxy by lazy { EmbeddedControlServer(scope, onOpenUrl = {}, context = this) }
    private lateinit var socket: LocalServerSocket
    private lateinit var wake: PowerManager.WakeLock
    @Volatile private var started = 0L
    @Volatile private var generation = 0

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("cli-runs", "Model Studio CLI", NotificationManager.IMPORTANCE_LOW))
        val open = packageManager.getLaunchIntentForPackage(packageName)
        val notification = Notification.Builder(this, "cli-runs")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Model Studio")
            .setContentText(uiText("CLI oturumu çalışıyor"))
            .setOngoing(true)
        if (open != null) notification.setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
        val cancel = PendingIntent.getService(this, 1, Intent(this, CliDaemon::class.java).setAction("stop-cli"),
            PendingIntent.FLAG_IMMUTABLE)
        notification.addAction(Notification.Action.Builder(null, uiText("Durdur"), cancel).build())
        startForeground(47219, notification.build())
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ModelStudio:CLI")
        wake.setReferenceCounted(false)
        socket = LocalServerSocket(cliSocketName())
        scope.launch { acceptClients() }
        scope.launch {
            while (isActive) {
                delay(5000)
                val last = generation
                if (tasks.isEmpty() && clients.availablePermits() == 16 && android.os.SystemClock.elapsedRealtime() - started > 20000 && last > 0) {
                    if (stopSelfResult(last)) break
                }
                updateWake()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        started = android.os.SystemClock.elapsedRealtime()
        generation = startId
        if (intent?.action == "stop-cli") tasks.values.forEach { it.cancel() }
        return START_NOT_STICKY
    }

    @Synchronized private fun updateWake() {
        if (tasks.values.any { it.awake }) wake.acquire(60_000L) else if (wake.isHeld) wake.release()
    }

    private fun acceptClients() {
        while (scope.isActive) {
            val client = try { socket.accept() } catch (_: IOException) { break }
            if (!scope.isActive || !clients.tryAcquire()) {
                client.close()
                continue
            }
            scope.launch {
                try {
                    runCatching { client.use { handle(it, tasks, ::acceptRun) } }
                } finally {
                    clients.release()
                }
            }
        }
    }

    private fun acceptRun(reader: DataInputStream, id: String): Int {
        val req = try {
            val bytes = ByteArray(reader.readInt().also { require(it in 1..MAX_REQUEST) })
            reader.readFully(bytes)
            Json.decodeFromString<LaunchCli>(bytes.decodeToString())
        } catch (_: Exception) {
            return CLI_INVALID
        }
        val task = CliChild()
        val file = File(cliRoot(), "$id.jsonl")
        synchronized(tasks) {
            if (tasks.size >= 12) return CLI_BUSY
            try {
                if (!file.createNewFile()) return CLI_DUPLICATE
            } catch (_: IOException) {
                return CLI_STORAGE
            }
            tasks[id] = task
        }
        scope.launch { execute(file, id, req, task) }
        return CLI_ACCEPTED
    }

    private fun execute(file: File, id: String, req: LaunchCli, task: CliChild) {
        val journal = CliJournal(id, journalCipher(cliRoot()))
        try {
            file.outputStream().use { output ->
                journal.append(output, "agent", req.agent)
                val exit = try {
                    task.awake = req.wake
                    updateWake()
                    check(!task.cancelled)
                    val helper = File(applicationInfo.nativeLibraryDir, "libstudio_guest.so")
                    proxy.start()
                    val builder = ProcessBuilder(listOf(helper.path, "--group") + req.command).directory(File(req.directory))
                    builder.environment().apply {
                        clear()
                        putAll(req.environment)
                        for (k in listOf("HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy")) {
                            if (containsKey(k)) put(k, requireNotNull(proxy.proxyUrl))
                        }
                    }
                    val proc = builder.start()
                    task.process = proc
                    stream(proc, req.input, task, journal, output)
                } catch (_: Exception) {
                    task.terminate()
                    126
                }
                journal.append(output, "exit", if (task.cancelled) "130" else exit.toString())
                output.fd.sync()
            }
        } finally {
            task.terminate()
            tasks.remove(id)
            started = android.os.SystemClock.elapsedRealtime()
            updateWake()
        }
    }

    private fun captureErrors(errors: BufferedReader, task: CliChild, stderr: StringBuffer,
                              quota: java.util.concurrent.atomic.AtomicBoolean) = thread(isDaemon = true) {
        runCatching {
            errors.use { it.readCliRecordsResilient { line ->
                if (openCodeQuotaDenied(line)) {
                    quota.set(true)
                    task.terminate()
                }
                if ("level=ERROR" !in line) stderr.append(line.takeLast(2048)).append('\n')
                if (stderr.length > 16384) stderr.delete(0, stderr.length - 8192)
            } }
        }
    }

    private fun stream(proc: Process, input: String, task: CliChild, journal: CliJournal, output: FileOutputStream): Int {
        val errors = proc.errorStream.bufferedReader()
        val group = errors.readLine()?.removePrefix("MS-GROUP:")?.toIntOrNull() ?: error("CLI group")
        check(group > 1 && group != android.os.Process.myPid())
        task.group = group
        if (task.cancelled) task.terminate()
        thread(isDaemon = true) { runCatching { proc.outputStream.bufferedWriter().use { it.write(input) } } }
        val stderr = StringBuffer()
        val quota = java.util.concurrent.atomic.AtomicBoolean(false)
        val drain = captureErrors(errors, task, stderr, quota)
        val failed = java.util.concurrent.atomic.AtomicBoolean(false)
        val stdout = thread(isDaemon = true) {
            try {
                proc.inputStream.reader().use {
                    it.readCliRecordsResilient(onOversized = { journal.append(output, "large", "") }) { line ->
                        if (line.isNotBlank()) {
                            check(output.channel.position() < 256L * 1024 * 1024)
                            journal.append(output, "out", line)
                        }
                    }
                }
            } catch (_: Exception) {
                failed.set(true)
                task.terminate()
            }
        }
        val status = proc.waitFor()
        runCatching { Os.kill(-group, OsConstants.SIGKILL) }
        stdout.join()
        drain.join(2500)
        if (quota.get()) journal.append(output, "err", openCodeQuotaMessage())
        else if (stderr.isNotBlank()) journal.append(output, "err", stderr.toString())
        return if (failed.get()) 126 else status
    }

    override fun onDestroy() {
        tasks.values.forEach { it.cancel() }
        scope.cancel()
        // close alone can leave a blocked accept holding the abstract name
        // on Android. Wake it before closing the descriptor.
        runCatching { Os.shutdown(socket.fileDescriptor, OsConstants.SHUT_RDWR) }
        runCatching { socket.close() }
        proxy.stop()
        if (wake.isHeld) wake.release()
        super.onDestroy()
    }
}

private fun handle(client: LocalSocket, tasks: Map<String, CliChild>, acceptRun: (DataInputStream, String) -> Int) {
    require(client.peerCredentials.uid == android.os.Process.myUid())
    client.soTimeout = 20000
    client.outputStream.write(CLI_READY)
    val reader = DataInputStream(client.inputStream)
    val op = reader.readUTF()
    val id = reader.readUTF()
    require(runFileName.matches(id))
    val writer = DataOutputStream(client.outputStream)
    when (op) {
        "status" -> writer.writeBoolean(tasks.containsKey(id))
        "stop" -> {
            tasks[id]?.cancel()
            writer.writeBoolean(true)
        }
        "start" -> writer.writeByte(acceptRun(reader, id))
    }
    writer.flush()
}
