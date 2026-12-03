package org.loka.lite.speech

import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Stateless Groq Whisper STT client (`whisper-large-v3-turbo`).
 * Sends only the ephemeral WAV clip and deletes it immediately afterward.
 */
class GroqWhisperClient(private val apiKey: String) {

    fun transcribe(wavFile: File, preferredLanguageCode: String? = null): SarvamSttResult {
        require(apiKey.isNotBlank()) { "Groq API key is missing" }
        val boundary = "----LokaGroqBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            DataOutputStream(BufferedOutputStream(connection.outputStream)).use { out ->
                writeField(out, boundary, "model", MODEL)
                AssistantLanguage.fromCode(preferredLanguageCode)?.code?.substringBefore('-')?.let { iso2 ->
                    writeField(out, boundary, "language", iso2)
                }
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"${wavFile.name}\"\r\n")
                out.writeBytes("Content-Type: audio/wav\r\n\r\n")
                wavFile.inputStream().use { it.copyTo(out) }
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw IOException("Groq STT failed ($status): ${body.take(180)}")
            }
            val transcript = JSONObject(body).optString("text", "").trim()
            return SarvamSttResult(transcript = transcript, languageCode = preferredLanguageCode)
        } finally {
            connection.disconnect()
            wavFile.delete()
        }
    }

    private fun writeField(out: DataOutputStream, boundary: String, name: String, value: String) {
        out.writeBytes("--$boundary\r\n")
        out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
        out.write(value.toByteArray(Charsets.UTF_8))
        out.writeBytes("\r\n")
    }

    companion object {
        private const val ENDPOINT = "https://api.groq.com/openai/v1/audio/transcriptions"
        private const val MODEL = "whisper-large-v3-turbo"
    }
}
