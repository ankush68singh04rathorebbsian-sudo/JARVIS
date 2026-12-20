package com.jarvis.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun ProviderSettingsDialog(
    initial: GeminiProviderSettings,
    onDismiss: () -> Unit,
    onSave: (GeminiProviderSettings) -> Unit
) {
    var keys by remember(initial) { mutableStateOf(initial.keys) }
    var modelsText by remember(initial) { mutableStateOf(initial.models.joinToString("\n")) }
    var selectedModel by remember(initial) { mutableStateOf(initial.selectedModel) }
    var keyFailover by remember(initial) { mutableStateOf(initial.keyFailoverEnabled) }
    var modelFailover by remember(initial) { mutableStateOf(initial.modelFailoverEnabled) }
    var cooldown by remember(initial) { mutableStateOf(initial.cooldownSeconds.toString()) }
    var newKey by remember { mutableStateOf("") }
    var keyLabel by remember { mutableStateOf("Key ${keys.size + 1}") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Provider & failover settings") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("API KEY SLOTS — keys are encrypted on this device.")
                if (keys.isEmpty()) Text("No keys added yet.")
                keys.forEach { slot ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = slot.enabled,
                            onCheckedChange = { enabled ->
                                keys = keys.map { if (it.id == slot.id) it.copy(enabled = enabled) else it }
                            }
                        )
                        Text("${slot.label}  ••••${slot.secret.takeLast(4)}", modifier = Modifier.weight(1f))
                        TextButton(onClick = { keys = keys.filterNot { it.id == slot.id } }) { Text("REMOVE") }
                    }
                }
                OutlinedTextField(
                    value = keyLabel,
                    onValueChange = { keyLabel = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Key label") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = newKey,
                    onValueChange = { newKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("New Gemini API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                Button(
                    onClick = {
                        val value = newKey.trim()
                        if (value.isNotEmpty()) {
                            if (keys.size >= 12) error = "Maximum 12 key slots."
                            else {
                                keys = keys + GeminiKeySlot(label = keyLabel.ifBlank { "Key ${keys.size + 1}" }, secret = value)
                                newKey = ""
                                keyLabel = "Key ${keys.size + 1}"
                                error = null
                            }
                        }
                    },
                    enabled = newKey.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("ADD KEY") }

                Text("MODEL PRIORITY — first model is preferred. Put fallback models below it.")
                OutlinedTextField(
                    value = modelsText,
                    onValueChange = { modelsText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("One Gemini model ID per line") },
                    minLines = 3
                )
                OutlinedTextField(
                    value = selectedModel,
                    onValueChange = { selectedModel = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Preferred model ID") },
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = keyFailover, onCheckedChange = { keyFailover = it })
                    Text("Automatically switch API keys")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = modelFailover, onCheckedChange = { modelFailover = it })
                    Text("Automatically switch Gemini models")
                }
                OutlinedTextField(
                    value = cooldown,
                    onValueChange = { cooldown = it.filter(Char::isDigit).take(5) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Key cooldown after quota/rate error (seconds)") },
                    singleLine = true
                )
                error?.let { Text(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val models = modelsText.lines().map(String::trim)
                    .filter { it.matches(Regex("[A-Za-z0-9._-]{2,100}")) }.distinct()
                if (models.isEmpty()) {
                    error = "Enter at least one valid model ID."
                    return@TextButton
                }
                if (selectedModel !in models) {
                    error = "Preferred model must appear in the model priority list."
                    return@TextButton
                }
                val seconds = cooldown.toLongOrNull()?.coerceIn(10, 86_400) ?: 60L
                onSave(
                    GeminiProviderSettings(
                        keys = keys,
                        models = models,
                        selectedModel = selectedModel,
                        keyFailoverEnabled = keyFailover,
                        modelFailoverEnabled = modelFailover,
                        cooldownSeconds = seconds
                    )
                )
            }) { Text("SAVE SETTINGS") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CANCEL") } }
    )
}
