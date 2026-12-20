package com.jarvis.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import java.util.Locale

/**
 * Explicitly enabled foreground microphone service. Android's selected speech
 * recognition provider performs recognition; this is not a local acoustic model.
 */
class JarvisWakeWordService : Service() {
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var restarting = false
    private var awaitingCommand = false

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, notification("Wake word listener is active"))
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            updateNotification("Speech recognition unavailable on this device")
            stopSelf()
            return
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(listener)
        }
        startRecognition()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: android.os.Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = scheduleRestart(350)
        override fun onError(error: Int) = scheduleRestart(900)
        override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
        override fun onPartialResults(partialResults: android.os.Bundle?) = Unit

        override fun onResults(results: android.os.Bundle?) {
            val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty()
            val normalized = phrase.lowercase(Locale.ROOT)
            val wakeMatch = WAKE_PATTERN.find(normalized)
            val command = when {
                wakeMatch != null -> normalized.substring(wakeMatch.range.last + 1).trim().trim(',', '.', '!', '?')
                awaitingCommand -> normalized.trim().trim(',', '.', '!', '?')
                else -> ""
            }
            if (wakeMatch != null || awaitingCommand) {
                if (command.isBlank()) {
                    awaitingCommand = true
                    updateNotification("Wake word heard — say your command")
                } else {
                    awaitingCommand = false
                    sendBroadcast(
                        Intent(ACTION_COMMAND)
                            .setPackage(packageName)
                            .putExtra(EXTRA_COMMAND, command)
                    )
                    updateNotification("Command heard: $command. Open JARVIS and repeat if it is in the background.")
                }
            }
            scheduleRestart(450)
        }
    }

    private fun startRecognition() {
        if (restarting || recognizer == null) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { recognizer?.startListening(intent) }
            .onFailure { scheduleRestart(1200) }
    }

    private fun scheduleRestart(delay: Long) {
        if (restarting) return
        restarting = true
        handler.postDelayed({
            restarting = false
            startRecognition()
        }, delay)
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
            .setContentText(message)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 6804, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification(message))
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.jarvis.android.START_WAKE_WORD"
        const val ACTION_COMMAND = "com.jarvis.android.WAKE_COMMAND"
        const val ACTION_STOP = "com.jarvis.android.STOP_WAKE_WORD"
        const val EXTRA_COMMAND = "wake_command"
        private const val CHANNEL_ID = "jarvis_wake_word"
        private const val NOTIFICATION_ID = 6804
        private val WAKE_PATTERN = Regex("\\b(?:hey|ok|okay)\\s+jarvis\\b")
    }
}
