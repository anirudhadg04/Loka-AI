package org.loka.lite

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {
    companion object {
        private const val MICROPHONE_PERMISSION_REQUEST = 1001
    }

    private enum class RecordingState { READY, LISTENING, PROCESSING }

    private var recordingState = RecordingState.READY
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var isOnline = true

    private lateinit var statusText: TextView
    private lateinit var pushToTalkButton: Button
    private lateinit var transcriptText: TextView
    private lateinit var responseText: TextView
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
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        setContentView(createContentView())

        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        isOnline = hasInternetConnection()
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        connectivityManager.registerNetworkCallback(request, connectivityCallback)
        renderState()
    }

    override fun onDestroy() {
        connectivityManager.unregisterNetworkCallback(connectivityCallback)
        releaseRecorder(deleteClip = true)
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
            setPadding(0, dp(4), 0, dp(24))
        }, matchWidthWrap())

        statusText = TextView(this).apply {
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextColor(getColor(R.color.loka_navy))
        }
        content.addView(statusText, matchWidthWrap())

        pushToTalkButton = Button(this).apply {
            text = "Tap to talk"
            textSize = 22f
            minHeight = dp(88)
            isAllCaps = false
            setTextColor(getColor(android.R.color.white))
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.loka_teal)))
            contentDescription = "Push to talk. Tap once to start recording and tap again to stop."
            setOnClickListener { onPushToTalkClicked() }
        }
        content.addView(pushToTalkButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88)).apply {
            topMargin = dp(12)
            bottomMargin = dp(24)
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
            setPadding(0, dp(8), 0, dp(20))
        }
        card.addView(transcriptText, matchWidthWrap())
        card.addView(sectionLabel("LOKA"), matchWidthWrap())
        responseText = TextView(this).apply {
            text = "Hi, I’m LOKA. Tap the button and tell me what you need."
            textSize = 20f
            setTextColor(getColor(R.color.loka_navy))
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(responseText, matchWidthWrap())
        content.addView(card, matchWidthWrap())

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
                    startRecording()
                } else {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE_PERMISSION_REQUEST)
                }
            }
            RecordingState.LISTENING -> stopRecording()
            RecordingState.PROCESSING -> Unit
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != MICROPHONE_PERMISSION_REQUEST) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startRecording()
        } else {
            Toast.makeText(this, "Microphone permission is needed to record your voice.", Toast.LENGTH_LONG).show()
            renderState()
        }
    }

    @Suppress("DEPRECATION")
    private fun startRecording() {
        val output = File(cacheDir, "ptt-${System.currentTimeMillis()}.m4a")
        val audioRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else MediaRecorder()
        try {
            audioRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOutputFile(output.absolutePath)
                prepare()
                start()
            }
            recorder = audioRecorder
            recordingFile = output
            recordingState = RecordingState.LISTENING
            renderState()
        } catch (_: Exception) {
            audioRecorder.release()
            output.delete()
            recordingState = RecordingState.READY
            Toast.makeText(this, "Could not start recording. Please try again.", Toast.LENGTH_LONG).show()
            renderState()
        }
    }

    private fun stopRecording() {
        recordingState = RecordingState.PROCESSING
        renderState()
        val clip = recordingFile
        try {
            recorder?.stop()
            responseText.text = "Voice captured. Speech understanding will be added in the next stage."
            transcriptText.text = "Audio recorded. No transcript yet."
        } catch (_: RuntimeException) {
            responseText.text = "That recording was too short. Tap the button to try again."
            transcriptText.text = "No audio captured."
        } finally {
            releaseRecorder(deleteClip = true)
            recordingState = RecordingState.READY
            renderState()
        }
    }

    private fun releaseRecorder(deleteClip: Boolean) {
        try { recorder?.reset() } catch (_: Exception) { }
        try { recorder?.release() } catch (_: Exception) { }
        recorder = null
        if (deleteClip) recordingFile?.delete()
        recordingFile = null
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
        pushToTalkButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
            getColor(if (listening) R.color.loka_recording else R.color.loka_teal)
        ))
        pushToTalkButton.contentDescription = if (listening) "Recording. Tap to stop." else "Push to talk. Tap once to start recording and tap again to stop."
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
