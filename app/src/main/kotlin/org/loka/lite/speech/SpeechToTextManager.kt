package org.loka.lite.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.loka.lite.BuildConfig
import java.util.concurrent.Executors

/** Push-to-talk transcription using Sarvam AI Saaras v4 as the only speech recognizer. */
class SpeechToTextManager(
    context: Context,
    private val onPartialTranscript: (String) -> Unit,
    private val onFinalTranscript: (String, String?) -> Unit,
    private val onRecognitionError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newSingleThreadExecutor()
    private val wavRecorder = WavAudioRecorder(context.cacheDir)
    private val sarvamClient = BuildConfig.SARVAM_API_KEY
        .takeIf(String::isNotBlank)
        ?.let(::SarvamSpeechClient)

    private var awaitingResult = false
    private var activeRecording = false

    fun isAvailable(): Boolean = sarvamClient != null

    fun describeAvailability(): String = if (isAvailable()) {
        "Sarvam AI Saaras v4 · online only"
    } else {
        "Sarvam AI API key is not configured"
    }

    fun startListening(isOnline: Boolean) {
        if (awaitingResult) return

        val client = sarvamClient
        if (client == null) {
            onRecognitionError("Sarvam AI is not configured. Add SARVAM_API_KEY and rebuild the app.")
            return
        }
        if (!isOnline) {
            onRecognitionError("Sarvam AI needs an internet connection. Reconnect and try again.")
            return
        }
        if (!wavRecorder.start()) {
            onRecognitionError("Could not start microphone recording. Please try again.")
            return
        }

        activeRecording = true
        awaitingResult = true
        onPartialTranscript("Listening for Sarvam AI…")
    }

    fun stopListening() {
        if (!awaitingResult || !activeRecording) return

        activeRecording = false
        val wavFile = wavRecorder.stopAndWriteWav()
        if (wavFile == null) {
            awaitingResult = false
            onRecognitionError("Audio was too short. Speak a full command and try again.")
            return
        }

        val client = sarvamClient
        if (client == null) {
            awaitingResult = false
            wavFile.delete()
            onRecognitionError("Sarvam AI is not configured. Add SARVAM_API_KEY and rebuild the app.")
            return
        }

        onPartialTranscript("Transcribing with Sarvam AI…")
        try {
            networkExecutor.execute {
                try {
                    val result = client.transcribe(wavFile)
                    mainHandler.post {
                        if (!awaitingResult) return@post
                        awaitingResult = false
                        if (result.transcript.isBlank()) {
                            onRecognitionError("Sarvam AI did not detect speech. Tap to try again.")
                        } else {
                            onFinalTranscript(result.transcript, result.languageCode)
                        }
                    }
                } catch (e: Exception) {
                    mainHandler.post {
                        if (!awaitingResult) return@post
                        awaitingResult = false
                        onRecognitionError(e.message ?: "Sarvam AI transcription failed. Please try again.")
                    }
                }
            }
        } catch (_: Exception) {
            awaitingResult = false
            wavFile.delete()
            onRecognitionError("Sarvam AI could not be reached. Please try again.")
        }
    }

    fun destroy() {
        awaitingResult = false
        activeRecording = false
        wavRecorder.cancel()
        networkExecutor.shutdownNow()
    }
}
