package org.loka.lite.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import org.loka.lite.nlu.SarvamNluResponseParser
import org.loka.lite.news.RestrictedNewsGateway
import org.loka.lite.speech.AssistantLanguage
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
            "ठीक है, कल सुबह 10 बजे Mom को call करने का reminder set कर दिया है।",
            hinglish.formattedResponse
        )
        assertEquals(
            "ಆಯ್ತು, ನಾಳೆ morning 10 ಗಂಟೆಗೆ Mom ಗೆ call ಮಾಡೋಕೆ reminder set ಮಾಡಿದ್ದೀನಿ.",
            kannadaEnglish.formattedResponse
        )
    }

    @Test
    fun selectedAssistantLanguageLocalizesOfflineActionRepliesUnlessInputIsCodeMixed() {
        val hindiPipeline = LokaPipeline(
            clock = fixedClock,
            zoneId = zoneId,
            assistantLanguageProvider = { AssistantLanguage.HINDI }
        )
        val ordinary = hindiPipeline.process("Open YouTube")
        val mixed = hindiPipeline.process("YouTube खोलो")

        assertTrue(ordinary.formattedResponse.contains("खोल"))
        assertTrue(mixed.formattedResponse.contains("YouTube"))
        assertTrue(mixed.formattedResponse.contains(" खोल"))
    }

    @Test
    fun selectedEnglishKeepsExistingReminderReplyFormat() {
        val englishPipeline = LokaPipeline(
            clock = fixedClock,
            zoneId = zoneId,
            assistantLanguageProvider = { AssistantLanguage.ENGLISH }
        )

        assertEquals(
            "Reminder set for tomorrow at 10:00 AM to call Mom.",
            englishPipeline.process("Remind me to call Mom tomorrow at 10.").formattedResponse
        )
    }

    @Test
    fun offlineNoteGrammarCoversAllSupportedAssistantLanguages() {
        val commands = listOf(
            Triple(AssistantLanguage.ENGLISH, "Remember buy milk", "Buy milk"),
            Triple(AssistantLanguage.HINDI, "नोट लिखो दूध और ब्रेड", "दूध और ब्रेड"),
            Triple(AssistantLanguage.BENGALI, "নোট লিখুন দুধ এবং রুটি", "দুধ এবং রুটি"),
            Triple(AssistantLanguage.GUJARATI, "નોંધ લખો દૂધ અને રોટલી", "દૂધ અને રોટલી"),
            Triple(AssistantLanguage.KANNADA, "ನೋಟ್ ಬರೆಯಿರಿ ಹಾಲು ಮತ್ತು ರೊಟ್ಟಿ", "ಹಾಲು ಮತ್ತು ರೊಟ್ಟಿ"),
            Triple(AssistantLanguage.MALAYALAM, "കുറിപ്പ് എഴുതൂ പാൽ വാങ്ങുക", "പാൽ വാങ്ങുക"),
            Triple(AssistantLanguage.MARATHI, "नोंद लिहा दूध आणि भाकरी", "दूध आणि भाकरी"),
            Triple(AssistantLanguage.ODIA, "ନୋଟ୍ ଲେଖନ୍ତୁ କ୍ଷୀର କିଣନ୍ତୁ", "କ୍ଷୀର କିଣନ୍ତୁ"),
            Triple(AssistantLanguage.PUNJABI, "ਨੋਟ ਲਿਖੋ ਦੁੱਧ ਅਤੇ ਰੋਟੀ", "ਦੁੱਧ ਅਤੇ ਰੋਟੀ"),
            Triple(AssistantLanguage.TAMIL, "குறிப்பு எழுது பால் வாங்கு", "பால் வாங்கு"),
            Triple(AssistantLanguage.TELUGU, "నోట్ రాయండి పాలు కొనండి", "పాలు కొనండి")
        )

        commands.forEach { (language, command, expectedContent) ->
            val languagePipeline = LokaPipeline(
                clock = fixedClock,
                zoneId = zoneId,
                assistantLanguageProvider = { language }
            )
            val result = languagePipeline.process(command, language.code)
            assertEquals(
                "Failed to parse note command for ${language.name}",
                LokaIntent.SaveNote(expectedContent),
                result.intent
            )
        }
    }

    @Test
    fun offlineClockQuestionsAreRecognizedInAllSupportedLanguages() {
        val questions = listOf(
            AssistantLanguage.ENGLISH to "time",
            AssistantLanguage.HINDI to "अभी समय क्या है",
            AssistantLanguage.BENGALI to "এখন সময় কত",
            AssistantLanguage.GUJARATI to "અત્યારે કેટલા વાગ્યા છે",
            AssistantLanguage.KANNADA to "ಈಗ ಸಮಯ ಎಷ್ಟು",
            AssistantLanguage.MALAYALAM to "ഇപ്പോൾ സമയം എത്രയാണ്",
            AssistantLanguage.MARATHI to "आत्ता किती वाजले आहेत",
            AssistantLanguage.ODIA to "ଏବେ ସମୟ କେତେ",
            AssistantLanguage.PUNJABI to "ਹੁਣ ਸਮਾਂ ਕੀ ਹੈ",
            AssistantLanguage.TAMIL to "இப்போது மணி என்ன",
            AssistantLanguage.TELUGU to "ఇప్పుడు సమయం ఎంత"
        )

        questions.forEach { (language, question) ->
            val languagePipeline = LokaPipeline(
                clock = fixedClock,
                zoneId = zoneId,
                assistantLanguageProvider = { language }
            )
            val result = languagePipeline.process(question, language.code)
            assertTrue(
                "Failed to parse clock question for ${language.name}",
                result.intent is LokaIntent.DirectAnswer
            )
        }
    }

    @Test
    fun offlineReminderGrammarRecognizesLocalizedReminderAndDateCues() {
        val commands = listOf(
            AssistantLanguage.HINDI to "रिमाइंडर लगाओ कल 10 AM माँ को कॉल",
            AssistantLanguage.BENGALI to "রিমাইন্ডার দিন আগামীকাল 10 AM মাকে ফোন",
            AssistantLanguage.GUJARATI to "રિમાઇન્ડર સેટ કરો કાલે 10 AM મમ્મીને ફોન",
            AssistantLanguage.KANNADA to "ರಿಮೈಂಡರ್ ಸೆಟ್ ಮಾಡಿ ನಾಳೆ 10 AM ಅಮ್ಮಗೆ ಕರೆ",
            AssistantLanguage.MALAYALAM to "റിമൈൻഡർ സെറ്റ് ചെയ്യൂ നാളെ 10 AM അമ്മയെ വിളിക്കുക",
            AssistantLanguage.MARATHI to "रिमाइंडर सेट करा उद्या 10 AM आईला फोन",
            AssistantLanguage.ODIA to "ରିମାଇଣ୍ଡର ସେଟ୍ କରନ୍ତୁ ଆସନ୍ତାକାଲି 10 AM ମାଙ୍କୁ ଫୋନ୍",
            AssistantLanguage.PUNJABI to "ਰਿਮਾਈਂਡਰ ਸੈੱਟ ਕਰੋ ਕੱਲ੍ਹ 10 AM ਮਾਂ ਨੂੰ ਫੋਨ",
            AssistantLanguage.TAMIL to "நினைவூட்டல் அமை நாளை 10 AM அம்மாவுக்கு அழை",
            AssistantLanguage.TELUGU to "రిమైండర్ సెట్ చేయండి రేపు 10 AM అమ్మకు కాల్"
        )
        val tomorrowAtTen = fixedNow.toLocalDate()
            .plusDays(1)
            .atTime(10, 0)
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()

        commands.forEach { (language, command) ->
            val languagePipeline = LokaPipeline(
                clock = fixedClock,
                zoneId = zoneId,
                assistantLanguageProvider = { language }
            )
            val intent = languagePipeline.process(command, language.code).intent
            assertTrue(
                "Failed to parse reminder command for ${language.name}: $command",
                intent is LokaIntent.CreateReminder
            )
            assertEquals(tomorrowAtTen, (intent as LokaIntent.CreateReminder).triggerAtMillis)
        }
    }

    @Test
    fun offlineProviderMapQueriesAreRecognizedWithoutMedicalAdviceInAllLanguages() {
        val queries = listOf(
            AssistantLanguage.HINDI to "मेरे पास अस्पताल ढूंढो",
            AssistantLanguage.BENGALI to "আমার কাছে হাসপাতাল খুঁজুন",
            AssistantLanguage.GUJARATI to "મારી નજીક હૉસ્પિટલ શોધો",
            AssistantLanguage.KANNADA to "ನನ್ನ ಹತ್ತಿರ ಆಸ್ಪತ್ರೆ ಹುಡುಕಿ",
            AssistantLanguage.MALAYALAM to "എന്റെ അടുത്ത് ആശുപത്രി കണ്ടെത്തൂ",
            AssistantLanguage.MARATHI to "माझ्या जवळ रुग्णालय शोधा",
            AssistantLanguage.ODIA to "ମୋ ପାଖରେ ଡାକ୍ତରଖାନା ଖୋଜନ୍ତୁ",
            AssistantLanguage.PUNJABI to "ਮੇਰੇ ਨੇੜੇ ਹਸਪਤਾਲ ਲੱਭੋ",
            AssistantLanguage.TAMIL to "எனக்கு அருகில் மருத்துவமனை கண்டுபிடி",
            AssistantLanguage.TELUGU to "నా దగ్గర ఆసుపత్రి కనుగొనండి"
        )

        queries.forEach { (language, query) ->
            val languagePipeline = LokaPipeline(
                clock = fixedClock,
                zoneId = zoneId,
                assistantLanguageProvider = { language }
            )
            assertTrue(
                "Provider search was blocked or misparsed for ${language.name}",
                languagePipeline.process(query, language.code).intent is LokaIntent.OpenMaps
            )
            assertEquals(null, MedicalSafetyAnalyzer.classify(query))
        }
    }

    @Test
    fun deliberateScriptMixIsDetectedButSingleNativeScriptIsNot() {
        assertTrue(LanguageMixDetector.isDeliberatelyMixed("YouTube खोलो"))
        assertTrue(LanguageMixDetector.isDeliberatelyMixed("kal YouTube kholna"))
        assertTrue(!LanguageMixDetector.isDeliberatelyMixed("कृपया रिमाइंडर सेट करें"))
    }

    @Test
    fun alarmWithoutTaskAsksWhatToRemindAboutInsteadOfSavingCommandAsTitle() {
        val noTask = pipeline.process("Set an alarm at tomorrow 10:00 a.m.")
        assertEquals(
            LokaIntent.Clarify("What would you like me to remind you about?"),
            noTask.intent
        )

        val withTask = pipeline.process("Set an alarm at 10 PM to call Mom")
        val expectedTonight = fixedNow.toLocalDate()
            .atTime(22, 0)
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        assertEquals(LokaIntent.CreateReminder("Call Mom", expectedTonight), withTask.intent)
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
    fun spokenNumberWordsWithMeridiemResolveReminderClockTime() {
        val expectedTrigger = fixedNow.toLocalDate()
            .atTime(17, 30)
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()

        assertEquals(
            LokaIntent.CreateReminder("Call Mom", expectedTrigger),
            pipeline.process("Remind me to call Mom at five thirty p.m.").intent
        )
    }

    @Test
    fun localSpokenReminderTimeWinsWhenRemoteNluAsksForTimeAgain() {
        val remote = NluUnderstandingClient { transcript, _ ->
            ParsedUtterance(
                originalText = transcript,
                languageMix = LanguageMix.ENGLISH,
                intent = LokaIntent.Clarify("What time should I set the reminder for?"),
                formattedResponse = "What time should I set the reminder for?"
            )
        }
        val router = DynamicNluRouter(
            localPipeline = pipeline,
            remoteClient = remote,
            now = { fixedNow }
        )
        val expectedTrigger = fixedNow.toLocalDate()
            .atTime(17, 30)
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()

        assertEquals(
            LokaIntent.CreateReminder("Call Mom", expectedTrigger),
            router.process("Remind me to call Mom at five thirty p.m.", isOnline = true).intent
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

        val bengaliAnswer = SarvamNluResponseParser.parseContract(
            nluContract(language = "BENGALI", intent = "ANSWER", reply = "এখন সময় দুপুর ২টা।"),
            zoneId
        )
        assertEquals(LanguageMix.ENGLISH, bengaliAnswer.languageMix)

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

        val offline = router.process("Who invented the telescope?", isOnline = false)
        assertTrue(offline.intent is LokaIntent.Unknown)
        assertEquals(0, calls)

        val failedRequest = router.process("Who invented the telescope?", isOnline = true)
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
    fun offlineModeKeepsLocalActionsAndNewsFallbackOffTheRemoteNluPath() {
        var calls = 0
        val router = DynamicNluRouter(
            pipeline,
            NluUnderstandingClient { _, _ ->
                calls++
                error("remote NLU must not be called while offline")
            }
        ) { fixedNow }

        val note = router.process("Remember buy milk", isOnline = false)
        val reminder = router.process("Remind me to call Mom tomorrow at 10", isOnline = false)
        val news = router.process("What's happening in Bengaluru today?", isOnline = false)

        assertTrue(note.intent is LokaIntent.SaveNote)
        assertTrue(reminder.intent is LokaIntent.CreateReminder)
        assertTrue(news.intent is LokaIntent.GetNews)
        assertEquals(
            "Live news needs an internet connection. Please reconnect and try again.",
            ResponseFormatter.newsOffline(news.languageMix)
        )
        assertEquals(0, calls)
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

        val result = router.process("Who invented the telescope?", isOnline = true)
        assertEquals("Who invented the telescope?", result.originalText)
        assertEquals(remote.intent, result.intent)
        assertEquals(remote.assistantReply, result.assistantReply)
    }

    @Test
    fun onlineDateTimeQuestionsUseTheDeterministicLocalAnswer() {
        var remoteCalls = 0
        val router = DynamicNluRouter(
            localPipeline = pipeline,
            remoteClient = NluUnderstandingClient { _, _ ->
                remoteCalls++
                ParsedUtterance(
                    originalText = "",
                    languageMix = LanguageMix.ENGLISH,
                    intent = LokaIntent.Clarify("What date do you mean?"),
                    formattedResponse = "What date do you mean?"
                )
            },
            now = { fixedNow }
        )

        assertEquals("It is 2:00 PM.", router.process("time", isOnline = true).formattedResponse)
        assertEquals("It is 2:00 PM.", router.process("What time is it?", isOnline = true).formattedResponse)
        assertTrue(router.process("2 days from now", isOnline = true).formattedResponse.contains("November 29, 2026"))
        assertTrue(router.process("in 4 hours", isOnline = true).formattedResponse.contains("6:00 PM"))
        assertEquals(0, remoteCalls)
    }

    @Test
    fun relativeTimeAnswersFollowTheCurrentClockInsteadOfAStoredTime() {
        var current = fixedNow
        val dynamicPipeline = LokaPipeline(
            clock = { current.toInstant().toEpochMilli() },
            zoneId = zoneId
        )
        val router = DynamicNluRouter(
            localPipeline = dynamicPipeline,
            remoteClient = null,
            now = { current }
        )

        assertTrue(router.process("in 4 hours", isOnline = true).formattedResponse.contains("6:00 PM"))
        current = current.plusHours(1)
        assertTrue(router.process("in 4 hours", isOnline = true).formattedResponse.contains("7:00 PM"))
    }

    @Test
    fun sarvamNluRouterKeepsExplicitReminderWallClockTimeInDeviceZone() {
        val wrongRemoteTime = fixedNow.toLocalDate().plusDays(1)
            .atTime(4, 30).atZone(zoneId).toInstant().toEpochMilli()
        val expectedLocalTime = fixedNow.toLocalDate().plusDays(1)
            .atTime(10, 0).atZone(zoneId).toInstant().toEpochMilli()
        val remote = ParsedUtterance(
            originalText = "",
            languageMix = LanguageMix.ENGLISH,
            intent = LokaIntent.SaveNote("Loka device test"),
            formattedResponse = "Note saved. Reminder set.",
            intents = listOf(
                LokaIntent.SaveNote("Loka device test"),
                LokaIntent.CreateReminder("Check Loka", wrongRemoteTime)
            ),
            assistantReply = "Note saved. Reminder set."
        )
        val router = DynamicNluRouter(
            pipeline,
            NluUnderstandingClient { _, _ -> remote }
        ) { fixedNow }

        val result = router.process(
            "Save a note called Loka device test. Remind me tomorrow at 10 AM to check LOKA.",
            isOnline = true
        )

        assertEquals(expectedLocalTime, (result.intents[1] as LokaIntent.CreateReminder).triggerAtMillis)
        assertEquals("Note saved: \"Loka device test\". Reminder set for tomorrow at 10:00 AM to check Loka.", result.formattedResponse)
        assertEquals(null, result.assistantReply)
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

    @Test
    fun clarificationSessionCompletesAndCancelsMultiTurnCommands() {
        val session = ClarificationSession()
        val firstTurn = pipeline.process("Remind me to call Mom")
        assertTrue(firstTurn.intent is LokaIntent.Clarify)

        session.start(firstTurn.originalText, firstTurn.languageMix, sttLanguageCode = "en-IN")
        val merged = session.mergeFollowUp("Tomorrow at 10")
        session.clear()

        val completed = pipeline.process(merged, sttLanguageCode = "en-IN")
        assertTrue(completed.intent is LokaIntent.CreateReminder)
        assertEquals("Call Mom", (completed.intent as LokaIntent.CreateReminder).title)

        session.start("Remind me", LanguageMix.KANNADA_ENGLISH, sttLanguageCode = "kn-IN")
        assertTrue(session.isCancellation("beda"))
        assertTrue(session.isCancellation("ಬೇಡ"))
        assertTrue(session.isCancellation("नहीं"))
        assertTrue(session.isCancellation("না"))
        assertTrue(session.isCancellation("ના"))
        assertTrue(session.isCancellation("വേണ്ട"))
        assertTrue(session.isCancellation("नको"))
        assertTrue(session.isCancellation("ନା"))
        assertTrue(session.isCancellation("ਨਹੀਂ"))
        assertTrue(session.isCancellation("வேண்டாம்"))
        assertTrue(session.isCancellation("వద్దు"))
        assertTrue(session.isCancellation("cancel"))
        session.clear()
        assertEquals(null, session.pending)
    }

    @Test
    fun multiAppSearchSanitizesDangerousPayloadsAndParsesCompoundIntents() {
        assertEquals("hi", org.loka.lite.actions.AppCapabilityRegistry.sanitizeQuery("  hi  "))
        assertEquals(null, org.loka.lite.actions.AppCapabilityRegistry.sanitizeQuery("javascript:alert(1)"))
        assertEquals(null, org.loka.lite.actions.AppCapabilityRegistry.sanitizeQuery("intent://scan/#Intent;end"))
        assertEquals(null, org.loka.lite.actions.AppCapabilityRegistry.sanitizeQuery("file:///etc/passwd"))
        assertEquals(null, org.loka.lite.actions.AppCapabilityRegistry.sanitizeQuery("https://evil.example/phish"))
        assertEquals(null, org.loka.lite.actions.AppCapabilityRegistry.sanitizeQuery("bad\nquery"))

        val ytSearch = pipeline.process("Open YouTube and search Kannada songs")
        assertEquals(LokaIntent.SearchInApp("YouTube", "Kannada songs"), ytSearch.intent)

        val multiAppJson = JSONObject()
            .put("language_mix", "ENGLISH")
            .put(
                "intents",
                org.json.JSONArray()
                    .put(JSONObject().put("intent", "SEARCH_IN_APP").put("slots", emptySlots().put("app_query", "YouTube").put("query", "lo-fi beats")))
                    .put(JSONObject().put("intent", "SEARCH_IN_APP").put("slots", emptySlots().put("app_query", "Google Play Store").put("query", "WhatsApp")))
            )
            .put("reply", "Searching YouTube for lo-fi beats and Google Play Store for WhatsApp.")
            .toString()

        val parsed = SarvamNluResponseParser.parseContract(multiAppJson, zoneId)
        assertEquals(2, parsed.intents.size)
        assertEquals(LokaIntent.SearchInApp("YouTube", "lo-fi beats"), parsed.intents[0])
        assertEquals(LokaIntent.SearchInApp("Google Play Store", "WhatsApp"), parsed.intents[1])

        val uiAutomateJson = JSONObject()
            .put("language_mix", "ENGLISH")
            .put(
                "intents",
                org.json.JSONArray()
                    .put(JSONObject().put("intent", "UI_AUTOMATE").put("slots", emptySlots().put("app_query", "Malwarebytes").put("query", "click Scan Now")))
            )
            .put("reply", "Opening Malwarebytes and clicking Scan Now.")
            .toString()
        val uiParsed = SarvamNluResponseParser.parseContract(uiAutomateJson, zoneId)
        assertEquals(LokaIntent.UiAutomate("Malwarebytes", "click Scan Now"), uiParsed.intent)
    }

    @Test
    fun goalOrientedAppRequestsRouteToUiAutomationWithoutTapWords() {
        assertEquals(
            LokaIntent.UiAutomate("Settings", "enable dark mode"),
            pipeline.process("Open Settings and enable dark mode").intent
        )
        assertEquals(
            LokaIntent.UiAutomate("Settings", "Find my battery usage"),
            pipeline.process("Find my battery usage in Settings").intent
        )
        assertEquals(
            LokaIntent.UiAutomate("", "Find my battery usage"),
            pipeline.process("Find my battery usage").intent
        )
        assertEquals(
            LokaIntent.UiAutomate("Malwarebytes", "check my phone for viruses"),
            pipeline.process("Open Malwarebytes and check my phone for viruses").intent
        )
        assertEquals(LokaIntent.OpenApp("WhatsApp"), pipeline.process("Open WhatsApp").intent)
        assertEquals(
            LokaIntent.SearchInApp("Google Play Store", "WhatsApp"),
            pipeline.process("Find WhatsApp in Play Store").intent
        )
    }

    @Test
    fun englishInputNeverSwitchesToHindiFromNoisySttOrRemoteDrift() {
        assertEquals(LanguageMix.ENGLISH, LanguageMixDetector.detect("How do I enable dark mode?"))
        assertEquals(LanguageMix.ENGLISH, LanguageMixDetector.detect("Open Play Store and search hi"))

        val rogueHindiClient = NluUnderstandingClient { _, _ ->
            SarvamNluResponseParser.parseContract(
                nluContract(
                    language = "HINGLISH",
                    intent = "ANSWER",
                    reply = "यह जानकारी मैं दे सकता हूँ।"
                )
            )
        }
        val guardedRouter = DynamicNluRouter(
            localPipeline = pipeline,
            remoteClient = rogueHindiClient,
            allowHindiRepliesProvider = { false }
        )
        val routed = guardedRouter.process("What is 2 plus 2?", sttLanguageCode = "en-IN", isOnline = true)
        assertEquals(LanguageMix.ENGLISH, routed.languageMix)
        assertTrue(routed.formattedResponse.none { it in '\u0900'..'\u097F' })
    }

    @Test
    fun multiStepInAppWorkflowsStayUnifiedWithoutSplittingIntoFakeAppNames() {
        val browserWorkflow = pipeline.process(
            "Open Brave. Inside Brave, create a new tab and in that new tab open YouTube as a site and within the youtube.com search up hi."
        )
        assertEquals(1, browserWorkflow.intents.size)
        assertTrue(browserWorkflow.intent is LokaIntent.UiAutomate)
        val braveIntent = browserWorkflow.intent as LokaIntent.UiAutomate
        assertEquals("Brave", braveIntent.appQuery)
        assertTrue(braveIntent.instruction.contains("new tab", ignoreCase = true))
        assertTrue(braveIntent.instruction.contains("youtube", ignoreCase = true))

        val genericAppWorkflow = pipeline.process(
            "Open Spotify, go to Your Library, and sort playlists by recently added."
        )
        assertEquals(1, genericAppWorkflow.intents.size)
        assertTrue(genericAppWorkflow.intent is LokaIntent.UiAutomate)
        assertEquals("Spotify", (genericAppWorkflow.intent as LokaIntent.UiAutomate).appQuery)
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

    @Test
    fun dateTimeQuestionParserHandlesTimeDateAndRelativeOffsets() {
        val timeRes = pipeline.process("time").intent as LokaIntent.DirectAnswer
        assertTrue(timeRes.reply.contains("2:00 PM"))

        val conversationalTime = pipeline.process("What time is it?").intent as LokaIntent.DirectAnswer
        assertTrue(conversationalTime.reply.contains("2:00 PM"))

        val dateRes = pipeline.process("What is today's date?").intent as LokaIntent.DirectAnswer
        assertTrue(dateRes.reply.contains("November 27, 2026"))

        val twoDays = pipeline.process("2 days from now").intent as LokaIntent.DirectAnswer
        assertTrue(twoDays.reply.contains("November 29, 2026"))

        val fourHours = pipeline.process("in 4 hours").intent as LokaIntent.DirectAnswer
        assertTrue(fourHours.reply.contains("6:00 PM"))

        val askedFourHours = pipeline.process("What time will it be in 4 hours?").intent as LokaIntent.DirectAnswer
        assertTrue(askedFourHours.reply.contains("6:00 PM"))

        assertTrue(pipeline.process("I will be back in 4 hours").intent is LokaIntent.Unknown)

        val threeWeeksAgo = pipeline.process("3 weeks ago").intent as LokaIntent.DirectAnswer
        assertTrue(threeWeeksAgo.reply.contains("November 6, 2026"))
    }
}
