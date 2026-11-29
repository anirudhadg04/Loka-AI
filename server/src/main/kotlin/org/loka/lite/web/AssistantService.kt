package org.loka.lite.web

import org.json.JSONArray
import org.json.JSONObject
import org.loka.lite.engine.ClarificationSession
import org.loka.lite.engine.ConfirmationReply
import org.loka.lite.engine.ConfirmationReplyParser
import org.loka.lite.engine.DynamicNluRouter
import org.loka.lite.engine.LanguageMix
import org.loka.lite.engine.LanguageMixDetector
import org.loka.lite.engine.LokaIntent
import org.loka.lite.engine.LokaPipeline
import org.loka.lite.engine.MedicalSafetyAnalyzer
import org.loka.lite.engine.MedicalSafetyLevel
import org.loka.lite.engine.NluUnderstandingClient
import org.loka.lite.engine.ParsedUtterance
import org.loka.lite.engine.ResponseFormatter
import org.loka.lite.news.NewsFetchResult
import org.loka.lite.news.NewsItem
import org.loka.lite.news.RestrictedNewsGateway
import org.loka.lite.nlu.SarvamNluClient
import org.loka.lite.speech.AssistantLanguage
import org.loka.lite.speech.UiStrings
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A delete the user still has to confirm, carried by the client between turns (the app keeps it in memory). */
data class PendingDelete(val isReminder: Boolean, val query: String, val mix: LanguageMix, val mirrored: Boolean)

data class CommandRequest(
    val text: String,
    val language: AssistantLanguage,
    val zone: ZoneId,
    val clarifyFrom: String? = null,
    val pendingDelete: PendingDelete? = null
)

data class ChatRequest(
    val message: String,
    val history: List<Pair<String, String>>,
    val language: AssistantLanguage,
    val zone: ZoneId
)

/**
 * Runs one Loka AI turn with the same classes the Android app uses (DynamicNluRouter, LokaPipeline,
 * MedicalSafetyAnalyzer, ResponseFormatter, RestrictedNewsGateway, SarvamNluClient). Phone-only side effects
 * (launching apps, the Accessibility agent, contacts) are returned as descriptions instead of being faked.
 */
class AssistantService(
    private val config: ServerConfig,
    private val store: DeviceStore,
    private val newsGateway: NewsSource = NewsSource { query, code -> RestrictedNewsGateway().fetch(query, code) },
    private val sarvamFactory: (AssistantLanguage) -> SarvamNluClient? = { language ->
        if (!config.sarvamConfigured) {
            null
        } else {
            SarvamNluClient(
                apiKey = config.sarvamApiKey,
                backupApiKey = config.sarvamBackupApiKey,
                preferredLanguageCode = { language.code }
            )
        }
    },
    private val speechTranscriber: (java.io.File, String) -> org.loka.lite.speech.SarvamSttResult = { file, code ->
        org.loka.lite.speech.SarvamSpeechClient(config.sarvamApiKey, config.sarvamBackupApiKey).transcribe(file, code)
    }
) {
    fun interface NewsSource {
        fun fetch(query: String, languageCode: String): NewsFetchResult
    }

    fun handleCommand(request: CommandRequest): JSONObject {
        val text = request.text.trim().take(MAX_INPUT)
        if (text.isEmpty()) return JSONObject().put("error", "Say or type a command first.")
        request.pendingDelete?.let { return resolvePendingDelete(text, it, request.language) }

        var effectiveText = text
        request.clarifyFrom?.takeIf { it.isNotBlank() }?.let { original ->
            val session = ClarificationSession().apply { start(original, LanguageMixDetector.detect(original), null) }
            if (session.isCancellation(text)) {
                val mix = LanguageMixDetector.detect(text)
                return reply(
                    text, mix, "Cancelled",
                    ResponseFormatter.clarificationCancelled(mix, request.language, LanguageMixDetector.isDeliberatelyMixed(text))
                )
            }
            effectiveText = session.mergeFollowUp(text)
        }

        MedicalSafetyAnalyzer.classify(effectiveText, request.language.code, request.language)?.let { level ->
            return safetyResponse(text, level, request.language)
        }

        var remoteAnswered = false
        val sarvam = sarvamFactory(request.language)
        val remote = sarvam?.let { client ->
            NluUnderstandingClient { transcript, dateTime ->
                client.understand(transcript, dateTime).also { remoteAnswered = true }
            }
        }
        val now = { ZonedDateTime.now(request.zone) }
        val router = DynamicNluRouter(
            localPipeline = LokaPipeline(
                clock = { now().toInstant().toEpochMilli() },
                zoneId = request.zone,
                assistantLanguageProvider = { request.language }
            ),
            remoteClient = remote,
            allowHindiRepliesProvider = { request.language == AssistantLanguage.HINDI },
            assistantLanguageProvider = { request.language },
            now = now
        )
        val result = router.process(effectiveText, request.language.code, isOnline = remote != null)
        return execute(text, result, request, sarvam, if (remoteAnswered) "sarvam" else "on-device")
    }

    fun handleChat(request: ChatRequest): JSONObject {
        val message = request.message.trim().take(MAX_INPUT)
        if (message.isEmpty()) return JSONObject().put("error", "Type a message first.")
        MedicalSafetyAnalyzer.classify(message, request.language.code, request.language)?.let { level ->
            return safetyResponse(message, level, request.language)
        }
        val client = sarvamFactory(request.language)
            ?: return JSONObject().put("apiKeyMissing", true).put("reply", replyCopy(request.language).apiKeyMissing)
        val reply = runCatching {
            client.chat(
                request.history.takeLast(12),
                message,
                ZonedDateTime.now(request.zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            )
        }.getOrElse { replyCopy(request.language).chatUnavailable }
        return JSONObject().put("reply", reply).put("engine", "sarvam")
    }

    /**
     * Voice input through Sarvam Saaras STT, as the phone does when online. The recording is written to a
     * temp file that SarvamSpeechClient deletes after the request; without a key, nothing is sent anywhere.
     */
    fun transcribe(wav: ByteArray, language: AssistantLanguage): JSONObject {
        if (!config.sarvamConfigured) {
            return JSONObject().put("apiKeyMissing", true).put("error", replyCopy(language).apiKeyMissing)
        }
        val file = java.io.File.createTempFile("loka-voice-", ".wav")
        return try {
            file.writeBytes(wav)
            val result = speechTranscriber(file, language.code)
            JSONObject().put("transcript", result.transcript).putOpt("languageCode", result.languageCode)
        } catch (e: Exception) {
            System.err.println("Sarvam STT failed: ${e.javaClass.simpleName}")
            JSONObject().put("error", "I couldn't transcribe that. Please try again or type your command.")
        } finally {
            file.delete()
        }
    }

    /** Localized strings straight from the app's UiStrings, so the page shows the same copy as the phone. */
    fun uiCopy(language: AssistantLanguage): JSONObject = JSONObject()
        .put("ui", dataClassToJson(UiStrings.forLanguage(language)))
        .put("replies", dataClassToJson(replyCopy(language)))

    private fun execute(
        transcript: String,
        result: ParsedUtterance,
        request: CommandRequest,
        sarvam: SarvamNluClient?,
        engine: String
    ): JSONObject {
        val language = request.language
        val mirrored = LanguageMixDetector.isDeliberatelyMixed(result.originalText)
        val actions = JSONArray()
        val extraReplies = mutableListOf<String>()
        var pendingDelete: PendingDelete? = null
        var news: JSONObject? = null

        for (intent in result.intents) {
            when (intent) {
                is LokaIntent.SaveNote -> {
                    val note = store.addNote(intent.content)
                    actions.put(action("note", "done", "Saved to notes").put("note", note.toJson()))
                }
                is LokaIntent.CreateReminder -> {
                    val reminder = store.addReminder(intent.title, intent.triggerAtMillis)
                    actions.put(action("reminder", "done", "Reminder scheduled").put("reminder", reminder.toJson()))
                }
                is LokaIntent.DeleteNote, is LokaIntent.DeleteReminder -> if (pendingDelete == null) {
                    val isReminder = intent is LokaIntent.DeleteReminder
                    val query = (intent as? LokaIntent.DeleteNote)?.query ?: (intent as LokaIntent.DeleteReminder).query
                    val matchCount = if (isReminder) store.remindersMatching(query).size else store.notesMatching(query).size
                    pendingDelete = PendingDelete(isReminder, query, result.languageMix, mirrored)
                    actions.put(action("delete", "confirm", "Waiting for yes / no").put("matches", matchCount))
                }
                is LokaIntent.OpenApp -> actions.put(
                    action("app", "device", "Open ${intent.appQuery}")
                        .put("detail", "On Android, Loka matches “${intent.appQuery}” against your installed apps and launches it.")
                )
                is LokaIntent.SearchInApp -> {
                    val web = webSearchUrl(intent.appQuery, intent.query)
                    actions.put(
                        action("search", if (web != null) "link" else "device", "Search ${intent.appQuery} for “${intent.query}”")
                            .put("detail", "On Android, Loka opens ${intent.appQuery}'s own search with this query.")
                            .putOpt("url", web)
                    )
                }
                is LokaIntent.UiAutomate -> actions.put(
                    action("automation", "device", "In-app · ${intent.instruction}")
                        .put("detail", "Runs on Android through the Loka Accessibility Agent: guarded steps, no screenshots, and Send/Submit is always left to you.")
                )
                is LokaIntent.SendWhatsAppMessage -> actions.put(
                    action("whatsapp", "link", "WhatsApp · ${intent.contactQuery}")
                        .put("detail", "On Android, Loka finds “${intent.contactQuery}” in your contacts and opens a prefilled chat. You tap Send.")
                        .put("url", "https://wa.me/?text=" + encode(intent.message))
                )
                is LokaIntent.OpenMaps -> actions.put(
                    action("maps", "link", "Maps · ${intent.query}")
                        .put("url", mapsUrl(intent.query))
                )
                is LokaIntent.GetNews -> {
                    val (newsJson, newsReply) = fetchNews(intent.query, result.languageMix, language, mirrored, sarvam)
                    news = newsJson
                    extraReplies += newsReply
                    val found = (newsJson.optJSONArray("items")?.length() ?: 0) > 0
                    actions.put(action("news", if (found) "done" else "failed", "News · ${intent.query}"))
                }
                LokaIntent.OpenSnakeGame -> actions.put(action("snake", "done", "Open Snake game"))
                is LokaIntent.DirectAnswer, is LokaIntent.Clarify, is LokaIntent.Unknown -> Unit
            }
        }

        val clarifying = result.intents.size == 1 && result.intents.first() is LokaIntent.Clarify
        val replyText = (listOf(result.formattedResponse) + extraReplies).filter { it.isNotBlank() }.joinToString(" ")
        return reply(transcript, result.languageMix, result.intents.joinToString("  ·  ") { describe(it, request.zone) }, replyText)
            .put("engine", engine)
            .put("intents", JSONArray(result.intents.map { intentJson(it) }))
            .put("actions", actions)
            .putOpt("news", news)
            .putOpt("clarifyFrom", if (clarifying) result.originalText else null)
            .putOpt("pendingDelete", pendingDelete?.toJson())
    }

    private fun resolvePendingDelete(text: String, pending: PendingDelete, language: AssistantLanguage): JSONObject =
        when (ConfirmationReplyParser.parse(text)) {
            ConfirmationReply.CONFIRM -> {
                val count = if (pending.isReminder) store.deleteRemindersMatching(pending.query) else store.deleteNotesMatching(pending.query)
                reply(text, pending.mix, "Deleted", ResponseFormatter.deleteConfirmed(count, pending.isReminder, pending.mix, language, pending.mirrored))
                    .put("actions", JSONArray().put(action("delete", "done", "Deleted $count").put("deleted", count)))
            }
            ConfirmationReply.CANCEL ->
                reply(text, pending.mix, "Cancelled", ResponseFormatter.deleteCancelled(pending.mix, language, pending.mirrored))
            ConfirmationReply.UNKNOWN -> {
                val intent = if (pending.isReminder) LokaIntent.DeleteReminder(pending.query) else LokaIntent.DeleteNote(pending.query)
                reply(text, pending.mix, "Waiting for yes / no", ResponseFormatter(zoneId = ZoneId.of("UTC")).format(intent, pending.mix, language, pending.mirrored))
                    .put("pendingDelete", pending.toJson())
            }
        }

    private fun fetchNews(
        query: String,
        mix: LanguageMix,
        language: AssistantLanguage,
        mirrored: Boolean,
        sarvam: SarvamNluClient?
    ): Pair<JSONObject, String> {
        val copy = UiStrings.forLanguage(language)
        return when (val result = newsGateway.fetch(query, language.code)) {
            is NewsFetchResult.Success -> {
                var items = result.items.take(MAX_NEWS)
                var note: String? = null
                if (language != AssistantLanguage.ENGLISH && items.isNotEmpty()) {
                    items = if (sarvam != null) {
                        runCatching { sarvam.translateNewsItems(items, language) }
                            .getOrElse { note = copy.newsTranslationUnavailable; items }
                    } else {
                        note = replyCopy(language).apiKeyMissing
                        items
                    }
                }
                val json = JSONObject()
                    .put("query", result.query)
                    .put("requestUrl", result.requestUrl)
                    .put("items", JSONArray(items.map { it.toJson() }))
                    .putOpt("note", note)
                val summary = ResponseFormatter.newsSummary(result.query, items, mix, language, mirrored)
                json to (if (sarvam == null && note != null) "$summary $note" else summary)
            }
            is NewsFetchResult.Failure -> {
                val replyText = if (result.reason == NewsFetchResult.Reason.NETWORK) {
                    ResponseFormatter.newsOffline(mix, language, mirrored)
                } else {
                    ResponseFormatter.newsUnavailable(mix, language, mirrored)
                }
                JSONObject().put("query", result.query).put("requestUrl", result.requestUrl)
                    .put("items", JSONArray()).put("failure", result.reason.name.lowercase(Locale.ROOT)) to replyText
            }
        }
    }

    private fun safetyResponse(transcript: String, level: MedicalSafetyLevel, language: AssistantLanguage): JSONObject {
        val copy = UiStrings.forLanguage(language)
        val emergency = level == MedicalSafetyLevel.EMERGENCY
        val text = if (emergency) copy.medicalEmergencyResponse else copy.medicalAdviceUnavailable
        val safety = JSONObject()
            .put("level", level.name)
            .put("title", copy.healthSafetyTitle)
            .putOpt("mapsUrl", if (emergency) mapsUrl("hospitals near me") else null)
            .putOpt("mapsLabel", if (emergency) copy.findNearbyHospitals else null)
        return reply(transcript, LanguageMixDetector.detect(transcript), copy.healthSafetyTitle, text)
            .put("engine", "on-device")
            .put("safety", safety)
    }

    private fun reply(transcript: String, mix: LanguageMix, summary: String, text: String) = JSONObject()
        .put("transcript", transcript)
        .put("languageMix", mix.displayName)
        .put("summary", summary)
        .put("reply", text)

    /** Mirrors MainActivity.describeIntent so the intent chip reads the same on the phone and the web. */
    private fun describe(intent: LokaIntent, zone: ZoneId): String = when (intent) {
        is LokaIntent.CreateReminder ->
            "Reminder · ${intent.title} · ${Instant.ofEpochMilli(intent.triggerAtMillis).atZone(zone).format(INTENT_TIME)}"
        is LokaIntent.SaveNote -> "Note saved"
        is LokaIntent.DeleteNote -> "Delete note"
        is LokaIntent.DeleteReminder -> "Delete reminder"
        is LokaIntent.OpenApp -> "Open ${intent.appQuery}"
        LokaIntent.OpenSnakeGame -> "Open Snake game"
        is LokaIntent.SearchInApp -> "Search ${intent.appQuery}"
        is LokaIntent.UiAutomate -> "In-app · ${intent.instruction}"
        is LokaIntent.SendWhatsAppMessage -> "WhatsApp · ${intent.contactQuery}"
        is LokaIntent.GetNews -> "News · ${intent.query}"
        is LokaIntent.OpenMaps -> "Maps · ${intent.query}"
        is LokaIntent.DirectAnswer -> "Answer"
        is LokaIntent.Clarify -> "Clarifying"
        is LokaIntent.Unknown -> "Unrecognized"
    }

    private fun intentJson(intent: LokaIntent): JSONObject {
        val json = JSONObject().put("type", intent::class.simpleName)
        when (intent) {
            is LokaIntent.CreateReminder -> json.put("title", intent.title).put("triggerAtMillis", intent.triggerAtMillis)
            is LokaIntent.SaveNote -> json.put("content", intent.content)
            is LokaIntent.DeleteNote -> json.put("query", intent.query)
            is LokaIntent.DeleteReminder -> json.put("query", intent.query)
            is LokaIntent.OpenApp -> json.put("appQuery", intent.appQuery)
            is LokaIntent.SearchInApp -> json.put("appQuery", intent.appQuery).put("query", intent.query)
            is LokaIntent.UiAutomate -> json.put("appQuery", intent.appQuery).put("instruction", intent.instruction)
            is LokaIntent.SendWhatsAppMessage -> json.put("contactQuery", intent.contactQuery).put("message", intent.message)
            is LokaIntent.GetNews -> json.put("query", intent.query)
            is LokaIntent.OpenMaps -> json.put("query", intent.query)
            is LokaIntent.DirectAnswer -> json.put("reply", intent.reply)
            is LokaIntent.Clarify -> json.put("prompt", intent.promptInUserMix)
            is LokaIntent.Unknown -> json.put("fallback", intent.fallbackMessage)
            LokaIntent.OpenSnakeGame -> Unit
        }
        return json
    }

    private fun action(kind: String, status: String, label: String) =
        JSONObject().put("kind", kind).put("status", status).put("label", label)

    private fun webSearchUrl(app: String, query: String): String? {
        val q = encode(query)
        val name = app.lowercase(Locale.ROOT)
        return when {
            "youtube" in name -> "https://www.youtube.com/results?search_query=$q"
            "play" in name -> "https://play.google.com/store/search?q=$q"
            "amazon" in name -> "https://www.amazon.in/s?k=$q"
            "flipkart" in name -> "https://www.flipkart.com/search?q=$q"
            "spotify" in name -> "https://open.spotify.com/search/$q"
            "maps" in name -> mapsUrl(query)
            "chrome" in name || "google" in name || "browser" in name -> "https://www.google.com/search?q=$q"
            else -> null
        }
    }

    private fun mapsUrl(query: String) = "https://www.google.com/maps/search/?api=1&query=" + encode(query)

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

    private fun replyCopy(language: AssistantLanguage) = org.loka.lite.speech.AssistantReplyStrings.forLanguage(language)

    companion object {
        /** English wording; every language's version lives in the app's AssistantReplyStrings.apiKeyMissing. */
        val API_KEY_MISSING: String =
            org.loka.lite.speech.AssistantReplyStrings.forLanguage(AssistantLanguage.ENGLISH).apiKeyMissing
        private const val MAX_INPUT = 500
        private const val MAX_NEWS = 10
        private val INTENT_TIME = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.ENGLISH)

        private fun dataClassToJson(value: Any): JSONObject {
            val json = JSONObject()
            value.javaClass.declaredFields
                .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
                .forEach { field ->
                    field.isAccessible = true
                    json.put(field.name, field.get(value))
                }
            return json
        }
    }
}

private fun NewsItem.toJson(): JSONObject = JSONObject()
    .put("title", title)
    .put("summary", summary)
    .put("source", source)
    .putOpt("articleUrl", articleUrl?.takeIf { it.startsWith("https://") })
    .putOpt("imageUrl", imageUrl?.takeIf { it.startsWith("https://") && !imageIsPublisherIcon })

fun PendingDelete.toJson(): JSONObject = JSONObject()
    .put("isReminder", isReminder).put("query", query).put("mix", mix.name).put("mirrored", mirrored)

fun pendingDeleteFromJson(json: JSONObject?): PendingDelete? {
    if (json == null) return null
    val mix = runCatching { LanguageMix.valueOf(json.optString("mix")) }.getOrDefault(LanguageMix.ENGLISH)
    return PendingDelete(json.optBoolean("isReminder"), json.optString("query").take(200), mix, json.optBoolean("mirrored"))
}
