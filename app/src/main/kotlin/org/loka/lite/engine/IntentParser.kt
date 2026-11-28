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
    private val deleteCueRegex = Regex(
        """(?i)\b(delete|remove|erase|clear|hatao|hata\s+do|mita\s+do|tegedu\s+haaku|delete\s+maadu)\b"""
    )

    private val whatsAppCueRegex = Regex("""(?i)whats\s*app|व्हाट्सएप|ವಾಟ್ಸಾಪ್""")
    private val whatsAppActionRegex = Regex(
        """(?i)\b(tell|message|text|send|say|bolo|batao|bhejo|bhejna|kalsu|kalisu|kalisi)\b|(?<!\p{L})(?:भेजो|बताओ|ಬರೆ|ಕಳುಹಿಸು|ಕಳಿಸು)(?!\p{L})"""
    )
    private val playStoreSearchRegexes = listOf(
        Regex(
            """(?is)^\s*(?:(?:open|launch|start)\s+)?(?:the\s+)?(?:google\s+)?play\s*store[\s,:-]+(?:(?:and|aur)[\s,:-]+)?(?:search|find)\s+(?:for\s+)?(?<query>.+?)\s*$"""
        ),
        Regex(
            """(?is)^\s*(?:search|find)\s+(?:for\s+)?(?<query>.+?)\s+(?:in|on)\s+(?:google\s+)?play\s*store\s*$"""
        ),
        Regex(
            """(?is)^\s*(?:search|find)\s+(?:(?:in|on)\s+)?(?:google\s+)?play\s*store\s+(?:for\s+)?(?<query>.+?)\s*$"""
        ),
        Regex(
            """(?is)^\s*(?:open\s+)?(?:google\s+)?play\s*store\s+(?:khol(?:o)?|khol\s+do)?\s*(?:aur|and)\s+(?<query>.+?)\s+search\s+(?:karo|kar\s+do)\s*$"""
        )
    )
    private val englishWhatsAppMessageRegex = Regex(
        """(?is)\b(?:tell|message|text)\s+(?<contact>.+?)\s+(?:that|saying|i\s+said)\s+(?<message>.+)$"""
    )
    private val englishWhatsAppOnAppRegex = Regex(
        """(?is)\b(?:tell|message|text)\s+(?<contact>.+?)\s+on\s+whats\s*app\s+(?<message>.+)$"""
    )
    private val englishWhatsAppSimpleRegex = Regex(
        """(?is)\b(?:tell|message|text)\s+(?<contact>[\p{L}\p{N}._-]+)\s+(?<message>.+)$"""
    )
    private val sendToWhatsAppMessageRegex = Regex(
        """(?is)\b(?:send|message|text)\s+(?:a\s+)?(?:whats\s*app\s+)?message\s+to\s+(?<contact>.+?)\s*(?:[:,;-]\s*|\s+(?:that|saying)\s+)(?<message>.+)$"""
    )
    private val sendToWhatsAppSimpleRegex = Regex(
        """(?is)\b(?:send|message|text)\s+(?:a\s+)?(?:whats\s*app\s+)?message\s+to\s+(?<contact>[\p{L}\p{N}._-]+)\s+(?<message>.+)$"""
    )
    private val hinglishWhatsAppMessageRegexes = listOf(
        Regex("""(?is)\bwhats\s*app\s+par\s+(?<contact>.+?)\s+ko\s+(?:bolo|batao|message\s+(?:bhejo|bhejna))\s+(?:ki\s+)?(?<message>.+)$"""),
        Regex("""(?is)\b(?<contact>.+?)\s+ko\s+whats\s*app\s+(?:message\s+)?(?:bhejo|bhejna|bhej(?:o)?|send\s+kar(?:o)?)\s*[:,;-]?\s*(?<message>.+)$""")
    )
    private val kannadaWhatsAppMessageRegex = Regex(
        """(?is)\b(?<contact>.+?)\s+ge\s+whats\s*app\s+(?:message\s+)?(?:kalsu|kalisu|kalisi|send\s+maadu|send\s+madi|maadu|madi)\s*[:,;-]?\s*(?<message>.+)$"""
    )
    private val compoundSeparatorRegex = Regex("""(?i)\s+(?:and\s+then|and|also|then|aur|phir|matte|mattu)\s+""")

    /** Parses independent voice tasks without splitting ordinary note content such as "milk and bread". */
    fun parseAll(text: String, languageMix: LanguageMix): List<LokaIntent> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return listOf(parse(trimmed, languageMix))

        parseWhatsAppMessage(trimmed, languageMix)?.let { return listOf(it) }
        parsePlayStoreSearch(trimmed)?.let { return listOf(it) }

        for (separator in compoundSeparatorRegex.findAll(trimmed)) {
            val firstClause = trimmed.substring(0, separator.range.first).trim()
            val nextClause = trimmed.substring(separator.range.last + 1).trim()
            if (firstClause.isEmpty() || nextClause.isEmpty() || !hasTaskCue(nextClause)) continue

            val firstIntent = parse(firstClause, languageMix)
            if (firstIntent !is LokaIntent.Unknown && firstIntent !is LokaIntent.Clarify) {
                return listOf(firstIntent) + parseAll(nextClause, languageMix)
            }
        }
        return listOf(parse(trimmed, languageMix))
    }

    fun parse(text: String, languageMix: LanguageMix): LokaIntent {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return LokaIntent.Unknown(ResponseFormatter.unknownFallback(languageMix))
        }

        parseWhatsAppMessage(trimmed, languageMix)?.let { return it }
        parsePlayStoreSearch(trimmed)?.let { return it }

        val now = clock()
        if (deleteCueRegex.containsMatchIn(trimmed)) {
            if (reminderCueRegex.containsMatchIn(trimmed)) {
                val query = extractDeleteQuery(trimmed, isReminder = true)
                return LokaIntent.DeleteReminder(query)
            }
            if (noteCueRegex.containsMatchIn(trimmed)) {
                val query = extractDeleteQuery(trimmed, isReminder = false)
                return LokaIntent.DeleteNote(query)
            }
        }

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

    private fun parseWhatsAppMessage(text: String, languageMix: LanguageMix): LokaIntent? {
        if (!whatsAppCueRegex.containsMatchIn(text) || !whatsAppActionRegex.containsMatchIn(text)) return null

        val match = sequenceOf(
            englishWhatsAppMessageRegex.find(text),
            englishWhatsAppOnAppRegex.find(text),
            sendToWhatsAppMessageRegex.find(text),
            sendToWhatsAppSimpleRegex.find(text),
            hinglishWhatsAppMessageRegexes.firstNotNullOfOrNull { it.find(text) },
            kannadaWhatsAppMessageRegex.find(text),
            englishWhatsAppSimpleRegex.find(text)
        ).filterNotNull().firstOrNull()

        if (match == null) {
            return LokaIntent.Clarify(ResponseFormatter.whatsappMessageClarification(languageMix))
        }

        val contact = match.groups["contact"]?.value
            ?.replace(Regex("""(?i)^\s*(?:and|aur|mattu)\s+"""), "")
            ?.replace(Regex("""(?i)\s+(?:on|in)\s+whats\s*app$"""), "")
            ?.trim(' ', ',', '.', ':', ';', '-')
            .orEmpty()
        val message = match.groups["message"]?.value
            ?.replace(Regex("""(?i)\s+(?:on|in)\s+whats\s*app$"""), "")
            ?.trim(' ', ',', '.', ':', ';', '-')
            .orEmpty()
        if (contact.isEmpty() || message.isEmpty()) {
            return LokaIntent.Clarify(ResponseFormatter.whatsappMessageClarification(languageMix))
        }
        return LokaIntent.SendWhatsAppMessage(contact, message)
    }

    private fun parsePlayStoreSearch(text: String): LokaIntent.SearchInApp? {
        val query = playStoreSearchRegexes.asSequence()
            .mapNotNull { it.matchEntire(text)?.groups?.get("query")?.value }
            .firstOrNull()
            ?.trim()
            ?.trim('"', '\'', '‘', '’', '“', '”', ' ', ',', '.', '!', '?')
            .orEmpty()
        if (query.isEmpty()) return null
        return LokaIntent.SearchInApp(appQuery = "Google Play Store", query = query)
    }

    private fun extractDeleteQuery(original: String, isReminder: Boolean): String {
        val typeWords = if (isReminder) {
            """reminders?|alarm"""
        } else {
            """notes?"""
        }
        val cleaned = original
            .replace(Regex("""(?i)\b(?:please|plz|delete|remove|erase|clear|hatao|hata\s+do|mita\s+do|tegedu\s+haaku|maadu|kar\s+do|karo|my|the|a|an|for|about|matching|called|named|$typeWords)\b"""), " ")
            .replace(Regex("""[,.:;!?]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return cleaned.ifEmpty { "all" }
    }

    private fun hasTaskCue(text: String): Boolean =
        reminderCueRegex.containsMatchIn(text) ||
            noteCueRegex.containsMatchIn(text) ||
            openAppCueRegex.containsMatchIn(text) ||
            newsCueRegex.containsMatchIn(text) ||
            (whatsAppCueRegex.containsMatchIn(text) && whatsAppActionRegex.containsMatchIn(text))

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
