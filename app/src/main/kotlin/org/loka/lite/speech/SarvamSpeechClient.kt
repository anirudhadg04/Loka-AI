package org.loka.lite.speech

import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class SarvamSttResult(
    val transcript: String,
    val languageCode: String?
)

/**
 * Stateless HTTP client for Sarvam AI's Saaras v4 Speech-to-Text endpoint.
 * Sends only the ephemeral audio file with no user IDs, device IDs, or conversation history.
 */
class SarvamSpeechClient(private val apiKey: String) {

    companion object {
        private const val ENDPOINT = "https://api.sarvam.ai/speech-to-text"
        private const val MODEL = "saaras:v4"
        private const val MODE = "codemix"
        private const val LANGUAGE_AUTO = "unknown"
        private const val TIMEOUT_MS = 20_000
    }

    fun transcribe(wavFile: File, preferredLanguageCode: String? = null): SarvamSttResult {
        val boundary = "----LokaBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("api-subscription-key", apiKey)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        try {
            DataOutputStream(BufferedOutputStream(connection.outputStream)).use { out ->
                writeFormField(out, boundary, "model", MODEL)
                val languageCode = AssistantLanguage.fromCode(preferredLanguageCode)?.code ?: LANGUAGE_AUTO
                val mode = if (languageCode == AssistantLanguage.ENGLISH.code) "transcribe" else MODE
                writeFormField(out, boundary, "language_code", languageCode)
                writeFormField(out, boundary, "mode", mode)
                writeFilePart(out, boundary, "file", wavFile)
                out.writeBytes("--$boundary--\r\n")
                out.flush()
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (status !in 200..299) {
                throw IllegalStateException("Sarvam STT error ($status): ${body.take(200)}")
            }

            val json = JSONObject(body)
            val transcript = json.optString("transcript", "").trim()
            val languageCode = json.optString("language_code", "").trim().ifEmpty { null }
            return SarvamSttResult(transcript = transcript, languageCode = languageCode)
        } finally {
            connection.disconnect()
            wavFile.delete()
        }
    }

    private fun writeFormField(out: DataOutputStream, boundary: String, name: String, value: String) {
        out.writeBytes("--$boundary\r\n")
        out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
        out.write(value.toByteArray(Charsets.UTF_8))
        out.writeBytes("\r\n")
    }

    private fun writeFilePart(out: DataOutputStream, boundary: String, fieldName: String, file: File) {
        out.writeBytes("--$boundary\r\n")
        out.writeBytes(
            "Content-Disposition: form-data; name=\"$fieldName\"; filename=\"${file.name}\"\r\n"
        )
        out.writeBytes("Content-Type: audio/wav\r\n\r\n")
        file.inputStream().use { input ->
            input.copyTo(out)
        }
        out.writeBytes("\r\n")
    }
}
