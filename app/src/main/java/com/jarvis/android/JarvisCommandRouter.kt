package com.jarvis.android

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.accessibilityservice.AccessibilityService
import android.net.Uri
import android.provider.MediaStore

/** Small, explicit allowlist of voice actions. Unknown commands never execute. */
object JarvisCommandRouter {
    private val apps = mapOf(
        "youtube" to listOf("com.google.android.youtube"),
        "chrome" to listOf("com.android.chrome", "com.google.android.chrome"),
        "google maps" to listOf("com.google.android.apps.maps"),
        "maps" to listOf("com.google.android.apps.maps"),
        "gmail" to listOf("com.google.android.gm"),
        "spotify" to listOf("com.spotify.music"),
        "whatsapp" to listOf("com.whatsapp"),
        "instagram" to listOf("com.instagram.android"),
        "play store" to listOf("com.android.vending"),
        "photos" to listOf("com.google.android.apps.photos"),
        "google photos" to listOf("com.google.android.apps.photos"),
        "calculator" to listOf("com.sec.android.app.popupcalculator", "com.google.android.calculator"),
        "camera" to listOf("com.sec.android.app.camera", "com.android.camera2"),
        "phone" to listOf("com.samsung.android.dialer", "com.google.android.dialer"),
        "messages" to listOf("com.google.android.apps.messaging", "com.samsung.android.messaging"),
        "settings" to emptyList()
    )

    fun execute(context: Context, rawCommand: String): String {
        val command = rawCommand.lowercase().trim().removePrefix("please ").trim()
        if (command.isBlank()) return "Wake word detected. Say a command after 'Hey JARVIS'."

        when {
            command in setOf("go back", "back", "press back") ->
                return nav(AccessibilityService.GLOBAL_ACTION_BACK, "Back")
            command in setOf("go home", "home screen", "press home") ->
                return nav(AccessibilityService.GLOBAL_ACTION_HOME, "Home")
            command in setOf("open notifications", "show notifications", "notifications") ->
                return nav(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "Notifications")
            command in setOf("open settings", "settings") -> {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening Android Settings."
            }
            command in setOf("open wifi settings", "wifi settings") -> {
                context.startActivity(Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening Wi-Fi controls. Android requires you to make the change."
            }
            command in setOf("open bluetooth settings", "bluetooth settings") -> {
                context.startActivity(Intent(Settings.Panel.ACTION_BLUETOOTH).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening Bluetooth controls. Android requires you to make the change."
            }
        }

        val target = command.removePrefix("open ").removePrefix("launch ").trim()
        val packages = apps[target] ?: return "I don't have an approved action for: $rawCommand"
        if (target == "settings") {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "Opening Android Settings."
        }
        for (packageName in packages) {
            val launch = context.packageManager.getLaunchIntentForPackage(packageName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return "Opening $target."
            }
        }
        if (target == "camera") {
            return runCatching {
                context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opening Camera."
            }.getOrElse { "Camera app was not found." }
        }
        return "$target is not installed or Android did not expose its launch activity."
    }

    private fun nav(action: Int, label: String): String =
        if (JarvisAccessibilityService.perform(action)) "$label action executed."
        else "Enable JARVIS Navigation Controls in Android Accessibility settings first."
}
