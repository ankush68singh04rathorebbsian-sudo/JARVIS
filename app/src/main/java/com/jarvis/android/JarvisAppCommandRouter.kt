package com.jarvis.android

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import java.util.Locale

internal data class JarvisCommandResult(val message: String, val status: String, val launched: Boolean = false)

internal object JarvisAppCommandRouter {
    fun execute(context: Context, rawCommand: String): JarvisCommandResult {
        val command = rawCommand.trim()
        val normalized = command.lowercase(Locale.ROOT)
        when {
            normalized in setOf("open wifi settings", "wifi settings", "open wi-fi settings") -> {
                return runCatching {
                    context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    JarvisCommandResult("Opening Wi-Fi settings.", "SETTINGS OPENED", true)
                }.getOrElse { JarvisCommandResult("Could not open Wi-Fi settings.", "SETTINGS OPEN FAILED") }
            }
            normalized in setOf("open bluetooth settings", "bluetooth settings") -> {
                return runCatching {
                    context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    JarvisCommandResult("Opening Bluetooth settings.", "SETTINGS OPENED", true)
                }.getOrElse { JarvisCommandResult("Could not open Bluetooth settings.", "SETTINGS OPEN FAILED") }
            }
            normalized in setOf("open settings", "settings") -> {
                return runCatching {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    JarvisCommandResult("Opening Android Settings.", "SETTINGS OPENED", true)
                }.getOrElse { JarvisCommandResult("Could not open Android Settings.", "SETTINGS OPEN FAILED") }
            }
            normalized in setOf("go home", "home", "press home") -> return navigation(AccessibilityService.GLOBAL_ACTION_HOME, "Home action sent")
            normalized in setOf("go back", "back", "press back") -> return navigation(AccessibilityService.GLOBAL_ACTION_BACK, "Back action sent")
            normalized.contains("open notifications") || normalized == "show notifications" ->
                return navigation(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "Notifications opened")
        }
        val appName = when {
            normalized.startsWith("open ") -> command.substringAfter("open ").trim()
            normalized.startsWith("launch ") -> command.substringAfter("launch ").trim()
            normalized.startsWith("start ") -> command.substringAfter("start ").trim()
            else -> ""
        }
        if (appName.isBlank()) return JarvisCommandResult(
            "Try “Open app name”, or use Home, Back and Notifications voice commands.", "VOICE COMMAND NOT RECOGNIZED")
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val candidates = context.packageManager.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
        val match = candidates.firstOrNull { it.loadLabel(context.packageManager).toString().equals(appName, true) }
            ?: candidates.firstOrNull { it.loadLabel(context.packageManager).toString().contains(appName, true) }
        if (match == null) return JarvisCommandResult("I couldn't find an installed app named “$appName”.", "APP NOT FOUND")
        val launchIntent = context.packageManager.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return JarvisCommandResult("Android did not provide a launch action for $appName.", "APP CANNOT BE LAUNCHED")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            JarvisCommandResult("Opening ${match.loadLabel(context.packageManager)}.", "APP LAUNCH REQUESTED", true)
        }.getOrElse {
            JarvisCommandResult("Android blocked opening that app from the current state. Open JARVIS and repeat the command.", "APP LAUNCH BLOCKED")
        }
    }

    private fun navigation(action: Int, success: String): JarvisCommandResult {
        return if (JarvisAccessibilityService.perform(action)) JarvisCommandResult(success, "NAVIGATION ACTION SENT", true)
        else JarvisCommandResult("Enable JARVIS Navigation Controls in Android Accessibility settings first.", "NAVIGATION SERVICE NOT ENABLED")
    }
}
