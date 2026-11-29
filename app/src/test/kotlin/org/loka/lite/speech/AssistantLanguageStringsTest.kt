package org.loka.lite.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantLanguageStringsTest {
    @Test
    fun greetingUsesTheSelectedLanguageScript() {
        assertEquals("Namaskara!", UiStrings.forLanguage(AssistantLanguage.ENGLISH).greeting)
        assertEquals("नमस्कार!", UiStrings.forLanguage(AssistantLanguage.HINDI).greeting)
        assertEquals("নমস্কার!", UiStrings.forLanguage(AssistantLanguage.BENGALI).greeting)
        assertEquals("નમસ્કાર!", UiStrings.forLanguage(AssistantLanguage.GUJARATI).greeting)
        assertEquals("ನಮಸ್ಕಾರ!", UiStrings.forLanguage(AssistantLanguage.KANNADA).greeting)
        assertEquals("നമസ്കാരം!", UiStrings.forLanguage(AssistantLanguage.MALAYALAM).greeting)
        assertEquals("नमस्कार!", UiStrings.forLanguage(AssistantLanguage.MARATHI).greeting)
        assertEquals("ନମସ୍କାର!", UiStrings.forLanguage(AssistantLanguage.ODIA).greeting)
        assertEquals("ਸਤ ਸ੍ਰੀ ਅਕਾਲ!", UiStrings.forLanguage(AssistantLanguage.PUNJABI).greeting)
        assertEquals("வணக்கம்!", UiStrings.forLanguage(AssistantLanguage.TAMIL).greeting)
        assertEquals("నమస్కారం!", UiStrings.forLanguage(AssistantLanguage.TELUGU).greeting)
    }

    @Test
    fun playbackAndCopyLabelsExistForEverySupportedLanguage() {
        AssistantLanguage.values().forEach { language ->
            val copy = UiStrings.forLanguage(language)
            assertFalse(copy.play.isBlank())
            assertFalse(copy.copy.isBlank())
            assertFalse(copy.copied.isBlank())
        }
    }

    @Test
    fun newsControlsAndTranslationStatusExistInEverySupportedLanguage() {
        AssistantLanguage.values().forEach { language ->
            val copy = UiStrings.forLanguage(language)
            assertFalse(copy.viewAllStories.isBlank())
            assertFalse(copy.moreNews.isBlank())
            assertFalse(copy.latestStories.isBlank())
            assertFalse(copy.storiesCount.isBlank())
            assertFalse(copy.tapStoryToOpenSource.isBlank())
            assertFalse(copy.newsTranslating.isBlank())
            assertFalse(copy.newsTranslationUnavailable.isBlank())
            assertFalse(copy.healthSafetyTitle.isBlank())
            assertFalse(copy.medicalEmergencyResponse.isBlank())
            assertFalse(copy.medicalAdviceUnavailable.isBlank())
            assertFalse(copy.findNearbyHospitals.isBlank())
            assertFalse(copy.mapsShowsPhotos.isBlank())
            assertFalse(copy.mapsUnavailable.isBlank())
            assertTrue(copy.viewAllStories.contains("{count}"))
            assertTrue(copy.storiesCount.contains("{count}"))
        }
    }
}
