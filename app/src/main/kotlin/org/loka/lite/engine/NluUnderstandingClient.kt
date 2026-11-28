package org.loka.lite.engine

/** A stateless NLU adapter. Implementations receive one transcript and the current local time only. */
fun interface NluUnderstandingClient {
    fun understand(transcript: String, localDateTime: String): ParsedUtterance
}

/** Keeps the deterministic parser available for offline use, compound commands, and API failures. */
class DynamicNluRouter(
    private val localPipeline: LokaPipeline,
    private val remoteClient: NluUnderstandingClient?,
    private val now: () -> java.time.ZonedDateTime = { java.time.ZonedDateTime.now() }
) {
    fun process(
        transcript: String,
        sttLanguageCode: String? = null,
        isOnline: Boolean
    ): ParsedUtterance {
        val localResult = localPipeline.process(transcript, sttLanguageCode)
        // The cloud contract returns one intent. Preserve the local parser's multi-action chaining.
        val client = remoteClient
        // Preserve deterministic dispatch for registered app capabilities even if the model
        // collapses a compound open-and-search request into OPEN_APP.
        if (!isOnline || client == null ||
            localResult.intents.any { it is LokaIntent.SearchInApp }
        ) return localResult

        return runCatching {
            val localTime = now().format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            client.understand(localResult.originalText, localTime)
                .copy(originalText = localResult.originalText)
        }.getOrElse { localResult }
    }
}
