package com.modelstudio.mobile

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.PermissionPromptRequest
import com.modelstudio.mobile.runtime.SecretRedactor
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.IdeViewModel
import java.util.UUID

private const val ID = 47821
private const val CHANNEL = "studio-interactions"
private const val TEXT = "message"
private const val ALLOW = "studio.ALLOW_ONCE"
private const val DENY = "studio.REJECT_ONCE"
private const val REPLY = "studio.REPLY"

internal data class QuickTarget(
    val workspace: String,
    val session: String,
    val provider: ActiveProvider,
    val message: String?,
    val permission: PermissionPromptRequest?,
) {
    companion object {
        private fun canReply(state: IdeUiState): Boolean {
            val last = state.messages.lastOrNull() ?: return false
            return last.role == "assistant" && !last.isStreaming && last.text.isNotBlank() &&
                !state.isSendingPrompt && state.draftReady && state.errorMessage == null && state.draftText.isEmpty() &&
                state.pendingImages.isEmpty() && state.pendingFiles.isEmpty() && state.activeWorkspace !in state.importingAttachments
        }

        fun from(state: IdeUiState): QuickTarget? {
            val request = state.pendingPermission
            val sid = request?.sessionId ?: state.activeSessionId ?: return null
            if (state.activeWorkspace.isBlank() || sid.isBlank()) return null
            val last = state.messages.lastOrNull()
            if (request == null && !canReply(state)) return null
            return QuickTarget(state.activeWorkspace, sid, state.activeProvider, last?.id, request)
        }
    }
}

internal fun singleGrant(request: PermissionPromptRequest): String? {
    val detail = request.title + "\n" + request.detail
    if (request.detail.isBlank() || detail.length > 240 || SecretRedactor.redact(detail) != detail ||
        detail.any { (it.isISOControl() && it != '\n') || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) return null
    return request.options.singleOrNull { it.kind == "allow_once" }?.optionId?.takeIf { it.isNotBlank() }
}

/** In-memory nonces expire on process death, a changed target or a consumed action. */
internal class QuickActions(private val app: StudioApplication, private val viewModel: IdeViewModel) {
    private val manager = app.getSystemService(NotificationManager::class.java)
    private var active: QuickTarget? = null
    private var nonce = ""
    private var sendingWorkspace: String? = null
    private var foreground = true

    init { manager?.cancel(ID) }

    fun visible(value: Boolean) {
        foreground = value
        if (foreground) clear() else update(viewModel.uiState.value)
    }

    fun update(state: IdeUiState) {
        val target = QuickTarget.from(state)
        if (active != null && active != target) clear()
        if (state.isSendingPrompt) sendingWorkspace = state.activeWorkspace
        val finished = !state.isSendingPrompt && sendingWorkspace == state.activeWorkspace
        if (!state.isSendingPrompt) sendingWorkspace = null
        if (foreground || target == null || target == active || target.permission == null && !finished) return
        nonce = UUID.randomUUID().toString()
        active = target
        runCatching { show(target) }.onFailure { clear() }
    }

    private fun clear() {
        nonce = ""
        active = null
        manager?.cancel(ID)
    }

    private fun action(name: String, label: String, reply: Boolean = false): NotificationCompat.Action {
        val mutability = when {
            !reply -> PendingIntent.FLAG_IMMUTABLE
            Build.VERSION.SDK_INT >= 31 -> PendingIntent.FLAG_MUTABLE
            else -> 0
        }
        val intent = Intent(app, QuickActionReceiver::class.java).setAction(name)
            .setData(Uri.parse("studio-action://local/$nonce"))
        val pending = PendingIntent.getBroadcast(app, ID, intent, mutability or PendingIntent.FLAG_ONE_SHOT)
        val builder = NotificationCompat.Action.Builder(0, label, pending)
            .setAuthenticationRequired(true).setAllowGeneratedReplies(false)
        if (reply) builder.addRemoteInput(RemoteInput.Builder(TEXT).setLabel(label).build())
        return builder.build()
    }

    @SuppressLint("MissingPermission")
    private fun show(target: QuickTarget) {
        val nm = manager ?: return
        if (!nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Model Studio", NotificationManager.IMPORTANCE_DEFAULT))
        val builder = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_model_studio).setContentIntent(quickInputIntent(app))
            .setVisibility(NotificationCompat.VISIBILITY_SECRET).setLocalOnly(true)
            .setAutoCancel(true).setOnlyAlertOnce(true).setTimeoutAfter(10 * 60_000L)
        val req = target.permission
        if (req != null) {
            val label = SecretRedactor.redact((req.title + "\n" + req.detail).take(1024)).take(240)
            builder.setContentTitle(uiText("İzin isteği") + " · Antigravity")
                .setContentText(label).setStyle(NotificationCompat.BigTextStyle().bigText(label))
                .addAction(action(DENY, uiText("Reddet")))
            if (singleGrant(req) != null && req.sessionId == viewModel.uiState.value.activeSessionId) {
                builder.addAction(action(ALLOW, uiText("Bir Kez İzin Ver")))
            }
        } else {
            builder.setContentTitle("Model Studio · " + target.provider.title)
                .setContentText(uiText("Yanıt hazır")).addAction(action(REPLY, uiText("Yanıtla"), true))
        }
        nm.notify(ID, builder.build())
    }

    fun receive(intent: Intent) {
        val target = active ?: return
        if (intent.data?.lastPathSegment != nonce || nonce.isEmpty()) return
        if (app.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) return
        val state = viewModel.uiState.value
        clear()
        if (QuickTarget.from(state) != target) return
        val req = target.permission
        when (intent.action) {
            DENY -> if (req != null) viewModel.respondToPermission(null, true)
            ALLOW -> if (req != null && req.sessionId == state.activeSessionId) {
                singleGrant(req)?.let { viewModel.respondToPermission(it, false) }
            }
            REPLY -> if (req == null) reply(intent, target)
        }
    }

    private fun reply(intent: Intent, target: QuickTarget) {
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(TEXT)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        if (text.length > 4096 || text.startsWith('/') || !viewModel.sendPrompt(text)) {
            viewModel.editDraft(target.workspace, target.session, text.take(8192))
        }
    }
}

class QuickActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as? StudioApplication)?.activeActions?.receive(intent)
    }
}
