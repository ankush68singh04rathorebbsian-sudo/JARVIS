package com.jarvis.android

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.content.ComponentCallbacks2
import android.webkit.WebView
import com.getcapacitor.BridgeActivity
import com.jarvis.android.actioncore.Mode
import com.jarvis.capacitor.JarvisBridgePlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : BridgeActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Capacitor owns the WebView bridge; native Kotlin/Compose powers the
        // primary HUD and all privileged Android services stay in native code.
        registerPlugin(JarvisBridgePlugin::class.java)
        super.onCreate(savedInstanceState)

        // Low-RAM guard (crucial on 4 GB Galaxy M17 / Android 17 MemoryLimiter):
        // pause the idle Capacitor WebView and waive its renderer priority so Android
        // frees Chromium memory before touching the native HUD or services.
        bridge?.webView?.let { webView ->
            webView.onPause()
            webView.pauseTimers()
            webView.visibility = android.view.View.GONE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true)
            }
        }

        val host = findViewById<FrameLayout>(android.R.id.content)
        val webRuntime = host.getChildAt(0)
        webRuntime?.alpha = 0f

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

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val aggressive = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        JarvisRuntime.trimMemory(aggressive)
        if (aggressive) {
            runCatching { bridge?.webView?.clearCache(false) }
        }
    }

    @Deprecated("Deprecated in Android API; kept as fallback for older One UI devices.")
    override fun onLowMemory() {
        @Suppress("DEPRECATION")
        super.onLowMemory()
        JarvisRuntime.trimMemory(aggressive = true)
        runCatching { bridge?.webView?.clearCache(false) }
    }
}

private enum class HudTab(val label: String, val icon: String) {
    HUD("HUD", "◉"),
    AGENT("AGENT", "⚡"),
    LINKS("LINKS", "⛓"),
    SETUP("SETUP", "🛡"),
    MEMORY("MEM", "▤")
}

@Composable
private fun JarvisApp() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var activeTab by remember { mutableStateOf(HudTab.HUD) }
    var settings by remember { mutableStateOf(ProviderConfigStore.load(context)) }
    var history by remember { mutableStateOf(ConversationHistoryStore.load(context)) }
    var capabilities by remember { mutableStateOf(PermissionDiagnostics.inspect(context, settings)) }
    var selectedMode by remember { mutableStateOf(Mode.of(settings.defaultAgentMode)) }

    var prompt by remember { mutableStateOf("") }
    var answer by remember {
        mutableStateOf("Systems initialized. Add a Gemini API key in Settings, then check the Setup tab to enable voice, overlay, and screen automation.")
    }
    var routeStatus by remember { mutableStateOf("LOCAL CORE READY") }
    var busy by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var voiceStatus by remember { mutableStateOf("VOICE STANDBY") }
    var showSettings by remember { mutableStateOf(false) }
    var showVoicePicker by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var memoryQuery by remember { mutableStateOf("") }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var speechOutput by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }

    val agentState by JarvisRuntime.agentState.collectAsState()
    val pendingConfirm by JarvisRuntime.pendingConfirmation.collectAsState()
    val wakeRunning by JarvisRuntime.wakeWordRunning.collectAsState()
    val wakeStatus by JarvisRuntime.wakeWordStatus.collectAsState()
    val overlayRunning by JarvisRuntime.overlayRunning.collectAsState()
    val a11yConnected by JarvisRuntime.accessibilityConnected.collectAsState()

    fun refreshCapabilities() {
        capabilities = PermissionDiagnostics.inspect(context, settings)
    }

    // Re-check all permissions and Android service states whenever the user returns to JARVIS.
    DisposableEffect(lifecycleOwner, settings) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> refreshCapabilities()
                Lifecycle.Event.ON_STOP -> {
                    // Android 17 silences background audio without a WIU foreground service.
                    if (!JarvisWakeWordService.isRunning) {
                        speechOutput?.stop()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Refresh when Accessibility connects/disconnects live.
    DisposableEffect(a11yConnected) {
        refreshCapabilities()
        onDispose { }
    }

    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refreshCapabilities() }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshCapabilities()
        voiceStatus = if (granted) "NOTIFICATIONS ENABLED" else "NOTIFICATIONS DENIED"
    }

    fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val wakeMicPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshCapabilities()
        if (granted) {
            requestNotificationsIfNeeded()
            ContextCompat.startForegroundService(
                context,
                Intent(context, JarvisWakeWordService::class.java).apply { action = JarvisWakeWordService.ACTION_START }
            )
        } else {
            JarvisRuntime.setWakeWordState(false, "MIC PERMISSION DENIED")
        }
    }

    fun toggleWakeWord() {
        if (wakeRunning || JarvisWakeWordService.isRunning) {
            context.stopService(Intent(context, JarvisWakeWordService::class.java))
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            requestNotificationsIfNeeded()
            ContextCompat.startForegroundService(
                context,
                Intent(context, JarvisWakeWordService::class.java).apply { action = JarvisWakeWordService.ACTION_START }
            )
        } else {
            wakeMicPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun toggleOverlay() {
        if (overlayRunning) {
            context.stopService(Intent(context, JarvisOverlayService::class.java))
        } else if (Settings.canDrawOverlays(context)) {
            context.startService(
                Intent(context, JarvisOverlayService::class.java).apply { action = JarvisOverlayService.ACTION_START }
            )
        } else {
            settingsLauncher.launch(PermissionDiagnostics.overlayIntent(context))
        }
    }

    fun submitQuery(rawText: String = prompt, skipRouter: Boolean = false) {
        val request = rawText.trim()
        if (request.isEmpty() || busy) return
        // Barge-in: stop any previous spoken reply before starting a new one.
        speechOutput?.stop()
        if (!skipRouter) {
            val commandResult = JarvisAppCommandRouter.execute(context, request)
            if (commandResult.recognized) {
                prompt = ""
                answer = commandResult.message
                routeStatus = commandResult.status
                voiceStatus = if (commandResult.launched) "COMMAND EXECUTED" else "COMMAND ROUTED"
                if (settings.autoSpeakResponses && ttsReady) {
                    val clean = cleanForSpeech(commandResult.message)
                    if (clean.isNotBlank()) {
                        speechOutput?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "jarvis-cmd")
                    }
                }
                return
            }
        }
        if (settings.keys.none { it.enabled && it.secret.isNotBlank() }) {
            answer = "No enabled Gemini API key found. Tap Settings to add your key."
            routeStatus = "API KEY REQUIRED"
            showSettings = true
            return
        }
        prompt = ""
        busy = true
        routeStatus = "CONNECTING LIVE STREAM…"
        answer = ""
        val speechBuffer = StringBuilder()
        val rawAccumulated = StringBuilder()
        var firstSpeechChunkSent = false
        val systemInstruction = buildString {
            append("You are JARVIS, a crisp, helpful Android voice and screen assistant. ")
            if (settings.plainLanguageOnly) {
                append("ALWAYS reply in plain, natural, readable spoken language only. ")
                append("NEVER output code blocks, programming code, JSON, XML, HTML, shell commands, or markdown symbols (no **, *, #, backticks). ")
                append("Explain everything simply like speaking directly to a friend.")
            } else {
                append("Respond clearly and concisely so your words sound great when spoken aloud.")
            }
        }
        val messages = buildList {
            history.takeLast(10).forEach { turn ->
                add(
                    GeminiMessage(
                        role = if (turn.role == "assistant") "model" else "user",
                        text = turn.text.take(2500)
                    )
                )
            }
            add(GeminiMessage(role = "user", text = request))
        }
        val shouldAutoSpeak = settings.autoSpeakResponses
        val plainOnly = settings.plainLanguageOnly

        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    JarvisRuntime.gateway.askStreamingConversation(
                        settings = settings,
                        systemInstruction = systemInstruction,
                        messages = messages,
                        onRoute = { route ->
                            mainHandler.post {
                                answer = ""
                                rawAccumulated.setLength(0)
                                speechBuffer.setLength(0)
                                firstSpeechChunkSent = false
                                speechOutput?.stop()
                                routeStatus = route.uppercase(Locale.ROOT)
                            }
                        },
                        onText = { delta ->
                            mainHandler.post {
                                rawAccumulated.append(delta)
                                val rawNow = rawAccumulated.toString()
                                answer = if (plainOnly) cleanForReadableDisplay(rawNow) else rawNow
                                if (shouldAutoSpeak && ttsReady) {
                                    speechBuffer.append(delta)
                                    val spokenChunks = drainRealtimeSpeechChunks(
                                        buffer = speechBuffer,
                                        isFirstChunk = !firstSpeechChunkSent
                                    )
                                    spokenChunks.forEach { chunk ->
                                        val mode = if (!firstSpeechChunkSent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                                        speechOutput?.speak(chunk, mode, null, "jarvis-stream")
                                        firstSpeechChunkSent = true
                                        voiceStatus = "SPEAKING LIVE…"
                                    }
                                }
                            }
                        }
                    )
                }
                if (shouldAutoSpeak && ttsReady) {
                    val remaining = cleanForSpeech(speechBuffer.toString())
                    if (remaining.isNotBlank()) {
                        val mode = if (!firstSpeechChunkSent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                        speechOutput?.speak(remaining, mode, null, "jarvis-final")
                        voiceStatus = "SPEAKING LIVE…"
                    }
                }
                val finalDisplay = if (plainOnly) cleanForReadableDisplay(result.text) else result.text
                answer = finalDisplay.ifBlank { "Done." }
                history = (history + listOf(
                    JarvisChatTurn("user", request),
                    JarvisChatTurn("assistant", answer)
                )).takeLast(40)
                ConversationHistoryStore.save(context, history)
                routeStatus = "${result.model} • ${result.keyLabel} • ${result.attempts} try"
            } catch (error: Exception) {
                answer = error.message ?: "Request failed."
                routeStatus = "REQUEST FAILED"
            } finally {
                busy = false
            }
        }
    }

    // Initialize push-to-talk SpeechRecognizer and thread-safe TextToSpeech.
    DisposableEffect(context) {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            val speech = SpeechRecognizer.createSpeechRecognizer(context)
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { listening = true; voiceStatus = "LISTENING…" }
                override fun onBeginningOfSpeech() { voiceStatus = "HEARING VOICE" }
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { listening = false; voiceStatus = "PROCESSING SPEECH" }
                override fun onError(error: Int) {
                    listening = false
                    voiceStatus = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "NO SPEECH MATCH — TRY AGAIN"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "NO SPEECH DETECTED"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "MIC PERMISSION REQUIRED"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "MIC BUSY — STOP HEY JARVIS FIRST"
                        else -> "VOICE ERROR ($error)"
                    }
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!spoken.isNullOrBlank()) {
                        val commandResult = JarvisAppCommandRouter.execute(context, spoken)
                        if (commandResult.recognized) {
                            prompt = spoken
                            answer = commandResult.message
                            routeStatus = commandResult.status
                            voiceStatus = if (commandResult.launched) "COMMAND EXECUTED" else "COMMAND ROUTED"
                            if (settings.autoSpeakResponses && ttsReady) {
                                speechOutput?.speak(commandResult.message, TextToSpeech.QUEUE_FLUSH, null, "jarvis-cmd")
                            }
                        } else {
                            prompt = spoken
                            voiceStatus = "VOICE CAPTURED"
                            if (settings.keys.any { it.enabled && it.secret.isNotBlank() }) {
                                submitQuery(spoken, skipRouter = true)
                            }
                        }
                    } else {
                        voiceStatus = "NO SPEECH RESULT"
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!partial.isNullOrBlank()) prompt = partial
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            recognizer = speech
        } else {
            voiceStatus = "SPEECH ENGINE UNAVAILABLE"
        }

        val tts = TextToSpeech(context) { status ->
            mainHandler.post {
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    applyTtsVoiceSettings(speechOutput, settings)
                } else {
                    voiceStatus = "TTS UNAVAILABLE"
                }
            }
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

    // Receive wake-word broadcasts while HUD is open.
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val received = intent ?: return
                if (received.action == JarvisWakeWordService.ACTION_COMMAND) {
                    val cmd = received.getStringExtra(JarvisWakeWordService.EXTRA_COMMAND).orEmpty()
                    if (cmd.isNotBlank()) {
                        prompt = cmd
                        answer = received.getStringExtra(JarvisWakeWordService.EXTRA_MESSAGE)
                            ?: "Command received."
                        routeStatus = received.getStringExtra(JarvisWakeWordService.EXTRA_STATUS)
                            ?: "COMMAND RECEIVED"
                    }
                }
            }
        }
        val filter = IntentFilter(JarvisWakeWordService.ACTION_COMMAND)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    fun launchSpeechRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to JARVIS")
        }
        runCatching { recognizer?.startListening(intent) }
            .onFailure { voiceStatus = "COULD NOT START MIC" }
    }

    val micPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshCapabilities()
        if (granted) launchSpeechRecognizer() else voiceStatus = "MIC PERMISSION DENIED"
    }

    fun toggleListening() {
        if (listening) {
            recognizer?.stopListening()
            listening = false
            return
        }
        if (recognizer == null) {
            voiceStatus = "NO SPEECH ENGINE"
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            launchSpeechRecognizer()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val orbState = when {
        pendingConfirm != null -> OrbState.CONFIRM
        agentState.running -> OrbState.ACTING
        busy -> OrbState.THINKING
        listening || wakeRunning -> OrbState.LISTENING
        !capabilities.networkOnline -> OrbState.OFFLINE
        else -> OrbState.STANDBY
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = JarvisColors.Cyan,
        unfocusedBorderColor = JarvisColors.Border,
        focusedTextColor = JarvisColors.Text,
        unfocusedTextColor = JarvisColors.Text,
        focusedLabelColor = JarvisColors.Cyan,
        unfocusedLabelColor = JarvisColors.Muted,
        cursorColor = JarvisColors.Cyan
    )

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = JarvisColors.Cyan,
            background = JarvisColors.Bg,
            surface = JarvisColors.Panel,
            onBackground = JarvisColors.Text,
            onSurface = JarvisColors.Text
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF071322), JarvisColors.Bg, JarvisColors.BgDeep)
                    )
                )
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Telemetry Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "J.A.R.V.I.S.",
                            color = JarvisColors.Cyan,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 3.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "FREEFALL-CLASS ANDROID AGENT • v1.0.3",
                            color = JarvisColors.Muted,
                            fontSize = 9.sp,
                            letterSpacing = 1.4.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(
                            text = when {
                                !capabilities.networkOnline -> "OFFLINE"
                                capabilities.enabledKeyCount == 0 -> "NO KEY"
                                else -> "ONLINE"
                            },
                            color = when {
                                !capabilities.networkOnline -> JarvisColors.Crimson
                                capabilities.enabledKeyCount == 0 -> JarvisColors.Amber
                                else -> JarvisColors.Emerald
                            }
                        )
                        Surface(
                            modifier = Modifier.clickable { showSettings = true },
                            shape = CircleShape,
                            color = JarvisColors.PanelElevated,
                            border = BorderStroke(1.dp, JarvisColors.BorderGlow)
                        ) {
                            Text(
                                "⚙",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                color = JarvisColors.Cyan,
                                fontSize = 14.sp
                            )
                        }
                    }
                }

                // Active Tab Body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Fail-closed Safety Confirmation Banner surfaces on ANY tab when needed!
                    pendingConfirm?.let { req ->
                        ConfirmationBanner(
                            request = req,
                            onAllow = { JarvisRuntime.resolveConfirmation(req.id, true) },
                            onDeny = { JarvisRuntime.resolveConfirmation(req.id, false) }
                        )
                    }

                    when (activeTab) {
                        HudTab.HUD -> {
                            // Centered Orbital Core
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                JarvisOrb(
                                    state = orbState,
                                    subtitle = when {
                                        pendingConfirm != null -> "Waiting for your approval above"
                                        agentState.running -> agentState.latestMessage
                                        listening -> voiceStatus
                                        wakeRunning -> wakeStatus
                                        busy -> routeStatus
                                        capabilities.lowMemoryPressure -> "Low-RAM Guard • ${capabilities.freeRamMb} MB free"
                                        else -> "Tap orb to talk • ${settings.selectedModel}"
                                    },
                                    lowMemoryMode = capabilities.lowMemoryPressure,
                                    onClick = { toggleListening() }
                                )
                            }

                            // Status Pills Strip
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QuickChip(
                                    text = if (wakeRunning) "● HEY JARVIS ON" else "HEY JARVIS",
                                    active = wakeRunning,
                                    accent = JarvisColors.Emerald,
                                    onClick = { toggleWakeWord() }
                                )
                                QuickChip(
                                    text = if (overlayRunning) "● OVERLAY PILL" else "OVERLAY PILL",
                                    active = overlayRunning,
                                    accent = JarvisColors.Cyan,
                                    onClick = { toggleOverlay() }
                                )
                                QuickChip(
                                    text = "READ SCREEN",
                                    active = agentState.running && agentState.mode == Mode.GUIDE,
                                    onClick = {
                                        val res = JarvisAppCommandRouter.execute(context, "read screen")
                                        answer = res.message
                                        routeStatus = res.status
                                        if (res.launched) activeTab = HudTab.AGENT
                                    }
                                )
                                QuickChip(
                                    text = "KEYS ${capabilities.enabledKeyCount}/${capabilities.totalKeyCount}",
                                    active = capabilities.enabledKeyCount > 0,
                                    onClick = { showSettings = true }
                                )
                                QuickChip(
                                    text = "SETUP ${capabilities.readinessCount}/${capabilities.readinessTotal}",
                                    active = capabilities.readinessCount == capabilities.readinessTotal,
                                    accent = if (capabilities.readinessCount >= 5) JarvisColors.Emerald else JarvisColors.Amber,
                                    onClick = { activeTab = HudTab.SETUP }
                                )
                            }

                            // Live Output Card
                            HudCard(borderColor = if (busy) JarvisColors.Cyan else JarvisColors.Border) {
                                SectionHeader(
                                    title = "INTELLIGENCE OUTPUT",
                                    badge = if (busy) "STREAMING" else routeStatus.take(22),
                                    badgeColor = if (busy) JarvisColors.Emerald else JarvisColors.Cyan
                                )
                                Text(
                                    text = if (busy) "${answer}▌" else answer.ifBlank { "…" },
                                    color = JarvisColors.Text,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        onClick = {
                                            if (ttsReady && answer.isNotBlank()) {
                                                speechOutput?.speak(cleanForSpeech(answer), TextToSpeech.QUEUE_FLUSH, null, "jarvis-read")
                                                voiceStatus = "SPEAKING"
                                            }
                                        },
                                        enabled = ttsReady && answer.isNotBlank()
                                    ) { Text("🔊 SPEAK", color = JarvisColors.Cyan, fontSize = 11.sp) }
                                    TextButton(
                                        onClick = {
                                            speechOutput?.stop()
                                            voiceStatus = "SPEECH STOPPED"
                                        }
                                    ) { Text("■ MUTE", color = JarvisColors.Muted, fontSize = 11.sp) }
                                    TextButton(
                                        onClick = {
                                            val cm = context.getSystemService(ClipboardManager::class.java)
                                            cm?.setPrimaryClip(ClipData.newPlainText("JARVIS Output", answer))
                                            routeStatus = "COPIED TO CLIPBOARD"
                                        }
                                    ) { Text("COPY", color = JarvisColors.Muted, fontSize = 11.sp) }
                                }
                            }

                            // Command Deck Input
                            HudCard {
                                SectionHeader(title = "COMMAND INTERFACE", badge = voiceStatus, badgeColor = JarvisColors.Muted)
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    QuickChip(
                                        text = if (settings.autoSpeakResponses) "🔊 AUTO-SPEAK: ON" else "🔇 AUTO-SPEAK: OFF",
                                        active = settings.autoSpeakResponses,
                                        accent = JarvisColors.Emerald,
                                        onClick = {
                                            val updated = settings.copy(autoSpeakResponses = !settings.autoSpeakResponses)
                                            ProviderConfigStore.save(context, updated)
                                            settings = updated
                                            if (!updated.autoSpeakResponses) speechOutput?.stop()
                                            voiceStatus = if (updated.autoSpeakResponses) "AUTO-SPEAK ENABLED" else "AUTO-SPEAK MUTED"
                                        }
                                    )
                                    QuickChip(
                                        text = "🗣 VOICE",
                                        active = settings.selectedVoiceName.isNotBlank(),
                                        accent = JarvisColors.Cyan,
                                        onClick = { showVoicePicker = true }
                                    )
                                    QuickChip(
                                        text = if (settings.plainLanguageOnly) "PLAIN REPLY: ON" else "PLAIN REPLY: OFF",
                                        active = settings.plainLanguageOnly,
                                        accent = JarvisColors.Emerald,
                                        onClick = {
                                            val updated = settings.copy(plainLanguageOnly = !settings.plainLanguageOnly)
                                            ProviderConfigStore.save(context, updated)
                                            settings = updated
                                            voiceStatus = if (updated.plainLanguageOnly) "NO-CODE PLAIN MODE" else "RAW REPLIES ALLOWED"
                                        }
                                    )
                                }
                                OutlinedTextField(
                                    value = prompt,
                                    onValueChange = { prompt = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Type a message — JARVIS replies & speaks live") },
                                    placeholder = { Text("e.g. Open YouTube · Read screen · Explain quantum dots") },
                                    minLines = 2,
                                    colors = fieldColors
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = {
                                            speechOutput?.stop()
                                            toggleListening()
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (listening) JarvisColors.Crimson else JarvisColors.PanelElevated,
                                            contentColor = if (listening) Color.White else JarvisColors.Cyan
                                        ),
                                        border = BorderStroke(1.dp, if (listening) JarvisColors.Crimson else JarvisColors.BorderGlow)
                                    ) { Text(if (listening) "STOP MIC" else "🎙 TALK", fontWeight = FontWeight.Bold) }

                                    Button(
                                        onClick = { submitQuery() },
                                        enabled = prompt.isNotBlank() && !busy,
                                        modifier = Modifier.weight(1.4f),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = JarvisColors.Cyan,
                                            contentColor = JarvisColors.Bg
                                        )
                                    ) { Text(if (busy) "STREAMING…" else "SEND →", fontWeight = FontWeight.ExtraBold) }
                                }
                            }
                        }

                        HudTab.AGENT -> {
                            val a11yOk = capabilities.accessibilityEnabled && capabilities.accessibilityConnected
                            HudCard(borderColor = if (agentState.running) JarvisColors.Emerald else JarvisColors.Border) {
                                SectionHeader(
                                    title = "FREEFALL / SKYDIVE SCREEN AGENT",
                                    badge = if (agentState.running) "RUNNING" else if (a11yOk) "READY" else "SETUP NEEDED",
                                    badgeColor = if (agentState.running || a11yOk) JarvisColors.Emerald else JarvisColors.Amber
                                )
                                Text(
                                    "Observes non-password visible UI labels only when you start a task. Target reticles appear when the Overlay Pill is active. Risky actions (send, delete, pay, passwords) pause for your approval.",
                                    color = JarvisColors.Muted,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp
                                )

                                // Mode Selector
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    listOf(Mode.DRY_RUN, Mode.GUIDE, Mode.ACT).forEach { mode ->
                                        val isActive = selectedMode == mode
                                        val accent = when (mode) {
                                            Mode.DRY_RUN -> JarvisColors.Cyan
                                            Mode.GUIDE -> Color(0xFFC8A6FF)
                                            Mode.ACT -> JarvisColors.Emerald
                                        }
                                        Surface(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { selectedMode = mode },
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isActive) accent.copy(alpha = 0.18f) else JarvisColors.Bg,
                                            border = BorderStroke(1.dp, if (isActive) accent else JarvisColors.Border)
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                Text(
                                                    mode.title.uppercase(),
                                                    color = if (isActive) accent else JarvisColors.Text,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                                Text(
                                                    when (mode) {
                                                        Mode.DRY_RUN -> "Preview only"
                                                        Mode.GUIDE -> "Explain + point"
                                                        Mode.ACT -> "Safe execute"
                                                    },
                                                    color = JarvisColors.Muted,
                                                    fontSize = 9.sp
                                                )
                                            }
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = prompt,
                                    onValueChange = { prompt = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Screen task instruction") },
                                    placeholder = { Text("e.g. Open Settings and find Battery") },
                                    minLines = 2,
                                    colors = fieldColors
                                )

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = {
                                            val task = prompt.trim()
                                            when {
                                                !a11yOk -> {
                                                    answer = "Enable JARVIS Screen Automation in the Setup tab first."
                                                    activeTab = HudTab.SETUP
                                                }
                                                task.isBlank() -> {
                                                    JarvisRuntime.recordAgentStep(AgentStepKind.ERROR, "Enter a task instruction first.")
                                                }
                                                else -> {
                                                    val started = JarvisActionAgent.start(context, task, selectedMode)
                                                    if (!started) {
                                                        JarvisRuntime.recordAgentStep(
                                                            AgentStepKind.ERROR,
                                                            "Could not start agent. Check Gemini API key and ensure no other task is running."
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        enabled = !agentState.running,
                                        modifier = Modifier.weight(1.4f),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = JarvisColors.Cyan,
                                            contentColor = JarvisColors.Bg
                                        )
                                    ) { Text("RUN ${selectedMode.title.uppercase()}", fontWeight = FontWeight.Bold) }

                                    Button(
                                        onClick = { JarvisActionAgent.stop() },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF7A2635),
                                            contentColor = Color.White
                                        )
                                    ) { Text("■ STOP", fontWeight = FontWeight.Bold) }
                                }

                                // Sample task chips
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        "Read screen",
                                        "Open Settings and find Display",
                                        "Scroll down",
                                        "Open Wi-Fi settings"
                                    ).forEach { sample ->
                                        QuickChip(sample) { prompt = sample }
                                    }
                                }
                            }

                            // Quick Device Nav Pad
                            HudCard {
                                SectionHeader(title = "QUICK NAVIGATION PAD")
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    listOf(
                                        "BACK" to AccessibilityService.GLOBAL_ACTION_BACK,
                                        "HOME" to AccessibilityService.GLOBAL_ACTION_HOME,
                                        "RECENTS" to AccessibilityService.GLOBAL_ACTION_RECENTS,
                                        "NOTIFY" to AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
                                        "QUICK" to AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                                    ).forEach { (label, action) ->
                                        OutlinedButton(
                                            onClick = {
                                                val ok = JarvisAccessibilityService.perform(action)
                                                JarvisRuntime.recordAgentStep(
                                                    if (ok) AgentStepKind.EXEC else AgentStepKind.BLOCKED,
                                                    if (ok) "Sent $label action" else "Accessibility service not active"
                                                )
                                            },
                                            enabled = a11yOk,
                                            modifier = Modifier.weight(1f),
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp, horizontal = 2.dp),
                                            border = BorderStroke(1.dp, if (a11yOk) JarvisColors.BorderGlow else JarvisColors.Border)
                                        ) {
                                            Text(label, fontSize = 9.sp, color = if (a11yOk) JarvisColors.Cyan else JarvisColors.Muted, maxLines = 1)
                                        }
                                    }
                                }
                            }

                            // Live Agent Timeline
                            HudCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SectionHeader(title = "LIVE EXECUTION TIMELINE")
                                }
                                if (agentState.steps.isEmpty()) {
                                    Text(
                                        "No steps recorded yet. Start a Dry Run, Guide, or Safe Act task to stream live steps here.",
                                        color = JarvisColors.Muted,
                                        fontSize = 12.sp
                                    )
                                } else {
                                    agentState.steps.asReversed().forEach { step ->
                                        AgentTimelineRow(step)
                                    }
                                    if (!agentState.running) {
                                        TextButton(onClick = { JarvisRuntime.clearAgentTimeline() }) {
                                            Text("CLEAR TIMELINE", color = JarvisColors.Muted, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }

                        HudTab.LINKS -> {
                            JarvisLinksTab(
                                onStatusMessage = { msg -> routeStatus = msg }
                            )
                        }

                        HudTab.SETUP -> {
                            val progress = capabilities.readinessCount.toFloat() / capabilities.readinessTotal.toFloat()
                            HudCard(borderColor = JarvisColors.BorderGlow) {
                                SectionHeader(
                                    title = "SYSTEM READINESS",
                                    badge = "${capabilities.readinessCount}/${capabilities.readinessTotal} READY",
                                    badgeColor = if (capabilities.readinessCount == capabilities.readinessTotal) JarvisColors.Emerald else JarvisColors.Amber
                                )
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp)),
                                    color = if (progress >= 1f) JarvisColors.Emerald else JarvisColors.Cyan,
                                    trackColor = JarvisColors.Bg
                                )
                                Text(
                                    "Every Android permission below uses official OS consent flows — no silent grants or bypasses.",
                                    color = JarvisColors.Muted,
                                    fontSize = 11.sp
                                )
                            }

                            // Android 13-15 & Samsung One UI Sideload Restricted Settings Help Card!
                            if (!capabilities.accessibilityEnabled) {
                                HudCard(
                                    borderColor = JarvisColors.Amber,
                                    backgroundColor = Color(0xFF191308)
                                ) {
                                    SectionHeader(
                                        title = "RESTRICTED SETTINGS (ONE UI 6–9 / ANDROID 13–17)",
                                        badge = "EXACT ORDER",
                                        badgeColor = JarvisColors.Amber
                                    )
                                    Text(
                                        "Android hides the unlock option until you trigger the block first:\n" +
                                            "1. Tap 1. ACCESSIBILITY below, tap JARVIS, try toggling it ON, and dismiss the “Restricted setting” popup.\n" +
                                            "2. Tap 2. APP INFO:\n" +
                                            "   • Samsung One UI 6/7/8/9: scroll to the BOTTOM row → Allow restricted settings.\n" +
                                            "   • Pixel / Android 13: tap ⋮ (top-right) → Allow restricted settings.\n" +
                                            "3. Still blocked or warned? Open 3. SECURITY & PRIVACY and check Samsung Auto Blocker (One UI 9 also adds AI privacy alerts).\n" +
                                            "4. Return to Accessibility and switch JARVIS ON.",
                                        color = JarvisColors.Text,
                                        fontSize = 11.5.sp,
                                        lineHeight = 17.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(
                                            onClick = { settingsLauncher.launch(PermissionDiagnostics.accessibilityIntent()) },
                                            modifier = Modifier.weight(1f),
                                            border = BorderStroke(1.dp, JarvisColors.Amber)
                                        ) {
                                            Text("1. ACCESSIBILITY", color = JarvisColors.Amber, fontSize = 10.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { settingsLauncher.launch(PermissionDiagnostics.appDetailsIntent(context)) },
                                            modifier = Modifier.weight(1f),
                                            border = BorderStroke(1.dp, JarvisColors.Amber)
                                        ) {
                                            Text("2. APP INFO", color = JarvisColors.Amber, fontSize = 10.sp)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { settingsLauncher.launch(PermissionDiagnostics.securitySettingsIntent()) },
                                        modifier = Modifier.fillMaxWidth(),
                                        border = BorderStroke(1.dp, JarvisColors.BorderGlow)
                                    ) {
                                        Text("3. SECURITY & PRIVACY (SAMSUNG AUTO BLOCKER)", color = JarvisColors.Cyan, fontSize = 10.sp)
                                    }
                                }
                            }

                            CapabilityRow(
                                title = "Gemini API Keys",
                                detail = "${capabilities.enabledKeyCount} enabled / ${capabilities.totalKeyCount} stored (AES-256-GCM)",
                                ok = capabilities.enabledKeyCount > 0,
                                buttonLabel = "CONFIGURE"
                            ) { showSettings = true }

                            CapabilityRow(
                                title = "Microphone (Voice & Wake Word)",
                                detail = if (capabilities.micGranted) "Granted for push-to-talk and Hey JARVIS" else "Required for voice input",
                                ok = capabilities.micGranted,
                                buttonLabel = if (capabilities.micGranted) "GRANTED" else "ALLOW"
                            ) {
                                if (!capabilities.micGranted) micPermission.launch(Manifest.permission.RECORD_AUDIO)
                            }

                            CapabilityRow(
                                title = "Notifications (Android 13+)",
                                detail = if (capabilities.notificationsGranted) "Shows wake-word STOP & OPEN APP shortcuts" else "Enable so Android shows foreground controls",
                                ok = capabilities.notificationsGranted,
                                buttonLabel = if (capabilities.notificationsGranted) "SETTINGS" else "ALLOW"
                            ) {
                                if (!capabilities.notificationsGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    settingsLauncher.launch(PermissionDiagnostics.notificationSettingsIntent(context))
                                }
                            }

                            CapabilityRow(
                                title = "Accessibility (Screen Automation)",
                                detail = when {
                                    capabilities.accessibilityEnabled && capabilities.accessibilityConnected -> "Enabled & actively connected"
                                    capabilities.accessibilityEnabled -> "Enabled in Settings — waiting for service bind"
                                    else -> "Required for Read Screen, Guide, Act & Nav buttons"
                                },
                                ok = capabilities.accessibilityEnabled && capabilities.accessibilityConnected,
                                buttonLabel = if (capabilities.accessibilityEnabled) "REVIEW" else "ENABLE"
                            ) { settingsLauncher.launch(PermissionDiagnostics.accessibilityIntent()) }

                            CapabilityRow(
                                title = "Draw Over Other Apps (Overlay Pill)",
                                detail = if (capabilities.overlayGranted) {
                                    if (overlayRunning) "Floating pill & reticles are active" else "Granted — toggle from HUD or below"
                                } else "Unlocks Freefall-style floating pill & target boxes",
                                ok = capabilities.overlayGranted,
                                buttonLabel = when {
                                    overlayRunning -> "STOP PILL"
                                    capabilities.overlayGranted -> "START PILL"
                                    else -> "GRANT"
                                }
                            ) { toggleOverlay() }

                            CapabilityRow(
                                title = "Battery Optimization (Optional)",
                                detail = if (capabilities.batteryUnrestricted) "Unrestricted — reliable background wake word" else "May kill Hey JARVIS on Samsung One UI",
                                ok = capabilities.batteryUnrestricted,
                                buttonLabel = if (capabilities.batteryUnrestricted) "OK" else "OPEN"
                            ) { settingsLauncher.launch(PermissionDiagnostics.batteryOptimizationListIntent()) }

                            CapabilityRow(
                                title = "Speech Recognition & TTS",
                                detail = "STT: ${if (capabilities.speechAvailable) "Available" else "Missing"} • TTS: ${if (ttsReady) "Ready" else "Unavailable"}",
                                ok = capabilities.speechAvailable && ttsReady,
                                buttonLabel = "REFRESH"
                            ) { refreshCapabilities() }

                            CapabilityRow(
                                title = "Internet Connectivity",
                                detail = if (capabilities.networkOnline) "Validated network available for Gemini" else "No internet — local shell still works",
                                ok = capabilities.networkOnline,
                                buttonLabel = "RECHECK"
                            ) { refreshCapabilities() }

                            CapabilityRow(
                                title = "RAM & Android 17 Memory Guard",
                                detail = buildString {
                                    append("${capabilities.freeRamMb} MB free / ${capabilities.totalRamMb} MB total")
                                    if (capabilities.lowMemoryPressure) append(" • Low-RAM Guard ON (WebView waived)")
                                    capabilities.lastExitSummary?.let { append(" • $it") }
                                },
                                ok = !capabilities.lowMemoryPressure,
                                buttonLabel = "TRIM NOW"
                            ) {
                                JarvisRuntime.trimMemory(aggressive = true)
                                refreshCapabilities()
                            }

                            val notifListenerOn = JarvisNotificationListener.isEnabled(context)
                            CapabilityRow(
                                title = "Notification Reader (Background Check)",
                                detail = if (notifListenerOn) {
                                    "Enabled • ${JarvisNotificationListener.count()} cached in volatile RAM"
                                } else "Optional — check Gemini/ChatGPT/WhatsApp updates without opening apps",
                                ok = notifListenerOn,
                                buttonLabel = if (notifListenerOn) "MANAGE" else "ENABLE"
                            ) {
                                runCatching {
                                    settingsLauncher.launch(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        }

                        HudTab.MEMORY -> {
                            HudCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SectionHeader(
                                        title = "ENCRYPTED MEMORY",
                                        badge = "${history.size}/40 TURNS",
                                        badgeColor = JarvisColors.Cyan
                                    )
                                }
                                OutlinedTextField(
                                    value = memoryQuery,
                                    onValueChange = { memoryQuery = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Search saved conversation") },
                                    singleLine = true,
                                    colors = fieldColors
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "Stored locally with Android Keystore AES-256-GCM",
                                        color = JarvisColors.Muted,
                                        fontSize = 10.sp
                                    )
                                    TextButton(
                                        onClick = { showClearConfirm = true },
                                        enabled = history.isNotEmpty()
                                    ) {
                                        Text("CLEAR ALL", color = JarvisColors.Crimson, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            val filtered = if (memoryQuery.isBlank()) history
                            else history.filter { it.text.contains(memoryQuery, ignoreCase = true) }

                            if (filtered.isEmpty()) {
                                HudCard {
                                    Text(
                                        if (history.isEmpty()) "No saved conversation yet. Ask JARVIS anything on the HUD tab."
                                        else "No messages match “$memoryQuery”.",
                                        color = JarvisColors.Muted,
                                        fontSize = 12.sp
                                    )
                                }
                            } else {
                                filtered.asReversed().forEach { turn ->
                                    val isUser = turn.role == "user"
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(
                                                topStart = 16.dp,
                                                topEnd = 16.dp,
                                                bottomStart = if (isUser) 16.dp else 4.dp,
                                                bottomEnd = if (isUser) 4.dp else 16.dp
                                            ),
                                            color = if (isUser) JarvisColors.CyanSoft else JarvisColors.PanelElevated,
                                            border = BorderStroke(
                                                1.dp,
                                                if (isUser) JarvisColors.BorderGlow else JarvisColors.Border
                                            ),
                                            modifier = Modifier.fillMaxWidth(0.90f)
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(
                                                        if (isUser) "YOU" else "JARVIS",
                                                        color = if (isUser) JarvisColors.Cyan else JarvisColors.Emerald,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = FontFamily.Monospace
                                                    )
                                                    if (!isUser && ttsReady) {
                                                        Text(
                                                            "🔊",
                                                            fontSize = 11.sp,
                                                            modifier = Modifier.clickable {
                                                                speechOutput?.speak(turn.text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-mem")
                                                            }
                                                        )
                                                    }
                                                }
                                                Text(
                                                    turn.text,
                                                    color = JarvisColors.Text,
                                                    fontSize = 13.sp,
                                                    lineHeight = 18.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                }

                // Bottom Sci-Fi Navigation Dock
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(JarvisColors.BgDeep)
                        .border(1.dp, JarvisColors.Border)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    HudTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) JarvisColors.Cyan.copy(alpha = 0.14f) else Color.Transparent)
                                .clickable { activeTab = tab }
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = tab.icon,
                                color = if (selected) JarvisColors.Cyan else JarvisColors.Muted,
                                fontSize = 15.sp
                            )
                            Text(
                                text = tab.label,
                                color = if (selected) JarvisColors.Cyan else JarvisColors.Muted,
                                fontSize = 9.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                letterSpacing = 1.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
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
                selectedMode = Mode.of(updated.defaultAgentMode)
                applyTtsVoiceSettings(speechOutput, updated)
                showSettings = false
                refreshCapabilities()
                routeStatus = "SETTINGS ENCRYPTED & SAVED"
            }
        )
    }

    if (showVoicePicker) {
        VoicePickerDialog(
            tts = speechOutput,
            initial = settings,
            onDismiss = { showVoicePicker = false },
            onSave = { voiceName, rate, pitch, plainOnly ->
                val updated = settings.copy(
                    selectedVoiceName = voiceName,
                    speechRate = rate,
                    speechPitch = pitch,
                    plainLanguageOnly = plainOnly
                )
                ProviderConfigStore.save(context, updated)
                settings = updated
                applyTtsVoiceSettings(speechOutput, updated)
                showVoicePicker = false
                voiceStatus = "VOICE UPDATED"
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = JarvisColors.Panel,
            title = { Text("Clear local memory?", color = JarvisColors.Text) },
            text = { Text("This permanently deletes all ${history.size} encrypted messages stored on this device.", color = JarvisColors.Muted) },
            confirmButton = {
                TextButton(onClick = {
                    ConversationHistoryStore.clear(context)
                    history = emptyList()
                    showClearConfirm = false
                    routeStatus = "MEMORY CLEARED"
                }) { Text("DELETE", color = JarvisColors.Crimson, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("CANCEL", color = JarvisColors.Muted)
                }
            }
        )
    }
}

@Composable
private fun CapabilityRow(
    title: String,
    detail: String,
    ok: Boolean,
    buttonLabel: String,
    onAction: () -> Unit
) {
    HudCard(borderColor = if (ok) JarvisColors.Emerald.copy(alpha = 0.4f) else JarvisColors.Border) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (ok) JarvisColors.Emerald else JarvisColors.Amber)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = JarvisColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(detail, color = JarvisColors.Muted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = onAction,
                border = BorderStroke(1.dp, if (ok) JarvisColors.Emerald.copy(alpha = 0.5f) else JarvisColors.Cyan)
            ) {
                Text(
                    buttonLabel,
                    color = if (ok) JarvisColors.Emerald else JarvisColors.Cyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/** Removes fenced/unclosed code blocks, HTML/XML tags, JSON objects, and markdown symbols for plain readable replies. */
internal fun cleanForReadableDisplay(raw: String): String = raw
    .replace(Regex("```[\\s\\S]*?```"), " ")
    .replace(Regex("```[\\s\\S]*$"), " ")
    .replace(Regex("<[^>]{1,120}>"), " ")
    .replace(Regex("\\{\\s*\"[^\"]+\"\\s*:[\\s\\S]*?\\}"), " ")
    .replace(Regex("[*_`#~]+"), "")
    .replace(Regex("^[ \\t]*[-•]\\s+", RegexOption.MULTILINE), "• ")
    .replace(Regex("[ \\t]{2,}"), " ")
    .replace(Regex("\\n{3,}"), "\n\n")
    .trim()

/** Strips markdown, code blocks, tags, JSON, and URLs so Android TextToSpeech speaks clean natural sentences. */
internal fun cleanForSpeech(raw: String): String = raw
    .replace(Regex("```[\\s\\S]*?```"), " ")
    .replace(Regex("```[\\s\\S]*$"), " ")
    .replace(Regex("<[^>]{1,120}>"), " ")
    .replace(Regex("\\{\\s*\"[^\"]+\"\\s*:[\\s\\S]*?\\}"), " ")
    .replace(Regex("https?://\\S+"), "link")
    .replace(Regex("[*_`#~]+"), "")
    .replace(Regex("^\\s*[-•]\\s+", RegexOption.MULTILINE), "")
    .replace(Regex("\\s+"), " ")
    .trim()

/**
 * Low-latency realtime speech chunker:
 * - First chunk emits after just 3 completed words (or any clause break) for fast first-word audio.
 * - Subsequent chunks emit every 5 completed words or on punctuation/newline breaks.
 */
internal fun drainRealtimeSpeechChunks(
    buffer: StringBuilder,
    isFirstChunk: Boolean
): List<String> {
    val ready = mutableListOf<String>()
    var first = isFirstChunk
    while (true) {
        val buffered = buffer.toString()
        if (buffered.isBlank()) break
        val breakMatch = Regex("[.,!?;:\\n]+").find(buffered)
        if (breakMatch != null && breakMatch.range.last < buffered.lastIndex) {
            val end = breakMatch.range.last + 1
            val piece = cleanForSpeech(buffered.substring(0, end))
            buffer.delete(0, end)
            if (piece.isNotBlank()) {
                ready += piece
                first = false
            }
            continue
        }
        val minWords = if (first) 3 else 5
        val words = Regex("\\S+").findAll(buffered).toList()
        if (words.size >= minWords) {
            val end = words[minWords - 1].range.last
            if (end < buffered.lastIndex && buffered[end + 1].isWhitespace()) {
                val piece = cleanForSpeech(buffered.substring(0, end + 1))
                var nextStart = end + 1
                while (nextStart < buffered.length && buffered[nextStart].isWhitespace()) nextStart++
                buffer.delete(0, nextStart)
                if (piece.isNotBlank()) {
                    ready += piece
                    first = false
                }
                continue
            }
        }
        break
    }
    return ready
}
