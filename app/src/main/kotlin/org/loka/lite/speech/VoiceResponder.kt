package org.loka.lite.speech

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.loka.lite.SarvamKeyStore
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
    private var cachedTtsKeyPair: Pair<String, String>? = null
    private var cachedSarvamTtsClient: SarvamTtsClient? = null
    private val sarvamTtsClient: SarvamTtsClient?
        get() {
            val key = SarvamKeyStore.getApiKey(appContext)
            if (key.isBlank()) {
                cachedTtsKeyPair = null
                cachedSarvamTtsClient = null
                return null
            }
            val backup = SarvamKeyStore.getBackupApiKey(appContext)
            val pair = key to backup
            if (pair != cachedTtsKeyPair) {
                cachedTtsKeyPair = pair
                cachedSarvamTtsClient = SarvamTtsClient(key, backup)
            }
            return cachedSarvamTtsClient
        }

    private val androidTts = TextToSpeech(appContext, this)
    private var androidTtsReady = false
    private var pendingAndroidSpeech: Triple<String, LanguageMix, String?>? = null
    private var mediaPlayer: MediaPlayer? = null
    private var activeTempAudioFile: File? = null
    @Volatile private var activeTtsUtteranceId: String? = null
    private var playbackActive = false
    @Volatile var onPlaybackStateChanged: ((Boolean) -> Unit)? = null
    private val requestCounter = AtomicLong(0L)

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            setPlaybackActive(false)
            return
        }
        androidTtsReady = true
        androidTts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {
                if (utteranceId == activeTtsUtteranceId) setPlaybackActive(true)
            }

            override fun onDone(utteranceId: String) {
                if (utteranceId == activeTtsUtteranceId) {
                    activeTtsUtteranceId = null
                    setPlaybackActive(false)
                }
            }

            override fun onError(utteranceId: String) {
                if (utteranceId == activeTtsUtteranceId) {
                    activeTtsUtteranceId = null
                    setPlaybackActive(false)
                }
            }

            override fun onStop(utteranceId: String, interrupted: Boolean) {
                if (utteranceId == activeTtsUtteranceId) {
                    activeTtsUtteranceId = null
                    setPlaybackActive(false)
                }
            }
        })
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
        stopPlaybackOnly(notifyPlaybackStopped = false)
        setPlaybackActive(true)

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
        stopPlaybackOnly(notifyPlaybackStopped = false)
        activeTempAudioFile = wavFile
        try {
            val player = MediaPlayer().apply {
                setDataSource(wavFile.absolutePath)
                setOnCompletionListener {
                    stopPlaybackOnly()
                }
                setOnErrorListener { _, _, _ ->
                    stopPlaybackOnly(notifyPlaybackStopped = false)
                    speakWithAndroidTts(fallbackText, fallbackMix, sttLanguageCode)
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = player
        } catch (_: Exception) {
            stopPlaybackOnly(notifyPlaybackStopped = false)
            speakWithAndroidTts(fallbackText, fallbackMix, sttLanguageCode)
        }
    }

    private fun stopPlaybackOnly(notifyPlaybackStopped: Boolean = true) {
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
        activeTtsUtteranceId = null
        if (androidTtsReady) {
            androidTts.stop()
        }
        if (notifyPlaybackStopped) setPlaybackActive(false)
    }

    private fun speakWithAndroidTts(text: String, languageMix: LanguageMix, sttLanguageCode: String? = null) {
        if (!androidTtsReady) {
            pendingAndroidSpeech = Triple(text, languageMix, sttLanguageCode)
            return
        }
        androidTts.language = pickLocale(text, languageMix, sttLanguageCode)
        val utteranceId = "loka-${requestCounter.get()}-${System.currentTimeMillis()}"
        activeTtsUtteranceId = utteranceId
        if (androidTts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId) == TextToSpeech.ERROR) {
            activeTtsUtteranceId = null
            setPlaybackActive(false)
        }
    }

    private fun setPlaybackActive(active: Boolean) {
        mainHandler.post {
            if (playbackActive == active) return@post
            playbackActive = active
            onPlaybackStateChanged?.invoke(active)
        }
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
