package org.loka.lite.speech

import android.util.Base64
import org.json.JSONObject
import org.loka.lite.engine.LanguageMix
import java.io.BufferedOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Stateless HTTP client for Sarvam AI's Bulbul v3 Text-to-Speech endpoint.
 */
class SarvamTtsClient(private val apiKey: String) {

    companion object {
        private const val ENDPOINT = "https://api.sarvam.ai/text-to-speech"
        private const val MODEL = "bulbul:v3"
        private const val SPEAKER = "shubh"
        private const val SAMPLE_RATE = 22050
        private const val TIMEOUT_MS = 15_000
    }

    fun synthesizeWav(
        text: String,
        languageMix: LanguageMix,
        preferredLanguageCode: String? = null
    ): ByteArray {
        val normalizedPreferred = AssistantLanguage.fromCode(preferredLanguageCode)?.code
        val targetLang = normalizedPreferred ?: when (languageMix) {
            LanguageMix.ENGLISH -> "en-IN"
            LanguageMix.HINGLISH -> "hi-IN"
            LanguageMix.KANNADA_ENGLISH -> "kn-IN"
        }

        val payload = JSONObject().apply {
            put("text", text.take(2500))
            put("language_code", targetLang)
            put("model", MODEL)
            put("speaker", SPEAKER)
            put("speech_sample_rate", SAMPLE_RATE)
            put("output_audio_codec", "wav")
        }.toString()

        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("api-subscription-key", apiKey)
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }

        try {
            OutputStreamWriter(BufferedOutputStream(connection.outputStream), Charsets.UTF_8).use { writer ->
                writer.write(payload)
                writer.flush()
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (status !in 200..299) {
                throw IllegalStateException("Sarvam TTS error ($status): ${body.take(200)}")
            }

            val audios = JSONObject(body).optJSONArray("audios")
            val base64Audio = audios?.optString(0)?.trim().orEmpty()
            if (base64Audio.isEmpty()) {
                throw IllegalStateException("Sarvam TTS returned empty audio")
            }
            return Base64.decode(base64Audio, Base64.DEFAULT)
        } finally {
            connection.disconnect()
        }
    }
}
