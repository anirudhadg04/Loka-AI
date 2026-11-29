package org.loka.lite.engine

/**
 * Classifies an utterance as [LanguageMix.ENGLISH], [LanguageMix.HINGLISH],
 * or [LanguageMix.KANNADA_ENGLISH] using script checks and weighted romanized lexicons.
 */
object LanguageMixDetector {

    private val devanagariRegex = Regex("[\u0900-\u097F]")
    private val kannadaRegex = Regex("[\u0C80-\u0CFF]")
    private val indianScriptRegex = Regex("[\u0900-\u0D7F]")
    private val latinRegex = Regex("[A-Za-z]")
    private val tokenSplitter = Regex("[^\\p{L}\\p{N}]+")

    private val kannadaStrongMarkers = setOf(
        "naale", "nale", "ivattu", "ivathu", "ninne", "naadiddu", "nadiddu",
        "beligge", "belagge", "madhyana", "sanje", "raatri", "gante", "gantege", "ghantege",
        "maadu", "madu", "maadi", "madi", "maadbeku", "madbeku", "maadoke", "madoke",
        "maaduttini", "maadiddini", "haaku", "haku", "haaki", "beku", "beda",
        "aaythu", "aythu", "aaytu", "helu", "heli", "nodu", "nodi", "togo", "togolli",
        "thogobeku", "tegiri", "tegi", "baredko", "bardko", "nenapu", "nenapittuko",
        "samachara", "vaarte", "varthe", "aagtide", "agtide", "yenu", "enu", "yaake",
        "yake", "yaavaga", "yavaga", "hege", "idya", "illa", "alla", "alli", "dalli",
        "aamele", "nimisha", "nanna", "nanage", "namma", "ninna", "naanu", "neenu",
        "avaru", "idanna", "bagge", "ivattina"
    )

    private val kannadaWeakMarkers = setOf(
        "ge", "ide", "idu", "adu", "idhu", "adhu", "kodi", "kodu", "mattu"
    )

    private val hinglishStrongMarkers = setOf(
        "kal", "aaj", "parso", "subah", "subha", "savere", "dopahar", "shaam", "sham",
        "raat", "baje", "ghante", "karna", "karo", "kardo", "karne", "karke",
        "rakho", "rakhna", "rakh", "batao", "bata", "dikhao", "kholo", "khol", "kholna",
        "likho", "likh", "likhna", "yaad", "dilana", "dila", "dilaana", "sunao",
        "padho", "bhejo", "theek", "thik", "haan", "nahi", "kya", "kaise", "kab",
        "kahan", "chahiye", "hoga", "hua", "hain", "hai", "mujhe", "mera", "meri",
        "mere", "aap", "tum", "khabar", "khabrein", "samachar", "taaza", "mein",
        "liye", "baad", "abhi", "chalu", "dawai", "doodh", "aur", "yeh"
    )

    private val hinglishWeakMarkers = setOf(
        "ko", "ka", "ki", "ke", "se", "par", "pe", "tha", "thi", "lo"
    )

    private val phraseBonusKannada = listOf(
        "reminder haaku", "reminder haku", "open maadu", "open madi", "call maadbeku",
        "en aagtide", "note maadu", "nenapu maadu"
    )

    private val phraseBonusHinglish = listOf(
        "ke liye", "remind karna", "kar do", "kar diya", "yaad rakhna", "yaad dila",
        "kya ho raha", "likh lo", "chalu karo", "open karo"
    )

    fun detect(text: String): LanguageMix {
        if (text.isBlank()) return LanguageMix.ENGLISH

        val hasDevanagari = devanagariRegex.containsMatchIn(text)
        val hasKannadaScript = kannadaRegex.containsMatchIn(text)
        if (hasKannadaScript && !hasDevanagari) return LanguageMix.KANNADA_ENGLISH
        if (hasDevanagari && !hasKannadaScript) return LanguageMix.HINGLISH

        val lower = text.lowercase()
        val tokens = lower.split(tokenSplitter).filter { it.isNotEmpty() }

        var kannadaScore = if (hasKannadaScript) 4 else 0
        var hinglishScore = if (hasDevanagari) 4 else 0

        for (token in tokens) {
            when (token) {
                in kannadaStrongMarkers -> kannadaScore += 3
                in kannadaWeakMarkers -> kannadaScore += 1
            }
            when (token) {
                in hinglishStrongMarkers -> hinglishScore += 3
                in hinglishWeakMarkers -> hinglishScore += 1
            }

        }

        for (phrase in phraseBonusKannada) {
            if (lower.contains(phrase)) kannadaScore += 3
        }
        for (phrase in phraseBonusHinglish) {
            if (lower.contains(phrase)) hinglishScore += 3
        }

        return when {
            kannadaScore >= 3 && kannadaScore >= hinglishScore -> LanguageMix.KANNADA_ENGLISH
            hinglishScore >= 3 -> LanguageMix.HINGLISH
            else -> LanguageMix.ENGLISH
        }
    }

    fun isDeliberatelyMixed(text: String): Boolean {
        if (text.isBlank()) return false
        val hasIndianScript = indianScriptRegex.containsMatchIn(text)
        val hasLatin = latinRegex.containsMatchIn(text)
        if (hasIndianScript && hasLatin) return true

        return !hasIndianScript && detect(text) in setOf(LanguageMix.HINGLISH, LanguageMix.KANNADA_ENGLISH)
    }
}
