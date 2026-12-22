package com.gravityassist.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AssistantSettings> = _settings.asStateFlow()

    private fun load(): AssistantSettings = AssistantSettings(
        apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
        backendMode = AssistantBackendMode.fromId(prefs.getString(KEY_BACKEND_MODE, null)),
        liveVoiceName = prefs.getString(KEY_LIVE_VOICE, "Aoede").orEmpty().ifBlank { "Aoede" },
        autoStartLiveScreenShare = prefs.getBoolean(KEY_AUTO_LIVE_SCREEN, true),
        autoSpeakResponses = prefs.getBoolean(KEY_AUTO_SPEAK, true),
        autoListenOnAssistLaunch = prefs.getBoolean(KEY_AUTO_LISTEN, true),
        customInstructions = prefs.getString(KEY_CUSTOM_INSTRUCTIONS, "").orEmpty(),
        saveHistory = prefs.getBoolean(KEY_SAVE_HISTORY, true),
        mcpServers = parseMcpServers(prefs.getString(KEY_MCP_SERVERS, null))
    )

    fun update(transform: (AssistantSettings) -> AssistantSettings) {
        val next = transform(_settings.value)
        prefs.edit()
            .putString(KEY_API_KEY, next.apiKey.trim())
            .putString(KEY_BACKEND_MODE, next.backendMode.id)
            .putString(KEY_LIVE_VOICE, next.liveVoiceName)
            .putBoolean(KEY_AUTO_LIVE_SCREEN, next.autoStartLiveScreenShare)
            .putBoolean(KEY_AUTO_SPEAK, next.autoSpeakResponses)
            .putBoolean(KEY_AUTO_LISTEN, next.autoListenOnAssistLaunch)
            .putString(KEY_CUSTOM_INSTRUCTIONS, next.customInstructions)
            .putBoolean(KEY_SAVE_HISTORY, next.saveHistory)
            .putString(KEY_MCP_SERVERS, serializeMcpServers(next.mcpServers))
            .apply()
        _settings.value = next.copy(apiKey = next.apiKey.trim())
    }

    private fun parseMcpServers(raw: String?): List<McpServerConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "").trim()
                    val url = obj.optString("url", "").trim()
                    if (name.isNotBlank() && url.isNotBlank()) {
                        add(
                            McpServerConfig(
                                id = obj.optString("id", "").ifBlank { java.util.UUID.randomUUID().toString() },
                                name = name,
                                url = url,
                                authHeader = obj.optString("authHeader", ""),
                                enabled = obj.optBoolean("enabled", true)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeMcpServers(servers: List<McpServerConfig>): String {
        val arr = JSONArray()
        servers.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("url", s.url)
                    .put("authHeader", s.authHeader)
                    .put("enabled", s.enabled)
            )
        }
        return arr.toString()
    }

    companion object {
        private const val PREFS_NAME = "gravity_assist_settings"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_BACKEND_MODE = "backend_mode"
        private const val KEY_LIVE_VOICE = "live_voice_name"
        private const val KEY_AUTO_LIVE_SCREEN = "auto_live_screen_share"
        private const val KEY_AUTO_SPEAK = "auto_speak"
        private const val KEY_AUTO_LISTEN = "auto_listen_on_assist"
        private const val KEY_CUSTOM_INSTRUCTIONS = "custom_instructions"
        private const val KEY_SAVE_HISTORY = "save_history"
        private const val KEY_MCP_SERVERS = "mcp_servers_json"
    }
}
