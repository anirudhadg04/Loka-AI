package org.loka.lite.engine

import java.time.ZoneId
import org.loka.lite.speech.AssistantLanguage

/**
 * Tightly constrained intent parser supporting only reminders, notes, app launch,
 * news queries, clarification prompts, and unknown fallbacks.
 */
class IntentParser(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val installedAppNamesProvider: () -> List<String> = { emptyList() },
    private val assistantLanguageProvider: () -> AssistantLanguage? = { null }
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
    private val mapSearchCueRegex = Regex(
        """(?i)\b(?:near me|nearby|nearest|closest|fun places?|places to go|places to visit|places? (?:for|to|near|in|around)|activities? (?:for|to|near|in|around)|things to do|family[- ]friendly|kid[- ]friendly|attractions? (?:for|to|near|in|around)|hospitals?|clinics?|doctors?|physicians?|specialists?|consultants?|pediatricians?|paediatricians?|pharmacies?|dentists?|parks?|playgrounds?|restaurants?|cafes?|museums?|zoos?|[\p{L}-]*(?:ologist|iatrist|therapist|surgeon)|around me)\b"""
    )
    private val mapSearchLeadRegex = Regex(
        """(?is)\b(?:please\s+)?(?:(?:can|could)\s+you\s+)?(?:(?:i\s+want\s+to\s+)?(?:find|show|locate|search for|recommend|suggest|visit|go to|call)|(?:i\s+)?need|looking for|(?:phone number|contact details|contact number)\s+(?:for|of)|where\s+(?:is|are|can i find)|what(?:'s|\s+are)\s+|(?:the\s+)?(?:nearest|closest|nearby)|fun\s+places?|places\s+to\s+(?:go|visit)|things\s+to\s+do)\b"""
    )
    private val deleteCueRegex = Regex(
        """(?i)\b(delete|remove|erase|clear|hatao|hata\s+do|mita\s+do|tegedu\s+haaku|delete\s+maadu)\b"""
    )

    private val whatsAppCueRegex = Regex("""(?i)whats\s*app|व्हाट्सएप|ವಾಟ್ಸಾಪ್""")
    private val whatsAppActionRegex = Regex(
        """(?i)\b(tell|message|text|send|say|bolo|batao|bhejo|bhejna|kalsu|kalisu|kalisi)\b|(?<!\p{L})(?:भेजो|बताओ|ಬರೆ|ಕಳುಹಿಸು|ಕಳಿಸು)(?!\p{L})"""
    )
    private val appSearchRegexes = listOf(
        Regex(
            """(?is)^\s*(?:(?:open|launch|start)\s+)?(?:the\s+)?(?<app>[a-z0-9\s]{2,40}?)[\s,:-]+(?:(?:and|aur)[\s,:-]+)?(?:open\s+(?:a\s+)?new\s+tab[\s,:-]+(?:and\s+)?)?(?:search|find|look)(?:\s+up)?(?:\s+for)?\s+(?<query>.+?)\s*$"""
        ),
        Regex(
            """(?is)^\s*(?:search|find)(?:\s+up)?(?:\s+for)?\s+(?<query>.+?)\s+(?:in|on)\s+(?<app>[a-z0-9\s]{2,40}?)\s*$"""
        ),
        Regex(
            """(?is)^\s*(?:search|find)\s+(?:(?:in|on)\s+)?(?<app>[a-z0-9\s]{2,40}?)\s+(?:for\s+)?(?<query>.+?)\s*$"""
        ),
        Regex(
            """(?is)^\s*(?:open\s+)?(?<app>[a-z0-9\s]{2,40}?)\s+(?:khol(?:o)?|khol\s+do)?\s*(?:aur|and)\s+(?<query>.+?)\s+search\s+(?:karo|kar\s+do)\s*$"""
        )
    )
    private val uiGoalCueRegex = Regex(
        """(?i)\b(click|tap|press|select|scroll|type|enter|toggle|enable|disable|turn\s+(?:on|off)|switch\s+(?:on|off)|change|find|locate|look\s+for|check|scan|download|export|update|set\s+up|configure|create|add|edit|view|show|play|visit|go\s+to|search|filter|sort|send|submit|message|reply|comment|share|post|publish)\b"""
    )
    private val implicitUiLocationRegex = Regex(
        """(?i)\b(where|how\s+do\s+i)\b.*\b(battery\s+usage|settings?|preferences?|account|report|profile\s+picture|option|menu|notification)\b"""
    )
    private val openAppWorkflowRegex = Regex(
        """(?is)^\s*(?:please\s+)?(?:open|launch|start|go\s+(?:to|into))\s+(?:the\s+)?(?<app>[\p{L}\p{N}][\p{L}\p{N} &'-]{0,40}?)(?:\s+app)?(?:\s*[.,;:]+\s*|\s+(?:and|then|aur)\s+)(?<rest>.+?)\s*[.!?]*\s*$"""
    )
    private val openAppAndUiGoalRegex = Regex(
        """(?is)^\s*(?:please\s+)?(?:open|launch|start)\s+(?<app>[\p{L}\p{N}][\p{L}\p{N} .&'-]{1,50}?)\s+(?:and|then|aur)\s+(?<goal>.+?)\s*[.!?]*\s*$"""
    )
    private val uiGoalInAppRegex = Regex(
        """(?is)^\s*(?<goal>.+?)\s+(?:in|inside|within|on)\s+(?<app>this\s+app|the\s+current\s+app|current\s+app|[\p{L}\p{N}][\p{L}\p{N} .&'-]{1,50}?)\s*[.!?]*\s*$"""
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
    private val snakeGameRegex = Regex(
        """(?i)^\s*(?:i\s+want\s+to\s+play|(?:play|open|start)\s+(?:the\s+)?snake(?:\s+game)?)[.!?]*\s*$"""
    )

    /** Parses independent voice tasks without splitting ordinary note content such as "milk and bread". */
    fun parseAll(text: String, languageMix: LanguageMix): List<LokaIntent> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return listOf(parse(trimmed, languageMix))
        if (snakeGameRegex.matches(trimmed)) return listOf(LokaIntent.OpenSnakeGame)

        parseWhatsAppMessage(trimmed, languageMix)?.let { return listOf(it) }
        val appSearch = if (!isMultiStepInAppWorkflow(trimmed)) parseAppSearch(trimmed) else null
        if (appSearch != null && (Regex("(?i)\\bsearch\\b").containsMatchIn(trimmed) ||
                appSearch.appQuery.contains("play store", ignoreCase = true))) return listOf(appSearch)
        parseLocalMapsRequest(trimmed)?.let { return listOf(it) }
        parseUiAutomate(trimmed, languageMix)?.let { return listOf(it) }
        appSearch?.let { return listOf(it) }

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
        val appSearch = if (!isMultiStepInAppWorkflow(trimmed)) parseAppSearch(trimmed) else null
        if (appSearch != null && (Regex("(?i)\\bsearch\\b").containsMatchIn(trimmed) ||
                appSearch.appQuery.contains("play store", ignoreCase = true))) return appSearch
        parseLocalMapsRequest(trimmed)?.let { return it }
        parseUiAutomate(trimmed, languageMix)?.let { return it }
        appSearch?.let { return it }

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

        DateTimeQuestionParser.parse(
            trimmed,
            now,
            zoneId,
            languageMix,
            assistantLanguageProvider()
        )?.let { return it }

        parseOfflineUtility(trimmed)?.let { return it }

        return LokaIntent.Unknown(ResponseFormatter.unknownFallback(languageMix))
    }

    private fun parseOfflineUtility(text: String): LokaIntent.DirectAnswer? {
        val lower = text.trim().lowercase().trimEnd('?', '!', '.')

        // 1. Offline percentage / arithmetic calculator
        val pctMatch = Regex("""^(?:what\s+is\s+|calculate\s+)?(\d+(?:\.\d+)?)\s*%\s+of\s+(\d+(?:\.\d+)?)$""").find(lower)
        if (pctMatch != null) {
            val pct = pctMatch.groupValues[1].toDoubleOrNull()
            val base = pctMatch.groupValues[2].toDoubleOrNull()
            if (pct != null && base != null) {
                val res = (pct / 100.0) * base
                return LokaIntent.DirectAnswer("${formatNumber(pct)}% of ${formatNumber(base)} is ${formatNumber(res)}.")
            }
        }
        val mathMatch = Regex("""^(?:what\s+is\s+|calculate\s+|solve\s+)?(-?\d+(?:\.\d+)?)\s*([+\-*/x×÷])\s*(-?\d+(?:\.\d+)?)$""").find(lower)
        if (mathMatch != null) {
            val a = mathMatch.groupValues[1].toDoubleOrNull()
            val op = mathMatch.groupValues[2]
            val b = mathMatch.groupValues[3].toDoubleOrNull()
            if (a != null && b != null) {
                val result: Double? = when (op) {
                    "+" -> a + b
                    "-" -> a - b
                    "*", "x", "×" -> a * b
                    "/", "÷" -> if (b != 0.0) a / b else null
                    else -> null
                }
                val reply = if (result == null) {
                    "Cannot divide by zero."
                } else {
                    "${formatNumber(a)} $op ${formatNumber(b)} = ${formatNumber(result)}."
                }
                return LokaIntent.DirectAnswer(reply)
            }
        }

        // 2. Offline greetings & identity
        if (lower in setOf("hi", "hello", "hey", "namaste", "good morning", "good afternoon", "good evening")) {
            return LokaIntent.DirectAnswer(
                "Hello! I'm Loka AI running locally on your device. Ask me to save notes, set reminders, tell the time, do quick math, open apps, search Maps, or play Snake."
            )
        }
        if (Regex("""^(how are you|how's it going|how do you do)$""").matches(lower)) {
            return LokaIntent.DirectAnswer("Doing great and ready to help offline! What would you like to do?")
        }
        if (Regex("""^(who are you|what is your name|what are you)$""").matches(lower)) {
            return LokaIntent.DirectAnswer("I'm Loka AI, your privacy-first voice assistant.")
        }
        if (Regex("""^(thanks|thank you|thank you so much|ok thanks)$""").matches(lower)) {
            return LokaIntent.DirectAnswer("You're welcome!")
        }
        if (Regex("""^(bye|goodbye|see you)$""").matches(lower)) {
            return LokaIntent.DirectAnswer("Goodbye! Tap the mic anytime you need me.")
        }

        // 3. Offline help & capabilities summary
        if (Regex("""^(help|what can you do|commands|features|show commands)$""").matches(lower)) {
            return LokaIntent.DirectAnswer(
                "Offline features: \"Remember buy milk\" (notes), \"Remind me at 7pm to call Mom\" (reminders), \"What is today's date and time?\", \"Calculate 25 + 17\", \"Open Camera\", \"Nearest hospital\" (Maps), \"News in Bengaluru\", and \"Play Snake\"."
            )
        }

        return null
    }

    private fun formatNumber(value: Double): String {
        val asLong = value.toLong()
        return if (value == asLong.toDouble()) asLong.toString() else "%.4f".format(java.util.Locale.ENGLISH, value).trimEnd('0').trimEnd('.')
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

    private fun parseAppSearch(text: String): LokaIntent.SearchInApp? {
        for (regex in appSearchRegexes) {
            val match = regex.matchEntire(text) ?: continue
            val rawApp = match.groups["app"]?.value?.trim().orEmpty()
            val query = match.groups["query"]?.value
                ?.trim()
                ?.trim('"', '\'', '‘', '’', '“', '”', ' ', ',', '.', '!', '?')
                .orEmpty()
            if (rawApp.isEmpty() || query.isEmpty()) continue
            val normalized = rawApp.lowercase().filter(Char::isLetterOrDigit)
            val canonicalApp = if (normalized in setOf("playstore", "googleplay", "googleplaystore")) {
                "Google Play Store"
            } else {
                rawApp
            }

            return LokaIntent.SearchInApp(appQuery = canonicalApp, query = query)
        }
        return null
    }

    private fun parseLocalMapsRequest(text: String): LokaIntent.OpenMaps? {
        val query = text.trim().trimEnd('.', '!', '?')
        if (query.isEmpty() || query.length > 180 ||
            !mapSearchLeadRegex.containsMatchIn(query) ||
            !mapSearchCueRegex.containsMatchIn(query)
        ) return null
        return LokaIntent.OpenMaps(query)
    }

    private fun isMultiStepInAppWorkflow(text: String): Boolean =
        Regex("""(?i)(?:\.|;|\b(?:inside|within|in\s+that|new\s+tab|and\s+then|as\s+a\s+site)\b)""").containsMatchIn(text) &&
            openAppWorkflowRegex.containsMatchIn(text)

    private fun parseUiAutomate(text: String, languageMix: LanguageMix = LanguageMix.ENGLISH): LokaIntent.UiAutomate? {
        val cleaned = text.trim().removePrefix("please ").trim().trimEnd('.', '!', '?')
        if (reminderCueRegex.containsMatchIn(cleaned) && RelativeTimeParser.parse(cleaned, clock(), zoneId) != null) return null

        val workflow = openAppWorkflowRegex.matchEntire(cleaned)
        if (workflow != null) {
            val rawApp = workflow.groups["app"]?.value?.trim().orEmpty()
            val currentAppReference = rawApp.equals("this", true) || rawApp.equals("this app", true) ||
                rawApp.equals("current app", true) || rawApp.equals("the current app", true)
            val app = if (currentAppReference) "" else rawApp
            val rawRest = workflow.groups["rest"]?.value?.trim().orEmpty()
            val strippedRest = rawRest
                .replace(Regex("""(?i)^(?:inside|within|in)\s+${Regex.escape(app)}[\s,.:;-]+"""), "")
                .replace(Regex("""(?i)^(?:inside|within|in)\s+(?:that\s+app|the\s+app|it)[\s,.:;-]+"""), "")
                .trim()
            val isInAppContext = Regex("""(?i)^(?:inside|within|in\s+(?:that|the\s+app|it)|${Regex.escape(app)})""").containsMatchIn(rawRest) ||
                isMultiStepInAppWorkflow(cleaned)
            val separateLokaDomainTask = !isInAppContext && (
                reminderCueRegex.containsMatchIn(strippedRest) ||
                    noteCueRegex.containsMatchIn(strippedRest) ||
                    newsCueRegex.containsMatchIn(strippedRest) ||
                    (whatsAppCueRegex.containsMatchIn(strippedRest) && whatsAppActionRegex.containsMatchIn(strippedRest))
                )
            if (!separateLokaDomainTask && (app.isNotEmpty() || currentAppReference) && strippedRest.isNotEmpty() &&
                (uiGoalCueRegex.containsMatchIn(strippedRest) || isInAppContext)
            ) {
                return LokaIntent.UiAutomate(app, strippedRest)
            }
        }

        val openAndGoal = openAppAndUiGoalRegex.matchEntire(cleaned)
        if (openAndGoal != null) {
            val rawApp = openAndGoal.groups["app"]?.value?.trim().orEmpty()
            val app = if (rawApp.equals("this app", true) || rawApp.equals("current app", true) ||
                rawApp.equals("the current app", true)
            ) "" else rawApp
            val goal = openAndGoal.groups["goal"]?.value?.trim().orEmpty()
            if (app.isNotEmpty() && goal.isNotEmpty() && uiGoalCueRegex.containsMatchIn(goal)) {
                return LokaIntent.UiAutomate(app, goal)
            }
        }

        val goalInApp = uiGoalInAppRegex.matchEntire(cleaned)
        if (goalInApp != null) {
            val app = goalInApp.groups["app"]?.value?.trim().orEmpty()
            val goal = goalInApp.groups["goal"]?.value?.trim().orEmpty()
            if (goal.isNotEmpty() && uiGoalCueRegex.containsMatchIn(goal)) {
                val resolvedApp = if (app.equals("this app", true) || app.contains("current app", true)) "" else app
                return LokaIntent.UiAutomate(resolvedApp, goal)
            }
        }

        if (!uiGoalCueRegex.containsMatchIn(cleaned) && !implicitUiLocationRegex.containsMatchIn(cleaned)) return null
        val instruction = cleaned
            .replace(Regex("(?i)^can\\s+you\\s+|^could\\s+you\\s+|^i\\s+want\\s+to\\s+"), "")
            .trim()
        val mentionedApp = resolveMentionedInstalledApp(instruction).orEmpty()
        return instruction.takeIf(String::isNotEmpty)?.let { LokaIntent.UiAutomate(mentionedApp, it) }
    }

    private fun resolveMentionedInstalledApp(text: String): String? {
        val installed = installedAppNamesProvider()
        if (installed.isEmpty()) return null
        return installed
            .asSequence()
            .map { it.trim() }
            .filter { it.length >= 2 }
            .sortedByDescending { it.length }
            .firstOrNull { appName ->
                Regex("(?i)(?<!\\p{L})${Regex.escape(appName)}(?!\\p{L})").containsMatchIn(text)
            }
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
            mapSearchCueRegex.containsMatchIn(text) ||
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
                    """(?i)\b(?:set\s+an?\s+alarm|set\s+a\s+reminder\s+(?:for|to)|set\s+reminder\s+(?:for|to)|set\s+a\s+reminder|set\s+reminder|remind\s+me\s+to|remind\s+me|remember\s+to|remind\s+kar\s+do|remind\s+karna|remind\s+karo|yaad\s+dila\s+dena|yaad\s+dila\s+do|yaad\s+dilana|yaad\s+dila|reminder\s+set\s+kar\s+do|reminder\s+set\s+karo|reminder\s+lagao|reminder\s+haaku|reminder\s+haku|reminder\s+haaki|reminder\s+maadu|reminder\s+madu|remind\s+maadu|remind\s+madu|nenapu\s+maadu|nenapu\s+madu|ka\s+reminder|ke\s+liye|alarm|reminder|remind)\b|(?<!\p{L})(?:याद\s+दिला\s+देना|याद\s+दिला\s+दो|याद\s+दिलाना|याद\s+दिला|के\s+लिए|रिमाइंडर|रिमाइंड|ನೆನಪು\s+ಮಾಡು|ನೆನಪು\s+ಮಾಡಿ|ರಿಮೈಂಡರ್|ಹಾಕು|ಹಾಕಿ)(?!\p{L})"""
                ),
                " "
            )
            .replace(Regex("""[,.:;!?]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""(?i)^\s*(?:(?:at|for|to)\b\s*)+|\s+\b(?:at|for)\s*$"""), " ")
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
