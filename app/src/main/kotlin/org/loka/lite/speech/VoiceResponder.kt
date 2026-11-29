package org.loka.lite.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import org.loka.lite.engine.LanguageMix
import java.util.Locale

/**
 * Speaks LOKA's responses aloud using Android's built-in [TextToSpeech]
 * with automatic locale selection for English, Hinglish, Kannada-English,
 * and detected STT languages.
 */
class VoiceResponder(context: Context) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val androidTts = TextToSpeech(appContext, this)
    private var androidTtsReady = false
    private var pendingAndroidSpeech: Triple<String, LanguageMix, String?>? = null

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        androidTtsReady = true
        pendingAndroidSpeech?.let { (text, mix, languageCode) ->
            pendingAndroidSpeech = null
            speakWithAndroidTts(text, mix, languageCode)
        }
    }

    fun speak(
        text: String,
        languageMix: LanguageMix = LanguageMix.ENGLISH,
        isOnline: Boolean = true,
        sttLanguageCode: String? = null
    ) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        speakWithAndroidTts(cleaned, languageMix, sttLanguageCode)
    }

    fun stop() {
        pendingAndroidSpeech = null
        if (androidTtsReady) {
            androidTts.stop()
        }
    }

    fun destroy() {
        pendingAndroidSpeech = null
        if (androidTtsReady) {
            androidTts.stop()
        }
        androidTtsReady = false
        androidTts.shutdown()
    }

    private fun speakWithAndroidTts(text: String, languageMix: LanguageMix, sttLanguageCode: String? = null) {
        if (!androidTtsReady) {
            pendingAndroidSpeech = Triple(text, languageMix, sttLanguageCode)
            return
        }
        androidTts.language = pickLocale(text, languageMix, sttLanguageCode)
        androidTts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "loka-${System.currentTimeMillis()}")
    }

    private fun pickLocale(text: String, languageMix: LanguageMix, sttLanguageCode: String? = null): Locale {
        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        val hasKannada = text.any { it in '\u0C80'..'\u0CFF' }
        val preferredLocale = sttLanguageCode?.takeIf { it.isNotBlank() }?.let { Locale.forLanguageTag(it) }
        val baseCandidates = when {
            hasKannada -> listOf(Locale("kn", "IN"), Locale("en", "IN"), Locale.getDefault())
            hasDevanagari -> listOf(Locale("hi", "IN"), Locale("en", "IN"), Locale.getDefault())
            languageMix == LanguageMix.KANNADA_ENGLISH -> listOf(Locale("en", "IN"), Locale("kn", "IN"), Locale.getDefault())
            languageMix == LanguageMix.HINGLISH -> listOf(Locale("en", "IN"), Locale("hi", "IN"), Locale.getDefault())
            else -> listOf(Locale("en", "IN"), Locale.US, Locale.getDefault())
        }
        val candidates = if (preferredLocale != null) listOf(preferredLocale) + baseCandidates else baseCandidates
        return candidates.firstOrNull { locale ->
            androidTts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE
        } ?: Locale.getDefault()
    }
}
