package com.gravityassist.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gravityassist.app.GravityAssistApp
import com.gravityassist.app.data.AssistantSettings
import com.gravityassist.app.data.ToolExecutionBadge
import com.gravityassist.app.live.AssistScreenBridge
import com.gravityassist.app.live.GeminiLiveCallbacks
import com.gravityassist.app.live.GeminiLiveClient
import com.gravityassist.app.live.LiveAudioEngine
import com.gravityassist.app.live.LiveConnectionState
import com.gravityassist.app.live.ScreenCaptureService
import com.gravityassist.app.tools.PhoneToolExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LiveOverlayUiState(
    val connectionState: LiveConnectionState = LiveConnectionState.DISCONNECTED,
    val statusLabel: String = "Ready",
    val isMuted: Boolean = false,
    val inputLevel: Float = 0f,
    val outputLevel: Float = 0f,
    val userTranscript: String = "",
    val assistantTranscript: String = "",
    val hasInitialScreen: Boolean = false,
    val isLiveScreenStreaming: Boolean = false,
    val toolBadges: List<ToolExecutionBadge> = emptyList(),
    val errorMessage: String? = null
)

class LiveAssistantViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val settingsStore = (application as GravityAssistApp).settingsStore
    val settings: StateFlow<AssistantSettings> = settingsStore.settings

    private val audioEngine = LiveAudioEngine(appContext)
    private val liveClient = GeminiLiveClient(
        toolExecutor = PhoneToolExecutor(appContext),
        scope = viewModelScope
    )

    private val _uiState = MutableStateFlow(LiveOverlayUiState())
    val uiState: StateFlow<LiveOverlayUiState> = _uiState.asStateFlow()

    private var sentInitialScreenshotHash: Int = 0
    private var pendingInitialUtterance: String? = null

    init {
        viewModelScope.launch {
            AssistScreenBridge.isLiveScreenSharing.collect { active ->
                _uiState.update { it.copy(isLiveScreenStreaming = active) }
            }
        }
        viewModelScope.launch {
            AssistScreenBridge.initialScreenshot.collect { bmp ->
                _uiState.update { it.copy(hasInitialScreen = bmp != null) }
                if (bmp != null && _uiState.value.connectionState == LiveConnectionState.CONNECTED) {
                    sendInitialScreenshotIfNeeded()
                }
            }
        }
        AssistScreenBridge.setLiveFrameListener { jpeg ->
            liveClient.sendScreenFrame(jpeg)
        }
    }

    fun startLiveSession(initialUtterance: String? = null) {
        val currentSettings = settings.value
        if (currentSettings.apiKey.isBlank()) {
            _uiState.update {
                it.copy(
                    connectionState = LiveConnectionState.ERROR,
                    statusLabel = "API key required",
                    errorMessage = "Open Jarvis Settings to add your Gemini API key first."
                )
            }
            return
        }

        if (!initialUtterance.isNullOrBlank()) {
            pendingInitialUtterance = initialUtterance.trim()
        }

        if (_uiState.value.connectionState == LiveConnectionState.CONNECTING ||
            _uiState.value.connectionState == LiveConnectionState.CONNECTED
        ) {
            return
        }

        com.gravityassist.app.voice.JarvisWakeWordService.pauseForLiveSession(appContext)

        _uiState.update {
            it.copy(
                connectionState = LiveConnectionState.CONNECTING,
                statusLabel = "Connecting to Jarvis Live...",
                errorMessage = null,
                userTranscript = pendingInitialUtterance.orEmpty(),
                assistantTranscript = ""
            )
        }

        liveClient.connect(
            apiKey = currentSettings.apiKey,
            voiceName = currentSettings.liveVoiceName,
            customInstructions = currentSettings.customInstructions,
            callbacks = object : GeminiLiveCallbacks {
                override fun onStateChanged(state: LiveConnectionState, detail: String) {
                    _uiState.update {
                        it.copy(
                            connectionState = state,
                            statusLabel = detail.ifBlank { state.name }
                        )
                    }
                    if (state == LiveConnectionState.CONNECTED) {
                        startFullDuplexAudio()
                        sendInitialScreenshotIfNeeded()
                        pendingInitialUtterance?.let { spoken ->
                            pendingInitialUtterance = null
                            liveClient.sendText(spoken)
                        }
                    } else if (state == LiveConnectionState.DISCONNECTED || state == LiveConnectionState.ERROR) {
                        audioEngine.stop()
                    }
                }

                override fun onAudioOutput(pcm24k: ByteArray) {
                    audioEngine.enqueueOutputPcm(pcm24k)
                }

                override fun onInterrupted() {
                    audioEngine.interruptPlayback()
                    _uiState.update { it.copy(outputLevel = 0f) }
                }

                override fun onUserTranscript(delta: String) {
                    _uiState.update { state ->
                        val next = (state.userTranscript + delta).takeLast(240)
                        state.copy(userTranscript = next)
                    }
                }

                override fun onAssistantTranscript(delta: String) {
                    _uiState.update { state ->
                        val next = (state.assistantTranscript + delta).takeLast(320)
                        state.copy(assistantTranscript = next)
                    }
                }

                override fun onTurnComplete() {
                    _uiState.update { it.copy(userTranscript = "") }
                }

                override fun onToolExecuted(badge: ToolExecutionBadge) {
                    _uiState.update { state ->
                        state.copy(toolBadges = (state.toolBadges + badge).takeLast(4))
                    }
                }

                override fun onError(message: String) {
                    _uiState.update {
                        it.copy(
                            connectionState = LiveConnectionState.ERROR,
                            errorMessage = message,
                            statusLabel = "Connection error"
                        )
                    }
                }
            }
        )
    }

    private fun startFullDuplexAudio() {
        val started = audioEngine.start(
            scope = viewModelScope,
            onPcmChunk = { pcm -> liveClient.sendAudioChunk(pcm) },
            onInputLevel = { lvl -> _uiState.update { it.copy(inputLevel = lvl) } },
            onOutputLevel = { lvl -> _uiState.update { it.copy(outputLevel = lvl) } },
            onError = { err ->
                _uiState.update { it.copy(errorMessage = err) }
            }
        )
        if (!started) {
            liveClient.disconnect()
            _uiState.update {
                it.copy(
                    connectionState = LiveConnectionState.ERROR,
                    statusLabel = "Audio unavailable"
                )
            }
        }
    }

    private fun sendInitialScreenshotIfNeeded() {
        val bmp = AssistScreenBridge.initialScreenshot.value ?: return
        val hash = System.identityHashCode(bmp)
        if (hash == sentInitialScreenshotHash) return
        sentInitialScreenshotHash = hash

        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val jpeg = AssistScreenBridge.encodeBitmapToJpeg(bmp)
                liveClient.sendScreenFrame(jpeg)
            }
        }
    }

    fun toggleMute() {
        val next = !_uiState.value.isMuted
        audioEngine.setMuted(next)
        _uiState.update { it.copy(isMuted = next, inputLevel = if (next) 0f else it.inputLevel) }
    }

    fun sendQuickText(text: String) {
        liveClient.sendText(text)
    }

    fun stopLiveSession() {
        AssistScreenBridge.setLiveFrameListener(null)
        audioEngine.stop()
        liveClient.disconnect()
        ScreenCaptureService.stop(appContext)
        AssistScreenBridge.clearInitialScreenshot()
        sentInitialScreenshotHash = 0
        pendingInitialUtterance = null
        com.gravityassist.app.voice.JarvisWakeWordService.resumeAfterLiveSession(appContext)
        _uiState.update {
            it.copy(
                connectionState = LiveConnectionState.DISCONNECTED,
                statusLabel = "Ended",
                inputLevel = 0f,
                outputLevel = 0f
            )
        }
    }

    override fun onCleared() {
        stopLiveSession()
        super.onCleared()
    }
}
