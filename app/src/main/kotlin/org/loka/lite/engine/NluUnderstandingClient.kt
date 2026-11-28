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
    private val now: () -> java.time.ZonedDateTime = { java.time.ZonedDateTime.now() }
) {
    private val devanagariRegex = Regex("[\u0900-\u097F]")
    private val formatter = ResponseFormatter()

    fun process(
        transcript: String,
        sttLanguageCode: String? = null,
        isOnline: Boolean
    ): ParsedUtterance {
        val localResult = localPipeline.process(transcript, sttLanguageCode)
        val client = remoteClient
        if (!isOnline || client == null) return localResult

        val remoteResult = runCatching {
            val localTime = now().format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            client.understand(localResult.originalText, localTime)
                .copy(originalText = localResult.originalText)
        }.getOrElse { return localResult }

        return sanitizeLanguageConsistency(remoteResult, localResult)
    }

    private fun sanitizeLanguageConsistency(
        remote: ParsedUtterance,
        local: ParsedUtterance
    ): ParsedUtterance {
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
