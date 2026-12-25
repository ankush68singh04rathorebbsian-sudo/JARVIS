package com.jarvis.android

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent

/**
 * User-enabled Accessibility bridge for Android navigation and safe Action Android automation.
 * Reads visible non-password UI labels only when the user starts an agent task.
 */
internal class JarvisAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
        JarvisRuntime.setAccessibilityConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (activeService === this) {
            activeService = null
            JarvisRuntime.setAccessibilityConnected(false)
            JarvisRuntime.cancelPendingConfirmation()
        }
        super.onDestroy()
    }

    companion object {
        @Volatile private var activeService: JarvisAccessibilityService? = null

        internal fun currentService(): JarvisAccessibilityService? = activeService

        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, JarvisAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabled)
            while (splitter.hasNext()) {
                if (ComponentName.unflattenFromString(splitter.next()) == expected) return true
            }
            return false
        }

        fun perform(action: Int): Boolean {
            val allowed = setOf(
                AccessibilityService.GLOBAL_ACTION_BACK,
                AccessibilityService.GLOBAL_ACTION_HOME,
                AccessibilityService.GLOBAL_ACTION_RECENTS,
                AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
                AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            )
            if (action !in allowed) return false
            return activeService?.performGlobalAction(action) == true
        }
    }
}
