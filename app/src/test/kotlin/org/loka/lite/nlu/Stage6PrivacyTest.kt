package org.loka.lite.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject
import org.loka.lite.news.NewsItem
import org.loka.lite.speech.AssistantLanguage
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

    @Test
    fun newsTranslationPayloadContainsOnlyPublicTitlesAndSummaries() {
        val item = NewsItem(
            title = "Public headline",
            summary = "Public summary",
            source = "SOURCE_NAME_MUST_STAY_LOCAL",
            imageUrl = "https://images.example.com/story.png",
            articleUrl = "https://publisher.example/story"
        )

        val client = SarvamNluClient(apiKey = "test-key")
        val payload = client.buildNewsTranslationPayload(
            listOf(item),
            AssistantLanguage.HINDI
        )
        val messages = payload.getJSONArray("messages")
        val userContent = JSONObject(messages.getJSONObject(1).getString("content"))
        val translatedInput = userContent.getJSONArray("items").getJSONObject(0)

        assertEquals(setOf("id", "title", "summary"), translatedInput.keys().asSequence().toSet())
        assertEquals("Public headline", translatedInput.getString("title"))
        assertEquals("Public summary", translatedInput.getString("summary"))
        assertTrue(payload.toString().contains("Hindi"))
        assertFalse(payload.toString().contains("SOURCE_NAME_MUST_STAY_LOCAL"))
        assertFalse(payload.toString().contains("https://"))
    }

    @Test
    fun newsTranslationReplacesOnlyTitleAndSummary() {
        val original = NewsItem(
            title = "Original title",
            summary = "Original summary",
            source = "Original Publisher",
            imageUrl = "https://images.example.com/story.png",
            articleUrl = "https://publisher.example/story",
            imageIsPublisherIcon = true
        )
        val response = JSONObject()
            .put(
                "items",
                JSONArray().put(
                    JSONObject()
                        .put("id", 0)
                        .put("title", "अनुवादित शीर्षक")
                        .put("summary", "अनुवादित सारांश")
                )
            )

        val translated = SarvamNluClient(apiKey = "test-key")
            .parseNewsTranslation(response.toString(), listOf(original)).single()

        assertEquals("अनुवादित शीर्षक", translated.title)
        assertEquals("अनुवादित सारांश", translated.summary)
        assertEquals(original.source, translated.source)
        assertEquals(original.imageUrl, translated.imageUrl)
        assertEquals(original.articleUrl, translated.articleUrl)
        assertEquals(original.imageIsPublisherIcon, translated.imageIsPublisherIcon)
    }
}
