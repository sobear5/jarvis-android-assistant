package com.gravityassist.app.ai

import com.gravityassist.app.data.AssistantSettings
import com.gravityassist.app.data.ToolExecutionBadge
import com.gravityassist.app.tools.PhoneToolExecutor
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class AssistantTurnResult(
    val replyText: String,
    val toolBadges: List<ToolExecutionBadge>,
    val interactionId: String,
    val environmentId: String?
)

/**
 * Runs the multi-step agent loop between Gemini / Antigravity and the Android PhoneToolExecutor.
 */
class AssistantOrchestrator(
    private val client: GeminiInteractionsClient,
    private val toolExecutor: PhoneToolExecutor
) {

    private var lastInteractionId: String? = null
    private var lastEnvironmentId: String? = null

    fun resetSession() {
        lastInteractionId = null
        lastEnvironmentId = null
    }

    suspend fun handleUserPrompt(
        prompt: String,
        settings: AssistantSettings,
        onStatusUpdate: (String) -> Unit
    ): AssistantTurnResult {
        require(settings.apiKey.isNotBlank()) {
            "Please add your Gemini API key in Settings (get a free key at aistudio.google.com)."
        }

        val mode = settings.backendMode
        val enabledMcpServers = settings.mcpServers.filter { it.enabled && it.url.isNotBlank() }
        val useBetaApi = mode.isAntigravityAgent || enabledMcpServers.isNotEmpty()
        val tools = PhoneToolDefinitions.buildToolsArray(
            includeAntigravityCodeExecution = mode.isAntigravityAgent,
            mcpServers = enabledMcpServers
        )
        val systemPrompt = buildSystemInstruction(settings.customInstructions)

        onStatusUpdate(
            if (mode.isAntigravityAgent) "Thinking with Antigravity Agent..." else "Thinking..."
        )

        var response = client.createUserTurn(
            apiKey = settings.apiKey,
            mode = mode,
            userText = prompt,
            systemInstruction = systemPrompt,
            tools = tools,
            previousInteractionId = lastInteractionId,
            environmentId = lastEnvironmentId,
            useBetaApi = useBetaApi
        )

        lastInteractionId = response.id.ifBlank { lastInteractionId }
        if (!response.environmentId.isNullOrBlank()) {
            lastEnvironmentId = response.environmentId
        }

        val collectedBadges = mutableListOf<ToolExecutionBadge>()
        response.remoteMcpCalls.forEach { mcp ->
            collectedBadges.add(
                ToolExecutionBadge(
                    toolName = "mcp:${mcp.serverName}/${mcp.toolName}",
                    summary = "MCP · ${mcp.serverName}/${mcp.toolName}",
                    success = true
                )
            )
        }

        var round = 0

        while (response.pendingFunctionCalls.isNotEmpty() && round < MAX_TOOL_ROUNDS) {
            round++
            val resultPayloads = mutableListOf<FunctionResultPayload>()

            for (call in response.pendingFunctionCalls) {
                onStatusUpdate("Running ${call.name.replace('_', ' ')}...")
                val execResult = toolExecutor.execute(call.name, call.arguments)
                collectedBadges.add(
                    ToolExecutionBadge(
                        toolName = call.name,
                        summary = execResult.summary,
                        success = execResult.success
                    )
                )
                resultPayloads.add(
                    FunctionResultPayload(
                        callId = call.id,
                        name = call.name,
                        result = execResult.payload
                    )
                )
            }

            onStatusUpdate("Finishing up...")
            response = client.submitToolResults(
                apiKey = settings.apiKey,
                mode = mode,
                results = resultPayloads,
                systemInstruction = systemPrompt,
                tools = tools,
                previousInteractionId = response.id,
                environmentId = lastEnvironmentId,
                useBetaApi = useBetaApi
            )

            lastInteractionId = response.id.ifBlank { lastInteractionId }
            if (!response.environmentId.isNullOrBlank()) {
                lastEnvironmentId = response.environmentId
            }
            response.remoteMcpCalls.forEach { mcp ->
                collectedBadges.add(
                    ToolExecutionBadge(
                        toolName = "mcp:${mcp.serverName}/${mcp.toolName}",
                        summary = "MCP · ${mcp.serverName}/${mcp.toolName}",
                        success = true
                    )
                )
            }
        }

        if (response.status == "failed" && !response.errorMessage.isNullOrBlank()) {
            throw IllegalStateException(response.errorMessage)
        }

        val finalReply = response.outputText.ifBlank {
            if (collectedBadges.isNotEmpty()) {
                collectedBadges.joinToString(". ") { it.summary }
            } else {
                "Done."
            }
        }

        return AssistantTurnResult(
            replyText = finalReply,
            toolBadges = collectedBadges,
            interactionId = response.id,
            environmentId = lastEnvironmentId
        )
    }

    private fun buildSystemInstruction(customInstructions: String): String {
        val now = ZonedDateTime.now().format(DateTimeFormatter.RFC_1123_DATE_TIME)
        return buildString {
            appendLine("You are Jarvis, a supercharged Android phone assistant replacing Google Assistant.")
            appendLine("Current device time: $now.")
            appendLine("Guidelines:")
            appendLine("- Be concise, conversational, and direct (responses may be read aloud via Text-to-Speech).")
            appendLine("- When the user asks to perform an action on their phone (directions/navigation, alarms, timers, calendar events, calls, SMS, emails, opening apps, searching, media, settings, clipboard), call the appropriate phone tool immediately instead of just explaining how.")
            appendLine("- You can chain multiple tool calls in one request (for example: check device context or list installed apps, then open the app or set an alarm).")
            appendLine("- For tasks without a dedicated tool, you can use launch_android_intent if an Android Intent can accomplish it.")
            appendLine("- Keep final spoken summaries under 2-3 sentences unless the user explicitly asks for a detailed answer.")
            if (customInstructions.isNotBlank()) {
                appendLine()
                appendLine("User custom instructions:")
                appendLine(customInstructions.trim())
            }
        }
    }

    companion object {
        private const val MAX_TOOL_ROUNDS = 8
    }
}
