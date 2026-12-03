package org.loka.lite.nlu

import org.loka.lite.accessibility.ScreenSnapshot
import org.loka.lite.accessibility.UiStepPlan
import org.loka.lite.engine.NluUnderstandingClient
import org.loka.lite.engine.ParsedUtterance
import org.loka.lite.news.NewsItem
import org.loka.lite.speech.AssistantLanguage

/**
 * Runtime router that dispatches NLU, UI planning, chat, and news translation to
 * whichever [AiProviderSettings] the user currently selected.
 */
class DynamicAiClientRouter(
    private val settingsProvider: () -> AiProviderSettings,
    private val preferredLanguageCode: () -> String? = { null }
) : NluUnderstandingClient, UiPlannerClient {

    override fun understand(transcript: String, localDateTime: String): ParsedUtterance {
        val settings = settingsProvider()
        if (settings.provider == AiProvider.ON_DEVICE || !settings.hasUsableKey) {
            throw IllegalStateException("No cloud AI provider configured")
        }
        return when (settings.provider) {
            AiProvider.SARVAM -> SarvamNluClient(
                apiKey = settings.apiKey,
                model = settings.effectiveModel,
                preferredLanguageCode = preferredLanguageCode,
                backupApiKey = settings.backupApiKey
            ).understand(transcript, localDateTime)
            AiProvider.GEMINI -> GeminiNluClient(
                apiKey = settings.apiKey,
                model = settings.effectiveModel,
                preferredLanguageCode = preferredLanguageCode
            ).understand(transcript, localDateTime)
            AiProvider.GROQ, AiProvider.OPENROUTER, AiProvider.MISTRAL -> openAiClient(settings)
                .understand(transcript, localDateTime)
            AiProvider.ON_DEVICE -> throw IllegalStateException("On-device mode active")
        }
    }

    override fun chooseNextUiStep(
        goal: String,
        snapshot: ScreenSnapshot,
        actionHistory: List<String>,
        triedNodeIds: Set<Int>
    ): UiStepPlan {
        val settings = settingsProvider()
        if (settings.provider == AiProvider.ON_DEVICE || !settings.hasUsableKey) {
            throw IllegalStateException("No cloud AI provider configured")
        }
        return when (settings.provider) {
            AiProvider.SARVAM -> SarvamNluClient(
                apiKey = settings.apiKey,
                model = settings.effectiveModel,
                preferredLanguageCode = preferredLanguageCode,
                backupApiKey = settings.backupApiKey
            ).chooseNextUiStep(goal, snapshot, actionHistory, triedNodeIds)
            AiProvider.GEMINI -> GeminiNluClient(
                apiKey = settings.apiKey,
                model = settings.effectiveModel,
                preferredLanguageCode = preferredLanguageCode
            ).chooseNextUiStep(goal, snapshot, actionHistory, triedNodeIds)
            AiProvider.GROQ, AiProvider.OPENROUTER, AiProvider.MISTRAL -> openAiClient(settings)
                .chooseNextUiStep(goal, snapshot, actionHistory, triedNodeIds)
            AiProvider.ON_DEVICE -> throw IllegalStateException("On-device mode active")
        }
    }

    fun chat(history: List<Pair<String, String>>, userMessage: String, localDateTime: String): String {
        val settings = settingsProvider()
        if (settings.provider == AiProvider.ON_DEVICE || !settings.hasUsableKey) {
            throw IllegalStateException("Chat requires an internet connection and an AI API key.")
        }
        return when (settings.provider) {
            AiProvider.SARVAM -> SarvamNluClient(
                apiKey = settings.apiKey,
                model = settings.effectiveModel,
                preferredLanguageCode = preferredLanguageCode,
                backupApiKey = settings.backupApiKey
            ).chat(history, userMessage, localDateTime)
            AiProvider.GEMINI -> GeminiNluClient(
                apiKey = settings.apiKey,
                model = settings.effectiveModel,
                preferredLanguageCode = preferredLanguageCode
            ).chat(history, userMessage, localDateTime)
            AiProvider.GROQ, AiProvider.OPENROUTER, AiProvider.MISTRAL -> openAiClient(settings)
                .chat(history, userMessage, localDateTime)
            AiProvider.ON_DEVICE -> throw IllegalStateException("On-device mode active")
        }
    }

    fun translateNewsItems(items: List<NewsItem>, language: AssistantLanguage): List<NewsItem> {
        val settings = settingsProvider()
        if (settings.provider != AiProvider.SARVAM || !settings.hasUsableKey) return items
        return SarvamNluClient(
            apiKey = settings.apiKey,
            model = settings.effectiveModel,
            preferredLanguageCode = preferredLanguageCode,
            backupApiKey = settings.backupApiKey
        ).translateNewsItems(items, language)
    }

    private fun openAiClient(settings: AiProviderSettings): OpenAiCompatibleNluClient {
        val headers = if (settings.provider == AiProvider.OPENROUTER) {
            mapOf("HTTP-Referer" to "https://loka.lite", "X-Title" to "LOKA Lite")
        } else {
            emptyMap()
        }
        return OpenAiCompatibleNluClient(
            endpoint = settings.provider.endpoint,
            apiKey = settings.apiKey,
            model = settings.effectiveModel,
            providerLabel = settings.provider.displayName,
            preferredLanguageCode = preferredLanguageCode,
            extraHeaders = headers
        )
    }
}
