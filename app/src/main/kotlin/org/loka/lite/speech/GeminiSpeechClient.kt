package org.loka.lite.speech

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class GeminiSttResult(
    val transcript: String,
    val languageCode: String?
)

/**
 * Stateless HTTP client using Gemini's `generateContent` audio input for Speech-to-Text.
 * Sends only the ephemeral audio clip with no user IDs, device IDs, or conversation history.
 */
class GeminiSpeechClient(
    private val apiKey: String,
    private val model: String = MODEL
) {

    companion object {
        private const val MODEL = "gemini-3.8-flash"
        private const val TIMEOUT_MS = 20_000
    }

    fun transcribe(wavFile: File, preferredLanguageCode: String? = null): GeminiSttResult {
        require(apiKey.isNotBlank()) { "Gemini API key is missing" }
        try {
            val wavBytes = wavFile.readBytes()
            val encodedAudio = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
            val preferred = AssistantLanguage.fromCode(preferredLanguageCode)
            val langHint = preferred?.let {
                "Preferred language is ${it.displayName} (${it.code}) if spoken in that language or mixed with English."
            } ?: "Detect the spoken language (for example en-IN, hi-IN, kn-IN, ta-IN, te-IN, ml-IN, mr-IN, bn-IN, gu-IN, pa-IN, or od-IN)."

            val prompt = "Transcribe the user's spoken audio verbatim. $langHint " +
                "Preserve natural code-mixing (Hinglish or Kannada-English) accurately. " +
                "Return strict JSON with keys `transcript` (string, empty if no speech) and `language_code` (BCP-47 tag)."

            val payload = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put(
                                "parts",
                                JSONArray()
                                    .put(JSONObject().put("text", prompt))
                                    .put(
                                        JSONObject().put(
                                            "inlineData",
                                            JSONObject()
                                                .put("mimeType", "audio/wav")
                                                .put("data", encodedAudio)
                                        )
                                    )
                            )
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.0)
                        .put("maxOutputTokens", 300)
                        .put("responseMimeType", "application/json")
                )

            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }

            return try {
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val body = if (status in 200..299) {
                    connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } else {
                    val err = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    throw IOException("Gemini STT failed ($status): ${err.take(180)}")
                }
                val content = JSONObject(body)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
                val parsed = JSONObject(content)
                GeminiSttResult(
                    transcript = parsed.optString("transcript").trim(),
                    languageCode = parsed.optString("language_code").takeIf { it.isNotBlank() && it != "null" }
                )
            } finally {
                connection.disconnect()
            }
        } finally {
            wavFile.delete()
        }
    }
}
