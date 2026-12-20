package com.jarvis.android

import android.Manifest
import android.view.View
import android.widget.FrameLayout
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.provider.Settings
import androidx.compose.ui.platform.ComposeView
import com.getcapacitor.BridgeActivity
import com.jarvis.capacitor.JarvisBridgePlugin
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : BridgeActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Capacitor owns the WebView bridge; native Kotlin/Compose remains the
        // primary HUD and privileged Android functionality stays in native code.
        registerPlugin(JarvisBridgePlugin::class.java)
        super.onCreate(savedInstanceState)

        val host = findViewById<FrameLayout>(android.R.id.content)
        val webRuntime = host.getChildAt(0)
        // Keep the Capacitor WebView attached and running beneath the native HUD
        // so registered JS plugins and the bundled web runtime remain available.
        webRuntime?.alpha = 0.01f

        val nativeHud = ComposeView(this).apply {
            isClickable = true
            isFocusable = true
            setContent { JarvisApp() }
        }
        host.addView(
            nativeHud,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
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
    var history by remember { mutableStateOf(ConversationHistoryStore.load(context)) }
    var prompt by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("Systems online. Configure Gemini keys to enable cloud intelligence.") }
    var routeStatus by remember { mutableStateOf("LOCAL SHELL READY") }
    var busy by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var voiceStatus by remember { mutableStateOf("VOICE STANDBY") }
    var showSettings by remember { mutableStateOf(false) }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var speechOutput by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var accessibilityEnabled by remember { mutableStateOf(JarvisAccessibilityService.isEnabled(context)) }
    var deviceControlStatus by remember { mutableStateOf("ACCESSIBILITY CONTROLS DISABLED") }
    var wakeWordEnabled by remember { mutableStateOf(JarvisWakeWordService.isRunning) }
    var wakeWordStatus by remember { mutableStateOf("WAKE WORD STANDBY") }

    DisposableEffect(context) {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            val speech = SpeechRecognizer.createSpeechRecognizer(context)
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { listening = true; voiceStatus = "LISTENING" }
                override fun onBeginningOfSpeech() { voiceStatus = "HEARING INPUT" }
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { listening = false; voiceStatus = "PROCESSING SPEECH" }
                override fun onError(error: Int) {
                    listening = false
                    voiceStatus = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "NO SPEECH MATCH — TRY AGAIN"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "NO SPEECH DETECTED"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "MICROPHONE PERMISSION REQUIRED"
                        else -> "VOICE INPUT ERROR ($error)"
                    }
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!spoken.isNullOrBlank()) {
                        val commandResult = JarvisAppCommandRouter.execute(context, spoken)
                        if (commandResult.status != "VOICE COMMAND NOT RECOGNIZED") {
                            answer = commandResult.message
                            routeStatus = commandResult.status
                            voiceStatus = if (commandResult.launched) "VOICE COMMAND EXECUTED" else "VOICE COMMAND ROUTED"
                        } else {
                            prompt = spoken
                            voiceStatus = "VOICE INPUT CAPTURED"
                        }
                    } else voiceStatus = "NO SPEECH RESULT"
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!partial.isNullOrBlank()) prompt = partial
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            recognizer = speech
        } else {
            voiceStatus = "NO SPEECH RECOGNITION SERVICE"
        }

        val tts = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (status != TextToSpeech.SUCCESS) voiceStatus = "TEXT-TO-SPEECH UNAVAILABLE"
        }
        speechOutput = tts

        onDispose {
            recognizer?.destroy()
            recognizer = null
            speechOutput?.stop()
            speechOutput?.shutdown()
            speechOutput = null
        }
    }

    val accessibilitySettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        accessibilityEnabled = JarvisAccessibilityService.isEnabled(context)
        deviceControlStatus = if (accessibilityEnabled) "ACCESSIBILITY CONTROLS ENABLED" else "ACCESSIBILITY CONTROLS DISABLED"
    }

    val wakeMicPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            ContextCompat.startForegroundService(context, Intent(context, JarvisWakeWordService::class.java).apply { action = JarvisWakeWordService.ACTION_START })
            wakeWordEnabled = true
            wakeWordStatus = "LISTENING FOR HEY JARVIS"
        } else wakeWordStatus = "MICROPHONE PERMISSION DENIED"
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val received = intent ?: return
                when (received.action) {
                    JarvisWakeWordService.ACTION_COMMAND -> {
                        val command = received.getStringExtra(JarvisWakeWordService.EXTRA_COMMAND).orEmpty()
                        if (command.isNotBlank()) {
                            prompt = command
                            val message = received.getStringExtra(JarvisWakeWordService.EXTRA_MESSAGE)
                                ?: "Command received by JARVIS."
                            val status = received.getStringExtra(JarvisWakeWordService.EXTRA_STATUS)
                                ?: "COMMAND RECEIVED"
                            val launched = received.getBooleanExtra(JarvisWakeWordService.EXTRA_LAUNCHED, false)
                            answer = message
                            routeStatus = status
                            wakeWordStatus = if (launched) "COMMAND EXECUTED" else "COMMAND RECEIVED"
                        }
                    }
                    JarvisActionDevice.ACTION_AGENT_EVENT -> {
                        val message = received.getStringExtra(JarvisActionDevice.EXTRA_AGENT_MESSAGE).orEmpty()
                        if (message.isNotBlank()) {
                            answer = message
                            routeStatus = "ACTION ANDROID AGENT"
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(JarvisWakeWordService.ACTION_COMMAND)
            addAction(JarvisActionDevice.ACTION_AGENT_EVENT)
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    fun toggleWakeWord() {
        if (wakeWordEnabled) {
            context.stopService(Intent(context, JarvisWakeWordService::class.java))
            wakeWordEnabled = false
            wakeWordStatus = "WAKE WORD LISTENING STOPPED"
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            ContextCompat.startForegroundService(context, Intent(context, JarvisWakeWordService::class.java).apply { action = JarvisWakeWordService.ACTION_START })
            wakeWordEnabled = true
            wakeWordStatus = "LISTENING FOR HEY JARVIS"
        } else wakeMicPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    val micPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to JARVIS")
            }
            runCatching { recognizer?.startListening(intent) }
                .onFailure { voiceStatus = "COULD NOT START SPEECH RECOGNITION" }
        } else voiceStatus = "MICROPHONE PERMISSION DENIED"
    }

    fun startListening() {
        if (listening) {
            recognizer?.stopListening()
            listening = false
            return
        }
        if (recognizer == null) {
            voiceStatus = "SPEECH RECOGNITION NOT AVAILABLE ON THIS DEVICE"
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to JARVIS")
            }
            runCatching { recognizer?.startListening(intent) }
                .onFailure { voiceStatus = "COULD NOT START SPEECH RECOGNITION" }
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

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
                    Text("● ONLINE", color = Color(0xFF68E6A5), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                Column(
                    modifier = Modifier.fillMaxWidth().background(HudPanel, RoundedCornerShape(18.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("CORE STATUS", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("${settings.keys.count { it.enabled }} ENABLED KEY(S) / ${settings.keys.size} STORED", color = HudText, fontSize = 13.sp)
                    Text("Preferred model: ${settings.selectedModel}", color = HudText, fontSize = 12.sp)
                    Text("Key failover: ${if (settings.keyFailoverEnabled) "ON" else "OFF"} • Model failover: ${if (settings.modelFailoverEnabled) "ON" else "OFF"}", color = HudMuted, fontSize = 11.sp)
                    Text("Build 0.8.0 • Capacitor bridge + live Gemini stream + Action agent", color = HudMuted, fontSize = 11.sp)
                    Button(
                        onClick = { showSettings = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = HudBackground)
                    ) { Text("PROVIDER & FAILOVER SETTINGS") }
                }


                Column(
                    modifier = Modifier.fillMaxWidth().background(HudPanel, RoundedCornerShape(18.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("HEY JARVIS • VOICE CONTROL", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Optional foreground microphone service. Say “Hey JARVIS”, then “Open YouTube” or another installed app name. Android displays an ongoing notification while listening.", color = HudMuted, fontSize = 11.sp)
                    Text(wakeWordStatus, color = if (wakeWordEnabled) Color(0xFF68E6A5) else HudMuted, fontSize = 10.sp)
                    Button(onClick = { toggleWakeWord() }, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = if (wakeWordEnabled) Color(0xFFFF7043) else HudCyan, contentColor = HudBackground)
                    ) { Text(if (wakeWordEnabled) "STOP HEY JARVIS LISTENING" else "ENABLE HEY JARVIS") }
                }

                Column(
                    modifier = Modifier.fillMaxWidth().background(HudPanel, RoundedCornerShape(18.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("DEVICE NAVIGATION", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Action Android screen agent: visible app text/labels are sent to Gemini only when you start a task; it can tap, type and scroll. To automate another app, leave that app visible and say “Hey JARVIS” with your task. Password values are never read. Sensitive actions fail closed until an explicit confirmation UI is available.", color = HudMuted, fontSize = 11.sp)
                    Text(deviceControlStatus, color = if (accessibilityEnabled) Color(0xFF68E6A5) else HudMuted, fontSize = 10.sp)
                    Button(
                        onClick = { accessibilitySettingsLauncher.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = HudBackground)
                    ) { Text(if (accessibilityEnabled) "REVIEW ACCESSIBILITY SETTINGS" else "ENABLE NAVIGATION SERVICE") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { deviceControlStatus = if (JarvisAccessibilityService.perform(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)) "BACK ACTION SENT" else "SERVICE NOT ACTIVE" },
                            enabled = accessibilityEnabled, modifier = Modifier.weight(1f)
                        ) { Text("BACK") }
                        Button(
                            onClick = { deviceControlStatus = if (JarvisAccessibilityService.perform(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)) "HOME ACTION SENT" else "SERVICE NOT ACTIVE" },
                            enabled = accessibilityEnabled, modifier = Modifier.weight(1f)
                        ) { Text("HOME") }
                        Button(
                            onClick = { deviceControlStatus = if (JarvisAccessibilityService.perform(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)) "NOTIFICATIONS OPENED" else "SERVICE NOT ACTIVE" },
                            enabled = accessibilityEnabled, modifier = Modifier.weight(1f)
                        ) { Text("NOTIFY") }
                    }
                    Button(
                        onClick = {
                            val task = prompt.trim()
                            deviceControlStatus = when {
                                !accessibilityEnabled -> "ENABLE SCREEN AUTOMATION FIRST"
                                task.isBlank() -> "ENTER A SCREEN TASK IN THE COMMAND BOX BELOW"
                                JarvisActionAgent.start(context, task, com.jarvis.android.actioncore.Mode.DRY_RUN) ->
                                    "DRY-RUN PLAN STARTED • NO ACTIONS WILL BE PERFORMED"
                                else -> "AGENT COULD NOT START • CHECK GEMINI KEYS"
                            }
                        },
                        enabled = accessibilityEnabled,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = HudPanel, contentColor = HudCyan)
                    ) { Text("PLAN CURRENT SCREEN TASK") }
                    Button(
                        onClick = {
                            val task = prompt.trim()
                            deviceControlStatus = when {
                                !accessibilityEnabled -> "ENABLE SCREEN AUTOMATION FIRST"
                                task.isBlank() -> "ENTER A SCREEN TASK IN THE COMMAND BOX BELOW"
                                JarvisActionAgent.start(context, task, com.jarvis.android.actioncore.Mode.ACT) ->
                                    "ACTION AGENT RUNNING • HIGH-RISK OPERATIONS BLOCKED"
                                else -> "AGENT COULD NOT START • CHECK GEMINI KEYS"
                            }
                        },
                        enabled = accessibilityEnabled,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = HudBackground)
                    ) { Text("RUN SAFE SCREEN TASK") }
                    Button(
                        onClick = {
                            JarvisActionAgent.stop()
                            deviceControlStatus = "STOP REQUEST SENT TO ACTION AGENT"
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7A2635), contentColor = HudText)
                    ) { Text("STOP / EMERGENCY HALT") }
                }

                Column(
                    modifier = Modifier.fillMaxWidth().background(HudPanel, RoundedCornerShape(18.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("COMMAND INTERFACE", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Ask JARVIS") },
                        placeholder = { Text("Speak or type a question…") },
                        minLines = 2
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { startListening() },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (listening) Color(0xFFFF7043) else HudPanel,
                                contentColor = HudCyan
                            )
                        ) { Text(if (listening) "STOP LISTENING" else "🎙 TALK TO JARVIS") }
                        Button(
                            onClick = {
                                val spoken = answer
                                if (ttsReady && spoken.isNotBlank()) {
                                    speechOutput?.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "jarvis-answer")
                                    voiceStatus = "SPEAKING RESPONSE"
                                } else voiceStatus = "SPEECH OUTPUT NOT READY"
                            },
                            enabled = ttsReady && answer.isNotBlank(),
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = HudBackground)
                        ) { Text("🔊 SPEAK") }
                    }
                    Text(voiceStatus, color = HudMuted, fontSize = 10.sp)
                    Button(
                        onClick = {
                            val request = prompt.trim()
                            if (request.isNotEmpty() && !busy) {
                                busy = true
                                routeStatus = "ROUTING REQUEST…"
                                answer = "Checking configured keys and model priority…"
                                scope.launch {
                                    try {
                                        val contextualPrompt = buildString {
                                            append("You are JARVIS, a helpful Android assistant. Use recent conversation context when relevant.\n\n")
                                            history.takeLast(8).forEach { turn ->
                                                append(if (turn.role == "user") "User: " else "JARVIS: ")
                                                append(turn.text.take(2500))
                                                append("\n")
                                            }
                                            append("User: ")
                                            append(request)
                                        }
                                        val speechBuffer = StringBuilder()
                                        val mainHandler = Handler(Looper.getMainLooper())
                                        val result = withContext(Dispatchers.IO) {
                                            gateway.askStreaming(
                                                settings,
                                                contextualPrompt,
                                                onRoute = { route ->
                                                    mainHandler.post {
                                                        // A failed route may have emitted partial text. Start clean on failover.
                                                        answer = ""
                                                        speechBuffer.setLength(0)
                                                        speechOutput?.stop()
                                                        routeStatus = route.uppercase()
                                                    }
                                                },
                                                onText = { delta ->
                                                    mainHandler.post {
                                                        answer += delta
                                                        speechBuffer.append(delta)
                                                        var drain = true
                                                        while (drain) {
                                                            val buffered = speechBuffer.toString()
                                                            val words = Regex("\\S+").findAll(buffered).toList()
                                                            if (words.size >= 10) {
                                                                val end = words[9].range.last
                                                                if (end < buffered.lastIndex && buffered[end + 1].isWhitespace()) {
                                                                    val chunk = buffered.substring(0, end + 1).trim()
                                                                    speechBuffer.delete(0, end + 1)
                                                                    if (ttsReady && chunk.isNotBlank()) {
                                                                        speechOutput?.speak(chunk, TextToSpeech.QUEUE_ADD, null, "jarvis-stream")
                                                                        voiceStatus = "SPEAKING LIVE RESPONSE"
                                                                    }
                                                                } else drain = false
                                                            } else {
                                                                val trimmed = buffered.trimEnd()
                                                                if (trimmed.endsWith(".") || trimmed.endsWith("!") || trimmed.endsWith("?")) {
                                                                    speechBuffer.setLength(0)
                                                                    if (ttsReady && trimmed.isNotBlank()) {
                                                                        speechOutput?.speak(trimmed, TextToSpeech.QUEUE_ADD, null, "jarvis-stream")
                                                                        voiceStatus = "SPEAKING LIVE RESPONSE"
                                                                    }
                                                                }
                                                                drain = false
                                                            }
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                        val finalSpeech = speechBuffer.toString().trim()
                                        if (ttsReady && finalSpeech.isNotBlank()) {
                                            speechOutput?.speak(finalSpeech, TextToSpeech.QUEUE_ADD, null, "jarvis-stream-final")
                                            voiceStatus = "SPEAKING LIVE RESPONSE"
                                        }
                                        answer = result.text
                                        history = (history + listOf(JarvisChatTurn("user", request), JarvisChatTurn("assistant", result.text))).takeLast(40)
                                        ConversationHistoryStore.save(context, history)
                                        routeStatus = "SUCCESS • ${result.model} • ${result.keyLabel} • ${result.attempts} attempt(s)"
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
                    Text("INTELLIGENCE OUTPUT • LIVE STREAM", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(routeStatus, color = HudMuted, fontSize = 10.sp)
                    Text(answer, color = HudText, fontSize = 14.sp)
                }


                Column(
                    modifier = Modifier.fillMaxWidth().background(HudPanel, RoundedCornerShape(18.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("LOCAL MEMORY", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        TextButton(onClick = {
                            ConversationHistoryStore.clear(context)
                            history = emptyList()
                            routeStatus = "LOCAL CONVERSATION HISTORY CLEARED"
                        }) { Text("CLEAR") }
                    }
                    Text("Encrypted on this device • ${history.size} saved messages", color = HudMuted, fontSize = 10.sp)
                    if (history.isEmpty()) {
                        Text("No saved conversation yet.", color = HudMuted, fontSize = 12.sp)
                    } else {
                        history.takeLast(6).forEach { turn ->
                            Text(
                                (if (turn.role == "user") "YOU: " else "JARVIS: ") + turn.text,
                                color = HudText, fontSize = 12.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("API keys are encrypted locally with Android Keystore. Prompts are sent to Google only when submitted.", color = HudMuted, fontSize = 10.sp)
                Text("Voice recognition uses the device speech service and may require network access. Hey JARVIS listening is optional, foreground-notified and manually stoppable. App launching and navigation commands are limited to Android-visible launchable apps and explicit navigation actions. No hidden monitoring or arbitrary UI tapping is performed. Recent conversation history is encrypted locally and can be cleared from the app.", color = HudMuted, fontSize = 10.sp)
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
