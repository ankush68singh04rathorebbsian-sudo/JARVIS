package com.jarvis.android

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
import java.util.Locale

/** Explicitly enabled foreground microphone service for the Hey JARVIS wake phrase. */
class JarvisWakeWordService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var armedForCommand = false
    private var restarting = false
    private var stopped = false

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
            stopped = false
            startAsForeground()
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                updateNotification("Speech recognition unavailable on this device")
                stopSelf()
            } else {
                if (recognizer == null) {
                    recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                        setRecognitionListener(listener)
                    }
                }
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
        override fun onError(error: Int) = scheduleRestart(900L)
        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
        override fun onResults(results: Bundle?) {
            val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty().trim()
            processPhrase(phrase)
            scheduleRestart(450L)
        }
    }

    private fun processPhrase(phrase: String) {
        if (phrase.isBlank()) return
        val normalized = phrase.lowercase(Locale.ROOT)
        if (!armedForCommand) {
            val wake = WAKE_PATTERN.find(normalized)
            if (wake != null) {
                val command = phrase.substring((wake.range.last + 1).coerceAtMost(phrase.length))
                    .trim().trim(',', '.', '!', '?')
                if (command.isNotBlank()) {
                    val result = sendCommand(command)
                    showVoiceCommandNotification(command, result.message)
                } else {
                    armedForCommand = true
                    updateNotification("Wake word heard • listening for your command")
                }
            }
        } else {
            armedForCommand = false
            val result = sendCommand(phrase)
            showVoiceCommandNotification(phrase, result.message)
        }
    }

    private fun startAsForeground() {
        isRunning = true
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS wake word active")
            .setContentText("Say “Hey JARVIS”, then speak a command. Tap to open JARVIS.")
            .setContentIntent(openApp).setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW).build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "JARVIS wake word", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Visible microphone notification while wake-word listening is enabled." }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(message: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS wake word active")
            .setContentText(message).setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE).build()

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message))
    }

    /**
     * Execute the recognized command in the foreground service itself. This is
     * important because the Activity may not be open when the wake phrase is heard.
     */
    private fun sendCommand(command: String): JarvisCommandResult {
        val result = JarvisAppCommandRouter.execute(this, command)
        sendBroadcast(
            Intent(ACTION_COMMAND).setPackage(packageName)
                .putExtra(EXTRA_COMMAND, command)
                .putExtra(EXTRA_MESSAGE, result.message)
                .putExtra(EXTRA_STATUS, result.status)
                .putExtra(EXTRA_LAUNCHED, result.launched)
        )
        return result
    }

    private fun showVoiceCommandNotification(command: String, outcome: String) {
        val normalized = command.lowercase(Locale.ROOT)
        val appName = when {
            normalized.startsWith("open ") -> command.substringAfter("open ").trim()
            normalized.startsWith("launch ") -> command.substringAfter("launch ").trim()
            normalized.startsWith("start ") -> command.substringAfter("start ").trim()
            else -> ""
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS heard: $command")
            .setContentText(outcome)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 6804, Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        if (appName.isNotBlank() && !outcome.startsWith("Opening ")) {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val matches = packageManager.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
            val match = matches.firstOrNull { it.loadLabel(packageManager).toString().equals(appName, true) }
                ?: matches.firstOrNull { it.loadLabel(packageManager).toString().contains(appName, true) }
            val launchIntent = match?.let { packageManager.getLaunchIntentForPackage(it.activityInfo.packageName) }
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
            .onFailure { scheduleRestart(1200L) }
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
