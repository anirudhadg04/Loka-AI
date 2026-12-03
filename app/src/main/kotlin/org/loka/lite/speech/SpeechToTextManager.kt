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
import org.loka.lite.nlu.AiProvider
import org.loka.lite.nlu.AiProviderSettings
import java.io.File
import java.util.concurrent.Executors

/** Push-to-talk transcription using the configured cloud AI STT or Android SpeechRecognizer. */
class SpeechToTextManager(
    private val context: Context,
    private val onPartialTranscript: (String) -> Unit,
    private val onFinalTranscript: (String, String?) -> Unit,
    private val onRecognitionError: (String) -> Unit,
    private val providerSettingsProvider: () -> AiProviderSettings = {
        AiProviderSettings(
            provider = if (SarvamKeyStore.getApiKey(context).isNotBlank()) AiProvider.SARVAM else AiProvider.ON_DEVICE,
            apiKey = SarvamKeyStore.getApiKey(context),
            backupApiKey = SarvamKeyStore.getBackupApiKey(context)
        )
    }
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newSingleThreadExecutor()
    private val wavRecorder = WavAudioRecorder(context.cacheDir)

    private var awaitingResult = false
    private var activeRecording = false
    private var activeCloudSession = false
    private var activePreferredLanguageCode: String? = null
    private var recognizer: SpeechRecognizer? = null

    private fun shouldUseCloudStt(isOnline: Boolean, settings: AiProviderSettings): Boolean =
        isOnline && settings.provider.supportsCloudStt && settings.hasUsableKey

    private fun transcribeWithProvider(
        settings: AiProviderSettings,
        wavFile: File,
        languageCode: String?
    ): SarvamSttResult = when (settings.provider) {
        AiProvider.GEMINI -> GeminiSpeechClient(settings.apiKey).transcribe(wavFile, languageCode)
        AiProvider.GROQ -> GroqWhisperClient(settings.apiKey).transcribe(wavFile, languageCode)
        AiProvider.SARVAM -> SarvamSpeechClient(settings.apiKey, settings.backupApiKey).transcribe(wavFile, languageCode)
        AiProvider.OPENROUTER, AiProvider.MISTRAL, AiProvider.ON_DEVICE ->
            throw IllegalStateException("${settings.provider.displayName} does not support cloud STT.")
    }

    fun isAvailable(): Boolean {
        val settings = providerSettingsProvider()
        return (settings.provider.supportsCloudStt && settings.hasUsableKey) ||
            SpeechRecognizer.isRecognitionAvailable(context)
    }

    fun describeAvailability(): String {
        val settings = providerSettingsProvider()
        return if (settings.provider.supportsCloudStt && settings.hasUsableKey) {
            "${settings.provider.displayName} · Android fallback"
        } else if (SpeechRecognizer.isRecognitionAvailable(context)) {
            "Android speech recognizer (${settings.provider.displayName})"
        } else {
            "Speech recognition is unavailable on this device"
        }
    }

    fun startListening(isOnline: Boolean, preferredLanguageCode: String? = null) {
        if (awaitingResult) return
        activePreferredLanguageCode = preferredLanguageCode

        val settings = providerSettingsProvider()
        if (!shouldUseCloudStt(isOnline, settings)) {
            startAndroidRecognizer(preferOffline = !isOnline, preferredLanguageCode = preferredLanguageCode)
            return
        }

        if (!wavRecorder.start()) {
            onRecognitionError("Could not start microphone recording. Please try again.")
            return
        }

        activeRecording = true
        activeCloudSession = true
        awaitingResult = true
        onPartialTranscript("Listening for ${settings.provider.displayName}…")
    }

    fun stopListening() {
        if (!awaitingResult) return

        if (!activeCloudSession) {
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
        activeCloudSession = false
        val wavFile = wavRecorder.stopAndWriteWav()
        if (wavFile == null) {
            awaitingResult = false
            onRecognitionError("Audio was too short. Speak a full command and try again.")
            return
        }

        val settings = providerSettingsProvider()
        if (!settings.provider.supportsCloudStt || !settings.hasUsableKey) {
            awaitingResult = false
            wavFile.delete()
            onRecognitionError("AI API key is not set. Tap AI Key at the top or use Android Speech.")
            return
        }

        onPartialTranscript("Transcribing with ${settings.provider.displayName}…")
        val requestLanguageCode = activePreferredLanguageCode
        try {
            networkExecutor.execute {
                try {
                    val result = transcribeWithProvider(settings, wavFile, requestLanguageCode)
                    mainHandler.post {
                        if (!awaitingResult) return@post
                        awaitingResult = false
                        if (result.transcript.isBlank()) {
                            onRecognitionError("No speech detected. Tap to try again.")
                        } else {
                            onFinalTranscript(result.transcript, result.languageCode)
                        }
                    }
                } catch (e: Exception) {
                    mainHandler.post {
                        if (!awaitingResult) return@post
                        awaitingResult = false
                        onRecognitionError(e.message ?: "Transcription failed. Please try again.")
                    }
                }
            }
        } catch (_: Exception) {
            awaitingResult = false
            wavFile.delete()
            onRecognitionError("Could not reach ${settings.provider.displayName}. Please try again.")
        }
    }

    fun destroy() {
        awaitingResult = false
        activeRecording = false
        activeCloudSession = false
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
            activeCloudSession = false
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
