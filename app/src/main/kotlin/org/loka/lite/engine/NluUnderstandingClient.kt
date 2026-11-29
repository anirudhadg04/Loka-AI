package org.loka.lite.engine

/** A stateless NLU adapter. Implementations receive one transcript and the current local time only. */
fun interface NluUnderstandingClient {
    fun understand(transcript: String, localDateTime: String): ParsedUtterance
}

/** Keeps the deterministic parser available for offline use, compound commands, and API failures. */
class DynamicNluRouter(
    private val localPipeline: LokaPipeline,
    private val remoteClient: NluUnderstandingClient?,
    private val allowHindiRepliesProvider: () -> Boolean = { true },
    private val now: () -> java.time.ZonedDateTime = { java.time.ZonedDateTime.now() },
    private val assistantLanguageProvider: () -> org.loka.lite.speech.AssistantLanguage? = { null }
) {
    private val devanagariRegex = Regex("[\u0900-\u097F]")
    private val formatter = ResponseFormatter(
        clock = { now().toInstant().toEpochMilli() },
        zoneId = now().zone
    )

    fun process(
        transcript: String,
        sttLanguageCode: String? = null,
        isOnline: Boolean
    ): ParsedUtterance {
        val localResult = localPipeline.process(transcript, sttLanguageCode)
        if (SnakeGameCommand.matches(transcript)) return localResult
        val medicalSafetyLevel = MedicalSafetyAnalyzer.classify(
            transcript,
            sttLanguageCode,
            assistantLanguageProvider()
        )
        if (medicalSafetyLevel != null) {
            val reply = when (medicalSafetyLevel) {
                MedicalSafetyLevel.EMERGENCY ->
                    "This may be an emergency. Call your local emergency number now. I cannot diagnose or provide medical advice."
                MedicalSafetyLevel.HEALTH_CONCERN ->
                    "I cannot provide medical advice. Please contact a licensed healthcare professional."
            }
            val safeIntent = LokaIntent.DirectAnswer(reply)
            return localResult.copy(
                intent = safeIntent,
                intents = listOf(safeIntent),
                formattedResponse = reply,
                assistantReply = null
            )
        }
        // Date/time answers are computed from the current device clock and timezone, not model guesses.
        if (localResult.intents.any { it is LokaIntent.DirectAnswer }) {
            return localResult
        }
        if (localResult.intents.any { it is LokaIntent.OpenMaps }) {
            return localResult
        }
        val client = remoteClient
        if (!isOnline || client == null) return localResult

        val remoteResult = runCatching {
            val currentTime = now()
            val localTime = currentTime.format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            client.understand(localResult.originalText, localTime)
                .copy(originalText = localResult.originalText)
        }.getOrElse { return localResult }

        val remoteWithLocalTime = preserveExplicitReminderTime(remoteResult, localResult.originalText)
        val localHasReminder = localResult.intents.any { it is LokaIntent.CreateReminder }
        val remoteHasReminder = remoteWithLocalTime.intents.any { it is LokaIntent.CreateReminder }
        val resolved = if (localHasReminder && !remoteHasReminder) localResult else remoteWithLocalTime
        return sanitizeLanguageConsistency(resolved, localResult)
    }

    /** Keep spoken wall-clock times in the device's timezone when the remote model supplies a bad offset. */
    private fun preserveExplicitReminderTime(remote: ParsedUtterance, transcript: String): ParsedUtterance {
        val reminders = remote.intents.withIndex().filter { it.value is LokaIntent.CreateReminder }
        if (reminders.size != 1) return remote

        val currentTime = now()
        val parsedTime = RelativeTimeParser.parse(
            transcript,
            currentTime.toInstant().toEpochMilli(),
            currentTime.zone
        ) ?: return remote
        val (index, reminder) = reminders.single()
        val corrected = (reminder as LokaIntent.CreateReminder).copy(
            triggerAtMillis = parsedTime.triggerAtMillis
        )
        if (corrected == reminder) return remote

        val intents = remote.intents.toMutableList().apply { this[index] = corrected }
        return remote.copy(
            intent = intents.first(),
            intents = intents,
            formattedResponse = intents.joinToString(" ") { formatter.format(it, remote.languageMix) },
            assistantReply = null
        )
    }

    private fun sanitizeLanguageConsistency(
        remote: ParsedUtterance,
        local: ParsedUtterance
    ): ParsedUtterance {
        val preferredLanguage = assistantLanguageProvider()
        if (preferredLanguage != null) {
            val remoteReply = listOfNotNull(remote.formattedResponse, remote.assistantReply).joinToString(" ")
            val hasForeignScript = OfflineLanguageNormalizer.containsForeignNativeScript(
                remoteReply,
                preferredLanguage
            )
            if (hasForeignScript && !LanguageMixDetector.isDeliberatelyMixed(local.originalText)) {
                val fallback = formatter.format(
                    LokaIntent.Unknown(""),
                    local.languageMix,
                    preferredLanguage,
                    mirrorMixedLanguage = false
                )
                val fallbackIntent = LokaIntent.Unknown(fallback)
                return remote.copy(
                    languageMix = local.languageMix,
                    intent = fallbackIntent,
                    intents = listOf(fallbackIntent),
                    formattedResponse = fallback,
                    assistantReply = null
                )
            }
            return remote
        }

        val inputIsHindi = local.languageMix == LanguageMix.HINGLISH ||
            devanagariRegex.containsMatchIn(local.originalText)
        if (inputIsHindi || allowHindiRepliesProvider()) return remote

        val remoteHasDevanagari = devanagariRegex.containsMatchIn(remote.formattedResponse) ||
            (remote.assistantReply?.let { devanagariRegex.containsMatchIn(it) } == true)
        if (remote.languageMix == LanguageMix.HINGLISH || remoteHasDevanagari) {
            val safeMix = if (local.languageMix == LanguageMix.HINGLISH) LanguageMix.ENGLISH else local.languageMix
            val safeIntents = remote.intents.map { intent ->
                when {
                    intent is LokaIntent.DirectAnswer && devanagariRegex.containsMatchIn(intent.reply) ->
                        LokaIntent.DirectAnswer(ResponseFormatter.unknownFallback(safeMix))
                    intent is LokaIntent.Clarify && devanagariRegex.containsMatchIn(intent.promptInUserMix) ->
                        LokaIntent.Clarify(ResponseFormatter.unknownFallback(safeMix))
                    else -> intent
                }
            }
            val safeReply = safeIntents.joinToString(" ") { formatter.format(it, safeMix) }
            return remote.copy(
                languageMix = safeMix,
                intent = safeIntents.first(),
                intents = safeIntents,
                formattedResponse = safeReply,
                assistantReply = null
            )
        }
        return remote
    }
}
