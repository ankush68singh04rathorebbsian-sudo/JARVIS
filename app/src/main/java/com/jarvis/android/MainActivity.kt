package com.jarvis.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { JarvisApp() }
    }
}

private val HudBackground = Color(0xFF050B13)
private val HudPanel = Color(0xFF101D2B)
private val HudCyan = Color(0xFF36D9F5)
private val HudText = Color(0xFFE8F7FF)
private val HudMuted = Color(0xFF91A9B8)

@Composable
private fun JarvisApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apiKey by remember { mutableStateOf(SecureKeyStore.read(context).orEmpty()) }
    var keyDraft by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("Systems online. Configure Gemini to enable cloud intelligence, or use the offline shell.") }
    var busy by remember { mutableStateOf(false) }
    var showKeyDialog by remember { mutableStateOf(false) }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = HudCyan,
        background = HudBackground,
        surface = HudPanel,
        onBackground = HudText,
        onSurface = HudText
    )) {
        Surface(modifier = Modifier.fillMaxSize(), color = HudBackground) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("J.A.R.V.I.S.", color = HudCyan, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text("ANDROID INTELLIGENCE SYSTEM", color = HudMuted, fontSize = 10.sp, letterSpacing = 2.sp)
                    }
                    Text("● ONLINE", color = Color(0xFF68E6A5), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                Column(
                    modifier = Modifier.fillMaxWidth()
                        .background(HudPanel, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("CORE STATUS", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(if (apiKey.isBlank()) "LOCAL MODE  /  GEMINI NOT CONFIGURED" else "GEMINI KEY STORED  /  READY", color = HudText, fontSize = 13.sp)
                    Text("Build 0.1.0  •  Android native foundation", color = HudMuted, fontSize = 11.sp)
                    Button(
                        onClick = { keyDraft = ""; showKeyDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = HudBackground)
                    ) { Text(if (apiKey.isBlank()) "CONFIGURE GEMINI" else "MANAGE API KEY") }
                }

                Column(
                    modifier = Modifier.fillMaxWidth()
                        .background(HudPanel, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("COMMAND INTERFACE", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Ask JARVIS") },
                        placeholder = { Text("What can I help you with?") },
                        minLines = 2
                    )
                    Button(
                        onClick = {
                            val request = prompt.trim()
                            if (request.isNotEmpty() && !busy) {
                                if (apiKey.isBlank()) {
                                    answer = "Gemini is not configured. Add your API key, or continue using the offline foundation."
                                } else {
                                    busy = true
                                    answer = "Processing request…"
                                    scope.launch {
                                        answer = try {
                                            withContext(Dispatchers.IO) { GeminiClient.ask(apiKey, request) }
                                        } catch (error: Exception) {
                                            "Request failed: ${error.message ?: "unknown error"}. Check your connection and API configuration."
                                        }
                                        busy = false
                                    }
                                }
                            }
                        },
                        enabled = prompt.isNotBlank() && !busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = HudBackground)
                    ) { Text(if (busy) "PROCESSING…" else "EXECUTE QUERY") }
                }

                Column(
                    modifier = Modifier.fillMaxWidth()
                        .background(HudPanel, RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("INTELLIGENCE OUTPUT", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(answer, color = HudText, fontSize = 14.sp)
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    "Privacy: API key is encrypted locally. Cloud prompts are sent to Google Gemini only when you submit them.",
                    color = HudMuted,
                    fontSize = 10.sp
                )
                Text(
                    "Automation, wake-word listening and screen capture are future milestones and will require explicit Android permissions.",
                    color = HudMuted,
                    fontSize = 10.sp
                )
            }
        }
    }

    if (showKeyDialog) {
        AlertDialog(
            onDismissRequest = { showKeyDialog = false },
            title = { Text("Gemini API key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The key is encrypted with Android Keystore and is not stored in source code.")
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Paste API key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val candidate = keyDraft.trim()
                    if (candidate.isNotEmpty()) {
                        SecureKeyStore.write(context, candidate)
                        apiKey = candidate
                    } else {
                        SecureKeyStore.clear(context)
                        apiKey = ""
                    }
                    showKeyDialog = false
                }) { Text("SAVE") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        SecureKeyStore.clear(context)
                        apiKey = ""
                        showKeyDialog = false
                    }) { Text("REMOVE KEY") }
                    TextButton(onClick = { showKeyDialog = false }) { Text("CANCEL") }
                }
            }
        )
    }
}
