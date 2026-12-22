package com.gravityassist.app.live

import android.content.Context
import android.os.SystemClock
import com.gravityassist.app.assistant.JarvisAccessibilityService
import com.gravityassist.app.data.AssistantSettings
import com.gravityassist.app.data.SettingsStore
import com.gravityassist.app.data.ToolExecutionBadge
import com.gravityassist.app.memory.JarvisPrompt
import com.gravityassist.app.memory.LogRole
import com.gravityassist.app.memory.MemoryStore
import com.gravityassist.app.tools.PhoneToolExecutor
import com.gravityassist.app.voice.JarvisWakeWordService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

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
) {
    val isActive: Boolean
        get() = connectionState == LiveConnectionState.CONNECTING || connectionState == LiveConnectionState.CONNECTED
}

/**
 * Owns the live conversation for the whole app, so it keeps going while the user (or Jarvis) is in
 * another app. The overlay sheet and the floating bubble are just two views of it.
 */
class LiveSessionController(
    private val appContext: Context,
    settingsStore: SettingsStore,
    private val memory: MemoryStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings: StateFlow<AssistantSettings> = settingsStore.settings

    private val audioEngine = LiveAudioEngine(appContext)
    private val toolExecutor = PhoneToolExecutor(appContext, memory, clearTheWay = ::moveSheetAside)
    private val liveClient = GeminiLiveClient(toolExecutor = toolExecutor, scope = scope)

    private val _uiState = MutableStateFlow(LiveOverlayUiState())
    val uiState: StateFlow<LiveOverlayUiState> = _uiState.asStateFlow()

    private val sheetVisible = MutableStateFlow(false)
    private val _closeSheet = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Tells the overlay sheet to close while the conversation carries on. */
    val closeSheet: SharedFlow<Unit> = _closeSheet.asSharedFlow()

    val showBubble: StateFlow<Boolean> = combine(uiState, sheetVisible) { state, sheet -> state.isActive && !sheet }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private var pendingUtterance: String? = null
    private var sentScreenshotHash = 0
    private var startJob: Job? = null
    private var idleJob: Job? = null

    @Volatile
    private var lastActivityMs = 0L

    // What has been said so far this turn, written to the log once the turn is over.
    private val transcriptLock = Any()
    private val userSaid = StringBuilder()
    private val jarvisSaid = StringBuilder()
    private var sessionId = ""

    // One writer keeps log entries in the order things happened.
    private val logQueue = Channel<Triple<String, LogRole, String>>(Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.IO) {
            for ((session, role, text) in logQueue) runCatching { memory.log(session, role, text) }
        }
        scope.launch {
            AssistScreenBridge.isLiveScreenSharing.collect { active ->
                _uiState.update { it.copy(isLiveScreenStreaming = active) }
            }
        }
        scope.launch {
            AssistScreenBridge.initialScreenshot.collect { bmp ->
                _uiState.update { it.copy(hasInitialScreen = bmp != null) }
                if (bmp != null && _uiState.value.connectionState == LiveConnectionState.CONNECTED) sendInitialScreenshot()
            }
        }
    }

    /** Must be called while Jarvis is visible: Android only lets a visible app start using the microphone. */
    fun start(initialUtterance: String? = null) {
        val spoken = initialUtterance?.trim().orEmpty()
        if (_uiState.value.isActive) {
            if (spoken.isNotEmpty()) {
                if (_uiState.value.connectionState == LiveConnectionState.CONNECTED) sendSpoken(spoken) else pendingUtterance = spoken
            }
            return
        }
        val current = settings.value
        if (current.apiKey.isBlank()) {
            _uiState.update {
                it.copy(
                    connectionState = LiveConnectionState.ERROR,
                    statusLabel = "API key required",
                    errorMessage = "Open Jarvis Settings to add your Gemini API key first."
                )
            }
            return
        }

        pendingUtterance = spoken.ifEmpty { null }
        sessionId = UUID.randomUUID().toString()
        lastActivityMs = SystemClock.elapsedRealtime()
        JarvisWakeWordService.pauseForLiveSession(appContext)
        AssistScreenBridge.setLiveFrameListener { jpeg -> liveClient.sendScreenFrame(jpeg) }
        audioEngine.setMuted(false)
        _uiState.update {
            it.copy(
                connectionState = LiveConnectionState.CONNECTING,
                statusLabel = "Connecting to Jarvis Live...",
                errorMessage = null,
                isMuted = false,
                userTranscript = spoken,
                assistantTranscript = "",
                toolBadges = emptyList()
            )
        }
        LiveSessionService.start(appContext)

        startJob = scope.launch {
            val prompt = withContext(Dispatchers.IO) {
                JarvisPrompt.build(
                    isLive = true,
                    customInstructions = current.customInstructions,
                    facts = memory.facts(),
                    aliases = memory.aliases(),
                    recentLog = memory.recentLog(RECENT_LOG_ENTRIES)
                )
            }
            liveClient.connect(current.apiKey, current.liveVoiceName, prompt, callbacks)
        }
        idleJob = scope.launch {
            while (true) {
                delay(10_000L)
                // Otherwise a forgotten session would keep the microphone open and keep using API credit.
                if (SystemClock.elapsedRealtime() - lastActivityMs > IDLE_LIMIT_MS) {
                    stop("Ended after a few quiet minutes")
                    break
                }
            }
        }
    }

    fun stop(label: String = "Ended") = finish(LiveConnectionState.DISCONNECTED, label, null)

    private fun finish(state: LiveConnectionState, label: String, error: String?) {
        startJob?.cancel()
        idleJob?.cancel()
        liveClient.disconnect()
        audioEngine.stop()
        AssistScreenBridge.setLiveFrameListener(null)
        ScreenCaptureService.stop(appContext)
        AssistScreenBridge.clearInitialScreenshot()
        sentScreenshotHash = 0
        pendingUtterance = null
        endTurn()
        LiveSessionService.stop(appContext)
        JarvisWakeWordService.resumeAfterLiveSession(appContext)
        _uiState.update {
            it.copy(connectionState = state, statusLabel = label, errorMessage = error, inputLevel = 0f, outputLevel = 0f)
        }
    }

    fun toggleMute() {
        val next = !_uiState.value.isMuted
        audioEngine.setMuted(next)
        _uiState.update { it.copy(isMuted = next, inputLevel = if (next) 0f else it.inputLevel) }
    }

    fun setSheetVisible(visible: Boolean) {
        sheetVisible.value = visible
    }

    /** With screen control on, the bubble can take over from the sheet. Without it there is no bubble. */
    fun canMinimize(): Boolean = _uiState.value.isActive && JarvisAccessibilityService.instance != null

    private suspend fun moveSheetAside() {
        lastActivityMs = SystemClock.elapsedRealtime()
        if (!sheetVisible.value || JarvisAccessibilityService.instance == null) return
        _closeSheet.tryEmit(Unit)
        withTimeoutOrNull(2_000L) { sheetVisible.first { !it } }
        delay(350L) // Let the app underneath take focus again.
    }

    private val callbacks = object : GeminiLiveCallbacks {
        override fun onStateChanged(state: LiveConnectionState, detail: String) {
            scope.launch {
                when (state) {
                    LiveConnectionState.CONNECTED -> {
                        if (!_uiState.value.isActive) return@launch
                        _uiState.update { it.copy(connectionState = state, statusLabel = detail) }
                        startAudio()
                        sendInitialScreenshot()
                        pendingUtterance?.let { pendingUtterance = null; sendSpoken(it) }
                    }
                    LiveConnectionState.CONNECTING ->
                        if (_uiState.value.isActive) {
                            audioEngine.stop()
                            _uiState.update { it.copy(connectionState = state, statusLabel = detail) }
                        }
                    else -> if (_uiState.value.isActive) finish(state, detail, null)
                }
            }
        }

        override fun onAudioOutput(pcm24k: ByteArray) {
            lastActivityMs = SystemClock.elapsedRealtime()
            audioEngine.enqueueOutputPcm(pcm24k)
        }

        override fun onInterrupted() {
            audioEngine.interruptPlayback()
            _uiState.update { it.copy(outputLevel = 0f) }
            endTurn()
        }

        override fun onUserTranscript(delta: String) {
            lastActivityMs = SystemClock.elapsedRealtime()
            toolExecutor.riskGate.onUserSpoke()
            synchronized(transcriptLock) {
                // The user speaking again means Jarvis's last answer is complete.
                if (jarvisSaid.isNotEmpty()) flushTranscripts()
                userSaid.append(delta)
            }
            _uiState.update { it.copy(userTranscript = (it.userTranscript + delta).takeLast(240), assistantTranscript = "") }
        }

        override fun onAssistantTranscript(delta: String) {
            synchronized(transcriptLock) { jarvisSaid.append(delta) }
            _uiState.update { it.copy(assistantTranscript = (it.assistantTranscript + delta).takeLast(320)) }
        }

        override fun onTurnComplete() {
            endTurn()
            _uiState.update { it.copy(userTranscript = "") }
        }

        override fun onToolExecuted(badge: ToolExecutionBadge) {
            lastActivityMs = SystemClock.elapsedRealtime()
            if (badge.success && badge.toolName !in QUIET_TOOLS) {
                synchronized(transcriptLock) {
                    flushTranscripts()
                    save(LogRole.ACTION, badge.summary)
                }
            }
            _uiState.update { it.copy(toolBadges = (it.toolBadges + badge).takeLast(4)) }
        }

        override fun onError(message: String) {
            scope.launch { finish(LiveConnectionState.ERROR, "Connection error", message) }
        }
    }

    private fun endTurn() {
        toolExecutor.riskGate.onJarvisFinishedSpeaking()
        synchronized(transcriptLock) { flushTranscripts() }
    }

    private fun flushTranscripts() {
        save(LogRole.USER, userSaid.toString())
        save(LogRole.JARVIS, jarvisSaid.toString())
        userSaid.clear()
        jarvisSaid.clear()
    }

    private fun save(role: LogRole, text: String) {
        if (settings.value.saveHistory && text.isNotBlank()) logQueue.trySend(Triple(sessionId, role, text))
    }

    private fun sendSpoken(text: String) {
        toolExecutor.riskGate.onUserSpoke()
        synchronized(transcriptLock) {
            flushTranscripts()
            save(LogRole.USER, text)
        }
        liveClient.sendText(text)
    }

    private fun startAudio() {
        val started = audioEngine.start(
            scope = scope,
            onPcmChunk = { pcm -> liveClient.sendAudioChunk(pcm) },
            onInputLevel = { lvl -> _uiState.update { it.copy(inputLevel = lvl) } },
            onOutputLevel = { lvl -> _uiState.update { it.copy(outputLevel = lvl) } },
            onError = { err -> _uiState.update { it.copy(errorMessage = err) } }
        )
        if (!started) finish(LiveConnectionState.ERROR, "Audio unavailable", _uiState.value.errorMessage)
    }

    private fun sendInitialScreenshot() {
        val bmp = AssistScreenBridge.initialScreenshot.value ?: return
        val hash = System.identityHashCode(bmp)
        if (hash == sentScreenshotHash) return
        sentScreenshotHash = hash
        scope.launch(Dispatchers.IO) {
            runCatching { liveClient.sendScreenFrame(AssistScreenBridge.encodeBitmapToJpeg(bmp)) }
        }
    }

    private companion object {
        const val RECENT_LOG_ENTRIES = 40
        const val IDLE_LIMIT_MS = 3 * 60_000L

        // Looking around isn't worth a line in the conversation log.
        val QUIET_TOOLS = setOf("read_screen_ui", "look_at_screen", "search_memory", "find_contact", "get_device_context")
    }
}
