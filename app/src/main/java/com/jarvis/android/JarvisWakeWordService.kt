package com.jarvis.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Locale

/** Explicitly enabled foreground microphone service for the "Hey JARVIS" wake phrase. */
class JarvisWakeWordService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var armedForCommand = false
    private var restarting = false
    private var stopped = false
    private var consecutiveErrors = 0

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_START) {
            // Re-verify RECORD_AUDIO before starting foreground microphone service (Android 14+ throws SecurityException otherwise).
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                JarvisRuntime.setWakeWordState(false, "MIC PERMISSION MISSING")
                stopSelf()
                return START_NOT_STICKY
            }
            stopped = false
            consecutiveErrors = 0
            val started = runCatching { startAsForeground() }.isSuccess
            if (!started) {
                JarvisRuntime.setWakeWordState(false, "BLOCKED BY ANDROID")
                stopSelf()
                return START_NOT_STICKY
            }
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                updateNotification("Speech recognition unavailable on this device")
                JarvisRuntime.setWakeWordState(false, "SPEECH ENGINE UNAVAILABLE")
                stopSelf()
            } else {
                if (recognizer == null) {
                    recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                        setRecognitionListener(listener)
                    }
                }
                JarvisRuntime.setWakeWordState(true, "LISTENING FOR HEY JARVIS")
                startRecognition()
            }
        }
        return START_NOT_STICKY
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onError(error: Int) {
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                JarvisRuntime.setWakeWordState(false, "MIC PERMISSION REVOKED")
                stopSelf()
                return
            }
            consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(6)
            val delay = when (error) {
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1800L
                SpeechRecognizer.ERROR_AUDIO -> 2000L
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> 2500L
                else -> (900L + consecutiveErrors * 350L).coerceAtMost(3500L)
            }
            scheduleRestart(delay)
        }

        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
        override fun onResults(results: Bundle?) {
            consecutiveErrors = 0
            val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty().trim()
            processPhrase(phrase)
            scheduleRestart(550L)
        }
    }

    private fun processPhrase(phrase: String) {
        if (phrase.isBlank()) return
        val normalized = phrase.lowercase(Locale.ROOT)
        if (!armedForCommand) {
            val wake = WAKE_PATTERN.find(normalized)
            if (wake != null) {
                val rawCommand = phrase.substring((wake.range.last + 1).coerceAtMost(phrase.length))
                val command = JarvisAppCommandRouter.stripTrailingPunctuation(rawCommand)
                if (command.isNotBlank()) {
                    val result = sendCommand(command)
                    showVoiceCommandNotification(command, result.message, result.launched)
                } else {
                    armedForCommand = true
                    JarvisRuntime.setWakeWordState(true, "HEARD WAKE WORD • SPEAK COMMAND")
                    updateNotification("Wake word heard • listening for your command")
                }
            }
        } else {
            armedForCommand = false
            val command = JarvisAppCommandRouter.stripTrailingPunctuation(phrase)
            val result = sendCommand(command)
            showVoiceCommandNotification(command, result.message, result.launched)
        }
    }

    private fun stopPendingIntent(): PendingIntent = PendingIntent.getService(
        this,
        6806,
        Intent(this, JarvisWakeWordService::class.java).apply { action = ACTION_STOP },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun openAppPendingIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        6804,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun startAsForeground() {
        isRunning = true
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS wake word active")
            .setContentText("Say “Hey JARVIS”, then speak a command.")
            .setContentIntent(openAppPendingIntent())
            .addAction(android.R.drawable.ic_media_pause, "STOP", stopPendingIntent())
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "JARVIS wake word", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Visible microphone notification while wake-word listening is enabled." }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun updateNotification(message: String) {
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS wake word active")
            .setContentText(message)
            .setContentIntent(openAppPendingIntent())
            .addAction(android.R.drawable.ic_media_pause, "STOP", stopPendingIntent())
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notif)
    }

    private fun sendCommand(command: String): JarvisCommandResult {
        val result = JarvisAppCommandRouter.execute(this, command)
        JarvisRuntime.setWakeWordState(true, if (result.launched) "EXECUTED: $command" else "HEARD: $command")
        sendBroadcast(
            Intent(ACTION_COMMAND).setPackage(packageName)
                .putExtra(EXTRA_COMMAND, command)
                .putExtra(EXTRA_MESSAGE, result.message)
                .putExtra(EXTRA_STATUS, result.status)
                .putExtra(EXTRA_LAUNCHED, result.launched)
        )
        return result
    }

    private fun showVoiceCommandNotification(command: String, outcome: String, launched: Boolean) {
        val appName = JarvisAppCommandRouter.extractAppTarget(command)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS heard: $command")
            .setContentText(outcome)
            .setContentIntent(openAppPendingIntent())
            .addAction(android.R.drawable.ic_media_pause, "STOP", stopPendingIntent())
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        if (appName.isNotBlank() && !launched) {
            val match = JarvisAppCommandRouter.findLaunchableApp(this, appName)
            val launchIntent = match?.let { packageManager.getLaunchIntentForPackage(it.activityInfo.packageName) }
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (launchIntent != null) {
                val pending = PendingIntent.getActivity(
                    this, 6805, launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.setContentText("Tap OPEN APP to launch ${match.loadLabel(packageManager)}.")
                    .addAction(android.R.drawable.ic_menu_view, "OPEN APP", pending)
            }
        }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder.build())
    }

    private fun startRecognition() {
        if (stopped || restarting || recognizer == null) return
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { recognizer?.startListening(request) }
            .onFailure { scheduleRestart(1500L) }
    }

    private fun scheduleRestart(delay: Long) {
        if (stopped || restarting) return
        restarting = true
        handler.postDelayed({
            restarting = false
            startRecognition()
        }, delay)
    }

    override fun onDestroy() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        isRunning = false
        JarvisRuntime.setWakeWordState(false, "STANDBY")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile var isRunning: Boolean = false
            private set
        const val ACTION_START = "com.jarvis.android.START_WAKE_WORD"
        const val ACTION_COMMAND = "com.jarvis.android.WAKE_COMMAND"
        const val ACTION_STOP = "com.jarvis.android.STOP_WAKE_WORD"
        const val EXTRA_COMMAND = "wake_command"
        const val EXTRA_MESSAGE = "wake_message"
        const val EXTRA_STATUS = "wake_status"
        const val EXTRA_LAUNCHED = "wake_launched"
        private const val CHANNEL_ID = "jarvis_wake_word"
        private const val NOTIFICATION_ID = 6804
        private val WAKE_PATTERN = Regex("\\b(?:hey|ok|okay)\\s+jarvis\\b")
    }
}
