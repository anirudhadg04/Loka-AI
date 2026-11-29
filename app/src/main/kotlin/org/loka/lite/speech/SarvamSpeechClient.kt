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
 * Stateless HTTP client for Loka AI's Saaras v4 Speech-to-Text endpoint.
 * Sends only the ephemeral audio file with no user IDs, device IDs, or conversation history.
 */
class SarvamSpeechClient(
    private val apiKey: String,
    private val backupApiKey: String = ""
) {

    companion object {
        private const val ENDPOINT = "https://api.sarvam.ai/speech-to-text"
        private const val MODEL = "saaras:v4"
        private const val MODE = "codemix"
        private const val LANGUAGE_AUTO = "unknown"
        private const val TIMEOUT_MS = 20_000

        internal fun buildFormFields(preferredLanguageCode: String?): List<Pair<String, String>> {
            val languageCode = AssistantLanguage.fromCode(preferredLanguageCode)?.code ?: LANGUAGE_AUTO
            val mode = if (languageCode == AssistantLanguage.ENGLISH.code) "transcribe" else MODE
            return listOf(
                "model" to MODEL,
                "language_code" to languageCode,
                "mode" to mode
            )
        }
    }

    fun transcribe(wavFile: File, preferredLanguageCode: String? = null): SarvamSttResult {
        val keys = listOf(apiKey, backupApiKey).filter { it.isNotBlank() }.distinct()
        try {
            var lastError: Throwable? = null
            for ((index, key) in keys.withIndex()) {
                val boundary = "----LokaBoundary${UUID.randomUUID().toString().replace("-", "")}"
                val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    setRequestProperty("api-subscription-key", key)
                    setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                }

                try {
                    DataOutputStream(BufferedOutputStream(connection.outputStream)).use { out ->
                        buildFormFields(preferredLanguageCode).forEach { (name, value) ->
                            writeFormField(out, boundary, name, value)
                        }
                        writeFilePart(out, boundary, "file", wavFile)
                        out.writeBytes("--$boundary--\r\n")
                        out.flush()
                    }

                    val status = connection.responseCode
                    val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

                    if (status !in 200..299) {
                        val err = IllegalStateException("Sarvam STT error ($status): ${body.take(200)}")
                        if (status in setOf(401, 402, 403, 429) && index < keys.lastIndex) {
                            lastError = err
                            continue
                        }
                        throw err
                    }

                    val json = JSONObject(body)
                    val transcript = json.optString("transcript", "").trim()
                    val languageCode = json.optString("language_code", "").trim().ifEmpty { null }
                    return SarvamSttResult(transcript = transcript, languageCode = languageCode)
                } finally {
                    connection.disconnect()
                }
            }
            throw (lastError ?: IllegalStateException("Sarvam STT failed"))
        } finally {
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
