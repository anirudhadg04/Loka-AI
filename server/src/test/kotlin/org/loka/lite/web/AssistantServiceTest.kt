package org.loka.lite.web

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.loka.lite.news.NewsFetchResult
import org.loka.lite.news.NewsItem
import org.loka.lite.speech.AssistantLanguage
import java.io.File
import java.nio.file.Files
import java.time.ZoneId

class AssistantServiceTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private lateinit var dataDir: File
    private lateinit var store: DeviceStore
    private var newsCalls = 0
    private lateinit var service: AssistantService

    @Before
    fun setUp() {
        dataDir = Files.createTempDirectory("loka-web-test").toFile()
        store = DeviceStore(File(dataDir, "device.json"))
        val config = ServerConfig.fromEnvironment(mapOf("DATA_DIR" to dataDir.path, "SARVAM_API_KEY" to "your_sarvam_api_key_here"))
        service = AssistantService(
            config,
            store,
            newsGateway = { query, _ ->
                newsCalls++
                NewsFetchResult.Success(query, "https://news.google.com/rss/search?q=$query", listOf(NewsItem("Metro line opens", "Commuters cheer", "City Times")))
            }
        )
    }

    private fun command(text: String, extra: (CommandRequest) -> CommandRequest = { it }): JSONObject =
        service.handleCommand(extra(CommandRequest(text, AssistantLanguage.ENGLISH, zone)))

    @Test
    fun placeholderKeyIsTreatedAsMissing() {
        val config = ServerConfig.fromEnvironment(mapOf("SARVAM_API_KEY" to "your_sarvam_api_key_here"))
        assertFalse(config.sarvamConfigured)
        assertEquals("0.0.0.0", config.host)
        assertEquals(3000, config.port)
    }

    @Test
    fun savesNotesWithTheOnDeviceEngineAndNoApiKey() {
        val result = command("Remember buy milk and bread")
        assertEquals("on-device", result.getString("engine"))
        assertEquals("SaveNote", result.getJSONArray("intents").getJSONObject(0).getString("type"))
        assertEquals(1, store.notes().size)
        assertTrue(store.notes().first().content.contains("milk", ignoreCase = true))
    }

    @Test
    fun compoundCommandCreatesNoteAndReminder() {
        val result = command("Remember buy milk and remind me at 7 to call Mom")
        assertEquals(2, result.getJSONArray("actions").length())
        assertEquals(1, store.notes().size)
        assertEquals(1, store.reminders().size)
    }

    @Test
    fun deleteAsksForConfirmationThenDeletes() {
        store.addNote("buy milk")
        store.addNote("pay rent")
        val ask = command("Delete the note about milk")
        val pending = pendingDeleteFromJson(ask.optJSONObject("pendingDelete"))
        assertNotNull(pending)
        assertEquals(2, store.notes().size)

        val confirmed = command("yes") { it.copy(pendingDelete = pending) }
        assertNull(confirmed.optJSONObject("pendingDelete"))
        assertEquals(listOf("pay rent"), store.notes().map { it.content })
    }

    @Test
    fun cancellingADeleteKeepsEverything() {
        store.addNote("buy milk")
        val pending = pendingDeleteFromJson(command("Delete all notes").optJSONObject("pendingDelete"))
        command("no") { it.copy(pendingDelete = pending) }
        assertEquals(1, store.notes().size)
    }

    @Test
    fun emergencyGoesThroughTheLocalSafetyGateWithMapsLink() {
        val result = command("I have chest pain")
        val safety = result.getJSONObject("safety")
        assertEquals("EMERGENCY", safety.getString("level"))
        assertTrue(safety.getString("mapsUrl").startsWith("https://www.google.com/maps/search/"))
        assertTrue(store.notes().isEmpty())
    }

    @Test
    fun newsUsesTheGatewayAndSummarisesHeadlines() {
        val result = command("What's happening in Bengaluru today?")
        assertEquals(1, newsCalls)
        assertEquals("Metro line opens", result.getJSONObject("news").getJSONArray("items").getJSONObject(0).getString("title"))
        assertTrue(result.getString("reply").contains("Metro line opens"))
    }

    @Test
    fun snakeGameOpensOfflineWithoutTheLanguageModel() {
        for (phrase in listOf("I want to play", "play snake", "Open the snake game!")) {
            val result = command(phrase)
            assertEquals(phrase, "OpenSnakeGame", result.getJSONArray("intents").getJSONObject(0).getString("type"))
        }
        val other = command("Open YouTube and play music").getJSONArray("intents").getJSONObject(0).getString("type")
        assertTrue("'play' inside another request must not open Snake", other != "OpenSnakeGame")
    }

    @Test
    fun chatWithoutKeyExplainsHowToEnableIt() {
        val result = service.handleChat(ChatRequest("Tell me a joke", emptyList(), AssistantLanguage.ENGLISH, zone))
        assertTrue(result.getBoolean("apiKeyMissing"))
        assertEquals(AssistantService.API_KEY_MISSING, result.getString("reply"))
    }

    @Test
    fun englishKeyMessageMatchesTheRequiredWording() {
        assertEquals("API key not configured. Please add your key to enable this feature.", AssistantService.API_KEY_MISSING)
    }

    @Test
    fun openEndedQuestionWithoutKeySaysTheKeyIsNotSet() {
        val result = command("Who invented the telescope?")
        assertEquals(AssistantService.API_KEY_MISSING, result.getString("reply"))
    }

    @Test
    fun localActionsDoNotShowTheKeyMessage() {
        assertFalse(command("Remember buy eggs").getString("reply").contains("API key"))
        assertFalse(command("What time is it?").getString("reply").contains("API key"))
    }

    @Test
    fun nonEnglishNewsWithoutKeyExplainsMissingTranslationKey() {
        val result = service.handleCommand(CommandRequest("Bengaluru news", AssistantLanguage.HINDI, zone))
        val hindiKeyMessage = org.loka.lite.speech.AssistantReplyStrings.forLanguage(AssistantLanguage.HINDI).apiKeyMissing
        assertEquals(hindiKeyMessage, result.getJSONObject("news").getString("note"))
        assertTrue(result.getString("reply").endsWith(hindiKeyMessage))
    }

    @Test
    fun englishNewsWithoutKeyHasNoTranslationNotice() {
        val result = command("What's happening in Bengaluru today?")
        assertFalse(result.getJSONObject("news").has("note"))
    }

    @Test
    fun chatKeyMessageIsLocalized() {
        val result = service.handleChat(ChatRequest("नमस्ते", emptyList(), AssistantLanguage.TAMIL, zone))
        assertEquals(org.loka.lite.speech.AssistantReplyStrings.forLanguage(AssistantLanguage.TAMIL).apiKeyMissing, result.getString("reply"))
    }

    @Test
    fun voiceWithoutKeySaysTheKeyIsNotSet() {
        val result = service.transcribe(ByteArray(64), AssistantLanguage.KANNADA)
        assertTrue(result.getBoolean("apiKeyMissing"))
        assertEquals(org.loka.lite.speech.AssistantReplyStrings.forLanguage(AssistantLanguage.KANNADA).apiKeyMissing, result.getString("error"))
    }

    @Test
    fun voiceWithKeyUsesSarvamTranscriber() {
        var sentLanguage: String? = null
        val keyed = AssistantService(
            ServerConfig.fromEnvironment(mapOf("DATA_DIR" to dataDir.path, "SARVAM_API_KEY" to "test-key-123")),
            store,
            speechTranscriber = { file, code ->
                sentLanguage = code
                assertTrue(file.exists())
                org.loka.lite.speech.SarvamSttResult("remember buy milk", code)
            }
        )
        assertEquals("remember buy milk", keyed.transcribe(ByteArray(64), AssistantLanguage.HINDI).getString("transcript"))
        assertEquals("hi-IN", sentLanguage)
    }

    @Test
    fun uiCopyComesFromTheAppStrings() {
        val copy = service.uiCopy(AssistantLanguage.HINDI).getJSONObject("ui")
        assertEquals(org.loka.lite.speech.UiStrings.forLanguage(AssistantLanguage.HINDI).greeting, copy.getString("greeting"))
    }

    @Test
    fun storePersistsAcrossRestarts() {
        store.addReminder("Call Mom", 1_800_000_000_000)
        val reopened = DeviceStore(File(dataDir, "device.json"))
        assertEquals("Call Mom", reopened.reminders().single().title)
    }
}
