package org.loka.lite.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import org.loka.lite.SarvamKeyStore
import java.util.concurrent.Executors

/** Push-to-talk transcription using Loka AI Saaras v4 as the only speech recognizer. */
class SpeechToTextManager(
    private val context: Context,
    private val onPartialTranscript: (String) -> Unit,
    private val onFinalTranscript: (String, String?) -> Unit,
    private val onRecognitionError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newSingleThreadExecutor()
    private val wavRecorder = WavAudioRecorder(context.cacheDir)
    private var cachedKeyPair: Pair<String, String>? = null
    private var cachedSarvamClient: SarvamSpeechClient? = null

    private fun currentSarvamClient(): SarvamSpeechClient? {
        val key = SarvamKeyStore.getApiKey(context)
        if (key.isBlank()) {
            cachedKeyPair = null
            cachedSarvamClient = null
            return null
        }
        val backup = SarvamKeyStore.getBackupApiKey(context)
        val pair = key to backup
        if (pair != cachedKeyPair) {
            cachedKeyPair = pair
            cachedSarvamClient = SarvamSpeechClient(key, backup)
        }
        return cachedSarvamClient
    }

    private var awaitingResult = false
    private var activeRecording = false
    private var activeSarvamSession = false
    private var activePreferredLanguageCode: String? = null
    private var recognizer: SpeechRecognizer? = null

    fun isAvailable(): Boolean = currentSarvamClient() != null || SpeechRecognizer.isRecognitionAvailable(context)

    fun describeAvailability(): String = if (isAvailable()) {
        if (currentSarvamClient() != null) "Loka AI Saaras v4 · Android offline fallback"
        else "Sarvam API key missing · Android offline fallback"
    } else {
        "Speech recognition is unavailable on this device"
    }

    fun startListening(isOnline: Boolean, preferredLanguageCode: String? = null) {
        if (awaitingResult) return
        activePreferredLanguageCode = preferredLanguageCode

        if (!isOnline) {
            startAndroidRecognizer(preferOffline = true, preferredLanguageCode = preferredLanguageCode)
            return
        }

        val client = currentSarvamClient()
        if (client == null) {
            onRecognitionError("Sarvam API key is not set. Tap API Key at the top to add your key.")
            return
        }
        if (!isOnline) {
            onRecognitionError("Loka AI needs an internet connection. Reconnect and try again.")
            return
        }
        if (!wavRecorder.start()) {
            onRecognitionError("Could not start microphone recording. Please try again.")
            return
        }

        activeRecording = true
        activeSarvamSession = true
        awaitingResult = true
        onPartialTranscript("Listening for Loka AI…")
    }

    fun stopListening() {
        if (!awaitingResult) return

        if (!activeSarvamSession) {
            try {
                recognizer?.stopListening()
            } catch (_: Exception) {
                awaitingResult = false
                onRecognitionError("Could not finish listening. Please try again.")
            }
            return
        }
        if (!activeRecording) return

        activeRecording = false
        activeSarvamSession = false
        val wavFile = wavRecorder.stopAndWriteWav()
        if (wavFile == null) {
            awaitingResult = false
            onRecognitionError("Audio was too short. Speak a full command and try again.")
            return
        }

        val client = currentSarvamClient()
        if (client == null) {
            awaitingResult = false
            wavFile.delete()
            onRecognitionError("Sarvam API key is not set. Tap API Key at the top to add your key.")
            return
        }

        onPartialTranscript("Transcribing with Loka AI…")
        val requestLanguageCode = activePreferredLanguageCode
        try {
            networkExecutor.execute {
                try {
                    val result = client.transcribe(wavFile, requestLanguageCode)
                    mainHandler.post {
                        if (!awaitingResult) return@post
                        awaitingResult = false
                        if (result.transcript.isBlank()) {
                            onRecognitionError("Loka AI did not detect speech. Tap to try again.")
                        } else {
                            onFinalTranscript(result.transcript, result.languageCode)
                        }
                    }
                } catch (e: Exception) {
                    mainHandler.post {
                        if (!awaitingResult) return@post
                        awaitingResult = false
                        onRecognitionError(e.message ?: "Loka AI transcription failed. Please try again.")
                    }
                }
            }
        } catch (_: Exception) {
            awaitingResult = false
            wavFile.delete()
            onRecognitionError("Loka AI could not be reached. Please try again.")
        }
    }

    fun destroy() {
        awaitingResult = false
        activeRecording = false
        activeSarvamSession = false
        wavRecorder.cancel()
        networkExecutor.shutdownNow()
        try {
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    private fun startAndroidRecognizer(preferOffline: Boolean, preferredLanguageCode: String? = null) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onRecognitionError("Offline speech recognition is not available on this device.")
            return
        }

        try {
            if (recognizer == null) {
                recognizer = if (
                    preferOffline && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
                ) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(context)
                }.apply { setRecognitionListener(listener) }
            }

            awaitingResult = true
            activeRecording = false
            activeSarvamSession = false
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                val languageCode = AssistantLanguage.fromCode(preferredLanguageCode)?.code ?: "en-IN"
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageCode)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    putStringArrayListExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                        preferredLanguageCode?.let { arrayListOf(languageCode) }
                            ?: ArrayList(AssistantLanguage.values().map { it.code })
                    )
                }
            }
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            awaitingResult = false
            onRecognitionError("Could not start offline speech recognition. Please try again.")
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            if (!awaitingResult) return
            val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim()
            if (!partial.isNullOrEmpty()) onPartialTranscript(partial)
        }

        override fun onResults(results: Bundle?) {
            if (!awaitingResult) return
            awaitingResult = false
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
                .orEmpty()
            val detectedLanguage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                results?.getString(SpeechRecognizer.DETECTED_LANGUAGE)
            } else null
            val transcript = matches.firstOrNull()
            if (transcript.isNullOrBlank()) {
                onRecognitionError("I didn't catch anything. Tap to talk and try again.")
            } else {
                onFinalTranscript(transcript, detectedLanguage)
            }
        }

        override fun onError(error: Int) {
            if (!awaitingResult) return
            awaitingResult = false
            onRecognitionError(when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed to listen."
                SpeechRecognizer.ERROR_NO_MATCH -> "I couldn't hear a clear command. Tap to try again."
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard. Tap to talk when you're ready."
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                    "Offline speech recognition for this language is unavailable. Install its Android speech pack or reconnect."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    "Offline speech recognition failed. Reconnect and use Loka AI, or try again."
                else -> "Speech recognition failed (code $error). Please try again."
            })
        }
    }
}
