package com.jarvis.android

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

internal data class CapturedNotification(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val timestampMs: Long
)

/**
 * Optional, user-enabled NotificationListenerService so JARVIS can check whether
 * Gemini, ChatGPT, WhatsApp, or other apps finished a task or posted a message
 * WITHOUT opening them on screen.
 *
 * Privacy: notifications stay strictly in volatile RAM (capped at 40 entries),
 * are never written to disk, and are never uploaded unless the user explicitly asks.
 */
internal class JarvisNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
    }

    override fun onListenerDisconnected() {
        connected = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        if (posted.packageName == packageName) return
        val extras = posted.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty().trim()
        if (title.isBlank() && text.isBlank()) return

        val appLabel = runCatching {
            val ai = packageManager.getApplicationInfo(posted.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(posted.packageName)

        buffer.add(
            CapturedNotification(
                packageName = posted.packageName,
                appLabel = appLabel.take(40),
                title = title.take(80),
                text = text.take(240),
                timestampMs = posted.postTime
            )
        )
        while (buffer.size > MAX_ITEMS) {
            buffer.removeAt(0)
        }
    }

    companion object {
        private const val MAX_ITEMS = 40
        @Volatile var connected: Boolean = false
            private set
        private val buffer = CopyOnWriteArrayList<CapturedNotification>()

        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, JarvisNotificationListener::class.java)
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(flat)
            while (splitter.hasNext()) {
                if (ComponentName.unflattenFromString(splitter.next()) == expected) return true
            }
            return false
        }

        fun count(): Int = buffer.size

        fun recent(limit: Int = 10): List<CapturedNotification> =
            buffer.toList().takeLast(limit).reversed()

        fun queryByAppOrText(query: String, limit: Int = 5): List<CapturedNotification> {
            val q = query.trim().lowercase(Locale.ROOT)
            val snapshot = buffer.toList().reversed()
            if (q.isBlank()) return snapshot.take(limit)
            return snapshot.filter {
                it.appLabel.lowercase(Locale.ROOT).contains(q) ||
                    it.packageName.lowercase(Locale.ROOT).contains(q) ||
                    it.title.lowercase(Locale.ROOT).contains(q) ||
                    it.text.lowercase(Locale.ROOT).contains(q)
            }.take(limit)
        }

        fun clear() {
            buffer.clear()
        }
    }
}
