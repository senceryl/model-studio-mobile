package com.modelstudio.mobile.viewmodel

import android.app.Application
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.studio.*
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.*
import java.io.File

internal data class AutomationTarget(val agent: Agent, val folder: File, val prompt: String)

internal fun automationTarget(task: ScheduledAutomation): AutomationTarget {
    val provider = ActiveProvider.entries.firstOrNull { it.id == task.providerId && it != ActiveProvider.TEAM }
        ?: error(uiText("Otomasyon için tek bir sağlayıcı seçin."))
    val directory = File(task.workspace)
    check(directory.isAbsolute && directory.isDirectory && directory.canRead() &&
        directory.canonicalPath == directory.absolutePath) { uiText("Kayıtlı çalışma alanı bulunamadı veya değişti.") }
    return AutomationTarget(Agent.valueOf(provider.name), directory, task.prompt)
}

/** Standalone turns do not read or mutate chat drafts, active provider, attachments or session IDs. */
internal class AutomationController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val scheduler: AutomationScheduler,
    private val studio: () -> Studio,
    private val blocked: (String) -> Boolean,
    private val report: (String?, String?) -> Unit,
    private val runInChat: (suspend (ScheduledAutomation) -> String)? = null,
) {
    private var worker: Job? = null
    private var generation = 0L
    private var active: Pair<String, Job>? = null

    fun cancel(id: String) {
        active?.takeIf { it.first == id }?.second?.cancel()
    }

    private suspend fun execute(id: String, scheduled: Long?) = supervisorScope {
        val work = async(start = CoroutineStart.LAZY) { scheduler.execute(id, scheduled, ::run) }
        active = id to work
        try {
            work.await()
        } catch (e: CancellationException) {
            ensureActive()
            report(uiText("İptal edildi"), null)
        } finally {
            active = null
        }
        scheduler.tasks.value.firstOrNull { it.id == id && it.lastStatus == "FAILED" }?.let {
            report(uiText("Otomasyon başarısız: {0}", it.name), null)
        }
    }

    fun change(message: String? = null, action: () -> Unit) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { scheduler.ensureLoaded(); action() }
                report(message, scheduler.error.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(null, e.message)
            }
        }
    }

    fun stop() {
        generation++
        worker?.cancel()
        scheduler.stopTicker()
    }

    // Complete broadcast work as soon as the next alarm is armed and any foreground job is started.
    // Disk, Keystore, BatteryManager and AlarmManager are kept off the UI thread.
    fun wake(clockChanged: Boolean = false, manualId: String? = null): Job {
        val epoch = generation
        return scope.launch {
            try {
                val due = withContext(Dispatchers.IO) {
                    scheduler.reschedule(clockChanged)
                    scheduler.dueTasks()
                }
                if (epoch != generation) return@launch
                scheduler.error.value?.let { report(null, it) }
                if (worker?.isActive == true) {
                    if (manualId != null) report(null, uiText("Bir otomasyon zaten çalışıyor."))
                } else if (manualId != null || due.isNotEmpty()) {
                    startWorker(due, manualId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(null, e.message)
            }
        }
    }

    private fun startWorker(due: List<ScheduledAutomation>, manualId: String?) {
        val ticket = if (StudioEngineService.isRunning) null else
            StudioEngineService.start(app, uiText("Zamanlanmış Otomasyonlar (Cron)"))
        worker = scope.launch {
            try {
                if (manualId != null) execute(manualId, null)
                else for (task in due) execute(task.id, task.nextRunMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(null, e.message)
            } finally {
                StudioEngineService.releaseTemporary(app, ticket)
            }
        }
    }

    private suspend fun run(task: ScheduledAutomation): String {
        val target = withContext(Dispatchers.IO) { automationTarget(task) }
        check(!blocked(task.workspace)) { uiText("Çalışma alanı meşgul.") }
        if (task.sessionId.isNotBlank() && runInChat != null) {
            report(uiText("Otomasyon sohbette çalıştırılıyor: {0}", task.name), null)
            val reply = runInChat.invoke(task)
            check(reply.isNotBlank()) { uiText("Ajan yanıtı tamamlanamadı.") }
            report(uiText("Otomasyon tamamlandı: {0}", task.name), null)
            return reply
        }
        val instance = studio()
        val profile = instance.data.profile(target.agent)
        val available = withContext(Dispatchers.IO) { instance.engines.ready(target.agent, profile) }
        check(available) { uiText("Kayıtlı sağlayıcı kullanılamıyor.") }
        report(uiText("Otomasyon çalıştırılıyor: {0}", task.name), null)
        val result = instance.engines.generate(target.agent, profile, target.prompt,
            AgentRunOptions(model = task.model, effort = task.effort, workspaceDir = target.folder, workMode = null))
        check(!result.incomplete && result.text.isNotBlank()) { uiText("Ajan yanıtı tamamlanamadı.") }
        report(uiText("Otomasyon tamamlandı: {0}", task.name), null)
        return result.text
    }
}
