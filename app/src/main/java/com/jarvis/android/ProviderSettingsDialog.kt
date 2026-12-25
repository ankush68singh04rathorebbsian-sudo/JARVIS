package com.jarvis.android

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.android.actioncore.Mode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ProviderSettingsDialog(
    initial: GeminiProviderSettings,
    onDismiss: () -> Unit,
    onSave: (GeminiProviderSettings) -> Unit
) {
    val scope = rememberCoroutineScope()
    var keys by remember(initial) { mutableStateOf(initial.keys) }
    var modelsText by remember(initial) { mutableStateOf(initial.models.joinToString("\n")) }
    var selectedModel by remember(initial) { mutableStateOf(initial.selectedModel) }
    var keyFailover by remember(initial) { mutableStateOf(initial.keyFailoverEnabled) }
    var modelFailover by remember(initial) { mutableStateOf(initial.modelFailoverEnabled) }
    var autoSpeak by remember(initial) { mutableStateOf(initial.autoSpeakResponses) }
    var defaultMode by remember(initial) { mutableStateOf(Mode.of(initial.defaultAgentMode)) }
    var maxTurnsText by remember(initial) { mutableStateOf(initial.maxAgentTurns.toString()) }
    var visionEnabled by remember(initial) { mutableStateOf(initial.visionEnabled) }
    var cooldown by remember(initial) { mutableStateOf(initial.cooldownSeconds.toString()) }
    var newKey by remember { mutableStateOf("") }
    var keyLabel by remember { mutableStateOf(nextKeyLabel(initial.keys)) }
    var status by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var fetchingModels by remember { mutableStateOf(false) }

    val parsedModels = modelsText.lines()
        .map(String::trim)
        .filter { it.matches(Regex("[A-Za-z0-9._-]{2,100}")) }
        .distinct()

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = JarvisColors.Cyan,
        unfocusedBorderColor = JarvisColors.Border,
        focusedTextColor = JarvisColors.Text,
        unfocusedTextColor = JarvisColors.Text,
        focusedLabelColor = JarvisColors.Cyan,
        unfocusedLabelColor = JarvisColors.Muted,
        cursorColor = JarvisColors.Cyan
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = JarvisColors.Panel,
        title = {
            Text(
                "PROVIDER & FAILOVER ENGINE",
                color = JarvisColors.Cyan,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp,
                fontFamily = FontFamily.Monospace
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "API KEY SLOTS (AES-256-GCM KEYSTORE)",
                    color = JarvisColors.Muted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                if (keys.isEmpty()) {
                    Text("No API keys added yet.", color = JarvisColors.Muted, fontSize = 12.sp)
                }
                keys.forEach { slot ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = slot.enabled,
                            colors = CheckboxDefaults.colors(
                                checkedColor = JarvisColors.Cyan,
                                checkmarkColor = JarvisColors.Bg
                            ),
                            onCheckedChange = { enabled ->
                                keys = keys.map { if (it.id == slot.id) it.copy(enabled = enabled) else it }
                            }
                        )
                        Text(
                            "${slot.label}  ••••${slot.secret.takeLast(4)}",
                            color = JarvisColors.Text,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { keys = keys.filterNot { it.id == slot.id } }) {
                            Text("REMOVE", color = JarvisColors.Crimson, fontSize = 11.sp)
                        }
                    }
                }
                OutlinedTextField(
                    value = keyLabel,
                    onValueChange = { keyLabel = it.take(32) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Key label") },
                    singleLine = true,
                    colors = fieldColors
                )
                OutlinedTextField(
                    value = newKey,
                    onValueChange = { newKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("New Gemini API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = fieldColors
                )
                Button(
                    onClick = {
                        val value = newKey.trim()
                        when {
                            value.isEmpty() -> Unit
                            keys.size >= 12 -> {
                                isError = true
                                status = "Maximum 12 key slots."
                            }
                            keys.any { it.secret == value } -> {
                                isError = true
                                status = "That API key is already saved."
                            }
                            else -> {
                                val updated = keys + GeminiKeySlot(
                                    label = keyLabel.trim().ifBlank { nextKeyLabel(keys) },
                                    secret = value
                                )
                                keys = updated
                                newKey = ""
                                keyLabel = nextKeyLabel(updated)
                                isError = false
                                status = "Key added to list. Tap SAVE SETTINGS to encrypt."
                            }
                        }
                    },
                    enabled = newKey.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = JarvisColors.Cyan,
                        contentColor = JarvisColors.Bg
                    )
                ) { Text("ADD KEY", fontWeight = FontWeight.Bold) }

                Text(
                    "MODEL PRIORITY & LIVE CATALOG",
                    color = JarvisColors.Muted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                OutlinedButton(
                    onClick = {
                        val activeKey = keys.firstOrNull { it.enabled && it.secret.isNotBlank() }?.secret
                        if (activeKey.isNullOrBlank()) {
                            isError = true
                            status = "Add and enable an API key first."
                            return@OutlinedButton
                        }
                        fetchingModels = true
                        isError = false
                        status = "Fetching available Gemini models…"
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { GeminiFailoverGateway.fetchAvailableModels(activeKey) }
                            }
                            fetchingModels = false
                            result.onSuccess { live ->
                                if (live.isEmpty()) {
                                    isError = true
                                    status = "No generateContent Gemini models returned."
                                } else {
                                    modelsText = live.joinToString("\n")
                                    if (selectedModel !in live) selectedModel = live.first()
                                    isError = false
                                    status = "Loaded ${live.size} live Gemini model(s)."
                                }
                            }.onFailure { err ->
                                isError = true
                                status = err.message ?: "Failed to fetch models."
                            }
                        }
                    },
                    enabled = !fetchingModels,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (fetchingModels) "FETCHING…" else "FETCH LIVE GEMINI MODELS", color = JarvisColors.Cyan)
                }

                OutlinedTextField(
                    value = modelsText,
                    onValueChange = { modelsText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Fallback model IDs (one per line)") },
                    minLines = 3,
                    colors = fieldColors
                )
                if (parsedModels.isNotEmpty()) {
                    Text("Tap preferred model:", color = JarvisColors.Muted, fontSize = 10.sp)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        parsedModels.forEach { model ->
                            QuickChip(
                                text = model,
                                active = selectedModel == model,
                                onClick = { selectedModel = model }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = selectedModel,
                    onValueChange = { selectedModel = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Preferred model ID (tried first)") },
                    singleLine = true,
                    colors = fieldColors
                )

                Text(
                    "ROUTING & ASSISTANT BEHAVIOR",
                    color = JarvisColors.Muted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = keyFailover,
                        colors = CheckboxDefaults.colors(checkedColor = JarvisColors.Cyan, checkmarkColor = JarvisColors.Bg),
                        onCheckedChange = { keyFailover = it }
                    )
                    Text("Auto-rotate API keys on 401/403/429", color = JarvisColors.Text, fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = modelFailover,
                        colors = CheckboxDefaults.colors(checkedColor = JarvisColors.Cyan, checkmarkColor = JarvisColors.Bg),
                        onCheckedChange = { modelFailover = it }
                    )
                    Text("Auto-fallback models on 404/5xx", color = JarvisColors.Text, fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = autoSpeak,
                        colors = CheckboxDefaults.colors(checkedColor = JarvisColors.Cyan, checkmarkColor = JarvisColors.Bg),
                        onCheckedChange = { autoSpeak = it }
                    )
                    Text("Auto-speak streaming responses (TTS)", color = JarvisColors.Text, fontSize = 12.sp)
                }
                Text("Default agent mode:", color = JarvisColors.Muted, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(Mode.DRY_RUN, Mode.GUIDE, Mode.ACT).forEach { mode ->
                        QuickChip(
                            text = mode.title.uppercase(),
                            active = defaultMode == mode,
                            accent = if (mode == Mode.ACT) JarvisColors.Emerald else JarvisColors.Cyan,
                            onClick = { defaultMode = mode }
                        )
                    }
                }
                OutlinedTextField(
                    value = maxTurnsText,
                    onValueChange = { maxTurnsText = it.filter(Char::isDigit).take(4) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Max agent steps per task (5–1000)") },
                    singleLine = true,
                    colors = fieldColors
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(25, 100, 500, 1000).forEach { n ->
                        QuickChip(
                            text = if (n == 1000) "1000 MAX" else "$n",
                            active = maxTurnsText == n.toString(),
                            onClick = { maxTurnsText = n.toString() }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = visionEnabled,
                        colors = CheckboxDefaults.colors(checkedColor = JarvisColors.Emerald, checkmarkColor = JarvisColors.Bg),
                        onCheckedChange = { visionEnabled = it }
                    )
                    Text("Vision screenshots (sees video lengths/UI; uses extra RAM & tokens)", color = JarvisColors.Text, fontSize = 11.5.sp)
                }
                OutlinedTextField(
                    value = cooldown,
                    onValueChange = { cooldown = it.filter(Char::isDigit).take(5) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("429 cooldown per key+model (10–86400s)") },
                    singleLine = true,
                    colors = fieldColors
                )
                val cooldowns = JarvisRuntime.gateway.activeCooldownCount()
                if (cooldowns > 0) {
                    OutlinedButton(
                        onClick = {
                            JarvisRuntime.gateway.clearCooldowns()
                            isError = false
                            status = "Cleared $cooldowns active cooldown timer(s)."
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("CLEAR $cooldowns ACTIVE COOLDOWN(S)", color = JarvisColors.Amber, fontSize = 11.sp)
                    }
                }
                status?.let {
                    Text(
                        it,
                        color = if (isError) JarvisColors.Crimson else JarvisColors.Emerald,
                        fontSize = 11.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (parsedModels.isEmpty()) {
                    isError = true
                    status = "Enter at least one valid model ID."
                    return@TextButton
                }
                if (selectedModel !in parsedModels) {
                    isError = true
                    status = "Preferred model must appear in the model priority list."
                    return@TextButton
                }
                val seconds = cooldown.toLongOrNull()?.coerceIn(10, 86_400) ?: 60L
                val turns = maxTurnsText.toIntOrNull()?.coerceIn(5, GeminiProviderSettings.MAX_ALLOWED_TURNS) ?: 100
                onSave(
                    GeminiProviderSettings(
                        keys = keys,
                        models = parsedModels,
                        selectedModel = selectedModel,
                        keyFailoverEnabled = keyFailover,
                        modelFailoverEnabled = modelFailover,
                        cooldownSeconds = seconds,
                        autoSpeakResponses = autoSpeak,
                        defaultAgentMode = defaultMode.id,
                        maxAgentTurns = turns,
                        agentTimeoutSeconds = if (turns >= 500) GeminiProviderSettings.MAX_ALLOWED_TIMEOUT_SECONDS else initial.agentTimeoutSeconds,
                        visionEnabled = visionEnabled,
                        selectedVoiceName = initial.selectedVoiceName,
                        speechRate = initial.speechRate,
                        speechPitch = initial.speechPitch,
                        plainLanguageOnly = initial.plainLanguageOnly
                    )
                )
            }) { Text("SAVE SETTINGS", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("CANCEL", color = JarvisColors.Muted) }
        }
    )
}

private fun nextKeyLabel(existing: List<GeminiKeySlot>): String {
    val used = existing.map { it.label }.toSet()
    var index = 1
    while ("Key $index" in used) index++
    return "Key $index"
}
