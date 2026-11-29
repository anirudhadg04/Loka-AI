package org.loka.lite.speech

/** Languages available end-to-end through Saaras v4, Sarvam 105B Conversations, and Bulbul v3. */
enum class AssistantLanguage(val displayName: String, val code: String) {
    ENGLISH("English", "en-IN"),
    HINDI("हिन्दी", "hi-IN"),
    BENGALI("বাংলা", "bn-IN"),
    GUJARATI("ગુજરાતી", "gu-IN"),
    KANNADA("ಕನ್ನಡ", "kn-IN"),
    MALAYALAM("മലയാളം", "ml-IN"),
    MARATHI("मराठी", "mr-IN"),
    ODIA("ଓଡ଼ିଆ", "od-IN"),
    PUNJABI("ਪੰਜਾਬੀ", "pa-IN"),
    TAMIL("தமிழ்", "ta-IN"),
    TELUGU("తెలుగు", "te-IN");

    companion object {
        fun fromCode(code: String?): AssistantLanguage? =
            values().firstOrNull { it.code.equals(code, ignoreCase = true) }

        fun fromPreference(value: String?): AssistantLanguage =
            values().firstOrNull { it.name.equals(value, ignoreCase = true) } ?: ENGLISH
    }
}
