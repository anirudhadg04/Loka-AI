package org.loka.lite.nlu

import org.json.JSONArray
import org.json.JSONObject
import org.loka.lite.accessibility.ScreenSnapshot
import org.loka.lite.accessibility.UiAutomationPolicy
import org.loka.lite.accessibility.UiStepPlan
import org.loka.lite.engine.NluUnderstandingClient
import org.loka.lite.engine.ParsedUtterance
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Stateless OpenAI-compatible NLU, Chat, and UI-planning client supporting Groq,
 * OpenRouter, Mistral, and any compatible `/v1/chat/completions` provider.
 */
class OpenAiCompatibleNluClient(
    private val endpoint: String,
    private val apiKey: String,
    private val model: String,
    private val providerLabel: String = "OpenAI-compatible",
    private val preferredLanguageCode: () -> String? = { null },
    private val extraHeaders: Map<String, String> = emptyMap()
) : NluUnderstandingClient, UiPlannerClient {

    override fun understand(transcript: String, localDateTime: String): ParsedUtterance {
        require(apiKey.isNotBlank()) { "$providerLabel API key is missing" }
        require(transcript.isNotBlank()) { "Transcript is empty" }
        val payload = JSONObject()
            .put("model", model)
            .put("temperature", 0.1)
            .put("max_tokens", 800)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put(
                "messages",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("role", "system")
                            .put("content", SarvamNluClient.buildUnderstandingSystemPrompt(localDateTime, preferredLanguageCode()))
                    )
                    .put(
                        JSONObject()
                            .put("role", "user")
                            .put("content", UiAutomationPolicy.sanitizeGoalForPlanner(transcript))
                    )
            )
        val response = postChatCompletion(payload, 12_000, 25_000, "$providerLabel NLU")
        val content = JSONObject(response)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
        return SarvamNluResponseParser.parseContract(GeminiNluClient.stripJsonFences(content))
    }

    fun chat(history: List<Pair<String, String>>, userMessage: String, localDateTime: String): String {
        require(apiKey.isNotBlank()) { "$providerLabel API key is missing" }
        require(userMessage.isNotBlank()) { "Message is empty" }
        val messages = JSONArray().put(
            JSONObject()
                .put("role", "system")
                .put("content", SarvamNluClient.buildChatSystemPrompt(localDateTime, preferredLanguageCode()))
        )
        history.takeLast(12).forEach { (role, text) ->
            if (text.isNotBlank() && (role == "user" || role == "assistant")) {
                messages.put(JSONObject().put("role", role).put("content", text))
            }
        }
        messages.put(JSONObject().put("role", "user").put("content", userMessage))
        val payload = JSONObject()
            .put("model", model)
            .put("temperature", 0.4)
            .put("max_tokens", 600)
            .put("messages", messages)

        val response = postChatCompletion(payload, 12_000, 25_000, "$providerLabel chat")
        return JSONObject(response)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .trim()
    }

    override fun chooseNextUiStep(
        goal: String,
        snapshot: ScreenSnapshot,
        actionHistory: List<String>,
        triedNodeIds: Set<Int>
    ): UiStepPlan {
        require(apiKey.isNotBlank()) { "$providerLabel API key is missing" }
        val payload = SarvamNluClient.buildUiPlannerPayload(
            goal = goal,
            snapshot = snapshot,
            actionHistory = actionHistory,
            triedNodeIds = triedNodeIds,
            model = model
        )
        val response = postChatCompletion(payload, 6_000, 10_000, "$providerLabel UI planner")
        val content = JSONObject(response)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
        return SarvamNluClient.parseUiStepPlan(GeminiNluClient.stripJsonFences(content), snapshot)
    }

    private fun postChatCompletion(
        payload: JSONObject,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        label: String
    ): String {
        return try {
            executeChatPost(payload, connectTimeoutMs, readTimeoutMs, label)
        } catch (err: IOException) {
            if (payload.has("response_format") && err.message?.contains("(400)") == true) {
                val retryPayload = JSONObject(payload.toString()).apply { remove("response_format") }
                executeChatPost(retryPayload, connectTimeoutMs, readTimeoutMs, label)
            } else {
                throw err
            }
        }
    }

    private fun executeChatPost(
        payload: JSONObject,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        label: String
    ): String {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $apiKey")
            extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) {
                val err = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IOException("$label failed ($status): ${err.take(180)}")
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
