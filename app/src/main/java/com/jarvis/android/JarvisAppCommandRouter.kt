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

internal sealed class ParsedSpecialCommand {
    data class NotificationCheck(val query: String) : ParsedSpecialCommand()
    data class XlsxReplace(val aliasHint: String?, val cellRef: String, val find: String, val replacement: String) : ParsedSpecialCommand()
    data class XlsxSet(val aliasHint: String?, val cellRef: String, val value: String) : ParsedSpecialCommand()
    data class XlsxRead(val aliasHint: String?, val cellRef: String) : ParsedSpecialCommand()
    data class RunConnector(val name: String, val payload: String) : ParsedSpecialCommand()
}

internal object JarvisAppCommandRouter {
    private val APP_PREFIXES = listOf("open ", "launch ", "start ", "go to ")
    private val POLITE_PREFIX = Regex(
        "^(?:(?:hey|ok|okay)\\s+jarvis[,\\s]+|jarvis[,\\s]+|please\\s+|kindly\\s+|can you\\s+|could you\\s+|will you\\s+)+",
        RegexOption.IGNORE_CASE
    )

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

    internal fun normalizeCommand(rawCommand: String): String =
        stripTrailingPunctuation(rawCommand).replace(POLITE_PREFIX, "").trim()

    /** Case-insensitive extraction so "Please open the YouTube app." yields "YouTube". */
    internal fun extractAppTarget(rawCommand: String): String {
        val cleaned = normalizeCommand(rawCommand)
        val normalized = cleaned.lowercase(Locale.ROOT)
        for (prefix in APP_PREFIXES) {
            if (normalized.startsWith(prefix)) {
                return cleaned.substring(prefix.length)
                    .trim()
                    .replace(Regex("^the\\s+", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("\\s+app$", RegexOption.IGNORE_CASE), "")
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
            normalized.startsWith("go on search") ||
            normalized.startsWith("go to search") ||
            normalized.startsWith("tap ") ||
            normalized.startsWith("click ") ||
            normalized.startsWith("scroll ") ||
            normalized.startsWith("swipe ") ||
            normalized.startsWith("select ") ||
            normalized.startsWith("turn on ") ||
            normalized.startsWith("turn off ") ||
            normalized.startsWith("type ")
    }

    /**
     * Parses background capabilities (no UI switching required):
     * - Notification checks for Gemini / ChatGPT / WhatsApp / any app
     * - Local Excel (.xlsx) cell read / set / replace via row+col or A1 ref
     * - Custom encrypted HTTPS connectors
     */
    internal fun parseSpecialCommand(rawCommand: String): ParsedSpecialCommand? {
        val cleaned = stripTrailingPunctuation(rawCommand)
        val lower = cleaned.lowercase(Locale.ROOT)

        // 1. Background notification check: "did gemini finish", "check chatgpt", "check notifications"
        if (lower in setOf("check notifications", "recent notifications", "read notifications")) {
            return ParsedSpecialCommand.NotificationCheck("")
        }
        Regex("^(?:did|has|is)\\s+([a-z0-9 ]+?)\\s+(?:done|finished|finish|reply|replied|completed|complete)\\b.*$", RegexOption.IGNORE_CASE)
            .matchEntire(cleaned)?.let { m ->
                return ParsedSpecialCommand.NotificationCheck(m.groupValues[1].trim())
            }
        Regex("^check\\s+(?:if\\s+)?([a-z0-9 .]+?)(?:\\s+(?:notifications?|messages?|done|finished))?$", RegexOption.IGNORE_CASE)
            .matchEntire(cleaned)?.let { m ->
                val target = m.groupValues[1].trim()
                if (target.isNotBlank() && !target.equals("screen", true)) {
                    return ParsedSpecialCommand.NotificationCheck(target)
                }
            }

        // 2. Background XLSX replace: "row 4 col 5 replace 26 with 13" or "in abcd sheet row 4 col 5 replace 26 with 13"
        val rowColReplace = Regex(
            "(?:in\\s+(?:sheet|excel|file)\\s+([a-z0-9._-]+)\\s+)?(?:row|r)\\s*(\\d+)(?:st|nd|rd|th)?\\s*(?:col|column|c)\\s*(\\d+)(?:st|nd|rd|th)?\\s+.*replace\\s+(?:the\\s+)?([\"']?[^\"'\\s]+[\"']?)\\s+(?:with|to)\\s+([\"']?[^\"'\\s]+[\"']?)",
            RegexOption.IGNORE_CASE
        ).find(cleaned)
        if (rowColReplace != null) {
            val alias = rowColReplace.groupValues[1].trim().ifBlank { null }
            val r = rowColReplace.groupValues[2].toIntOrNull()
            val c = rowColReplace.groupValues[3].toIntOrNull()
            if (r != null && c != null && r >= 1 && c >= 1) {
                return ParsedSpecialCommand.XlsxReplace(
                    aliasHint = alias,
                    cellRef = JarvisXlsxEngine.cellRef(r, c),
                    find = rowColReplace.groupValues[4].trim('"', '\''),
                    replacement = rowColReplace.groupValues[5].trim('"', '\'')
                )
            }
        }
        val a1Replace = Regex(
            "(?:in\\s+([a-z0-9._-]+)\\s+)?replace\\s+([\"']?[^\"'\\s]+[\"']?)\\s+(?:with|to)\\s+([\"']?[^\"'\\s]+[\"']?)\\s+in\\s+(?:cell\\s+)?([A-Za-z]+\\d+)",
            RegexOption.IGNORE_CASE
        ).find(cleaned)
        if (a1Replace != null) {
            return ParsedSpecialCommand.XlsxReplace(
                aliasHint = a1Replace.groupValues[1].trim().ifBlank { null },
                cellRef = a1Replace.groupValues[4].uppercase(Locale.ROOT),
                find = a1Replace.groupValues[2].trim('"', '\''),
                replacement = a1Replace.groupValues[3].trim('"', '\'')
            )
        }

        // 3. Background XLSX set cell: "set cell E4 to 13"
        val setMatch = Regex(
            "(?:in\\s+([a-z0-9._-]+)\\s+)?set\\s+(?:cell\\s+)?([A-Za-z]+\\d+)\\s+(?:to|=)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).find(cleaned)
        if (setMatch != null) {
            return ParsedSpecialCommand.XlsxSet(
                aliasHint = setMatch.groupValues[1].trim().ifBlank { null },
                cellRef = setMatch.groupValues[2].uppercase(Locale.ROOT),
                value = setMatch.groupValues[3].trim()
            )
        }

        // 4. Background XLSX read cell: "read cell E4"
        val readMatch = Regex(
            "(?:in\\s+([a-z0-9._-]+)\\s+)?read\\s+cell\\s+([A-Za-z]+\\d+)$",
            RegexOption.IGNORE_CASE
        ).find(cleaned)
        if (readMatch != null) {
            return ParsedSpecialCommand.XlsxRead(
                aliasHint = readMatch.groupValues[1].trim().ifBlank { null },
                cellRef = readMatch.groupValues[2].uppercase(Locale.ROOT)
            )
        }

        // 5. Custom HTTPS connector call: "run connector mytool hello world"
        val connMatch = Regex(
            "^(?:run|call|trigger)\\s+connector\\s+([a-z0-9_-]+)(?:\\s+(.*))?$",
            RegexOption.IGNORE_CASE
        ).matchEntire(cleaned)
        if (connMatch != null) {
            return ParsedSpecialCommand.RunConnector(
                name = connMatch.groupValues[1].trim(),
                payload = connMatch.groupValues[2].trim()
            )
        }
        return null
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
        val command = normalizeCommand(rawCommand)
        val normalized = command.lowercase(Locale.ROOT)

        if (normalized in setOf("stop automation", "stop agent", "cancel automation", "emergency stop", "stop")) {
            JarvisActionAgent.stop()
            return JarvisCommandResult("Automation stop requested.", "ACTION AGENT STOP REQUESTED", launched = true)
        }

        // Check background capabilities FIRST (notifications, local .xlsx, connectors) — zero screen switching!
        when (val special = parseSpecialCommand(command)) {
            is ParsedSpecialCommand.NotificationCheck -> {
                if (!JarvisNotificationListener.isEnabled(context)) {
                    return JarvisCommandResult(
                        "Enable JARVIS Notification Reader in the Setup or Links tab to check apps like ChatGPT/Gemini/WhatsApp in the background.",
                        "NOTIFICATION ACCESS OFF"
                    )
                }
                val hits = JarvisNotificationListener.queryByAppOrText(special.query)
                if (hits.isEmpty()) {
                    val label = special.query.ifBlank { "any app" }
                    return JarvisCommandResult(
                        "No recent notifications found for $label yet.",
                        "BACKGROUND CHECK DONE",
                        launched = true
                    )
                }
                val summary = hits.joinToString("\n• ", prefix = "• ") {
                    "${it.appLabel}: ${it.title.ifBlank { "" }} ${it.text}".trim()
                }
                return JarvisCommandResult(summary, "BACKGROUND CHECK (${hits.size})", launched = true)
            }
            is ParsedSpecialCommand.XlsxReplace -> {
                val sheet = pickSheet(context, special.aliasHint)
                    ?: return JarvisCommandResult(
                        "No linked .xlsx spreadsheet found. Link your Excel file in the LINKS tab to edit it in the background.",
                        "NO LINKED SHEET"
                    )
                val res = JarvisXlsxEngine.replaceInCellUri(
                    context, Uri.parse(sheet.uriString), special.cellRef, special.find, special.replacement
                )
                return JarvisCommandResult(
                    if (res.ok) "[${sheet.alias}] ${res.message}" else res.message,
                    if (res.ok) "XLSX UPDATED IN BACKGROUND" else "XLSX EDIT FAILED",
                    launched = res.ok
                )
            }
            is ParsedSpecialCommand.XlsxSet -> {
                val sheet = pickSheet(context, special.aliasHint)
                    ?: return JarvisCommandResult(
                        "No linked .xlsx spreadsheet found. Link your Excel file in the LINKS tab first.",
                        "NO LINKED SHEET"
                    )
                val res = JarvisXlsxEngine.setCellUri(context, Uri.parse(sheet.uriString), special.cellRef, special.value)
                return JarvisCommandResult(
                    if (res.ok) "[${sheet.alias}] ${res.message}" else res.message,
                    if (res.ok) "XLSX UPDATED IN BACKGROUND" else "XLSX EDIT FAILED",
                    launched = res.ok
                )
            }
            is ParsedSpecialCommand.XlsxRead -> {
                val sheet = pickSheet(context, special.aliasHint)
                    ?: return JarvisCommandResult(
                        "No linked .xlsx spreadsheet found. Link your Excel file in the LINKS tab first.",
                        "NO LINKED SHEET"
                    )
                val res = JarvisXlsxEngine.readCellFromUri(context, Uri.parse(sheet.uriString), special.cellRef)
                return JarvisCommandResult(
                    if (res.ok) "[${sheet.alias}] ${res.message}" else res.message,
                    if (res.ok) "XLSX READ" else "XLSX READ FAILED",
                    launched = res.ok
                )
            }
            is ParsedSpecialCommand.RunConnector -> {
                val state = JarvisConnectorStore.load(context)
                val conn = state.connectors.firstOrNull {
                    it.enabled && it.name.equals(special.name, ignoreCase = true)
                } ?: return JarvisCommandResult(
                    "No enabled connector named “${special.name}”. Add it in the LINKS tab.",
                    "CONNECTOR NOT FOUND"
                )
                Thread({
                    JarvisRuntime.recordAgentStep(AgentStepKind.STATUS, "Calling connector ${conn.name}…")
                    val res = JarvisConnectorStore.invoke(conn, special.payload)
                    res.onSuccess {
                        JarvisRuntime.recordAgentStep(AgentStepKind.DONE, "[${conn.name}] $it")
                    }.onFailure {
                        JarvisRuntime.recordAgentStep(AgentStepKind.ERROR, "[${conn.name}] ${it.message}")
                    }
                }, "jarvis-connector").apply { isDaemon = true; start() }
                return JarvisCommandResult(
                    "Calling connector ${conn.name} in background — see Agent timeline for response.",
                    "CONNECTOR RUNNING",
                    launched = true
                )
            }
            null -> Unit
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
                        "Enable JARVIS Screen Automation in the Setup tab first.",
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
                "Try “Open YouTube”, “Did Gemini finish”, “Row 4 col 5 replace 26 with 13”, or ask any question.",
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

    private fun pickSheet(context: Context, aliasHint: String?): LinkedSpreadsheet? {
        val sheets = JarvisConnectorStore.load(context).spreadsheets
        if (sheets.isEmpty()) return null
        if (aliasHint.isNullOrBlank()) return sheets.first()
        return sheets.firstOrNull { it.alias.contains(aliasHint, ignoreCase = true) } ?: sheets.first()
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
