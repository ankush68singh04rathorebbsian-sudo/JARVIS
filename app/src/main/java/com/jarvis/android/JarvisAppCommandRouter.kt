package com.jarvis.android

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.provider.Settings
import com.jarvis.android.actioncore.Mode
import java.util.Locale

internal data class JarvisCommandResult(
    val message: String,
    val status: String,
    val launched: Boolean = false,
    val recognized: Boolean = true
)

internal object JarvisAppCommandRouter {
    private val APP_PREFIXES = listOf("open ", "launch ", "start ")

    private val SETTINGS_SHORTCUTS = mapOf(
        setOf("open wifi settings", "wifi settings", "open wi-fi settings", "wi-fi settings") to
            (Settings.ACTION_WIFI_SETTINGS to "Wi-Fi settings"),
        setOf("open bluetooth settings", "bluetooth settings") to
            (Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth settings"),
        setOf("open display settings", "display settings", "brightness settings") to
            (Settings.ACTION_DISPLAY_SETTINGS to "Display settings"),
        setOf("open sound settings", "sound settings", "volume settings") to
            (Settings.ACTION_SOUND_SETTINGS to "Sound settings"),
        setOf("open battery settings", "battery settings", "battery optimization") to
            (Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS to "Battery optimization settings"),
        setOf("open accessibility settings", "accessibility settings") to
            (Settings.ACTION_ACCESSIBILITY_SETTINGS to "Accessibility settings"),
        setOf("open location settings", "location settings", "gps settings") to
            (Settings.ACTION_LOCATION_SOURCE_SETTINGS to "Location settings"),
        setOf("open apps settings", "app settings", "manage apps") to
            (Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS to "Apps settings"),
        setOf("open settings", "settings") to
            (Settings.ACTION_SETTINGS to "Android Settings")
    )

    internal fun stripTrailingPunctuation(input: String): String =
        input.trim().trimEnd('.', '!', '?', ',', ';', ':').trim()

    /** Case-insensitive extraction so "Open YouTube." yields "YouTube", not "Open YouTube.". */
    internal fun extractAppTarget(rawCommand: String): String {
        val cleaned = stripTrailingPunctuation(rawCommand)
        val normalized = cleaned.lowercase(Locale.ROOT)
        for (prefix in APP_PREFIXES) {
            if (normalized.startsWith(prefix)) {
                return cleaned.substring(prefix.length)
                    .trim()
                    .removeSuffix(" app")
                    .removeSuffix(" App")
                    .trim()
            }
        }
        return ""
    }

    internal fun isMultiStepOpen(rawCommand: String): Boolean {
        val appName = extractAppTarget(rawCommand)
        val normalized = stripTrailingPunctuation(rawCommand).lowercase(Locale.ROOT)
        return appName.isNotBlank() && (normalized.contains(" and ") || normalized.contains(" then "))
    }

    internal fun isAutomationIntent(rawCommand: String): Boolean {
        val normalized = stripTrailingPunctuation(rawCommand).lowercase(Locale.ROOT)
        return normalized.startsWith("read screen") ||
            normalized.startsWith("describe screen") ||
            normalized.startsWith("what is on") ||
            normalized.startsWith("guide me") ||
            normalized.startsWith("plan ") ||
            normalized.startsWith("find ") ||
            normalized.startsWith("search ") ||
            normalized.startsWith("tap ") ||
            normalized.startsWith("click ") ||
            normalized.startsWith("scroll ") ||
            normalized.startsWith("swipe ") ||
            normalized.startsWith("select ") ||
            normalized.startsWith("turn on ") ||
            normalized.startsWith("turn off ") ||
            normalized.startsWith("type ")
    }

    internal fun selectBestAppLabelMatch(labels: List<String>, query: String): Int? {
        if (query.isBlank() || labels.isEmpty()) return null
        val q = query.trim().lowercase(Locale.ROOT)
        val qCompact = q.replace(Regex("[^a-z0-9]"), "")
        labels.indexOfFirst { it.trim().equals(q, ignoreCase = true) }.takeIf { it >= 0 }?.let { return it }
        labels.indexOfFirst { it.trim().lowercase(Locale.ROOT).startsWith(q) }.takeIf { it >= 0 }?.let { return it }
        labels.indexOfFirst { it.trim().lowercase(Locale.ROOT).contains(q) }.takeIf { it >= 0 }?.let { return it }
        if (qCompact.isNotBlank()) {
            labels.indexOfFirst {
                it.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "").contains(qCompact)
            }.takeIf { it >= 0 }?.let { return it }
        }
        return null
    }

    fun findLaunchableApp(context: Context, query: String): ResolveInfo? {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val candidates = pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
        val labels = candidates.map { it.loadLabel(pm).toString() }
        val index = selectBestAppLabelMatch(labels, query) ?: return null
        return candidates[index]
    }

    fun execute(context: Context, rawCommand: String): JarvisCommandResult {
        val command = stripTrailingPunctuation(rawCommand)
        val normalized = command.lowercase(Locale.ROOT)

        if (normalized in setOf("stop automation", "stop agent", "cancel automation", "emergency stop", "stop")) {
            JarvisActionAgent.stop()
            return JarvisCommandResult("Automation stop requested.", "ACTION AGENT STOP REQUESTED", launched = true)
        }

        SETTINGS_SHORTCUTS.entries.firstOrNull { normalized in it.key }?.value?.let { (action, label) ->
            return runCatching {
                context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                JarvisCommandResult("Opening $label.", "SETTINGS OPENED", launched = true)
            }.getOrElse {
                JarvisCommandResult("Could not open $label.", "SETTINGS OPEN FAILED")
            }
        }

        when {
            normalized in setOf("go home", "home", "press home") ->
                return navigation(AccessibilityService.GLOBAL_ACTION_HOME, "Home action sent")
            normalized in setOf("go back", "back", "press back") ->
                return navigation(AccessibilityService.GLOBAL_ACTION_BACK, "Back action sent")
            normalized in setOf("recents", "show recents", "open recents", "recent apps") ->
                return navigation(AccessibilityService.GLOBAL_ACTION_RECENTS, "Recents opened")
            normalized in setOf("quick settings", "open quick settings", "show quick settings") ->
                return navigation(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, "Quick Settings opened")
            normalized.contains("open notifications") || normalized == "show notifications" ->
                return navigation(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "Notifications opened")
        }

        val appName = extractAppTarget(command)

        // Safe https:// URL opening via "open https://..."
        if (appName.startsWith("https://", ignoreCase = true)) {
            return runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(appName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                JarvisCommandResult("Opening URL in browser.", "URL OPENED", launched = true)
            }.getOrElse {
                JarvisCommandResult("Could not open that URL.", "URL OPEN FAILED")
            }
        }

        val multiStepOpen = isMultiStepOpen(command)
        val a11yReady = JarvisAccessibilityService.isEnabled(context) &&
            JarvisAccessibilityService.currentService() != null

        if (multiStepOpen && a11yReady) {
            val mode = if (normalized.startsWith("plan ") || normalized.contains("dry run")) Mode.DRY_RUN
            else Mode.ACT
            val started = JarvisActionAgent.start(context, command, mode)
            if (started) {
                return JarvisCommandResult(
                    "Starting ${mode.title.lowercase(Locale.ROOT)} screen task. Sensitive actions require your confirmation.",
                    "ACTION AGENT RUNNING",
                    launched = true
                )
            }
        }

        if (multiStepOpen && !a11yReady) {
            val firstApp = appName.split(Regex("\\s+(?:and|then)\\s+", RegexOption.IGNORE_CASE)).first().trim()
            val opened = execute(context, "open $firstApp")
            return if (opened.launched) opened.copy(
                message = "${opened.message} Enable JARVIS Screen Automation in Setup to run multi-step tasks.",
                status = "APP OPENED • AUTOMATION OFF"
            ) else opened
        }

        if (appName.isBlank()) {
            if (isAutomationIntent(command)) {
                if (!a11yReady) {
                    return JarvisCommandResult(
                        "Enable JARVIS Screen Automation in the Setup tab (and Allow Restricted Settings if sideloaded on Android 13–15).",
                        "SCREEN AUTOMATION NOT ENABLED"
                    )
                }
                val mode = when {
                    normalized.startsWith("read screen") || normalized.startsWith("describe screen") ||
                        normalized.startsWith("what is on") || normalized.startsWith("guide me") -> Mode.GUIDE
                    normalized.startsWith("plan ") -> Mode.DRY_RUN
                    else -> Mode.ACT
                }
                val started = JarvisActionAgent.start(context, command, mode)
                return if (started) JarvisCommandResult(
                    "Starting ${mode.title.lowercase(Locale.ROOT)} task. High-risk actions pause for your confirmation.",
                    "ACTION AGENT RUNNING",
                    launched = true
                ) else JarvisCommandResult(
                    "Could not start agent. Check that an enabled Gemini API key is configured and no task is already running.",
                    "ACTION AGENT UNAVAILABLE"
                )
            }
            return JarvisCommandResult(
                "Try “Open YouTube”, “Open Wi-Fi settings”, “Read screen”, or ask any question.",
                "VOICE COMMAND NOT RECOGNIZED",
                launched = false,
                recognized = false
            )
        }

        val match = findLaunchableApp(context, appName)
            ?: return JarvisCommandResult("I couldn't find an installed app named “$appName”.", "APP NOT FOUND")
        val label = match.loadLabel(context.packageManager).toString()
        val launchIntent = context.packageManager.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return JarvisCommandResult("Android did not provide a launch action for $label.", "APP CANNOT BE LAUNCHED")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            JarvisCommandResult("Opening $label.", "APP LAUNCH REQUESTED", launched = true)
        }.getOrElse {
            JarvisCommandResult(
                "Android blocked opening $label from background. Tap OPEN APP in the JARVIS notification or reopen JARVIS.",
                "APP LAUNCH BLOCKED"
            )
        }
    }

    private fun navigation(action: Int, success: String): JarvisCommandResult {
        return if (JarvisAccessibilityService.perform(action)) {
            JarvisCommandResult(success, "NAVIGATION ACTION SENT", launched = true)
        } else {
            JarvisCommandResult(
                "Enable JARVIS Screen Automation in Android Accessibility settings first.",
                "NAVIGATION SERVICE NOT ENABLED"
            )
        }
    }
}
