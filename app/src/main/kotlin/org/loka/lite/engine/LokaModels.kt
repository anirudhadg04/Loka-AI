package org.loka.lite.engine

/** Detected language style used so LOKA's response mirrors the user's code-mix. */
enum class LanguageMix(val displayName: String) {
    ENGLISH("English"),
    HINGLISH("Hinglish"),
    KANNADA_ENGLISH("Kannada-English")
}

/** Constrained set of intents supported by LOKA Lite. */
sealed class LokaIntent {
    data class CreateReminder(val title: String, val triggerAtMillis: Long) : LokaIntent()
    data class SaveNote(val content: String) : LokaIntent()
    data class OpenApp(val appQuery: String) : LokaIntent()
    data class SendWhatsAppMessage(val contactQuery: String, val message: String) : LokaIntent()
    data class GetNews(val query: String) : LokaIntent()
    data class Clarify(val promptInUserMix: String) : LokaIntent()
    data class Unknown(val fallbackMessage: String) : LokaIntent()
}

/** Result of passing a user transcript through language detection, intent parsing, and formatting. */
data class ParsedUtterance(
    val originalText: String,
    val languageMix: LanguageMix,
    val intent: LokaIntent,
    val formattedResponse: String,
    val intents: List<LokaIntent> = listOf(intent)
)
