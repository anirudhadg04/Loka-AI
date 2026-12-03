package org.loka.lite.nlu

import android.content.SharedPreferences

/**
 * Supported AI providers for NLU, UI planning, chat, and optional cloud STT.
 * Users can supply their own API key at runtime without rebuilding the app.
 */
enum class AiProvider(
    val displayName: String,
    val defaultModel: String,
    val endpoint: String,
    val supportsCloudStt: Boolean,
    val description: String
) {
    GEMINI(
        displayName = "Google Gemini (Free)",
        defaultModel = "gemini-2.5-flash",
        endpoint = "https://generativelanguage.googleapis.com/v1beta/models",
        supportsCloudStt = true,
        description = "Free tier (no card) · Voice STT + NLU + Multi-step UI Planner"
    ),
    GROQ(
        displayName = "Groq (Free)",
        defaultModel = "llama-3.3-70b-versatile",
        endpoint = "https://api.groq.com/openai/v1/chat/completions",
        supportsCloudStt = true,
        description = "Free tier (no card) · Whisper STT + Ultra-fast UI Planner"
    ),
    OPENROUTER(
        displayName = "OpenRouter (:free)",
        defaultModel = "meta-llama/llama-3.3-70b-instruct:free",
        endpoint = "https://openrouter.ai/api/v1/chat/completions",
        supportsCloudStt = false,
        description = "Free :free models · Uses Android Voice STT + TTS"
    ),
    MISTRAL(
        displayName = "Mistral AI (Free)",
        defaultModel = "mistral-small-latest",
        endpoint = "https://api.mistral.ai/v1/chat/completions",
        supportsCloudStt = false,
        description = "Free experiment tier · Uses Android Voice STT + TTS"
    ),
    SARVAM(
        displayName = "Sarvam AI",
        defaultModel = "sarvam-105b-conversations",
        endpoint = "https://api.sarvam.ai/v1/chat/completions",
        supportsCloudStt = true,
        description = "Indic codemix STT + NLU + Bulbul TTS"
    ),
    ON_DEVICE(
        displayName = "On-Device Only",
        defaultModel = "",
        endpoint = "",
        supportsCloudStt = false,
        description = "100% local Android STT/TTS + offline parser (no API key)"
    );

    companion object {
        fun fromStored(raw: String?): AiProvider? = entries.firstOrNull {
            it.name.equals(raw?.trim(), ignoreCase = true)
        }
    }
}

data class AiProviderSettings(
    val provider: AiProvider,
    val apiKey: String,
    val model: String = provider.defaultModel,
    val backupApiKey: String = ""
) {
    val effectiveModel: String
        get() = model.trim().ifEmpty { provider.defaultModel }

    val hasUsableKey: Boolean
        get() = provider == AiProvider.ON_DEVICE || apiKey.isNotBlank() || backupApiKey.isNotBlank()
}

object AiProviderPreferences {
    private const val KEY_PROVIDER = "ai_provider"
    private const val KEY_API_KEY_PREFIX = "ai_api_key_"
    private const val KEY_MODEL_PREFIX = "ai_model_"

    fun load(
        prefs: SharedPreferences,
        buildSarvamKey: String,
        buildSarvamBackupKey: String
    ): AiProviderSettings {
        val storedProvider = AiProvider.fromStored(prefs.getString(KEY_PROVIDER, null))
        val provider = storedProvider ?: if (buildSarvamKey.isNotBlank()) AiProvider.SARVAM else AiProvider.ON_DEVICE
        val savedKey = prefs.getString("$KEY_API_KEY_PREFIX${provider.name}", null)?.trim().orEmpty()
        val effectiveKey = when {
            savedKey.isNotEmpty() -> savedKey
            provider == AiProvider.SARVAM -> buildSarvamKey.trim()
            else -> ""
        }
        val backup = if (provider == AiProvider.SARVAM && savedKey.isEmpty()) buildSarvamBackupKey.trim() else ""
        val savedModel = prefs.getString("$KEY_MODEL_PREFIX${provider.name}", null)?.trim().orEmpty()
        return AiProviderSettings(
            provider = provider,
            apiKey = effectiveKey,
            model = savedModel.ifEmpty { provider.defaultModel },
            backupApiKey = backup
        )
    }

    fun loadKeyForProvider(prefs: SharedPreferences, provider: AiProvider, buildSarvamKey: String): String {
        val saved = prefs.getString("$KEY_API_KEY_PREFIX${provider.name}", null)?.trim().orEmpty()
        return if (saved.isNotEmpty()) saved else if (provider == AiProvider.SARVAM) buildSarvamKey.trim() else ""
    }

    fun loadModelForProvider(prefs: SharedPreferences, provider: AiProvider): String =
        prefs.getString("$KEY_MODEL_PREFIX${provider.name}", null)?.trim().orEmpty().ifEmpty { provider.defaultModel }

    fun save(prefs: SharedPreferences, provider: AiProvider, apiKey: String, model: String) {
        prefs.edit()
            .putString(KEY_PROVIDER, provider.name)
            .putString("$KEY_API_KEY_PREFIX${provider.name}", apiKey.trim())
            .putString("$KEY_MODEL_PREFIX${provider.name}", model.trim().ifEmpty { provider.defaultModel })
            .apply()
    }

    fun clearKey(prefs: SharedPreferences, provider: AiProvider) {
        prefs.edit()
            .remove("$KEY_API_KEY_PREFIX${provider.name}")
            .apply()
    }
}
