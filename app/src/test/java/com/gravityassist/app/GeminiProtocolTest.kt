package com.gravityassist.app

import com.gravityassist.app.ai.GeminiInteractionsClient
import com.gravityassist.app.ai.PhoneToolDefinitions
import com.gravityassist.app.data.AssistantBackendMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiProtocolTest {

    @Test
    fun buildToolsArray_includesAllPhoneToolsAndOptionalCodeExecution() {
        val modelTools = PhoneToolDefinitions.buildToolsArray(includeAntigravityCodeExecution = false)
        assertEquals(22, modelTools.length())

        val agentTools = PhoneToolDefinitions.buildToolsArray(includeAntigravityCodeExecution = true)
        assertEquals(23, agentTools.length())
        assertEquals("code_execution", agentTools.getJSONObject(0).getString("type"))
    }

    @Test
    fun buildRequestBody_formatsGeminiModelAndAntigravityAgentCorrectly() {
        val client = GeminiInteractionsClient()
        val tools = PhoneToolDefinitions.buildToolsArray(false)

        val geminiBody = client.buildRequestBody(
            mode = AssistantBackendMode.GEMINI_HYDROGEN,
            input = "Navigate to Seattle",
            systemInstruction = "Be concise.",
            tools = tools,
            previousInteractionId = null,
            environmentId = null
        )
        assertEquals("gemini-4-hydrogen", geminiBody.getString("model"))
        assertEquals("Be concise.", geminiBody.getString("system_instruction"))
        assertFalse(geminiBody.has("agent"))

        val antigravityBody = client.buildRequestBody(
            mode = AssistantBackendMode.ANTIGRAVITY_AGENT,
            input = "Navigate to Seattle",
            systemInstruction = "Be concise.",
            tools = PhoneToolDefinitions.buildToolsArray(true),
            previousInteractionId = null,
            environmentId = null
        )
        assertEquals("antigravity-preview-09-2026", antigravityBody.getString("agent"))
        assertEquals("remote", antigravityBody.getString("environment"))
        assertFalse(antigravityBody.has("model"))
    }

    @Test
    fun parseInteractionResponse_filtersAlreadyExecutedToolCallsAndExtractsPending() {
        val raw = JSONObject(
            """
            {
              "id": "inter_123",
              "status": "requires_action",
              "environment_id": "env_abc",
              "steps": [
                {
                  "type": "function_call",
                  "id": "call_server_1",
                  "name": "write_to_file",
                  "arguments": {"path": "tmp.txt"}
                },
                {
                  "type": "function_result",
                  "call_id": "call_server_1",
                  "name": "write_to_file",
                  "result": {"ok": true}
                },
                {
                  "type": "function_call",
                  "id": "call_phone_2",
                  "name": "maps_navigate",
                  "arguments": {"destination": "Golden Gate Bridge", "mode": "driving"}
                },
                {
                  "type": "model_output",
                  "content": [
                    {"type": "text", "text": "Opening directions now."}
                  ]
                }
              ]
            }
            """.trimIndent()
        )

        val parsed = GeminiInteractionsClient.parseInteractionResponse(raw)
        assertEquals("inter_123", parsed.id)
        assertEquals("requires_action", parsed.status)
        assertEquals("env_abc", parsed.environmentId)
        assertEquals("Opening directions now.", parsed.outputText)
        assertEquals(1, parsed.pendingFunctionCalls.size)
        assertEquals("call_phone_2", parsed.pendingFunctionCalls[0].id)
        assertEquals("maps_navigate", parsed.pendingFunctionCalls[0].name)
        assertEquals("Golden Gate Bridge", parsed.pendingFunctionCalls[0].arguments.getString("destination"))
        assertTrue(parsed.errorMessage == null)
    }

    @Test
    fun mcpServerConfig_normalizesNameAndSerializesIntoToolsArray() {
        val enabledServer = com.gravityassist.app.data.McpServerConfig(
            name = "Home Assistant!",
            url = "https://ha.example.com/mcp",
            authHeader = "Bearer secret-token",
            enabled = true
        )
        val disabledServer = com.gravityassist.app.data.McpServerConfig(
            name = "Disabled",
            url = "https://disabled.example.com/mcp",
            enabled = false
        )

        assertEquals("home_assistant", enabledServer.normalizedName())

        val tools = PhoneToolDefinitions.buildToolsArray(
            includeAntigravityCodeExecution = true,
            mcpServers = listOf(enabledServer, disabledServer)
        )
        // 1 code_execution + 1 enabled mcp_server + 22 phone tools = 24
        assertEquals(24, tools.length())
        val mcpObj = tools.getJSONObject(1)
        assertEquals("mcp_server", mcpObj.getString("type"))
        assertEquals("home_assistant", mcpObj.getString("name"))
        assertEquals("https://ha.example.com/mcp", mcpObj.getString("url"))
        assertEquals("Bearer secret-token", mcpObj.getJSONObject("headers").getString("Authorization"))
    }

    @Test
    fun parseInteractionResponse_extractsRemoteMcpToolCalls() {
        val raw = JSONObject(
            """
            {
              "id": "inter_mcp_1",
              "status": "completed",
              "steps": [
                {
                  "type": "mcp_server_tool_call",
                  "server_name": "home_assistant",
                  "name": "turn_off_lights"
                },
                {
                  "type": "model_output",
                  "content": [
                    {"type": "text", "text": "Turned off the living room lights."}
                  ]
                }
              ]
            }
            """.trimIndent()
        )

        val parsed = GeminiInteractionsClient.parseInteractionResponse(raw)
        assertEquals(1, parsed.remoteMcpCalls.size)
        assertEquals("home_assistant", parsed.remoteMcpCalls[0].serverName)
        assertEquals("turn_off_lights", parsed.remoteMcpCalls[0].toolName)
        assertEquals("Turned off the living room lights.", parsed.outputText)
    }

    @Test
    fun geminiLiveClient_buildSetupMessageIncludesAudioVoiceProactiveVideoAndTools() {
        val setupMsg = com.gravityassist.app.live.GeminiLiveClient.buildSetupMessage(
            voiceName = "Kore",
            systemInstruction = "You are Jarvis."
        )
        val setup = setupMsg.getJSONObject("setup")
        assertEquals("models/gemini-4-live", setup.getString("model"))
        val genConfig = setup.getJSONObject("generationConfig")
        assertEquals("AUDIO", genConfig.getJSONArray("responseModalities").getString(0))
        assertEquals(
            "Kore",
            genConfig.getJSONObject("speechConfig")
                .getJSONObject("voiceConfig")
                .getJSONObject("prebuiltVoiceConfig")
                .getString("voiceName")
        )
        assertTrue(setup.getJSONObject("proactivity").getBoolean("proactiveVideo"))
        val tools = setup.getJSONArray("tools")
        assertEquals(2, tools.length())
        assertTrue(tools.getJSONObject(0).has("googleSearch"))
        assertEquals(22, tools.getJSONObject(1).getJSONArray("functionDeclarations").length())
    }

    @Test
    fun jarvisWakeWord_matchesBareWakeAndInlineCommands() {
        assertTrue(com.gravityassist.app.voice.JarvisWakeWordService.isBareWakePhrase("Hey Jarvis"))
        assertTrue(com.gravityassist.app.voice.JarvisWakeWordService.isBareWakePhrase("okay jarvis"))
        assertFalse(com.gravityassist.app.voice.JarvisWakeWordService.isBareWakePhrase("Hey Google"))

        assertEquals(
            "",
            com.gravityassist.app.voice.JarvisWakeWordService.extractWakeCommand("Hey Jarvis")
        )
        assertEquals(
            "could you help me with directions to Target",
            com.gravityassist.app.voice.JarvisWakeWordService.extractWakeCommand(
                "Jarvis, could you help me with directions to Target"
            )
        )
        assertEquals(
            null,
            com.gravityassist.app.voice.JarvisWakeWordService.extractWakeCommand("What time is it")
        )
    }
}
