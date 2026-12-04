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
 * Stateless Google Gemini `generateContent` NLU, Chat, and UI-planning client.
 * Reuses [SarvamNluResponseParser] and [SarvamNluClient] prompt/planner contracts.
 */
class GeminiNluClient(
    private val apiKey: String,
    private val model: String = AiProvider.GEMINI.defaultModel,
    private val preferredLanguageCode: () -> String? = { null }
) : NluUnderstandingClient, UiPlannerClient {

    override fun understand(transcript: String, localDateTime: String): ParsedUtterance {
        require(apiKey.isNotBlank()) { "Gemini API key is missing" }
        require(transcript.isNotBlank()) { "Transcript is empty" }
        val payload = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put("text", SarvamNluClient.buildUnderstandingSystemPrompt(localDateTime, preferredLanguageCode()))
                    )
                )
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", UiAutomationPolicy.sanitizeGoalForPlanner(transcript))))
                )
            )
            .put(
                "generationConfig",
                buildGenerationConfig(
                    temperature = 0.1,
                    maxOutputTokens = 1_000,
                    jsonOutput = true
                )
            )

        val response = postGenerateContent(payload, 12_000, 25_000, "Gemini NLU")
        return SarvamNluResponseParser.parseContract(stripJsonFences(extractTextFromCandidate(response)))
    }

    fun chat(history: List<Pair<String, String>>, userMessage: String, localDateTime: String): String {
        require(apiKey.isNotBlank()) { "Gemini API key is missing" }
        require(userMessage.isNotBlank()) { "Message is empty" }
        val contents = JSONArray()
        history.takeLast(12).forEach { (role, text) ->
            if (text.isNotBlank() && (role == "user" || role == "assistant" || role == "model")) {
                val geminiRole = if (role == "assistant") "model" else role
                contents.put(
                    JSONObject()
                        .put("role", geminiRole)
                        .put("parts", JSONArray().put(JSONObject().put("text", text)))
                )
            }
        }
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", userMessage)))
        )

        val payload = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put("text", SarvamNluClient.buildChatSystemPrompt(localDateTime, preferredLanguageCode()))
                    )
                )
            )
            .put("contents", contents)
            .put(
                "generationConfig",
                buildGenerationConfig(
                    temperature = 0.4,
                    maxOutputTokens = 800,
                    jsonOutput = false
                )
            )

        val response = postGenerateContent(payload, 12_000, 25_000, "Gemini chat")
        return extractTextFromCandidate(response).trim()
    }

    override fun chooseNextUiStep(
        goal: String,
        snapshot: ScreenSnapshot,
        actionHistory: List<String>,
        triedNodeIds: Set<Int>
    ): UiStepPlan {
        require(apiKey.isNotBlank()) { "Gemini API key is missing" }
        val openAiPayload = SarvamNluClient.buildUiPlannerPayload(
            goal = goal,
            snapshot = snapshot,
            actionHistory = actionHistory,
            triedNodeIds = triedNodeIds,
            model = model
        )
        val messages = openAiPayload.getJSONArray("messages")
        val sysPrompt = messages.getJSONObject(0).getString("content")
        val userMsg = messages.getJSONObject(1).getString("content")

        val payload = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", userMsg)))
                )
            )
            .put(
                "generationConfig",
                buildGenerationConfig(
                    temperature = 0.0,
                    maxOutputTokens = 900,
                    jsonOutput = true
                )
            )

        val response = postGenerateContent(payload, 6_000, 10_000, "Gemini UI planner")
        return SarvamNluClient.parseUiStepPlan(stripJsonFences(extractTextFromCandidate(response)), snapshot)
    }

    private fun buildGenerationConfig(
        temperature: Double,
        maxOutputTokens: Int,
        jsonOutput: Boolean
    ): JSONObject {
        val config = JSONObject()
            .put("temperature", temperature)
            .put("maxOutputTokens", maxOutputTokens)
        if (jsonOutput) {
            config.put("responseMimeType", "application/json")
        }
        if (model.contains("2.5") || model.contains("gemini-3")) {
            config.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
        }
        return config
    }

    private fun postGenerateContent(
        payload: JSONObject,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        label: String
    ): String {
        val url = "${AiProvider.GEMINI.endpoint}/$model:generateContent"
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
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

    companion object {
        fun extractTextFromCandidate(body: String): String {
            val parts = JSONObject(body)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
            val textBuilder = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                if (part.optBoolean("thought", false)) continue
                val text = part.optString("text", "")
                if (text.isNotEmpty()) {
                    textBuilder.append(text)
                }
            }
            return textBuilder.toString().ifEmpty {
                parts.getJSONObject(0).getString("text")
            }
        }

        internal fun stripJsonFences(raw: String): String {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("```")) return trimmed
            val withoutStart = trimmed.removePrefix("```json").removePrefix("```JSON").removePrefix("```").trimStart()
            return withoutStart.removeSuffix("```").trim()
        }
    }
}
