package org.loka.lite.engine

import java.time.ZoneId

/**
 * End-to-end Stage 2 understanding pipeline: language-mix detection,
 * constrained intent extraction, and mirrored response formatting.
 */
class LokaPipeline(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zoneId: ZoneId = ZoneId.systemDefault()
) {
    private val intentParser = IntentParser(clock = clock, zoneId = zoneId)
    private val responseFormatter = ResponseFormatter(clock = clock, zoneId = zoneId)

    fun process(transcript: String, sttLanguageCode: String? = null): ParsedUtterance {
        val cleaned = transcript.trim()
        val detectedByText = LanguageMixDetector.detect(cleaned)
        val mix = when {
            detectedByText != LanguageMix.ENGLISH -> detectedByText
            sttLanguageCode?.startsWith("kn", ignoreCase = true) == true -> LanguageMix.KANNADA_ENGLISH
            sttLanguageCode?.startsWith("hi", ignoreCase = true) == true -> LanguageMix.HINGLISH
            else -> LanguageMix.ENGLISH
        }
        val intents = intentParser.parseAll(cleaned, mix)
        val intent = intents.first()
        val response = intents.joinToString(" ") { responseFormatter.format(it, mix) }
        return ParsedUtterance(
            originalText = cleaned,
            languageMix = mix,
            intent = intent,
            formattedResponse = response,
            intents = intents
        )
    }
}
