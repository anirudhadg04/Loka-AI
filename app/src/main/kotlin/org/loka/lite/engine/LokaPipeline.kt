package org.loka.lite.engine

import java.time.ZoneId
import org.loka.lite.speech.AssistantLanguage

/**
 * End-to-end Stage 2 understanding pipeline: language-mix detection,
 * constrained intent extraction, and mirrored response formatting.
 */
class LokaPipeline(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val installedAppNamesProvider: () -> List<String> = { emptyList() },
    private val assistantLanguageProvider: () -> AssistantLanguage? = { null }
) {
    private val intentParser = IntentParser(
        clock = clock,
        zoneId = zoneId,
        installedAppNamesProvider = installedAppNamesProvider,
        assistantLanguageProvider = assistantLanguageProvider
    )
    private val responseFormatter = ResponseFormatter(clock = clock, zoneId = zoneId)

    fun process(transcript: String, sttLanguageCode: String? = null): ParsedUtterance {
        val cleaned = transcript.trim()
        val assistantLanguage = OfflineLanguageNormalizer.resolveLanguage(
            cleaned,
            sttLanguageCode,
            assistantLanguageProvider()
        )
        val parserInput = OfflineLanguageNormalizer.normalize(cleaned, assistantLanguage)
        val detectedByText = LanguageMixDetector.detect(cleaned)
        val mix = when {
            detectedByText != LanguageMix.ENGLISH -> detectedByText
            sttLanguageCode?.startsWith("kn", ignoreCase = true) == true -> LanguageMix.KANNADA_ENGLISH
            sttLanguageCode?.startsWith("hi", ignoreCase = true) == true -> LanguageMix.HINGLISH
            else -> LanguageMix.ENGLISH
        }
        val intents = intentParser.parseAll(parserInput, mix)
        val intent = intents.first()
        val response = intents.joinToString(" ") {
            responseFormatter.format(
                it,
                mix,
                assistantLanguage,
                LanguageMixDetector.isDeliberatelyMixed(cleaned)
            )
        }
        return ParsedUtterance(
            originalText = cleaned,
            languageMix = mix,
            intent = intent,
            formattedResponse = response,
            intents = intents
        )
    }
}

/** Tracks an active multi-turn clarification request across Push-to-Talk turns. */
class ClarificationSession {
    data class PendingContext(
        val originalUtterance: String,
        val languageMix: LanguageMix,
        val sttLanguageCode: String?
    )

    var pending: PendingContext? = null
        private set

    fun start(originalUtterance: String, languageMix: LanguageMix, sttLanguageCode: String?) {
        pending = PendingContext(originalUtterance.trim(), languageMix, sttLanguageCode)
    }

    fun clear() {
        pending = null
    }

    fun isCancellation(reply: String): Boolean =
        ConfirmationReplyParser.parse(reply) == ConfirmationReply.CANCEL

    fun mergeFollowUp(followUp: String): String {
        val base = pending?.originalUtterance.orEmpty()
        return if (base.isEmpty()) followUp.trim() else "$base. ${followUp.trim()}"
    }
}
