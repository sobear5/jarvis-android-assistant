package com.gravityassist.app.ai

import com.gravityassist.app.data.AssistantBackendMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class PendingFunctionCall(
    val id: String,
    val name: String,
    val arguments: JSONObject
)

data class FunctionResultPayload(
    val callId: String,
    val name: String,
    val result: JSONObject
)

data class RemoteMcpCallInfo(
    val serverName: String,
    val toolName: String
)

data class InteractionResponse(
    val id: String,
    val status: String,
    val environmentId: String?,
    val outputText: String,
    val pendingFunctionCalls: List<PendingFunctionCall>,
    val remoteMcpCalls: List<RemoteMcpCallInfo> = emptyList(),
    val errorMessage: String? = null
)

/**
 * REST client for the Gemini Interactions API (`v1` for Gemini models, `v1beta` for Managed Antigravity Agent / MCP).
 */
class GeminiInteractionsClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
) {

    suspend fun createUserTurn(
        apiKey: String,
        mode: AssistantBackendMode,
        userText: String,
        systemInstruction: String,
        tools: JSONArray,
        previousInteractionId: String? = null,
        environmentId: String? = null,
        useBetaApi: Boolean = mode.isAntigravityAgent
    ): InteractionResponse {
        val body = buildRequestBody(
            mode = mode,
            input = userText,
            systemInstruction = systemInstruction,
            tools = tools,
            previousInteractionId = previousInteractionId,
            environmentId = environmentId
        )
        return executeInteraction(apiKey, useBetaApi, body)
    }

    suspend fun submitToolResults(
        apiKey: String,
        mode: AssistantBackendMode,
        results: List<FunctionResultPayload>,
        systemInstruction: String,
        tools: JSONArray,
        previousInteractionId: String,
        environmentId: String? = null,
        useBetaApi: Boolean = mode.isAntigravityAgent
    ): InteractionResponse {
        val inputArray = JSONArray()
        for (item in results) {
            inputArray.put(
                JSONObject()
                    .put("type", "function_result")
                    .put("name", item.name)
                    .put("call_id", item.callId)
                    .put("result", item.result)
            )
        }
        val body = buildRequestBody(
            mode = mode,
            input = inputArray,
            systemInstruction = systemInstruction,
            tools = tools,
            previousInteractionId = previousInteractionId,
            environmentId = environmentId
        )
        return executeInteraction(apiKey, useBetaApi, body)
    }

    internal fun buildRequestBody(
        mode: AssistantBackendMode,
        input: Any,
        systemInstruction: String,
        tools: JSONArray,
        previousInteractionId: String?,
        environmentId: String?
    ): JSONObject {
        val body = JSONObject()
        if (mode.isAntigravityAgent) {
            body.put("agent", mode.modelOrAgentId)
            body.put("environment", environmentId ?: "remote")
        } else {
            body.put("model", mode.modelOrAgentId)
        }

        if (systemInstruction.isNotBlank() && !mode.isAntigravityAgent) {
            body.put("system_instruction", systemInstruction)
        }

        // For Antigravity agent mode on Turn 1, prepend compact context instructions if needed
        if (mode.isAntigravityAgent && previousInteractionId == null && input is String && systemInstruction.isNotBlank()) {
            body.put("input", "[Phone Assistant Context]\n$systemInstruction\n\n[User Request]\n$input")
        } else {
            body.put("input", input)
        }

        body.put("tools", tools)

        if (!previousInteractionId.isNullOrBlank()) {
            body.put("previous_interaction_id", previousInteractionId)
        }

        return body
    }

    private suspend fun executeInteraction(
        apiKey: String,
        useBetaApi: Boolean,
        body: JSONObject
    ): InteractionResponse = withContext(Dispatchers.IO) {
        val apiVersion = if (useBetaApi) "v1beta" else "v1"
        val url = "https://generativelanguage.googleapis.com/$apiVersion/interactions"

        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val responseText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val parsedError = try {
                    val errJson = JSONObject(responseText)
                    errJson.optJSONObject("error")?.optString("message")
                        ?: errJson.optString("message")
                        ?: responseText
                } catch (_: Exception) {
                    responseText
                }
                throw IOException("Gemini API HTTP ${response.code}: $parsedError")
            }
            parseInteractionResponse(JSONObject(responseText))
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun parseInteractionResponse(json: JSONObject): InteractionResponse {
            val id = json.optString("id", "")
            val status = json.optString("status", "completed")
            val environmentId = json.optString("environment_id", "").ifBlank { null }
            val steps = json.optJSONArray("steps") ?: JSONArray()

            // Collect call_ids that already have a matching function_result (e.g. server-executed tools)
            val executedCallIds = mutableSetOf<String>()
            for (i in 0 until steps.length()) {
                val step = steps.optJSONObject(i) ?: continue
                if (step.optString("type") == "function_result") {
                    val callId = step.optString("call_id", "")
                    if (callId.isNotBlank()) executedCallIds.add(callId)
                }
            }

            val pendingCalls = mutableListOf<PendingFunctionCall>()
            val remoteMcpCalls = mutableListOf<RemoteMcpCallInfo>()
            val textChunks = mutableListOf<String>()

            for (i in 0 until steps.length()) {
                val step = steps.optJSONObject(i) ?: continue
                when (step.optString("type")) {
                    "function_call" -> {
                        val callId = step.optString("id", "")
                        val name = step.optString("name", "")
                        if (callId.isNotBlank() && name.isNotBlank() && callId !in executedCallIds) {
                            val args = step.optJSONObject("arguments") ?: JSONObject()
                            pendingCalls.add(PendingFunctionCall(callId, name, args))
                        }
                    }
                    "mcp_server_tool_call" -> {
                        val serverName = step.optString("server_name", "mcp")
                        val toolName = step.optString("name", "tool")
                        remoteMcpCalls.add(RemoteMcpCallInfo(serverName = serverName, toolName = toolName))
                    }
                    "model_output" -> {
                        val content = step.optJSONArray("content") ?: continue
                        for (j in 0 until content.length()) {
                            val part = content.optJSONObject(j) ?: continue
                            if (part.optString("type") == "text") {
                                val text = part.optString("text", "")
                                if (text.isNotBlank()) textChunks.add(text)
                            }
                        }
                    }
                }
            }

            val errorMsg = json.optJSONObject("error")?.optString("message")?.ifBlank { null }

            return InteractionResponse(
                id = id,
                status = status,
                environmentId = environmentId,
                outputText = textChunks.joinToString("\n").trim(),
                pendingFunctionCalls = pendingCalls,
                remoteMcpCalls = remoteMcpCalls,
                errorMessage = errorMsg
            )
        }
    }
}
