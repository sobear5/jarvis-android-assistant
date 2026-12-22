package com.gravityassist.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gravityassist.app.GravityAssistApp
import com.gravityassist.app.ai.AssistantOrchestrator
import com.gravityassist.app.ai.GeminiInteractionsClient
import com.gravityassist.app.data.AssistantBackendMode
import com.gravityassist.app.data.AssistantSettings
import com.gravityassist.app.data.ChatMessage
import com.gravityassist.app.data.MessageRole
import com.gravityassist.app.tools.PhoneToolExecutor
import com.gravityassist.app.voice.VoiceController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AssistantUiState(
    val messages: List<ChatMessage> = emptyList(),
    val inputText: String = "",
    val isListening: Boolean = false,
    val partialTranscript: String = "",
    val voiceRms: Float = 0f,
    val isProcessing: Boolean = false,
    val statusText: String = "",
    val isSpeaking: Boolean = false,
    val voiceHint: String? = null,
    val showSettings: Boolean = false
)

class AssistantViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsStore = (application as GravityAssistApp).settingsStore
    val settings: StateFlow<AssistantSettings> = settingsStore.settings

    private val orchestrator = AssistantOrchestrator(
        client = GeminiInteractionsClient(),
        toolExecutor = PhoneToolExecutor(application.applicationContext)
    )

    private val _uiState = MutableStateFlow(AssistantUiState())
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

    private val voiceController = VoiceController(
        context = application.applicationContext,
        onListeningChanged = { listening ->
            _uiState.update { it.copy(isListening = listening, voiceHint = if (listening) null else it.voiceHint) }
        },
        onPartialTranscript = { partial ->
            _uiState.update { it.copy(partialTranscript = partial) }
        },
        onFinalTranscript = { finalText ->
            _uiState.update { it.copy(partialTranscript = "") }
            sendMessage(finalText)
        },
        onRmsChanged = { rms ->
            _uiState.update { it.copy(voiceRms = rms) }
        },
        onVoiceError = { err ->
            _uiState.update { it.copy(voiceHint = err, partialTranscript = "") }
        },
        onSpeakingChanged = { speaking ->
            _uiState.update { it.copy(isSpeaking = speaking) }
        }
    )

    fun onInputChanged(value: String) {
        _uiState.update { it.copy(inputText = value) }
    }

    fun toggleSettings(open: Boolean) {
        _uiState.update { it.copy(showSettings = open) }
    }

    fun updateSettings(transform: (AssistantSettings) -> AssistantSettings) {
        val previousMode = settings.value.backendMode
        settingsStore.update(transform)
        if (settings.value.backendMode != previousMode) {
            orchestrator.resetSession()
        }
    }

    fun cycleBackendMode() {
        val modes = AssistantBackendMode.entries
        val nextIndex = (modes.indexOf(settings.value.backendMode) + 1) % modes.size
        updateSettings { it.copy(backendMode = modes[nextIndex]) }
    }

    fun startNewChat() {
        voiceController.stopSpeaking()
        orchestrator.resetSession()
        _uiState.update {
            it.copy(
                messages = emptyList(),
                statusText = "",
                voiceHint = null,
                partialTranscript = ""
            )
        }
    }

    fun startVoiceListening() {
        _uiState.update { it.copy(voiceHint = null, partialTranscript = "") }
        voiceController.startListening()
    }

    fun stopVoiceListening() {
        voiceController.stopListening()
    }

    fun stopSpeaking() {
        voiceController.stopSpeaking()
    }

    fun sendCurrentInput() {
        val text = _uiState.value.inputText.trim()
        if (text.isBlank()) return
        _uiState.update { it.copy(inputText = "") }
        sendMessage(text)
    }

    fun sendMessage(prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isBlank() || _uiState.value.isProcessing) return

        voiceController.stopSpeaking()

        val currentSettings = settings.value
        if (currentSettings.apiKey.isBlank()) {
            _uiState.update {
                it.copy(
                    showSettings = true,
                    voiceHint = "Add your Gemini API key to start using GravityAssist."
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                messages = it.messages + ChatMessage(role = MessageRole.USER, text = trimmed),
                isProcessing = true,
                statusText = "Thinking...",
                voiceHint = null
            )
        }

        viewModelScope.launch {
            try {
                val turn = orchestrator.handleUserPrompt(
                    prompt = trimmed,
                    settings = currentSettings,
                    onStatusUpdate = { status ->
                        _uiState.update { it.copy(statusText = status) }
                    }
                )
                _uiState.update {
                    it.copy(
                        messages = it.messages + ChatMessage(
                            role = MessageRole.ASSISTANT,
                            text = turn.replyText,
                            toolBadges = turn.toolBadges
                        ),
                        isProcessing = false,
                        statusText = ""
                    )
                }
                if (currentSettings.autoSpeakResponses) {
                    voiceController.speak(turn.replyText)
                }
            } catch (e: Exception) {
                val message = e.message ?: "Something went wrong calling Gemini."
                _uiState.update {
                    it.copy(
                        messages = it.messages + ChatMessage(
                            role = MessageRole.ERROR,
                            text = message
                        ),
                        isProcessing = false,
                        statusText = ""
                    )
                }
            }
        }
    }

    override fun onCleared() {
        voiceController.release()
        super.onCleared()
    }
}
