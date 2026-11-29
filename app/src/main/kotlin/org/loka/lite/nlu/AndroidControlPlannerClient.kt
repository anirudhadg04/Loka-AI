package org.loka.lite.nlu

import org.json.JSONObject
import org.loka.lite.accessibility.ScreenSnapshot
import org.loka.lite.accessibility.UiStepPlan
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * OpenAI-compatible client for a fine-tuned `android_control` UI planner endpoint.
 * Falls back safely to [fallbackPlanner] (e.g. [GeminiNluClient]) whenever no custom
 * endpoint is configured or if the remote planner fails.
 */
class AndroidControlPlannerClient(
    private val endpoint: String,
    private val apiKey: String = "",
    private val model: String = DEFAULT_MODEL,
    private val fallbackPlanner: UiPlannerClient? = null
) : UiPlannerClient {

    override fun chooseNextUiStep(
        goal: String,
        snapshot: ScreenSnapshot,
        actionHistory: List<String>,
        triedNodeIds: Set<Int>
    ): UiStepPlan {
        if (endpoint.isBlank()) {
            return fallbackPlanner?.chooseNextUiStep(goal, snapshot, actionHistory, triedNodeIds)
                ?: throw IllegalStateException("AndroidControl planner endpoint is not configured")
        }

        return try {
            val payload = GeminiNluClient.buildUiPlannerPayload(
                goal = goal,
                snapshot = snapshot,
                actionHistory = actionHistory,
                triedNodeIds = triedNodeIds,
                model = model
            )
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6_000
                readTimeout = 10_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }
            val body = try {
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                if (status !in 200..299) throw IOException("AndroidControl planner failed ($status)")
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                connection.disconnect()
            }
            val content = JSONObject(body).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
            GeminiNluClient.parseUiStepPlan(content, snapshot)
        } catch (error: Exception) {
            fallbackPlanner?.chooseNextUiStep(goal, snapshot, actionHistory, triedNodeIds)
                ?: throw error
        }
    }

    companion object {
        const val DEFAULT_MODEL = "loka-android-control-planner"
    }
}
