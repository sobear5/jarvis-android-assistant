package com.gravityassist.app.live

import android.util.Base64
import com.gravityassist.app.ai.PhoneToolDefinitions
import com.gravityassist.app.data.ToolExecutionBadge
import com.gravityassist.app.tools.PhoneToolExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class LiveConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

interface GeminiLiveCallbacks {
    fun onStateChanged(state: LiveConnectionState, detail: String = "")
    fun onAudioOutput(pcm24k: ByteArray)
    fun onInterrupted()
    fun onUserTranscript(delta: String)
    fun onAssistantTranscript(delta: String)
    fun onTurnComplete()
    fun onToolExecuted(badge: ToolExecutionBadge)
    fun onError(message: String)
}

/**
 * Bidirectional WebSocket client for Gemini 4 Live (`models/gemini-4-live`) over `v1beta`.
 * Supports real-time voice audio, live screen JPEG frames, Google Search, and phone tools.
 */
class GeminiLiveClient(
    private val toolExecutor: PhoneToolExecutor,
    private val scope: CoroutineScope,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // WebSocket stays open
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
) {

    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var setupComplete: Boolean = false

    /** Lets a dropped connection pick up the same conversation instead of starting over. */
    @Volatile
    private var resumeHandle: String? = null
    private val reconnectAttempts = AtomicInteger(0)
    private val runningTools = ConcurrentHashMap<String, Job>()

    fun connect(
        apiKey: String,
        voiceName: String,
        systemInstruction: String,
        callbacks: GeminiLiveCallbacks
    ) {
        disconnect()
        if (apiKey.isBlank()) {
            callbacks.onStateChanged(LiveConnectionState.ERROR, "Missing Gemini API key")
            callbacks.onError("Please add your Gemini API key in Settings.")
            return
        }
        callbacks.onStateChanged(LiveConnectionState.CONNECTING, "Connecting to Gemini 4 Live...")
        openSocket(apiKey, voiceName, systemInstruction, callbacks)
    }

    private fun openSocket(
        apiKey: String,
        voiceName: String,
        systemInstruction: String,
        callbacks: GeminiLiveCallbacks
    ) {
        val url = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"

        // Returns false when the drop can't be recovered and the session is really over.
        fun reconnect(): Boolean {
            if (resumeHandle == null || reconnectAttempts.incrementAndGet() > MAX_RECONNECTS) return false
            callbacks.onStateChanged(LiveConnectionState.CONNECTING, "Reconnecting...")
            openSocket(apiKey, voiceName, systemInstruction, callbacks)
            return true
        }

        webSocket = httpClient.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            // A socket that has been replaced or closed on purpose must not affect the current session.
            private fun isStale(ws: WebSocket) = ws !== webSocket

            override fun onOpen(ws: WebSocket, response: Response) {
                ws.send(buildSetupMessage(voiceName, systemInstruction, resumeHandle).toString())
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (!isStale(ws)) handleServerJson(ws, text, callbacks)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (!isStale(ws)) handleServerJson(ws, bytes.utf8(), callbacks)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (isStale(ws)) return
                setupComplete = false
                cancelTools()
                if (reconnect()) return
                webSocket = null
                if (code != 1000 && reason.isNotBlank()) {
                    callbacks.onError("Disconnected ($code): $reason")
                } else {
                    callbacks.onStateChanged(LiveConnectionState.DISCONNECTED, "Session ended")
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (isStale(ws)) return
                setupComplete = false
                cancelTools()
                if (reconnect()) return
                webSocket = null
                val msg = response?.body?.string()?.take(200)?.ifBlank { null }
                    ?: t.message
                    ?: "Live connection failed"
                callbacks.onError(msg)
            }
        })
    }

    private fun cancelTools() {
        runningTools.values.forEach { it.cancel() }
        runningTools.clear()
    }

    fun sendAudioChunk(pcm16k: ByteArray) {
        if (!setupComplete) return
        val b64 = Base64.encodeToString(pcm16k, Base64.NO_WRAP)
        val msg = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("mimeType", "audio/pcm;rate=16000")
                    .put("data", b64)
            )
        )
        webSocket?.send(msg.toString())
    }

    fun sendScreenFrame(jpegBytes: ByteArray) {
        if (!setupComplete || jpegBytes.isEmpty()) return
        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val msg = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "video",
                JSONObject()
                    .put("mimeType", "image/jpeg")
                    .put("data", b64)
            )
        )
        webSocket?.send(msg.toString())
    }

    fun sendText(text: String) {
        if (!setupComplete || text.isBlank()) return
        val msg = JSONObject().put(
            "realtimeInput",
            JSONObject().put("text", text.trim())
        )
        webSocket?.send(msg.toString())
    }

    fun disconnect() {
        setupComplete = false
        cancelTools()
        resumeHandle = null
        reconnectAttempts.set(0)
        val socket = webSocket
        webSocket = null
        runCatching { socket?.close(1000, "User ended session") }
    }

    private fun handleServerJson(ws: WebSocket, raw: String, callbacks: GeminiLiveCallbacks) {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return

        if (json.has("setupComplete")) {
            setupComplete = true
            callbacks.onStateChanged(LiveConnectionState.CONNECTED, "Live with Gemini 4")
            return
        }

        json.optJSONObject("sessionResumptionUpdate")?.let { update ->
            val handle = update.optString("newHandle", "")
            if (update.optBoolean("resumable", false) && handle.isNotBlank()) resumeHandle = handle
        }

        // The user talked over Jarvis, so whatever it was about to do is off.
        json.optJSONObject("toolCallCancellation")?.optJSONArray("ids")?.let { ids ->
            for (i in 0 until ids.length()) runningTools.remove(ids.optString(i))?.cancel()
        }

        // Handle server-requested phone tool calls
        json.optJSONObject("toolCall")?.let { toolCall ->
            val calls = toolCall.optJSONArray("functionCalls") ?: return@let
            val ids = (0 until calls.length()).mapNotNull { calls.optJSONObject(it)?.optString("id")?.ifBlank { null } }
            val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                val responsesArray = JSONArray()
                for (i in 0 until calls.length()) {
                    val call = calls.optJSONObject(i) ?: continue
                    val id = call.optString("id", "")
                    val name = call.optString("name", "")
                    val args = call.optJSONObject("args") ?: JSONObject()
                    if (name.isBlank()) continue

                    val result = toolExecutor.execute(name, args)
                    callbacks.onToolExecuted(
                        ToolExecutionBadge(
                            toolName = name,
                            summary = result.summary,
                            success = result.success
                        )
                    )
                    responsesArray.put(
                        JSONObject()
                            .put("id", id)
                            .put("name", name)
                            .put("response", result.payload)
                    )
                }
                if (responsesArray.length() > 0) {
                    val toolResp = JSONObject().put(
                        "toolResponse",
                        JSONObject().put("functionResponses", responsesArray)
                    )
                    ws.send(toolResp.toString())
                }
            }
            ids.forEach { runningTools[it] = job }
            job.invokeOnCompletion { ids.forEach { id -> runningTools.remove(id, job) } }
            job.start()
        }

        // Handle server content (audio chunks, transcripts, barge-in interruptions)
        json.optJSONObject("serverContent")?.let { content ->
            reconnectAttempts.set(0)
            if (content.optBoolean("interrupted", false)) {
                callbacks.onInterrupted()
            }

            content.optJSONObject("inputTranscription")?.optString("text")?.let { text ->
                if (text.isNotBlank()) callbacks.onUserTranscript(text)
            }

            content.optJSONObject("outputTranscription")?.optString("text")?.let { text ->
                if (text.isNotBlank()) callbacks.onAssistantTranscript(text)
            }

            content.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inlineData = part.optJSONObject("inlineData") ?: continue
                    val mime = inlineData.optString("mimeType", "")
                    val b64 = inlineData.optString("data", "")
                    if (mime.startsWith("audio/") && b64.isNotBlank()) {
                        val pcm = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
                        if (pcm != null && pcm.isNotEmpty()) {
                            callbacks.onAudioOutput(pcm)
                        }
                    }
                }
            }

            if (content.optBoolean("turnComplete", false)) {
                callbacks.onTurnComplete()
            }
        }
    }

    companion object {
        const val LIVE_MODEL = "models/gemini-4-live"
        private const val MAX_RECONNECTS = 3

        val PRESET_VOICES = listOf(
            "Aoede" to "Warm, natural, expressive",
            "Kore" to "Clear, confident, crisp",
            "Puck" to "Upbeat, energetic, friendly",
            "Zephyr" to "Bright, smooth, conversational",
            "Charon" to "Calm, deep, steady",
            "Fenrir" to "Bold, direct, resonant",
            "Leda" to "Soft, composed, helpful",
            "Orus" to "Grounded, articulate"
        )

        fun buildSetupMessage(
            voiceName: String,
            systemInstruction: String,
            resumeHandle: String? = null
        ): JSONObject {
            val generationConfig = JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put(
                    "speechConfig",
                    JSONObject().put(
                        "voiceConfig",
                        JSONObject().put(
                            "prebuiltVoiceConfig",
                            JSONObject().put("voiceName", voiceName.ifBlank { "Aoede" })
                        )
                    )
                )

            val tools = JSONArray()
                .put(JSONObject().put("googleSearch", JSONObject()))
                .put(
                    JSONObject().put(
                        "functionDeclarations",
                        PhoneToolDefinitions.buildLiveFunctionDeclarations()
                    )
                )

            val setup = JSONObject()
                .put("model", LIVE_MODEL)
                .put("generationConfig", generationConfig)
                .put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", systemInstruction))
                    )
                )
                .put("inputAudioTranscription", JSONObject())
                .put("outputAudioTranscription", JSONObject())
                .put("proactivity", JSONObject().put("proactiveVideo", true))
                .put("tools", tools)
                // Without compression, sessions that share the screen are cut off after a few minutes.
                .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
                .put(
                    "sessionResumption",
                    JSONObject().apply { if (resumeHandle != null) put("handle", resumeHandle) }
                )

            return JSONObject().put("setup", setup)
        }
    }
}
