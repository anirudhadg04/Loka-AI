package org.loka.lite.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.loka.lite.speech.SarvamSpeechClient

class Stage6PrivacyTest {
    @Test
    fun intentRequestContainsOnlyModelConfigAndSingleTranscript() {
        val transcript = "What is happening in Bengaluru?"
        val payload = SarvamNluClient(apiKey = "test-key")
            .buildUnderstandingPayload(transcript, "2026-11-29T17:00:00+05:30")
        val messages = payload.getJSONArray("messages")
        val userMessage = messages.getJSONObject(1)

        assertEquals(
            setOf("model", "temperature", "max_tokens", "response_format", "messages"),
            payload.keys().asSequence().toSet()
        )
        assertEquals(2, messages.length())
        assertEquals(setOf("role", "content"), userMessage.keys().asSequence().toSet())
        assertEquals("user", userMessage.getString("role"))
        assertEquals(transcript, userMessage.getString("content"))
        assertFalse(payload.toString().contains("test-key"))
    }

    @Test
    fun speechUploadMetadataContainsOnlySarvamProtocolFields() {
        val kannadaFields = SarvamSpeechClient.buildFormFields("kn-IN")
        val englishFields = SarvamSpeechClient.buildFormFields("en-IN")

        assertEquals(listOf("model", "language_code", "mode"), kannadaFields.map { it.first })
        assertEquals(
            listOf("saaras:v4", "kn-IN", "codemix"),
            kannadaFields.map { it.second }
        )
        assertEquals(
            listOf("saaras:v4", "en-IN", "transcribe"),
            englishFields.map { it.second }
        )
    }
}
