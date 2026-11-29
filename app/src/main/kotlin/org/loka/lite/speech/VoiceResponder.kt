package org.loka.lite.speech

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import org.loka.lite.BuildConfig
import org.loka.lite.engine.LanguageMix
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Speaks LOKA's responses aloud:
 * - Online: uses Loka AI (`bulbul:v3`) and plays the ephemeral WAV audio.
 * - Offline / fallback: uses Android's built-in [TextToSpeech].
 */
class VoiceResponder(context: Context) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newSingleThreadExecutor()
    private val sarvamTtsClient: SarvamTtsClient? = BuildConfig.SARVAM_API_KEY
        .takeIf { it.isNotBlank() }
        ?.let { SarvamTtsClient(it, BuildConfig.SARVAM_BACKUP_API_KEY) }

    private val androidTts = TextToSpeech(appContext, this)
    private var androidTtsReady = false
    private var pendingAndroidSpeech: Triple<String, LanguageMix, String?>? = null
    private var mediaPlayer: MediaPlayer? = null
    private var activeTempAudioFile: File? = null
    private val requestCounter = AtomicLong(0L)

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
        val requestId = requestCounter.incrementAndGet()
        stopPlaybackOnly()

        val client = sarvamTtsClient
        if (isOnline && client != null) {
            networkExecutor.execute {
                try {
                    val wavBytes = client.synthesizeWav(cleaned, languageMix, sttLanguageCode)
                    if (requestCounter.get() != requestId) return@execute
                    val tempFile = File(appContext.cacheDir, "tts-$requestId.wav")
                    tempFile.writeBytes(wavBytes)
                    mainHandler.post {
                        if (requestCounter.get() != requestId) {
                            tempFile.delete()
                            return@post
                        }
                        playWavFile(tempFile, fallbackText = cleaned, fallbackMix = languageMix, sttLanguageCode = sttLanguageCode)
                    }
                } catch (_: Exception) {
                    mainHandler.post {
                        if (requestCounter.get() != requestId) return@post
                        speakWithAndroidTts(cleaned, languageMix, sttLanguageCode)
                    }
                }
            }
            return
        }

        speakWithAndroidTts(cleaned, languageMix, sttLanguageCode)
    }

    fun stop() {
        requestCounter.incrementAndGet()
        pendingAndroidSpeech = null
        stopPlaybackOnly()
    }

    fun destroy() {
        requestCounter.incrementAndGet()
        pendingAndroidSpeech = null
        stopPlaybackOnly()
        networkExecutor.shutdownNow()
        androidTtsReady = false
        androidTts.shutdown()
    }

    private fun playWavFile(wavFile: File, fallbackText: String, fallbackMix: LanguageMix, sttLanguageCode: String?) {
        stopPlaybackOnly()
        activeTempAudioFile = wavFile
        try {
            val player = MediaPlayer().apply {
                setDataSource(wavFile.absolutePath)
                setOnCompletionListener {
                    stopPlaybackOnly()
                }
                setOnErrorListener { _, _, _ ->
                    stopPlaybackOnly()
                    speakWithAndroidTts(fallbackText, fallbackMix, sttLanguageCode)
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = player
        } catch (_: Exception) {
            stopPlaybackOnly()
            speakWithAndroidTts(fallbackText, fallbackMix, sttLanguageCode)
        }
    }

    private fun stopPlaybackOnly() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        activeTempAudioFile?.delete()
        activeTempAudioFile = null
        if (androidTtsReady) {
            androidTts.stop()
        }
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
