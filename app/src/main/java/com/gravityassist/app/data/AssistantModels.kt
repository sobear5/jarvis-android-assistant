package com.gravityassist.app.data

import java.util.UUID

enum class AssistantBackendMode(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val isAntigravityAgent: Boolean,
    val modelOrAgentId: String
) {
    GEMINI_HYDROGEN(
        id = "gemini_hydrogen",
        displayName = "Gemini 4 Hydrogen",
        subtitle = "Fast, balanced everyday phone assistant",
        isAntigravityAgent = false,
        modelOrAgentId = "gemini-4-hydrogen"
    ),
    GEMINI_NEON(
        id = "gemini_neon",
        displayName = "Gemini 4 Neon",
        subtitle = "Frontier reasoning for complex multi-step requests",
        isAntigravityAgent = false,
        modelOrAgentId = "gemini-4-neon"
    ),
    ANTIGRAVITY_AGENT(
        id = "antigravity_agent",
        displayName = "Google Antigravity Agent",
        subtitle = "Cloud agent with code execution, web & phone tools",
        isAntigravityAgent = true,
        modelOrAgentId = "antigravity-preview-09-2026"
    );

    companion object {
        fun fromId(id: String?): AssistantBackendMode =
            entries.firstOrNull { it.id == id } ?: GEMINI_HYDROGEN
    }
}

enum class MessageRole {
    USER,
    ASSISTANT,
    ERROR
}

data class ToolExecutionBadge(
    val toolName: String,
    val summary: String,
    val success: Boolean
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: MessageRole,
    val text: String,
    val toolBadges: List<ToolExecutionBadge> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis()
)

data class McpServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val authHeader: String = "",
    val enabled: Boolean = true
) {
    /**
     * Gemini Interactions API requires MCP server names matching `^[a-z0-9_-]+$`.
     */
    fun normalizedName(): String =
        name.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9_-]+"), "_")
            .trim('_')
            .ifBlank { "mcp_server" }
}

data class AssistantSettings(
    val apiKey: String = "",
    val backendMode: AssistantBackendMode = AssistantBackendMode.GEMINI_HYDROGEN,
    val liveVoiceName: String = "Aoede",
    val autoStartLiveScreenShare: Boolean = true,
    val autoSpeakResponses: Boolean = true,
    val autoListenOnAssistLaunch: Boolean = true,
    val customInstructions: String = "",
    val saveHistory: Boolean = true,
    val mcpServers: List<McpServerConfig> = emptyList()
)
