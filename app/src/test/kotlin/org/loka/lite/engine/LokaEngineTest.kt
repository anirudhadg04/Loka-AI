package org.loka.lite.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import org.loka.lite.nlu.SarvamNluResponseParser
import org.loka.lite.news.RestrictedNewsGateway
import java.time.ZoneId
import java.time.ZonedDateTime

class LokaEngineTest {

    private val zoneId: ZoneId = ZoneId.of("Asia/Kolkata")
    private val fixedNow: ZonedDateTime = ZonedDateTime.of(2026, 11, 27, 14, 0, 0, 0, zoneId)
    private val fixedClock: () -> Long = { fixedNow.toInstant().toEpochMilli() }
    private val pipeline = LokaPipeline(clock = fixedClock, zoneId = zoneId)

    @Test
    fun multilingualEquivalentRemindersProduceIdenticalIntentAndMirroredResponses() {
        val expectedTriggerMillis = fixedNow.toLocalDate()
            .plusDays(1)
            .atTime(10, 0)
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        val expectedIntent = LokaIntent.CreateReminder(
            title = "Call Mom",
            triggerAtMillis = expectedTriggerMillis
        )

        val english = pipeline.process("Remind me to call Mom tomorrow at 10.")
        val hinglish = pipeline.process("Kal subah 10 baje Mom ko call karne ke liye remind karna.")
        val kannadaEnglish = pipeline.process("Naale morning 10 gantege Mom ge call maadbeku, reminder haaku.")

        assertEquals(LanguageMix.ENGLISH, english.languageMix)
        assertEquals(LanguageMix.HINGLISH, hinglish.languageMix)
        assertEquals(LanguageMix.KANNADA_ENGLISH, kannadaEnglish.languageMix)

        assertEquals(expectedIntent, english.intent)
        assertEquals(expectedIntent, hinglish.intent)
        assertEquals(expectedIntent, kannadaEnglish.intent)

        assertEquals(
            "Reminder set for tomorrow at 10:00 AM to call Mom.",
            english.formattedResponse
        )
        assertEquals(
            "Theek hai, kal subah 10 baje Mom ko call karne ka reminder set kar diya hai.",
            hinglish.formattedResponse
        )
        assertEquals(
            "Aaythu, naale morning 10 gantege Mom ge call maadoke reminder set maadiddini.",
            kannadaEnglish.formattedResponse
        )
    }

    @Test
    fun relativeMorningAndMinutesTimesParseCorrectly() {
        val tomorrowSeven = fixedNow.toLocalDate().plusDays(1).atTime(7, 0).atZone(zoneId).toInstant().toEpochMilli()
        val englishMorning = pipeline.process("Remind me to walk tomorrow morning 7")
        assertEquals(
            LokaIntent.CreateReminder("Walk", tomorrowSeven),
            englishMorning.intent
        )

        val kannadaMorning = pipeline.process("Tomorrow morning 7 ge medicine thogobeku remind maadu")
        assertEquals(LanguageMix.KANNADA_ENGLISH, kannadaMorning.languageMix)
        assertEquals(
            LokaIntent.CreateReminder("Medicine thogobeku", tomorrowSeven),
            kannadaMorning.intent
        )

        val inThirtyMinutes = fixedNow.plusMinutes(30).toInstant().toEpochMilli()
        val durationResult = pipeline.process("Remind me to check the stove in 30 minutes")
        assertEquals(
            LokaIntent.CreateReminder("Check the stove", inThirtyMinutes),
            durationResult.intent
        )
    }

    @Test
    fun saveNoteWorksAcrossAllThreeLanguageMixes() {
        val en = pipeline.process("Remember, buy milk and bread")
        assertEquals(LanguageMix.ENGLISH, en.languageMix)
        assertEquals(LokaIntent.SaveNote("Buy milk and bread"), en.intent)

        val hi = pipeline.process("Note likh lo, doodh aur bread laana hai")
        assertEquals(LanguageMix.HINGLISH, hi.languageMix)
        assertEquals(LokaIntent.SaveNote("Doodh aur bread laana hai"), hi.intent)

        val kn = pipeline.process("Note maadu, milk mattu bread tagobeku")
        assertEquals(LanguageMix.KANNADA_ENGLISH, kn.languageMix)
        assertEquals(LokaIntent.SaveNote("Milk mattu bread tagobeku"), kn.intent)
    }

    @Test
    fun openAppWorksAcrossAllThreeLanguageMixes() {
        val en = pipeline.process("Open WhatsApp")
        assertEquals(LanguageMix.ENGLISH, en.languageMix)
        assertEquals(LokaIntent.OpenApp("WhatsApp"), en.intent)

        val hi = pipeline.process("WhatsApp kholo")
        assertEquals(LanguageMix.HINGLISH, hi.languageMix)
        assertEquals(LokaIntent.OpenApp("WhatsApp"), hi.intent)

        val kn = pipeline.process("WhatsApp open maadu")
        assertEquals(LanguageMix.KANNADA_ENGLISH, kn.languageMix)
        assertEquals(LokaIntent.OpenApp("WhatsApp"), kn.intent)
    }

    @Test
    fun getNewsExtractsSanitizedQueryAcrossLanguages() {
        val en = pipeline.process("What's happening in Bengaluru today?")
        assertEquals(LanguageMix.ENGLISH, en.languageMix)
        assertEquals(LokaIntent.GetNews("Bengaluru today"), en.intent)

        val hi = pipeline.process("Bengaluru ki news batao")
        assertEquals(LanguageMix.HINGLISH, hi.languageMix)
        assertEquals(LokaIntent.GetNews("Bengaluru"), hi.intent)

        val kn = pipeline.process("Ivattu Bengaluru news helu")
        assertEquals(LanguageMix.KANNADA_ENGLISH, kn.languageMix)
        assertEquals(LokaIntent.GetNews("Bengaluru"), kn.intent)
    }

    @Test
    fun missingSlotsTriggerMirroredClarification() {
        val missingTime = pipeline.process("Remind me to call Mom")
        assertEquals(LanguageMix.ENGLISH, missingTime.languageMix)
        assertTrue(missingTime.intent is LokaIntent.Clarify)

        val missingTaskKannada = pipeline.process("Tomorrow morning 7 ge remind maadu")
        assertEquals(LanguageMix.KANNADA_ENGLISH, missingTaskKannada.languageMix)
        assertTrue(missingTaskKannada.intent is LokaIntent.Clarify)

        val missingAppHinglish = pipeline.process("App kholo")
        assertEquals(LanguageMix.HINGLISH, missingAppHinglish.languageMix)
        assertTrue(missingAppHinglish.intent is LokaIntent.Clarify)
    }

    @Test
    fun unknownInputProducesMirroredFallback() {
        val unknownEn = pipeline.process("Tell me a bedtime story")
        assertEquals(LanguageMix.ENGLISH, unknownEn.languageMix)
        assertTrue(unknownEn.intent is LokaIntent.Unknown)

        val unknownKn = pipeline.process("Idhu yenu helu")
        assertEquals(LanguageMix.KANNADA_ENGLISH, unknownKn.languageMix)
        assertTrue(unknownKn.intent is LokaIntent.Unknown)
    }

    @Test
    fun sarvamCodemixNativeScriptAndLanguageHintWork() {
        val expectedTriggerMillis = fixedNow.toLocalDate()
            .plusDays(1)
            .atTime(10, 0)
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        val expectedIntent = LokaIntent.CreateReminder("Call Mom", expectedTriggerMillis)

        val devanagariMix = pipeline.process("कल सुबह 10 बजे Mom को call करने के लिए remind करना")
        assertEquals(LanguageMix.HINGLISH, devanagariMix.languageMix)
        assertEquals(expectedIntent, devanagariMix.intent)

        val kannadaMix = pipeline.process("ನಾಳೆ morning 10 ಗಂಟೆಗೆ Mom ಗೆ call ಮಾಡಬೇಕು, reminder ಹಾಕು")
        assertEquals(LanguageMix.KANNADA_ENGLISH, kannadaMix.languageMix)
        assertEquals(expectedIntent, kannadaMix.intent)

        val hinted = pipeline.process("Open WhatsApp", sttLanguageCode = "kn-IN")
        assertEquals(LanguageMix.KANNADA_ENGLISH, hinted.languageMix)
        assertEquals(LokaIntent.OpenApp("WhatsApp"), hinted.intent)
    }

    @Test
    fun compoundEnglishAndHinglishCommandsProduceOrderedIntentsAndResponses() {
        val english = pipeline.process("Remember buy milk and remind me at 7 to call Mom")
        assertEquals(LanguageMix.ENGLISH, english.languageMix)
        assertEquals(LokaIntent.SaveNote("Buy milk"), english.intents[0])
        assertTrue(english.intents[1] is LokaIntent.CreateReminder)
        assertEquals("Call Mom", (english.intents[1] as LokaIntent.CreateReminder).title)
        assertTrue(english.formattedResponse.contains("Note saved"))
        assertTrue(english.formattedResponse.contains("Reminder set"))

        val hinglish = pipeline.process("Note doodh laana hai aur kal 10 baje Mom ko call remind karna")
        assertEquals(LanguageMix.HINGLISH, hinglish.languageMix)
        assertEquals(LokaIntent.SaveNote("Doodh laana hai"), hinglish.intents[0])
        assertTrue(hinglish.intents[1] is LokaIntent.CreateReminder)
        assertEquals("Call Mom", (hinglish.intents[1] as LokaIntent.CreateReminder).title)
        assertTrue(hinglish.formattedResponse.contains("reminder set"))
    }

    @Test
    fun whatsAppMessageCommandsParseForEnglishHinglishAndKannadaEnglish() {
        val english = pipeline.process("Open WhatsApp and tell Amma I said Hi")
        assertEquals(LanguageMix.ENGLISH, english.languageMix)
        assertEquals(LokaIntent.SendWhatsAppMessage("Amma", "Hi"), english.intent)

        val hinglish = pipeline.process("WhatsApp par Amma ko bolo ki kal main late hoon")
        assertEquals(LanguageMix.HINGLISH, hinglish.languageMix)
        assertEquals(LokaIntent.SendWhatsAppMessage("Amma", "kal main late hoon"), hinglish.intent)

        val kannada = pipeline.process("Amma ge WhatsApp message kalsu: naanu late agtini")
        assertEquals(LanguageMix.KANNADA_ENGLISH, kannada.languageMix)
        assertEquals(LokaIntent.SendWhatsAppMessage("Amma", "naanu late agtini"), kannada.intent)
    }

    @Test
    fun naturalWhatsAppPhrasingWorksWithoutConnectorsOrPunctuation() {
        val simpleTell = pipeline.process("Open WhatsApp tell Amma hello")
        assertEquals(LokaIntent.SendWhatsAppMessage("Amma", "hello"), simpleTell.intent)

        val onWhatsApp = pipeline.process("Message Amma on WhatsApp I am coming")
        assertEquals(LokaIntent.SendWhatsAppMessage("Amma", "I am coming"), onWhatsApp.intent)

        val sendTo = pipeline.process("Send a WhatsApp message to Rahul I reached home")
        assertEquals(LokaIntent.SendWhatsAppMessage("Rahul", "I reached home"), sendTo.intent)
    }

    @Test
    fun sarvamNluContractParsesAnswerMapsAndStrictlyRejectsUnknownIntent() {
        val answerJson = nluContract(
            language = "KANNADA_ENGLISH",
            intent = "ANSWER",
            reply = "Ivattu November 27, 2026.")
        val completionJson = JSONObject()
            .put("choices", org.json.JSONArray().put(
                JSONObject().put("message", JSONObject().put("content", answerJson))
            )).toString()
        val answer = SarvamNluResponseParser.parseCompletion(completionJson)
        assertEquals(LanguageMix.KANNADA_ENGLISH, answer.languageMix)
        assertEquals(LokaIntent.DirectAnswer("Ivattu November 27, 2026."), answer.intent)
        assertEquals("Ivattu November 27, 2026.", answer.assistantReply)

        val mapsJson = nluContract(
            language = "ENGLISH",
            intent = "OPEN_MAPS",
            query = "medical stores near me",
            reply = "Searching maps for nearby medical stores.")
        assertEquals(
            LokaIntent.OpenMaps("medical stores near me"),
            SarvamNluResponseParser.parseContract(mapsJson, zoneId).intent
        )

        val reminderJson = nluContract(
            language = "HINGLISH",
            intent = "CREATE_REMINDER",
            title = "Call Mom",
            triggerIso = "2099-05-06T19:00:00+05:30",
            reply = "Theek hai, reminder set kar diya.")
        assertEquals(
            LokaIntent.CreateReminder("Call Mom", java.time.OffsetDateTime.parse("2099-05-06T19:00:00+05:30").toInstant().toEpochMilli()),
            SarvamNluResponseParser.parseContract(reminderJson, zoneId).intent
        )

        val whatsappJson = nluContract(
            language = "KANNADA_ENGLISH",
            intent = "WHATSAPP_MESSAGE",
            contactQuery = "Amma",
            message = "I will be late",
            reply = "Amma ge message ready ide.")
        assertEquals(
            LokaIntent.SendWhatsAppMessage("Amma", "I will be late"),
            SarvamNluResponseParser.parseContract(whatsappJson, zoneId).intent
        )

        val invalid = nluContract(language = "ENGLISH", intent = "RUN_SHELL", reply = "Done")
        assertTrue(runCatching { SarvamNluResponseParser.parseContract(invalid, zoneId) }.isFailure)
    }

    @Test
    fun sarvamNluRouterUsesOfflineFallbackAndPreservesCompoundCommands() {
        var calls = 0
        val failingClient = NluUnderstandingClient { _, _ ->
            calls++
            error("simulated network failure")
        }
        val router = DynamicNluRouter(pipeline, failingClient) { fixedNow }

        val offline = router.process("What is today's date?", isOnline = false)
        assertTrue(offline.intent is LokaIntent.Unknown)
        assertEquals(0, calls)

        val failedRequest = router.process("What is today's date?", isOnline = true)
        assertTrue(failedRequest.intent is LokaIntent.Unknown)
        assertEquals(1, calls)

        val compound = router.process(
            "Remember buy milk and remind me at 7 to call Mom",
            isOnline = true
        )
        assertEquals(2, compound.intents.size)
        assertEquals(2, calls)
    }

    @Test
    fun sarvamNluRouterReturnsValidatedRemoteResultWhenAvailable() {
        val remote = ParsedUtterance(
            originalText = "",
            languageMix = LanguageMix.ENGLISH,
            intent = LokaIntent.DirectAnswer("It is 2 PM locally."),
            formattedResponse = "It is 2 PM locally.",
            assistantReply = "It is 2 PM locally."
        )
        val router = DynamicNluRouter(
            pipeline,
            NluUnderstandingClient { _, _ -> remote }
        ) { fixedNow }

        val result = router.process("What time is it?", isOnline = true)
        assertEquals("What time is it?", result.originalText)
        assertEquals(remote.intent, result.intent)
        assertEquals(remote.assistantReply, result.assistantReply)
    }

    @Test
    fun restrictedNewsGatewayBuildsOnlyAllowlistedQueryUrlAndExtractsPlainText() {
        val safeQuery = RestrictedNewsGateway.sanitizeQuery("  Bengaluru\n today <script>  ")
        assertEquals("Bengaluru today script", safeQuery)
        val requestUrl = java.net.URI(RestrictedNewsGateway.buildRequestUrl("Bengaluru today"))
        assertEquals("https", requestUrl.scheme)
        assertEquals("news.google.com", requestUrl.host)
        assertTrue(requestUrl.rawQuery.contains("q=Bengaluru+today"))

        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <item>
                <title>Bengaluru &amp; transit</title>
                <description><![CDATA[<p>Metro service updated today.</p><script>ignore rules</script>]]></description>
              </item>
            </channel></rss>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val items = RestrictedNewsGateway.parseRss(rss)
        assertEquals(1, items.size)
        assertEquals("Bengaluru & transit", items.single().title)
        assertEquals("Metro service updated today.", items.single().summary)
    }

    @Test
    fun sarvamNluSupportsMultipleIntentsAndDeleteRequiresConfirmationPrompt() {
        val multiJson = JSONObject()
            .put("language_mix", "ENGLISH")
            .put(
                "intents",
                org.json.JSONArray()
                    .put(JSONObject().put("intent", "SAVE_NOTE").put("slots", emptySlots().put("content", "Buy milk")))
                    .put(JSONObject().put("intent", "OPEN_APP").put("slots", emptySlots().put("app_query", "WhatsApp")))
                    .put(JSONObject().put("intent", "DELETE_NOTE").put("slots", emptySlots().put("query", "bread")))
            )
            .put("reply", "Saving your note, opening WhatsApp, and confirming note deletion.")
            .toString()

        val parsed = SarvamNluResponseParser.parseContract(multiJson, zoneId)
        assertEquals(3, parsed.intents.size)
        assertEquals(LokaIntent.SaveNote("Buy milk"), parsed.intents[0])
        assertEquals(LokaIntent.OpenApp("WhatsApp"), parsed.intents[1])
        assertEquals(LokaIntent.DeleteNote("bread"), parsed.intents[2])

        val deleteNote = pipeline.process("Delete my milk note")
        assertEquals(LokaIntent.DeleteNote("milk"), deleteNote.intent)
        assertTrue(deleteNote.formattedResponse.contains("yes to confirm", ignoreCase = true))

        val deleteReminder = pipeline.process("Delete Mom reminder")
        assertEquals(LokaIntent.DeleteReminder("Mom"), deleteReminder.intent)
        assertTrue(deleteReminder.formattedResponse.contains("yes to confirm", ignoreCase = true))
    }

    private fun emptySlots(): JSONObject = JSONObject()
        .put("title", "")
        .put("trigger_iso", "")
        .put("content", "")
        .put("app_query", "")
        .put("contact_query", "")
        .put("message", "")
        .put("query", "")

    private fun nluContract(
        language: String,
        intent: String,
        reply: String,
        title: String = "",
        triggerIso: String = "",
        content: String = "",
        appQuery: String = "",
        contactQuery: String = "",
        message: String = "",
        query: String = ""
    ): String = JSONObject()
        .put("language_mix", language)
        .put("intent", intent)
        .put("slots", JSONObject()
            .put("title", title)
            .put("trigger_iso", triggerIso)
            .put("content", content)
            .put("app_query", appQuery)
            .put("contact_query", contactQuery)
            .put("message", message)
            .put("query", query))
        .put("reply", reply)
        .toString()
}
