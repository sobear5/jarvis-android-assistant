package com.gravityassist.app.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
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
import com.gravityassist.app.MainActivity
import com.gravityassist.app.ui.AssistantOverlayActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Foreground microphone service that continuously listens for "Hey Jarvis" or "Jarvis, ..."
 * and launches the translucent Gemini 4 Live AssistantOverlayActivity hands-free.
 */
class JarvisWakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    @Volatile
    private var isPausedForLiveSession: Boolean = false

    @Volatile
    private var isDestroyed: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                _isRunning.value = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                isPausedForLiveSession = true
                stopRecognizer()
                return START_STICKY
            }
            ACTION_RESUME -> {
                isPausedForLiveSession = false
                scheduleRestart(400L)
                return START_STICKY
            }
        }

        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundNotification()
        _isRunning.value = true
        isPausedForLiveSession = false
        scheduleRestart(250L)
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Jarvis Hands-Free Wake Word",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Jarvis is listening")
            .setContentText("Say \"Hey Jarvis\" anytime to start a live conversation")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (isDestroyed || isPausedForLiveSession || !_isRunning.value) return
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private val restartRunnable = Runnable {
        if (!isDestroyed && !isPausedForLiveSession && _isRunning.value) {
            startListeningCycle()
        }
    }

    private fun startListeningCycle() {
        runCatching {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return
            stopRecognizer()

            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onPartialResults(partialResults: Bundle?) {
                        val text = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        // Trigger immediately on bare "Hey Jarvis" / "OK Jarvis" in partial stream for low latency
                        if (isBareWakePhrase(text)) {
                            onWakeWordTriggered(initialUtterance = "")
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        val text = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        val match = extractWakeCommand(text)
                        if (match != null) {
                            onWakeWordTriggered(initialUtterance = match)
                        } else {
                            scheduleRestart(300L)
                        }
                    }

                    override fun onError(error: Int) {
                        val backoff = when (error) {
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1_200L
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> 2_500L
                            else -> 500L
                        }
                        scheduleRestart(backoff)
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer?.startListening(intent)
        }.onFailure {
            scheduleRestart(2_000L)
        }
    }

    private fun onWakeWordTriggered(initialUtterance: String) {
        isPausedForLiveSession = true
        stopRecognizer()

        val launch = Intent(this, AssistantOverlayActivity::class.java).apply {
            action = Intent.ACTION_ASSIST
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(AssistantOverlayActivity.EXTRA_AUTO_START_LIVE, true)
            if (initialUtterance.isNotBlank()) {
                putExtra(AssistantOverlayActivity.EXTRA_INITIAL_UTTERANCE, initialUtterance)
            }
        }
        startActivity(launch)
    }

    private fun stopRecognizer() {
        mainHandler.removeCallbacks(restartRunnable)
        runCatching {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    override fun onDestroy() {
        isDestroyed = true
        _isRunning.value = false
        stopRecognizer()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_wake_word"
        private const val NOTIFICATION_ID = 4043

        const val ACTION_START = "com.gravityassist.app.action.WAKE_START"
        const val ACTION_STOP = "com.gravityassist.app.action.WAKE_STOP"
        const val ACTION_PAUSE = "com.gravityassist.app.action.WAKE_PAUSE"
        const val ACTION_RESUME = "com.gravityassist.app.action.WAKE_RESUME"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val BARE_WAKE_REGEX = Regex("^(hey|ok|okay|hi|yo)?\\s*jarvis[.,!?]*$", RegexOption.IGNORE_CASE)
        private val WAKE_COMMAND_REGEX = Regex("^(?:hey|ok|okay|hi|yo)?\\s*jarvis[,:\\s]*(.*)$", RegexOption.IGNORE_CASE)

        fun isBareWakePhrase(transcript: String): Boolean {
            val trimmed = transcript.trim()
            return trimmed.isNotEmpty() && BARE_WAKE_REGEX.matches(trimmed)
        }

        /**
         * Returns the command spoken after "Jarvis" (or empty string if just "Hey Jarvis"),
         * or null if the transcript did not address Jarvis.
         */
        fun extractWakeCommand(transcript: String): String? {
            val trimmed = transcript.trim()
            if (trimmed.isEmpty()) return null
            val match = WAKE_COMMAND_REGEX.find(trimmed) ?: return null
            return match.groupValues[1].trim()
        }

        fun start(context: Context) {
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_START
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }

        fun pauseForLiveSession(context: Context) {
            if (!_isRunning.value) return
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_PAUSE
            }
            runCatching { context.startService(intent) }
        }

        fun resumeAfterLiveSession(context: Context) {
            if (!_isRunning.value) return
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_RESUME
            }
            runCatching { context.startService(intent) }
        }
    }
}
