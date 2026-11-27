package org.loka.lite

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.loka.lite.engine.LokaIntent
import org.loka.lite.engine.LokaPipeline
import org.loka.lite.speech.SpeechToTextManager
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : Activity() {
    companion object {
        private const val MICROPHONE_PERMISSION_REQUEST = 1001
    }

    private enum class RecordingState { READY, LISTENING, PROCESSING }

    private var recordingState = RecordingState.READY
    private var isOnline = true
    private val recordingTimeoutHandler = Handler(Looper.getMainLooper())
    private val recordingLimitRunnable = Runnable {
        if (recordingState == RecordingState.LISTENING) {
            transcriptText.text = "Maximum clip length reached. Transcribing with Sarvam AI…"
            stopListening()
        }
    }

    private val pipeline = LokaPipeline()
    private val intentTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.ENGLISH)

    private lateinit var speechToTextManager: SpeechToTextManager
    private lateinit var statusText: TextView
    private lateinit var pushToTalkButton: Button
    private lateinit var transcriptText: TextView
    private lateinit var intentSummaryText: TextView
    private lateinit var responseText: TextView
    private lateinit var sttEngineNote: TextView
    private lateinit var connectivityManager: ConnectivityManager

    private val connectivityCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = updateConnectivity()
        override fun onLost(network: Network) = updateConnectivity()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = updateConnectivity()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = getColor(R.color.loka_navy)
        window.navigationBarColor = getColor(R.color.loka_background)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        speechToTextManager = SpeechToTextManager(
            context = this,
            onPartialTranscript = { partial ->
                transcriptText.text = partial
            },
            onFinalTranscript = { finalTranscript, detectedLangCode ->
                handleTranscript(finalTranscript, detectedLangCode)
                recordingState = RecordingState.READY
                renderState()
            },
            onRecognitionError = { message ->
                intentSummaryText.text = "Waiting for a valid command"
                responseText.text = message
                recordingState = RecordingState.READY
                renderState()
            }
        )

        setContentView(createContentView())

        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        isOnline = hasInternetConnection()
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        connectivityManager.registerNetworkCallback(request, connectivityCallback)
        sttEngineNote.text = "STT: ${speechToTextManager.describeAvailability()}"
        renderState()
    }

    override fun onDestroy() {
        recordingTimeoutHandler.removeCallbacks(recordingLimitRunnable)
        connectivityManager.unregisterNetworkCallback(connectivityCallback)
        speechToTextManager.destroy()
        super.onDestroy()
    }

    private fun createContentView(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.loka_background))
            isFillViewport = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(32), dp(24), dp(32))
        }
        scroll.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            val (topInset, bottomInset) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                bars.top to bars.bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop to insets.systemWindowInsetBottom
            }
            content.setPadding(dp(24), dp(32) + topInset, dp(24), dp(32) + bottomInset)
            insets
        }

        content.addView(TextView(this).apply {
            text = "LOKA"
            textSize = 32f
            setTextColor(getColor(R.color.loka_navy))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "LOKA Lite"
        }, matchWidthWrap())

        content.addView(TextView(this).apply {
            text = "Your voice, your way"
            textSize = 18f
            setTextColor(getColor(R.color.loka_muted))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(20))
        }, matchWidthWrap())

        statusText = TextView(this).apply {
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setTextColor(getColor(R.color.loka_navy))
        }
        content.addView(statusText, matchWidthWrap())

        pushToTalkButton = Button(this).apply {
            text = "Tap to talk"
            textSize = 22f
            minHeight = dp(88)
            isAllCaps = false
            setTextColor(getColor(android.R.color.white))
            backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.loka_teal))
            contentDescription = "Push to talk. Tap once to start listening and tap again to stop."
            setOnClickListener { onPushToTalkClicked() }
        }
        content.addView(pushToTalkButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88)).apply {
            topMargin = dp(10)
            bottomMargin = dp(20)
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(20))
            setBackgroundResource(R.drawable.conversation_card)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        card.addView(sectionLabel("YOU SAID"), matchWidthWrap())
        transcriptText = TextView(this).apply {
            text = "Your recognized words will appear here."
            textSize = 20f
            setTextColor(getColor(R.color.loka_navy))
            setPadding(0, dp(8), 0, dp(16))
        }
        card.addView(transcriptText, matchWidthWrap())

        card.addView(sectionLabel("PARSED INTENT"), matchWidthWrap())
        intentSummaryText = TextView(this).apply {
            text = "Language mix and intent will appear here."
            textSize = 16f
            setTextColor(getColor(R.color.loka_muted))
            setPadding(0, dp(6), 0, dp(16))
        }
        card.addView(intentSummaryText, matchWidthWrap())

        card.addView(sectionLabel("LOKA"), matchWidthWrap())
        responseText = TextView(this).apply {
            text = "Hi, I’m LOKA. Tap the button and tell me what you need."
            textSize = 20f
            setTextColor(getColor(R.color.loka_navy))
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(responseText, matchWidthWrap())
        content.addView(card, matchWidthWrap())

        sttEngineNote = TextView(this).apply {
            textSize = 13f
            setTextColor(getColor(R.color.loka_muted))
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        content.addView(sttEngineNote, matchWidthWrap())

        return scroll
    }

    private fun sectionLabel(label: String) = TextView(this).apply {
        text = label
        textSize = 14f
        letterSpacing = 0.08f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setTextColor(getColor(R.color.loka_teal_dark))
    }

    private fun onPushToTalkClicked() {
        when (recordingState) {
            RecordingState.READY -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    startListening()
                } else {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE_PERMISSION_REQUEST)
                }
            }
            RecordingState.LISTENING -> stopListening()
            RecordingState.PROCESSING -> Unit
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != MICROPHONE_PERMISSION_REQUEST) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startListening()
        } else {
            Toast.makeText(this, "Microphone permission is needed to listen to your voice.", Toast.LENGTH_LONG).show()
            renderState()
        }
    }

    private fun startListening() {
        recordingState = RecordingState.LISTENING
        transcriptText.text = "Listening…"
        renderState()
        speechToTextManager.startListening(isOnline = isOnline)
        if (recordingState == RecordingState.LISTENING) {
            // Sarvam's synchronous speech-to-text endpoint accepts clips up to 30 seconds.
            recordingTimeoutHandler.postDelayed(recordingLimitRunnable, 28_000L)
        }
    }

    private fun stopListening() {
        recordingTimeoutHandler.removeCallbacks(recordingLimitRunnable)
        recordingState = RecordingState.PROCESSING
        renderState()
        speechToTextManager.stopListening()
    }

    private fun handleTranscript(transcript: String, sttLanguageCode: String? = null) {
        val result = pipeline.process(transcript, sttLanguageCode)
        transcriptText.text = result.originalText
        val langTag = if (sttLanguageCode != null) "${result.languageMix.displayName} ($sttLanguageCode)" else result.languageMix.displayName
        intentSummaryText.text = "$langTag · ${describeIntent(result.intent)}"
        responseText.text = result.formattedResponse
    }

    private fun describeIntent(intent: LokaIntent): String = when (intent) {
        is LokaIntent.CreateReminder -> {
            val formattedTime = Instant.ofEpochMilli(intent.triggerAtMillis)
                .atZone(ZoneId.systemDefault())
                .format(intentTimeFormatter)
            "CreateReminder(title=\"${intent.title}\", time=\"$formattedTime\")"
        }
        is LokaIntent.SaveNote -> "SaveNote(content=\"${intent.content}\")"
        is LokaIntent.OpenApp -> "OpenApp(appQuery=\"${intent.appQuery}\")"
        is LokaIntent.GetNews -> "GetNews(query=\"${intent.query}\")"
        is LokaIntent.Clarify -> "Clarify"
        is LokaIntent.Unknown -> "Unknown"
    }

    private fun renderState() {
        val (label, buttonLabel, listening) = when (recordingState) {
            RecordingState.READY -> if (isOnline) Triple("Ready", "Tap to talk", false) else Triple("Offline mode · Ready", "Tap to talk", false)
            RecordingState.LISTENING -> Triple("Listening… Tap again to stop", "Stop recording", true)
            RecordingState.PROCESSING -> Triple("Processing…", "Please wait", false)
        }
        statusText.text = label
        pushToTalkButton.text = buttonLabel
        pushToTalkButton.isEnabled = recordingState != RecordingState.PROCESSING
        pushToTalkButton.backgroundTintList = android.content.res.ColorStateList.valueOf(
            getColor(if (listening) R.color.loka_recording else R.color.loka_teal)
        )
        pushToTalkButton.contentDescription = if (listening) {
            "Listening. Tap to stop."
        } else {
            "Push to talk. Tap once to start listening and tap again to stop."
        }
        statusText.setTextColor(getColor(if (listening) R.color.loka_recording else R.color.loka_navy))
    }

    private fun updateConnectivity() {
        runOnUiThread {
            isOnline = hasInternetConnection()
            if (recordingState == RecordingState.READY) renderState()
        }
    }

    private fun hasInternetConnection(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun matchWidthWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
}
