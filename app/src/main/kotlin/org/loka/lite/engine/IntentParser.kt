package org.loka.lite.engine

import java.time.ZoneId

/**
 * Tightly constrained intent parser supporting only reminders, notes, app launch,
 * news queries, clarification prompts, and unknown fallbacks.
 */
class IntentParser(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zoneId: ZoneId = ZoneId.systemDefault()
) {
    private val reminderCueRegex = Regex(
        """(?i)\b(remind|reminder|reminders|yaad\s+dila(?:na|\s+do|\s+dena)?|nenapu\s+maad(?:u|i)|nenapu\s+mad(?:u|i)|alarm)\b|(?<!\p{L})(?:याद\s+दिला(?:ना|\s+दो|\s+देना)?|रिमाइंडर|रिमाइंड|ನೆನಪು\s+ಮಾಡ(?:ು|ಿ)|ರಿಮೈಂಡರ್)(?!\p{L})"""
    )
    private val rememberToRegex = Regex("""(?i)^\s*remember\s+to\b""")

    private val newsCueRegex = Regex(
        """(?i)\b(news|headlines|khabar|khabrein|samachar|samachara|vaarte|varthe)\b""" +
            """|(?i)what(?:'s|\s+is)\s+happening\s+(?:in|around|at)\b""" +
            """|(?i)\bkya\s+ho\s+raha\s+(?:hai|hain)\b""" +
            """|(?i)\b(?:en|yenu)\s+(?:aagtide|agtide|naditide)\b""" +
            """|(?<!\p{L})(?:खबर|खबरें|समाचार|क्या\s+हो\s+रहा\s+है|ಸಮಾಚಾರ|ವಾರ್ತೆ|ಸುದ್ದಿ|ಏನು\s+ಆಗ್ತಿದೆ)(?!\p{L})"""
    )

    private val openAppCueRegex = Regex(
        """(?i)\b(open|launch|start|kholo|khol\s+do|kholna|chalu\s+karo|tegiri|tegi)\b""" +
            """|(?i)\b[a-z0-9]+\s+(?:haaku|haku)\b""" +
            """|(?<!\p{L})(?:खोलो|खोल\s+दो|चालू\s+करो|ತೆಗಿ|ತೆಗಿರಿ|ಓಪನ್\s+ಮಾಡು)(?!\p{L})"""
    )

    private val noteCueRegex = Regex(
        """(?i)\b(note|notes|write\s+down|jot\s+down|remember|likho|likh\s+lo|likhna|yaad\s+rakh(?:na)?|baredko|bardko|nenapittuko)\b|(?<!\p{L})(?:लिखो|लिख\s+लो|याद\s+रखना|नोट|ಬರೆದುಕೊ|ನೆನಪಿಟ್ಟುಕೊ|ನೋಟ್)(?!\p{L})"""
    )

    fun parse(text: String, languageMix: LanguageMix): LokaIntent {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return LokaIntent.Unknown(ResponseFormatter.unknownFallback(languageMix))
        }

        val now = clock()
        val maybeTime = RelativeTimeParser.parse(trimmed, now, zoneId)
        val isReminder = reminderCueRegex.containsMatchIn(trimmed) ||
            (rememberToRegex.containsMatchIn(trimmed) && maybeTime != null)

        if (isReminder) {
            return parseReminder(trimmed, maybeTime, languageMix)
        }

        if (newsCueRegex.containsMatchIn(trimmed)) {
            return parseNews(trimmed)
        }

        if (openAppCueRegex.containsMatchIn(trimmed)) {
            return parseOpenApp(trimmed, languageMix)
        }

        if (noteCueRegex.containsMatchIn(trimmed)) {
            return parseNote(trimmed, languageMix)
        }

        return LokaIntent.Unknown(ResponseFormatter.unknownFallback(languageMix))
    }

    private fun parseReminder(
        original: String,
        timeResult: ParsedTimeResult?,
        languageMix: LanguageMix
    ): LokaIntent {
        if (timeResult == null) {
            return LokaIntent.Clarify(ResponseFormatter.clarifyReminderTime(languageMix))
        }
        val title = cleanReminderTitle(timeResult.remainingText)
        if (title.isEmpty()) {
            return LokaIntent.Clarify(ResponseFormatter.clarifyReminderTitle(languageMix))
        }
        return LokaIntent.CreateReminder(title = title, triggerAtMillis = timeResult.triggerAtMillis)
    }

    private fun cleanReminderTitle(raw: String): String {
        var working = raw
            .replace(Regex("""(?i)\b(?:please|plz)\b"""), " ")
            .replace(
                Regex(
                    """(?i)\b(?:set\s+a\s+reminder\s+(?:for|to)|set\s+reminder\s+(?:for|to)|set\s+a\s+reminder|set\s+reminder|remind\s+me\s+to|remind\s+me|remember\s+to|remind\s+kar\s+do|remind\s+karna|remind\s+karo|yaad\s+dila\s+dena|yaad\s+dila\s+do|yaad\s+dilana|yaad\s+dila|reminder\s+set\s+kar\s+do|reminder\s+set\s+karo|reminder\s+lagao|reminder\s+haaku|reminder\s+haku|reminder\s+haaki|reminder\s+maadu|reminder\s+madu|remind\s+maadu|remind\s+madu|nenapu\s+maadu|nenapu\s+madu|ka\s+reminder|ke\s+liye|reminder|remind)\b|(?<!\p{L})(?:याद\s+दिला\s+देना|याद\s+दिला\s+दो|याद\s+दिलाना|याद\s+दिला|के\s+लिए|रिमाइंडर|रिमाइंड|ನೆನಪು\s+ಮಾಡು|ನೆನಪು\s+ಮಾಡಿ|ರಿಮೈಂಡರ್|ಹಾಕು|ಹಾಕಿ)(?!\p{L})"""
                ),
                " "
            )
            .replace(Regex("""[,.:;!?]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        // Strip trailing Hinglish / Kannada-English verbal glue (e.g., "karne", "maadbeku").
        var changed = true
        while (changed) {
            val stripped = working
                .replace(Regex("""(?i)\b(?:karne|karna|karo|ka|ko|maadbeku|madbeku|maadoke|madoke|maadu|madu|beku|ge)$|(?<!\p{L})(?:करने|करना|करो|का|को|माडबेकु|ಮಾಡಬೇಕು|ಮಾಡು|ಮಾಡಿ|ಬೇಕು|ಗೆ)$"""), "")
                .trim()
            changed = stripped != working
            working = stripped
        }

        // Reorder "<target> ko/ge <verb>" -> "<verb> <target>" (e.g., "Mom ko call" -> "call Mom").
        val targetVerbMatch = Regex(
            """(?i)^(.+?)\s+(?:ko|ge|को|ಗೆ)\s+(call|message|text|email|wish|pay|meet|send)$"""
        ).matchEntire(working)
        if (targetVerbMatch != null) {
            val target = targetVerbMatch.groupValues[1].trim()
            val verb = targetVerbMatch.groupValues[2].lowercase()
            working = "$verb $target"
        }

        return working
            .replace(Regex("""\s+"""), " ")
            .trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    private fun parseNote(original: String, languageMix: LanguageMix): LokaIntent {
        val content = original
            .replace(
                Regex(
                    """(?i)\b(?:yeh\s+note\s+save\s+kar\s+do|yeh\s+note\s+save\s+karo|note\s+save\s+kar\s+do|note\s+save\s+karo|save\s+a\s+note|save\s+note|take\s+a\s+note|add\s+a\s+note|note\s+down|note\s+that|write\s+down|jot\s+down|remember\s+that|remember|note\s+likh\s+lo|note\s+likho|likh\s+lo|likho|yaad\s+rakhna|yaad\s+rakh|note\s+maadu|note\s+madu|note\s+haaku|note\s+haku|idanna|baredko|bardko|nenapittuko|note)\b"""
                ),
                " "
            )
            .replace(Regex("""^[\s,:-]+"""), "")
            .replace(Regex("""[.!?]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

        if (content.isEmpty()) {
            return LokaIntent.Clarify(ResponseFormatter.clarifyNoteContent(languageMix))
        }
        return LokaIntent.SaveNote(content)
    }

    private fun parseOpenApp(original: String, languageMix: LanguageMix): LokaIntent {
        val appQuery = original
            .replace(
                Regex(
                    """(?i)\b(?:open|launch|start|the|app|application|please|plz|khol\s+do|kholna|kholo|chalu\s+karo|karo|maadu|maadi|madu|madi|tegiri|tegi|haaku|haku|ko|annu)\b"""
                ),
                " "
            )
            .replace(Regex("""[,.:;!?]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        if (appQuery.isEmpty()) {
            return LokaIntent.Clarify(ResponseFormatter.clarifyAppName(languageMix))
        }

        val normalizedApp = appQuery.split(" ").joinToString(" ") { word ->
            if (word.any { it.isUpperCase() }) word else word.replaceFirstChar { it.titlecase() }
        }
        return LokaIntent.OpenApp(normalizedApp)
    }

    private fun parseNews(original: String): LokaIntent {
        val sanitized = original
            .replace(
                Regex(
                    """(?i)\b(?:what(?:'s|\s+is)\s+happening\s+(?:in|around|at)|tell\s+me\s+(?:the\s+)?(?:latest\s+)?|latest\s+news|breaking\s+news|headlines|news|khabar|khabrein|samachar|samachara|vaarte|varthe|batao|sunao|dikhao|helu|heli|kya\s+ho\s+raha\s+(?:hai|hain)|(?:en|yenu)\s+(?:aagtide|agtide|naditide)|about|from|in|ki|ka|mein|alli|bagge|aaj|ivattu|ivattina|please|the)\b"""
                ),
                " "
            )
            .replace(Regex("""[,.:;!?]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        val query = if (sanitized.isEmpty() || sanitized.equals("today", ignoreCase = true)) {
            "India top news"
        } else {
            sanitized
        }
        return LokaIntent.GetNews(query)
    }
}
