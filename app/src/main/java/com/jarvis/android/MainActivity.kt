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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
    val gateway = remember { GeminiFailoverGateway() }
    var settings by remember { mutableStateOf(ProviderConfigStore.load(context)) }
    var prompt by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("Systems online. Configure your Gemini keys and model priorities to enable cloud intelligence.") }
    var routeStatus by remember { mutableStateOf("LOCAL SHELL READY") }
    var busy by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = HudCyan,
        background = HudBackground,
        surface = HudPanel,
        onBackground = HudText,
        onSurface = HudText
    )) {
        Surface(modifier = Modifier.fillMaxSize(), color = HudBackground) {
            Column(
                modifier = Modifier.fillMaxSize().imePadding()
                    .verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("J.A.R.V.I.S.", color = HudCyan, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text("ANDROID INTELLIGENCE SYSTEM", color = HudMuted, fontSize = 10.sp, letterSpacing = 2.sp)
                    }
                    Text("● READY", color = Color(0xFF68E6A5), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                Column(
                    modifier = Modifier.fillMaxWidth().background(HudPanel, RoundedCornerShape(18.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("CORE STATUS", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("${settings.keys.count { it.enabled }} ENABLED KEY(S)  /  ${settings.keys.size} STORED", color = HudText, fontSize = 13.sp)
                    Text("Preferred model: ${settings.selectedModel}", color = HudText, fontSize = 12.sp)
                    Text("Key failover: ${if (settings.keyFailoverEnabled) "ON" else "OFF"}  •  Model failover: ${if (settings.modelFailoverEnabled) "ON" else "OFF"}", color = HudMuted, fontSize = 11.sp)
                    Text("Build 0.2.0  •  Android-native provider gateway", color = HudMuted, fontSize = 11.sp)
                    Button(
                        onClick = { showSettings = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = HudBackground)
                    ) { Text("PROVIDER & FAILOVER SETTINGS") }
                }

                Column(
                    modifier = Modifier.fillMaxWidth().background(HudPanel, RoundedCornerShape(18.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("COMMAND INTERFACE", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    androidx.compose.material3.OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Ask JARVIS") },
                        placeholder = { Text("Ask a question or describe a task…") },
                        minLines = 2
                    )
                    Button(
                        onClick = {
                            val request = prompt.trim()
                            if (request.isNotEmpty() && !busy) {
                                busy = true
                                routeStatus = "ROUTING REQUEST…"
                                answer = "Checking configured keys and model priority…"
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            gateway.ask(settings, request) { route ->
                                                scope.launch { routeStatus = route.uppercase() }
                                            }
                                        }
                                        answer = result.text
                                        routeStatus = "SUCCESS  •  ${result.model}  •  ${result.keyLabel}  •  ${result.attempts} attempt(s)"
                                    } catch (error: Exception) {
                                        answer = error.message ?: "Request failed."
                                        routeStatus = "REQUEST FAILED"
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        enabled = prompt.isNotBlank() && !busy && settings.keys.any { it.enabled },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = HudBackground)
                    ) { Text(if (busy) "ROUTING…" else "EXECUTE QUERY") }
                }

                Column(
                    modifier = Modifier.fillMaxWidth().background(HudPanel, RoundedCornerShape(18.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("INTELLIGENCE OUTPUT", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(routeStatus, color = HudMuted, fontSize = 10.sp)
                    Text(answer, color = HudText, fontSize = 14.sp)
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    "API keys are encrypted locally with Android Keystore. Prompts are sent to Google only when submitted.",
                    color = HudMuted, fontSize = 10.sp
                )
                Text(
                    "This milestone implements text requests and provider failover. Screen automation, wake-word listening and voice interaction are separate future milestones requiring Android permissions.",
                    color = HudMuted, fontSize = 10.sp
                )
            }
        }
    }

    if (showSettings) {
        ProviderSettingsDialog(
            initial = settings,
            onDismiss = { showSettings = false },
            onSave = { updated ->
                ProviderConfigStore.save(context, updated)
                settings = updated
                showSettings = false
                routeStatus = "PROVIDER SETTINGS SAVED"
            }
        )
    }
}
