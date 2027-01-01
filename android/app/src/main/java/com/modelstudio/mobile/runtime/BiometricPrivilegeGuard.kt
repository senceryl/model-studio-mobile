package com.modelstudio.mobile.runtime

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.lang.ref.WeakReference
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

@Serializable
data class SecurityAuditEntry(
    val timestampUtc: String,
    val action: String,
    val detail: String,
    val outcome: String, // "ALLOWED", "DENIED", "CHALLENGED"
    val privilegeMode: String = "",
)

/**
 * Bounded, secret-redacted security audit log persisted atomically in `noBackupFilesDir`.
 */
internal class SecurityAuditLog(
    private val file: File,
    private val maxEntries: Int = 200,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()

    fun read(): List<SecurityAuditEntry> = synchronized(lock) {
        if (!file.isFile) return emptyList()
        runCatching { json.decodeFromString<List<SecurityAuditEntry>>(file.readText()) }.getOrDefault(emptyList())
    }

    fun record(action: String, detail: String, outcome: String, privilegeMode: String = ""): SecurityAuditEntry {
        val entry = SecurityAuditEntry(
            timestampUtc = Instant.now().toString(),
            action = action.take(64),
            detail = if (action == "text" || action == "exec") "[REDACTED]" else SecretRedactor.redact(detail).take(240),
            outcome = outcome,
            privilegeMode = privilegeMode,
        )
        synchronized(lock) {
            val updated = (read() + entry).takeLast(maxEntries)
            runCatching { durableConfig(file, json.encodeToString(updated)) }
        }
        return entry
    }

    fun clear() = synchronized(lock) {
        runCatching { file.delete() }
    }
}

/**
 * Pure policy engine deciding when privileged actions require fresh biometric / device-credential verification.
 */
internal class PrivilegeGatePolicy(
    private val graceWindowMs: Long = DEFAULT_GRACE_WINDOW_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lastAuthorizedMs = AtomicLong(0L)

    @Volatile
    var requireBiometricForPrivileged: Boolean = false

    fun requiresVerification(action: String): Boolean {
        if (!requireBiometricForPrivileged) return false
        if (action.lowercase() in READ_ONLY_ACTIONS) return false
        val last = lastAuthorizedMs.get()
        if (last <= 0L) return true
        return (clock() - last) !in 0L until graceWindowMs
    }

    fun markVerified() {
        lastAuthorizedMs.set(clock())
    }

    fun lockNow() {
        lastAuthorizedMs.set(0L)
    }

    fun remainingGraceMs(): Long {
        val last = lastAuthorizedMs.get()
        if (last <= 0L) return 0L
        val elapsed = clock() - last
        return if (elapsed < 0L) 0L else (graceWindowMs - elapsed).coerceAtLeast(0L)
    }

    companion object {
        const val DEFAULT_GRACE_WINDOW_MS = 5L * 60L * 1000L // 5 minutes
        val READ_ONLY_ACTIONS = setOf("status", "inspect", "read_audit")
        val SENSITIVE_ACTIONS = setOf("exec", "tap", "swipe", "text", "key", "install", "screenshot", "ui-tree", "root", "shizuku", "wireless_pair")
    }
}

/**
 * Coordinates Android BiometricPrompt / device credential confirmation for privileged device operations
 * (`device-ctl`, Root/Shizuku commands, Wireless ADB pairing, sensitive key reveals).
 */
internal class BiometricPrivilegeGuard(
    private val context: Context,
    val auditLog: SecurityAuditLog = SecurityAuditLog(File(context.noBackupFilesDir, "security-audit-v1.json")),
    val policy: PrivilegeGatePolicy = PrivilegeGatePolicy(clock = android.os.SystemClock::elapsedRealtime),
) {
    private val prefs by lazy {
        runCatching { context.getSharedPreferences("studio_security", Context.MODE_PRIVATE) }.getOrNull()
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val promptMutex = Mutex()
    @Volatile
    private var activityRef: WeakReference<Activity> = WeakReference(null)

    init {
        policy.requireBiometricForPrivileged = runCatching {
            prefs?.getBoolean(KEY_BIOMETRIC_REQUIRED, false) == true
        }.getOrDefault(false)
    }

    fun attachActivity(activity: Activity?) {
        activityRef = WeakReference(activity)
    }

    fun detachActivity(activity: Activity) {
        if (activityRef.get() === activity) activityRef = WeakReference(null)
    }

    fun setBiometricRequired(enabled: Boolean) {
        policy.requireBiometricForPrivileged = enabled
        if (!enabled) policy.lockNow()
        runCatching { prefs?.edit()?.putBoolean(KEY_BIOMETRIC_REQUIRED, enabled)?.apply() }
        auditLog.record("policy_change", "biometric_guard=$enabled", "ALLOWED")
    }

    fun isDeviceBiometricCapable(): Boolean = runCatching {
        val manager = BiometricManager.from(context)
        val authenticators = allowedAuthenticators()
        manager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }.getOrDefault(false)

    private fun allowedAuthenticators(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }

    /**
     * Checks policy and prompts user via BiometricPrompt if needed.
     * Returns `true` if authorized, `false` if denied or unavailable in background.
     */
    suspend fun authorize(action: String, detail: String, privilegeMode: String = ""): Boolean =
        promptMutex.withLock { verify(action, detail, privilegeMode) }

    private suspend fun verify(action: String, detail: String, privilegeMode: String): Boolean {
        if (!policy.requiresVerification(action)) {
            if (action.lowercase() !in PrivilegeGatePolicy.READ_ONLY_ACTIONS) {
                auditLog.record(action, detail, "ALLOWED", privilegeMode)
            }
            return true
        }
        val act = activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed } as? FragmentActivity
        if (act == null || !act.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            auditLog.record(action, detail, "DENIED", privilegeMode)
            return false
        }
        val result = CompletableDeferred<Boolean>()
        var pending: BiometricPrompt? = null
        mainHandler.post {
            if (!result.isActive) return@post
            runCatching {
                val executor = ContextCompat.getMainExecutor(act)
                val prompt = BiometricPrompt(
                    act,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(authResult: BiometricPrompt.AuthenticationResult) {
                            if (!result.isCompleted) result.complete(true)
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            if (!result.isCompleted) result.complete(false)
                        }
                    },
                )
                val info = BiometricPrompt.PromptInfo.Builder()
                    .setTitle(uiText("Ayrıcalıklı İşlem Onayı"))
                    .setSubtitle(uiText("{0}: {1}", action, SecretRedactor.redact(detail).take(80)))
                    .setAllowedAuthenticators(allowedAuthenticators())
                    .build()
                pending = prompt
                prompt.authenticate(info)
            }.onFailure {
                if (!result.isCompleted) result.complete(false)
            }
        }
        val approved = try {
            withTimeoutOrNull(45_000L) { result.await() } == true
        } finally {
            if (!result.isCompleted) {
                result.cancel()
                mainHandler.post { pending?.cancelAuthentication() }
            }
        }
        if (approved) {
            policy.markVerified()
            auditLog.record(action, detail, "CHALLENGED_ALLOWED", privilegeMode)
        } else {
            auditLog.record(action, detail, "DENIED", privilegeMode)
        }
        return approved
    }

    private companion object {
        const val KEY_BIOMETRIC_REQUIRED = "require_biometric_privileged"
    }
}
