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
 * - Online: uses Sarvam AI (`bulbul:v3`) and plays the ephemeral WAV audio.
 * - Offline / fallback: uses Android's built-in [TextToSpeech].
 */
class VoiceResponder(context: Context) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newSingleThreadExecutor()
    private val sarvamTtsClient: SarvamTtsClient? = BuildConfig.SARVAM_API_KEY
        .takeIf { it.isNotBlank() }
        ?.let { SarvamTtsClient(it) }

    private val androidTts = TextToSpeech(appContext, this)
    private var androidTtsReady = false
    private var pendingAndroidSpeech: Pair<String, LanguageMix>? = null
    private var mediaPlayer: MediaPlayer? = null
    private var activeTempAudioFile: File? = null
    private val requestCounter = AtomicLong(0L)

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        androidTtsReady = true
        pendingAndroidSpeech?.let { (text, mix) ->
            pendingAndroidSpeech = null
            speakWithAndroidTts(text, mix)
        }
    }

    fun speak(
        text: String,
        languageMix: LanguageMix = LanguageMix.ENGLISH,
        isOnline: Boolean = true
    ) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        val requestId = requestCounter.incrementAndGet()
        stopPlaybackOnly()

        val client = sarvamTtsClient
        if (isOnline && client != null) {
            networkExecutor.execute {
                try {
                    val wavBytes = client.synthesizeWav(cleaned, languageMix)
                    if (requestCounter.get() != requestId) return@execute
                    val tempFile = File(appContext.cacheDir, "tts-$requestId.wav")
                    tempFile.writeBytes(wavBytes)
                    mainHandler.post {
                        if (requestCounter.get() != requestId) {
                            tempFile.delete()
                            return@post
                        }
                        playWavFile(tempFile, fallbackText = cleaned, fallbackMix = languageMix)
                    }
                } catch (_: Exception) {
                    mainHandler.post {
                        if (requestCounter.get() != requestId) return@post
                        speakWithAndroidTts(cleaned, languageMix)
                    }
                }
            }
            return
        }

        speakWithAndroidTts(cleaned, languageMix)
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

    private fun playWavFile(wavFile: File, fallbackText: String, fallbackMix: LanguageMix) {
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
                    speakWithAndroidTts(fallbackText, fallbackMix)
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = player
        } catch (_: Exception) {
            stopPlaybackOnly()
            speakWithAndroidTts(fallbackText, fallbackMix)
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

    private fun speakWithAndroidTts(text: String, languageMix: LanguageMix) {
        if (!androidTtsReady) {
            pendingAndroidSpeech = text to languageMix
            return
        }
        androidTts.language = pickLocale(text, languageMix)
        androidTts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "loka-${System.currentTimeMillis()}")
    }

    private fun pickLocale(text: String, languageMix: LanguageMix): Locale {
        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        val hasKannada = text.any { it in '\u0C80'..'\u0CFF' }
        val candidates = when {
            hasKannada -> listOf(Locale("kn", "IN"), Locale("en", "IN"), Locale.getDefault())
            hasDevanagari -> listOf(Locale("hi", "IN"), Locale("en", "IN"), Locale.getDefault())
            languageMix == LanguageMix.KANNADA_ENGLISH -> listOf(Locale("en", "IN"), Locale("kn", "IN"), Locale.getDefault())
            languageMix == LanguageMix.HINGLISH -> listOf(Locale("en", "IN"), Locale("hi", "IN"), Locale.getDefault())
            else -> listOf(Locale("en", "IN"), Locale.US, Locale.getDefault())
        }
        return candidates.firstOrNull { locale ->
            androidTts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE
        } ?: Locale.getDefault()
    }
}
