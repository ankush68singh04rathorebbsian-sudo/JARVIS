package com.jarvis.android

import android.Manifest
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat

internal data class CapabilityStatus(
    val micGranted: Boolean,
    val notificationsGranted: Boolean,
    val accessibilityEnabled: Boolean,
    val accessibilityConnected: Boolean,
    val overlayGranted: Boolean,
    val batteryUnrestricted: Boolean,
    val speechAvailable: Boolean,
    val networkOnline: Boolean,
    val enabledKeyCount: Int,
    val totalKeyCount: Int,
    val freeRamMb: Long,
    val totalRamMb: Long,
    val lowRamDevice: Boolean,
    val lastExitSummary: String?
) {
    val lowMemoryPressure: Boolean
        get() = lowRamDevice || (freeRamMb in 1L..850L)

    val readinessCount: Int
        get() = listOf(
            micGranted,
            notificationsGranted,
            accessibilityEnabled && accessibilityConnected,
            overlayGranted,
            speechAvailable,
            networkOnline,
            enabledKeyCount > 0
        ).count { it }

    val readinessTotal: Int = 7

    val coreReady: Boolean
        get() = networkOnline && enabledKeyCount > 0
}

/**
 * Inspects real Android permission/service status, live RAM headroom, and Android 11-17
 * process exit reasons (including Android 17's MemoryLimiter).
 * Never attempts to bypass Android security or silently grant permissions.
 */
internal object PermissionDiagnostics {
    fun inspect(context: Context, settings: GeminiProviderSettings): CapabilityStatus {
        val mic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else true

        val a11yEnabled = JarvisAccessibilityService.isEnabled(context)
        val a11yConnected = JarvisAccessibilityService.currentService() != null
        val overlay = Settings.canDrawOverlays(context)
        val power = context.getSystemService(PowerManager::class.java)
        val batteryUnrestricted = power?.isIgnoringBatteryOptimizations(context.packageName) == true
        val speechAvailable = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
        val online = isNetworkAvailable(context)

        val memInfo = ActivityManager.MemoryInfo()
        val am = context.getSystemService(ActivityManager::class.java)
        am?.getMemoryInfo(memInfo)
        val freeMb = memInfo.availMem / (1024L * 1024L)
        val totalMb = memInfo.totalMem / (1024L * 1024L)
        val lowRam = memInfo.lowMemory || (am?.isLowRamDevice == true) || (totalMb in 1L..4608L)
        val lastExit = readLastInterestingExitReason(am, context.packageName)

        return CapabilityStatus(
            micGranted = mic,
            notificationsGranted = notifications,
            accessibilityEnabled = a11yEnabled,
            accessibilityConnected = a11yConnected,
            overlayGranted = overlay,
            batteryUnrestricted = batteryUnrestricted,
            speechAvailable = speechAvailable,
            networkOnline = online,
            enabledKeyCount = settings.keys.count { it.enabled && it.secret.isNotBlank() },
            totalKeyCount = settings.keys.size,
            freeRamMb = freeMb,
            totalRamMb = totalMb,
            lowRamDevice = lowRam,
            lastExitSummary = lastExit
        )
    }

    /** Detects Android 17 MemoryLimiter (reason 17 / "MemoryLimiter:AnonSwap") and low-memory kills. */
    private fun readLastInterestingExitReason(am: ActivityManager?, pkg: String): String? {
        if (am == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val reasons = am.getHistoricalProcessExitReasons(pkg, 0, 3)
            val hit = reasons.firstOrNull { info ->
                info.reason == ApplicationExitInfo.REASON_LOW_MEMORY ||
                    info.reason == 17 || // Android 17 QPR2+ REASON_MEMORY_LIMITER
                    info.description.orEmpty().contains("MemoryLimiter", ignoreCase = true) ||
                    info.reason == ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE
            } ?: return@runCatching null
            when {
                hit.reason == 17 || hit.description.orEmpty().contains("MemoryLimiter", ignoreCase = true) ->
                    "Last close: Android 17 MemoryLimiter (${hit.pss / 1024} MB PSS)"
                hit.reason == ApplicationExitInfo.REASON_LOW_MEMORY ->
                    "Last close: Low RAM kill (${hit.pss / 1024} MB PSS)"
                else ->
                    "Last close: Resource limit (${hit.reason})"
            }
        }.getOrNull()
    }

    fun isNetworkAvailable(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(false)

    /** Opens App Info so sideloaded APK users on Android 13-17 / One UI 6-9 can unlock restricted settings. */
    fun appDetailsIntent(context: Context): Intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null)
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun accessibilityIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun overlayIntent(context: Context): Intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun notificationSettingsIntent(context: Context): Intent = Intent().apply {
        action = Settings.ACTION_APP_NOTIFICATION_SETTINGS
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun batteryOptimizationListIntent(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun securitySettingsIntent(): Intent =
        Intent(Settings.ACTION_SECURITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
