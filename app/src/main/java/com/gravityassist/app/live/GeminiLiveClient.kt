package com.gravityassist.app.live

import android.util.Base64
import com.gravityassist.app.ai.PhoneToolDefinitions
import com.gravityassist.app.data.ToolExecutionBadge
import com.gravityassist.app.tools.PhoneToolExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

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
 * Supports real-time voice audio, live screen JPEG frames, Google Search, and async phone tools.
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

    private var webSocket: WebSocket? = null
    @Volatile
    private var setupComplete: Boolean = false

    fun connect(
        apiKey: String,
        voiceName: String,
        customInstructions: String,
        callbacks: GeminiLiveCallbacks
    ) {
        disconnect()
        if (apiKey.isBlank()) {
            callbacks.onStateChanged(LiveConnectionState.ERROR, "Missing Gemini API key")
            callbacks.onError("Please add your Gemini API key in Settings.")
            return
        }

        callbacks.onStateChanged(LiveConnectionState.CONNECTING, "Connecting to Gemini 4 Live...")
        val url = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"

        val request = Request.Builder().url(url).build()

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val setupPayload = buildSetupMessage(
                    voiceName = voiceName,
                    systemInstruction = buildLiveSystemInstruction(customInstructions)
                )
                ws.send(setupPayload.toString())
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleServerJson(ws, text, callbacks)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                handleServerJson(ws, bytes.utf8(), callbacks)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                setupComplete = false
                ws.close(code, reason)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                setupComplete = false
                if (code != 1000 && reason.isNotBlank()) {
                    callbacks.onStateChanged(LiveConnectionState.DISCONNECTED, "Disconnected ($code): $reason")
                } else {
                    callbacks.onStateChanged(LiveConnectionState.DISCONNECTED, "Session ended")
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                setupComplete = false
                val msg = response?.body?.string()?.take(200)
                    ?: t.message
                    ?: "Live connection failed"
                callbacks.onStateChanged(LiveConnectionState.ERROR, msg)
                callbacks.onError(msg)
            }
        })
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
        runCatching { webSocket?.close(1000, "User ended session") }
        webSocket = null
    }

    private fun handleServerJson(ws: WebSocket, raw: String, callbacks: GeminiLiveCallbacks) {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return

        if (json.has("setupComplete")) {
            setupComplete = true
            callbacks.onStateChanged(LiveConnectionState.CONNECTED, "Live with Gemini 4")
            return
        }

        // Handle server-requested async phone tool calls
        json.optJSONObject("toolCall")?.let { toolCall ->
            val calls = toolCall.optJSONArray("functionCalls") ?: return@let
            scope.launch(Dispatchers.IO) {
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
        }

        // Handle server content (audio chunks, transcripts, barge-in interruptions)
        json.optJSONObject("serverContent")?.let { content ->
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
            systemInstruction: String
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

            return JSONObject().put("setup", setup)
        }

        private fun buildLiveSystemInstruction(customInstructions: String): String {
            val now = ZonedDateTime.now().format(DateTimeFormatter.RFC_1123_DATE_TIME)
            return buildString {
                appendLine("You are Jarvis, a real-time voice and screen Android assistant replacing Google Assistant.")
                appendLine("Current device time: $now.")
                appendLine("You can see the user's phone screen whenever screenshots or live screen frames are shared with you.")
                appendLine("Speak naturally, warmly, concisely, and conversationally — like a sharp, helpful human assistant.")
                appendLine("When the user asks you to do something on their phone (navigate in Maps, set alarms/timers, open apps, call, text, email, calendar, settings, web search, play media, or launch Android intents), call the appropriate tool immediately.")
                appendLine("If the user references something visible on their screen (e.g., 'navigate here', 'reply to this', 'what is this?'), use the shared screen image to answer or act right away.")
                if (customInstructions.isNotBlank()) {
                    appendLine()
                    appendLine("User custom instructions:")
                    appendLine(customInstructions.trim())
                }
            }
        }
    }
}
