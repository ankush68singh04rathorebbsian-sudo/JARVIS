package com.jarvis.android

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

internal fun applyTtsVoiceSettings(tts: TextToSpeech?, settings: GeminiProviderSettings) {
    if (tts == null) return
    runCatching {
        tts.setSpeechRate(settings.speechRate.coerceIn(0.75f, 1.4f))
        tts.setPitch(settings.speechPitch.coerceIn(0.75f, 1.3f))
        if (settings.selectedVoiceName.isNotBlank()) {
            val match = tts.voices?.firstOrNull { it.name == settings.selectedVoiceName }
            if (match != null) tts.voice = match
        }
    }
}

private fun friendlyVoiceLabel(voice: Voice): String {
    val locale = voice.locale ?: Locale.ROOT
    val tag = locale.displayName.ifBlank { locale.toLanguageTag() }
    val mode = if (voice.isNetworkConnectionRequired) "Online" else "Offline"
    val suffix = voice.name.substringAfterLast('-').substringAfterLast('#').take(12)
    return "$tag • $mode ($suffix)"
}

@Composable
internal fun VoicePickerDialog(
    tts: TextToSpeech?,
    initial: GeminiProviderSettings,
    onDismiss: () -> Unit,
    onSave: (voiceName: String, rate: Float, pitch: Float, plainLanguageOnly: Boolean) -> Unit
) {
    var selectedName by remember(initial) { mutableStateOf(initial.selectedVoiceName) }
    var rate by remember(initial) { mutableFloatStateOf(initial.speechRate) }
    var pitch by remember(initial) { mutableFloatStateOf(initial.speechPitch) }
    var plainOnly by remember(initial) { mutableStateOf(initial.plainLanguageOnly) }
    var filter by remember { mutableStateOf("RECOMMENDED") }

    val allVoices = remember(tts) {
        runCatching {
            tts?.voices.orEmpty()
                .sortedWith(
                    compareBy<Voice>(
                        {
                            val l = it.locale?.language.orEmpty()
                            val c = it.locale?.country.orEmpty()
                            when {
                                l == "en" && c == "IN" -> 0
                                l == "hi" && c == "IN" -> 1
                                l == "en" -> 2
                                l == "hi" -> 3
                                else -> 4
                            }
                        },
                        { if (it.isNetworkConnectionRequired) 1 else 0 },
                        { it.name }
                    )
                )
        }.getOrDefault(emptyList())
    }

    val filteredVoices = remember(allVoices, filter) {
        when (filter) {
            "EN" -> allVoices.filter { it.locale?.language == "en" }
            "HI" -> allVoices.filter { it.locale?.language == "hi" }
            "ALL" -> allVoices.take(40)
            else -> allVoices.filter {
                val l = it.locale?.language
                l == "en" || l == "hi"
            }.take(24)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = JarvisColors.Panel,
        title = {
            Text(
                "VOICE & SPEECH STYLE",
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
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = plainOnly,
                        colors = CheckboxDefaults.colors(
                            checkedColor = JarvisColors.Emerald,
                            checkmarkColor = JarvisColors.Bg
                        ),
                        onCheckedChange = { plainOnly = it }
                    )
                    Text(
                        "Plain readable/spoken language only (hide & skip raw code)",
                        color = JarvisColors.Text,
                        fontSize = 11.5.sp
                    )
                }

                Text("SPEED", color = JarvisColors.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.85f to "0.85×", 1.0f to "1.0×", 1.15f to "1.15×", 1.3f to "1.3×").forEach { (v, label) ->
                        QuickChip(text = label, active = kotlin.math.abs(rate - v) < 0.03f, onClick = { rate = v })
                    }
                }

                Text("PITCH", color = JarvisColors.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.85f to "DEEP", 1.0f to "NORMAL", 1.15f to "BRIGHT").forEach { (v, label) ->
                        QuickChip(text = label, active = kotlin.math.abs(pitch - v) < 0.03f, onClick = { pitch = v })
                    }
                }

                OutlinedButton(
                    onClick = {
                        if (tts != null) {
                            runCatching {
                                tts.setSpeechRate(rate)
                                tts.setPitch(pitch)
                                if (selectedName.isNotBlank()) {
                                    tts.voices?.firstOrNull { it.name == selectedName }?.let { tts.voice = it }
                                }
                                tts.speak(
                                    "Hello, I am JARVIS. Ready when you are.",
                                    TextToSpeech.QUEUE_FLUSH,
                                    null,
                                    "jarvis-voice-preview"
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, JarvisColors.Cyan)
                ) { Text("▶ PREVIEW SELECTED VOICE", color = JarvisColors.Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold) }

                Text("CHOOSE VOICE", color = JarvisColors.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("RECOMMENDED" to "Recommended", "EN" to "English", "HI" to "Hindi", "ALL" to "All")
                        .forEach { (id, label) ->
                            QuickChip(text = label, active = filter == id, onClick = { filter = id })
                        }
                }

                // System Default option
                VoiceOptionRow(
                    title = "System Default Voice",
                    subtitle = "Follows your phone's active TTS setting",
                    selected = selectedName.isBlank(),
                    onClick = { selectedName = "" }
                )

                if (filteredVoices.isEmpty()) {
                    Text(
                        "No extra voices found for this filter. You can install more voices in Android Settings → Text-to-speech.",
                        color = JarvisColors.Muted,
                        fontSize = 11.sp
                    )
                } else {
                    filteredVoices.forEach { v ->
                        VoiceOptionRow(
                            title = friendlyVoiceLabel(v),
                            subtitle = v.name.take(40),
                            selected = selectedName == v.name,
                            onClick = { selectedName = v.name }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(selectedName, rate, pitch, plainOnly) }) {
                Text("SAVE VOICE", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("CANCEL", color = JarvisColors.Muted)
            }
        }
    )
}

@Composable
private fun VoiceOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) JarvisColors.Cyan.copy(alpha = 0.14f) else JarvisColors.Bg,
        border = BorderStroke(1.dp, if (selected) JarvisColors.Cyan else JarvisColors.Border)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                title,
                color = if (selected) JarvisColors.Cyan else JarvisColors.Text,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
            Text(subtitle, color = JarvisColors.Muted, fontSize = 9.5.sp, maxLines = 1)
        }
    }
}
