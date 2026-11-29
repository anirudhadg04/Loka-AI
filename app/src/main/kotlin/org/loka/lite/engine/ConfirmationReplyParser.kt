package org.loka.lite.engine

import java.util.Locale

enum class ConfirmationReply {
    CONFIRM,
    CANCEL,
    UNKNOWN
}

object ConfirmationReplyParser {
    private val affirmativeReplies = setOf(
        "yes", "yeah", "yep", "yup", "sure", "ok", "okay", "confirm", "proceed",
        "go ahead", "yes please", "yes proceed", "confirm action", "okay please",
        "haan", "ha", "ji", "kar do", "theek hai", "houdu", "howdu", "haudu", "sari", "maadu",
        "हाँ", "हां", "जी", "ठीक है", "कर दो",
        "হ্যাঁ", "ঠিক আছে",
        "હા", "બરાબર",
        "ಹೌದು", "ಸರಿ",
        "അതെ", "ശരി",
        "हो", "ठीक आहे",
        "ହଁ", "ଠିକ୍ ଅଛି",
        "ਹਾਂ", "ਠੀਕ ਹੈ",
        "ஆம்", "சரி",
        "అవును", "సరే"
    )

    private val negativeReplies = setOf(
        "no", "nope", "nah", "cancel", "stop", "never mind", "nevermind", "forget it", "leave it",
        "not now", "no thanks", "no thank you", "no cancel",
        "dont", "dont delete", "nahi", "mat karo", "rehne do", "chhodo", "chodo", "beda", "illa",
        "नहीं", "नही", "मत करो", "रहने दो", "छोड़ो",
        "না", "বাতিল",
        "ના", "નહીં", "રદ",
        "ಬೇಡ", "ಇಲ್ಲ",
        "ഇല്ല", "വേണ്ട",
        "नाही", "नको",
        "ନା", "ନାହିଁ",
        "ਨਹੀਂ", "ਨਾ",
        "இல்லை", "வேண்டாம்",
        "కాదు", "వద్దు"
    )

    fun parse(transcript: String): ConfirmationReply {
        val normalized = transcript.trim()
            .lowercase(Locale.ROOT)
            .replace("’", "")
            .replace("'", "")
            .replace(Regex("""[\p{P}\p{S}]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        return when (normalized) {
            in affirmativeReplies -> ConfirmationReply.CONFIRM
            in negativeReplies -> ConfirmationReply.CANCEL
            else -> ConfirmationReply.UNKNOWN
        }
    }
}
