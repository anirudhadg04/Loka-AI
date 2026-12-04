package org.loka.lite.engine

/** A stateless NLU adapter. Implementations receive one transcript and the current local time only. */
fun interface NluUnderstandingClient {
    fun understand(transcript: String, localDateTime: String): ParsedUtterance
}

/**
 * Routes a transcript to the language model when one is configured and reachable, and falls back to the
 * deterministic on-device [LokaPipeline] when there is no API key, no network, or the remote call fails.
 * Medical-safety screening always runs locally first and cannot be overridden by either path.
 */
class DynamicNluRouter(
    private val localPipeline: LokaPipeline?,
    private val remoteClient: NluUnderstandingClient?,
    private val allowHindiRepliesProvider: () -> Boolean = { true },
    private val assistantLanguageProvider: () -> org.loka.lite.speech.AssistantLanguage? = { null },
    private val now: () -> java.time.ZonedDateTime = { java.time.ZonedDateTime.now() },
    private val isLocalModeSelected: () -> Boolean = { false }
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
        val localResult = localPipeline?.process(transcript, sttLanguageCode)
            ?: languageContext(transcript, sttLanguageCode)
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
        // Date/time answers come from the device clock and timezone, never from a model guess.
        if (localPipeline != null && localResult.intents.any { it is LokaIntent.DirectAnswer }) {
            return localResult
        }
        val client = remoteClient
        if (!isOnline || client == null) return offlineResult(localResult, isOnline)

        val remoteResult = runCatching {
            val currentTime = now()
            val localTime = currentTime.format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            client.understand(localResult.originalText, localTime)
                .copy(originalText = localResult.originalText)
        }.getOrElse { return offlineResult(localResult, isOnline) }

        val remoteWithLocalTime = preserveExplicitReminderTime(remoteResult, localResult.originalText)
        // If the deterministic local pipeline already recognized a concrete device action
        // and the cloud model returned Unknown/DirectAnswer, prefer the concrete local action.
        val localHasConcreteAction = localPipeline != null &&
            localResult.intents.any { it !is LokaIntent.Unknown && it !is LokaIntent.DirectAnswer && it !is LokaIntent.Clarify }
        val remoteHasConcreteAction = remoteWithLocalTime.intents.any {
            it !is LokaIntent.Unknown && it !is LokaIntent.DirectAnswer && it !is LokaIntent.Clarify
        }
        val localHasReminder = localPipeline != null && localResult.intents.any { it is LokaIntent.CreateReminder }
        val remoteHasReminder = remoteWithLocalTime.intents.any { it is LokaIntent.CreateReminder }
        val resolved = when {
            localHasReminder && !remoteHasReminder -> localResult
            localHasConcreteAction && !remoteHasConcreteAction -> localResult
            else -> remoteWithLocalTime
        }
        return sanitizeLanguageConsistency(resolved, localResult)
    }

    /** On-device understanding when a pipeline is wired in; otherwise an explicit "unavailable" reply. */
    private fun offlineResult(local: ParsedUtterance, isOnline: Boolean): ParsedUtterance = when {
        localPipeline == null -> understandingUnavailable(local)
        // Auto-fallback to Local when offline or when Local mode is selected; only mention missing key if online in cloud mode.
        isOnline && !isLocalModeSelected() && remoteClient == null && local.intents.all { it is LokaIntent.Unknown } -> apiKeyMissing(local)
        else -> local
    }

    private fun apiKeyMissing(local: ParsedUtterance): ParsedUtterance {
        val reply = org.loka.lite.speech.AssistantReplyStrings
            .forLanguage(assistantLanguageProvider() ?: org.loka.lite.speech.AssistantLanguage.ENGLISH)
            .apiKeyMissing
        val intent = LokaIntent.Unknown(reply)
        return local.copy(intent = intent, intents = listOf(intent), formattedResponse = reply, assistantReply = null)
    }

    private fun understandingUnavailable(local: ParsedUtterance): ParsedUtterance {
        val reply = org.loka.lite.speech.AssistantReplyStrings
            .forLanguage(assistantLanguageProvider() ?: org.loka.lite.speech.AssistantLanguage.ENGLISH)
            .chatUnavailable
        val intent = LokaIntent.DirectAnswer(reply)
        return local.copy(
            intent = intent,
            intents = listOf(intent),
            formattedResponse = reply,
            assistantReply = null
        )
    }

    private fun languageContext(transcript: String, sttLanguageCode: String?): ParsedUtterance {
        val cleaned = transcript.trim()
        val detectedByText = LanguageMixDetector.detect(cleaned)
        val languageMix = when {
            detectedByText != LanguageMix.ENGLISH -> detectedByText
            sttLanguageCode?.startsWith("kn", ignoreCase = true) == true -> LanguageMix.KANNADA_ENGLISH
            sttLanguageCode?.startsWith("hi", ignoreCase = true) == true -> LanguageMix.HINGLISH
            else -> LanguageMix.ENGLISH
        }
        return ParsedUtterance(
            originalText = cleaned,
            languageMix = languageMix,
            intent = LokaIntent.Unknown(""),
            formattedResponse = "",
            intents = listOf(LokaIntent.Unknown(""))
        )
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
                val safeIntents = remote.intents.map { intent ->
                    when {
                        intent is LokaIntent.DirectAnswer &&
                            OfflineLanguageNormalizer.containsForeignNativeScript(intent.reply, preferredLanguage) ->
                            LokaIntent.DirectAnswer(
                                org.loka.lite.speech.AssistantReplyStrings
                                    .forLanguage(preferredLanguage).unknownFallback
                            )
                        intent is LokaIntent.Clarify &&
                            OfflineLanguageNormalizer.containsForeignNativeScript(intent.promptInUserMix, preferredLanguage) ->
                            LokaIntent.Clarify(
                                org.loka.lite.speech.AssistantReplyStrings
                                    .forLanguage(preferredLanguage).unknownFallback
                            )
                        else -> intent
                    }
                }
                val safeReply = safeIntents.joinToString(" ") {
                    formatter.format(
                        it,
                        local.languageMix,
                        preferredLanguage,
                        mirrorMixedLanguage = false
                    )
                }
                return remote.copy(
                    languageMix = local.languageMix,
                    intent = safeIntents.first(),
                    intents = safeIntents,
                    formattedResponse = safeReply,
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
