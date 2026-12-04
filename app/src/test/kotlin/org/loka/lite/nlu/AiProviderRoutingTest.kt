package org.loka.lite.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.loka.lite.accessibility.ScreenSnapshot

class AiProviderRoutingTest {

    @Test
    fun providerMetadataAndLookup() {
        assertEquals(AiProvider.GEMINI, AiProvider.fromStored("gemini"))
        assertEquals(AiProvider.GROQ, AiProvider.fromStored("GROQ"))
        assertEquals(AiProvider.OPENROUTER, AiProvider.fromStored("OpenRouter"))
        assertEquals(AiProvider.MISTRAL, AiProvider.fromStored("mistral"))
        assertEquals(AiProvider.SARVAM, AiProvider.fromStored("sarvam"))
        assertEquals(AiProvider.ON_DEVICE, AiProvider.fromStored("on_device"))
        assertNull(AiProvider.fromStored("unknown"))

        assertTrue(AiProvider.GEMINI.supportsCloudStt)
        assertTrue(AiProvider.GROQ.supportsCloudStt)
        assertTrue(AiProvider.SARVAM.supportsCloudStt)
        assertFalse(AiProvider.OPENROUTER.supportsCloudStt)
        assertFalse(AiProvider.MISTRAL.supportsCloudStt)
        assertFalse(AiProvider.ON_DEVICE.supportsCloudStt)
    }

    @Test
    fun settingsEffectiveModelAndUsableKeyChecks() {
        val custom = AiProviderSettings(
            provider = AiProvider.GROQ,
            apiKey = "gsk_test_123",
            model = "llama-3.1-8b-instant"
        )
        assertEquals("llama-3.1-8b-instant", custom.effectiveModel)
        assertTrue(custom.hasUsableKey)

        val defaultModel = AiProviderSettings(
            provider = AiProvider.GEMINI,
            apiKey = "AIzaTestKey",
            model = "   "
        )
        assertEquals(AiProvider.GEMINI.defaultModel, defaultModel.effectiveModel)
        assertTrue(defaultModel.hasUsableKey)

        val missingKey = AiProviderSettings(provider = AiProvider.MISTRAL, apiKey = "  ")
        assertFalse(missingKey.hasUsableKey)

        val onDevice = AiProviderSettings(provider = AiProvider.ON_DEVICE, apiKey = "")
        assertTrue(onDevice.hasUsableKey)
    }

    @Test
    fun geminiExtractsCandidateTextAndSkipsThoughtParts() {
        val body = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      { "thought": true, "text": "thinking..." },
                      { "text": "{\"status\":\"DONE\",\"reason\":\"ok\"}" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        assertEquals("{\"status\":\"DONE\",\"reason\":\"ok\"}", GeminiNluClient.extractTextFromCandidate(body))
        assertEquals(
            "{\"ok\":true}",
            GeminiNluClient.stripJsonFences("```json\n{\"ok\":true}\n```")
        )
    }

    @Test(expected = IllegalStateException::class)
    fun routerRejectsUnderstandWhenOnDevice() {
        val router = DynamicAiClientRouter(
            settingsProvider = { AiProviderSettings(AiProvider.ON_DEVICE, "") }
        )
        router.understand("open brave", "2026-12-02T12:00:00+05:30")
    }

    @Test(expected = IllegalStateException::class)
    fun routerRejectsUiPlannerWhenKeyMissing() {
        val router = DynamicAiClientRouter(
            settingsProvider = { AiProviderSettings(AiProvider.GROQ, "") }
        )
        router.chooseNextUiStep(
            goal = "open youtube",
            snapshot = ScreenSnapshot("com.brave.browser", emptyList(), "fp-1"),
            actionHistory = emptyList(),
            triedNodeIds = emptySet()
        )
    }
}
