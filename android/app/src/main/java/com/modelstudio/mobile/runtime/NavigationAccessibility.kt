package com.modelstudio.mobile.runtime

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** No event subscriptions, accessibility tree, gesture injection or device-control endpoint. */
class NavigationAccessibility : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        super.onServiceConnected()
        service = WeakReference(this)
        attached.value = true
    }

    override fun onDestroy() {
        if (service.get() === this) {
            service.clear()
            attached.value = false
        }
        super.onDestroy()
    }

    internal enum class Action(val systemId: Int) {
        BACK(GLOBAL_ACTION_BACK), HOME(GLOBAL_ACTION_HOME), RECENTS(GLOBAL_ACTION_RECENTS)
    }

    companion object {
        private var service = WeakReference<NavigationAccessibility>(null)
        private val attached = MutableStateFlow(false)
        internal val available = attached.asStateFlow()

        internal suspend fun request(action: Action, guard: BiometricPrivilegeGuard): Boolean {
            if (!attached.value) return false
            val allowed = withContext(Dispatchers.IO) { guard.authorize("navigation", action.name, "ACCESSIBILITY") }
            return allowed && withContext(Dispatchers.Main.immediate) {
                service.get()?.performGlobalAction(action.systemId) == true
            }
        }
    }
}
