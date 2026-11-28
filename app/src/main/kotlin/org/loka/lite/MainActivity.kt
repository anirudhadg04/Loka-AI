package org.loka.lite

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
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
import org.loka.lite.BuildConfig
import org.loka.lite.actions.LocalActionExecutor
import org.loka.lite.actions.WhatsAppOpenResult
import org.loka.lite.engine.DynamicNluRouter
import org.loka.lite.engine.LokaIntent
import org.loka.lite.engine.LokaPipeline
import org.loka.lite.engine.ParsedUtterance
import org.loka.lite.engine.ResponseFormatter
import org.loka.lite.nlu.SarvamNluClient
import org.loka.lite.news.NewsFetchResult
import org.loka.lite.news.RestrictedNewsGateway
import org.loka.lite.speech.SpeechToTextManager
import org.loka.lite.speech.VoiceResponder
import org.loka.lite.storage.NoteEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    companion object {
        private const val MICROPHONE_PERMISSION_REQUEST = 1001
        private const val NOTIFICATION_PERMISSION_REQUEST = 1002
        private const val CONTACTS_PERMISSION_REQUEST = 1003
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
    private val nluRouter = DynamicNluRouter(
        localPipeline = pipeline,
        remoteClient = BuildConfig.SARVAM_API_KEY.takeIf(String::isNotBlank)?.let(::SarvamNluClient)
    )
    private val nluExecutor = Executors.newSingleThreadExecutor()
    private val newsExecutor = Executors.newSingleThreadExecutor()
    private val restrictedNewsGateway = RestrictedNewsGateway()
    private val intentTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.ENGLISH)

    private lateinit var localActionExecutor: LocalActionExecutor
    private lateinit var speechToTextManager: SpeechToTextManager
    private lateinit var voiceResponder: VoiceResponder
    private lateinit var statusText: TextView
    private lateinit var pushToTalkButton: Button
    private lateinit var transcriptText: TextView
    private lateinit var intentSummaryText: TextView
    private lateinit var responseText: TextView
    private lateinit var notesButton: Button
    private lateinit var gatewayLogToggleButton: Button
    private lateinit var gatewayLogText: TextView
    private lateinit var connectivityManager: ConnectivityManager
    private val actionResponseFormatter = ResponseFormatter()
    private var pendingActionSequence: ActionSequence? = null

    private data class ActionSequence(
        val utterance: ParsedUtterance,
        val actions: List<LokaIntent>,
        val preferredReply: String?,
        val responses: MutableList<String> = mutableListOf(),
        var nextActionIndex: Int = 0,
        var allActionsSucceeded: Boolean = true
    )

    private data class ActionResult(val response: String, val succeeded: Boolean)

    private val connectivityCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = updateConnectivity()
        override fun onLost(network: Network) = updateConnectivity()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = updateConnectivity()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        localActionExecutor = LocalActionExecutor(applicationContext)
        voiceResponder = VoiceResponder(applicationContext)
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
            },
            onRecognitionError = { message ->
                intentSummaryText.text = "Waiting for a valid command"
                responseText.text = message
                voiceResponder.speak(message, isOnline = isOnline)
                recordingState = RecordingState.READY
                renderState()
            }
        )

        setContentView(createContentView())

        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        isOnline = hasInternetConnection()
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        connectivityManager.registerNetworkCallback(request, connectivityCallback)
        renderState()
    }

    override fun onDestroy() {
        recordingTimeoutHandler.removeCallbacks(recordingLimitRunnable)
        connectivityManager.unregisterNetworkCallback(connectivityCallback)
        speechToTextManager.destroy()
        voiceResponder.destroy()
        nluExecutor.shutdownNow()
        newsExecutor.shutdownNow()
        localActionExecutor.close()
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

        notesButton = Button(this).apply {
            text = "View saved notes"
            textSize = 18f
            isAllCaps = false
            contentDescription = "View notes saved on this device"
            setOnClickListener { showSavedNotes() }
        }
        content.addView(notesButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)).apply {
            topMargin = dp(12)
        })

        gatewayLogToggleButton = Button(this).apply {
            text = "Show Gateway Log"
            textSize = 16f
            isAllCaps = false
            contentDescription = "Show the exact sanitized query and URL used for the last news request"
            setOnClickListener {
                val show = gatewayLogText.visibility != View.VISIBLE
                gatewayLogText.visibility = if (show) View.VISIBLE else View.GONE
                gatewayLogToggleButton.text = if (show) "Hide Gateway Log" else "Show Gateway Log"
            }
        }
        content.addView(gatewayLogToggleButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)).apply {
            topMargin = dp(8)
        })
        gatewayLogText = TextView(this).apply {
            text = "No news request has been sent."
            textSize = 14f
            setTextColor(getColor(R.color.loka_muted))
            setTextIsSelectable(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundResource(R.drawable.conversation_card)
            visibility = View.GONE
        }
        content.addView(gatewayLogText, matchWidthWrap())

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
        when (requestCode) {
            MICROPHONE_PERMISSION_REQUEST -> {
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    startListening()
                } else {
                    Toast.makeText(this, "Microphone permission is needed to listen to your voice.", Toast.LENGTH_LONG).show()
                    renderState()
                }
            }
            NOTIFICATION_PERMISSION_REQUEST -> onActionPermissionResult(
                granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED,
                deniedMessage = { ResponseFormatter.notificationPermissionRequired(it) }
            )
            CONTACTS_PERMISSION_REQUEST -> onContactsPermissionResult(
                granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            )
        }
    }

    private fun startListening() {
        voiceResponder.stop()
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
        transcriptText.text = transcript
        intentSummaryText.text = "Understanding your voice command…"
        responseText.text = ""
        recordingState = RecordingState.PROCESSING
        renderState()
        val onlineAtRequest = isOnline
        nluExecutor.execute {
            val result = nluRouter.process(transcript, sttLanguageCode, isOnline = onlineAtRequest)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                recordingState = RecordingState.READY
                applyParsedUtterance(result, sttLanguageCode)
                renderState()
            }
        }
    }

    private fun applyParsedUtterance(result: ParsedUtterance, sttLanguageCode: String?) {
        transcriptText.text = result.originalText
        val langTag = if (sttLanguageCode != null) "${result.languageMix.displayName} ($sttLanguageCode)" else result.languageMix.displayName
        intentSummaryText.text = "$langTag · ${result.intents.joinToString(" + ") { describeIntent(it) }}"
        responseText.text = result.formattedResponse
        pendingActionSequence = ActionSequence(result, result.intents, result.assistantReply)
        runNextAction()
    }

    private fun runNextAction() {
        val sequence = pendingActionSequence ?: return
        while (sequence.nextActionIndex < sequence.actions.size) {
            val action = sequence.actions[sequence.nextActionIndex]
            if (action is LokaIntent.GetNews) {
                if (!isOnline) {
                    sequence.responses += ResponseFormatter.newsOffline(sequence.utterance.languageMix)
                    sequence.allActionsSucceeded = false
                    sequence.nextActionIndex++
                    continue
                }
                fetchNews(sequence, action)
                return
            }
            when (action) {
                is LokaIntent.CreateReminder -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION_REQUEST)
                        return
                    }
                    if (!(getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()) {
                        sequence.responses += ResponseFormatter.notificationPermissionRequired(sequence.utterance.languageMix)
                        sequence.allActionsSucceeded = false
                        sequence.nextActionIndex++
                        continue
                    }
                }
                is LokaIntent.SendWhatsAppMessage -> {
                    if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), CONTACTS_PERMISSION_REQUEST)
                        return
                    }
                }
                else -> Unit
            }

            val actionResult = executeLocalAction(action, sequence.utterance.languageMix)
            sequence.responses += actionResult.response
            sequence.allActionsSucceeded = sequence.allActionsSucceeded && actionResult.succeeded
            sequence.nextActionIndex++
        }

        val spokenResponse = if (sequence.allActionsSucceeded &&
            sequence.actions.none { it is LokaIntent.GetNews } && sequence.preferredReply != null
        ) {
            sequence.preferredReply
        } else {
            sequence.responses.joinToString(" ")
        }
        responseText.text = spokenResponse
        voiceResponder.speak(spokenResponse, sequence.utterance.languageMix, isOnline = isOnline)
        pendingActionSequence = null
    }

    private fun fetchNews(sequence: ActionSequence, action: LokaIntent.GetNews) {
        responseText.text = "Fetching live headlines…"
        recordingState = RecordingState.PROCESSING
        renderState()
        newsExecutor.execute {
            val result = restrictedNewsGateway.fetch(action.query)
            runOnUiThread {
                if (isFinishing || isDestroyed || pendingActionSequence !== sequence) return@runOnUiThread
                recordingState = RecordingState.READY
                when (result) {
                    is NewsFetchResult.Success -> {
                        gatewayLogText.text = "Query sent: ${result.query}\nURL sent: ${result.requestUrl}"
                        sequence.responses += ResponseFormatter.newsSummary(
                            result.query,
                            result.items,
                            sequence.utterance.languageMix
                        )
                    }
                    is NewsFetchResult.Failure -> {
                        gatewayLogText.text = if (result.requestUrl.isBlank()) {
                            "No request sent. The news query was empty after sanitization."
                        } else {
                            "Query sent: ${result.query}\nURL sent: ${result.requestUrl}\nResult: ${result.reason.name.lowercase(Locale.ROOT)}"
                        }
                        sequence.responses += ResponseFormatter.newsUnavailable(sequence.utterance.languageMix)
                        sequence.allActionsSucceeded = false
                    }
                }
                sequence.nextActionIndex++
                runNextAction()
                renderState()
            }
        }
    }

    private fun executeLocalAction(action: LokaIntent, languageMix: org.loka.lite.engine.LanguageMix): ActionResult = try {
        when (action) {
            is LokaIntent.CreateReminder -> {
                localActionExecutor.createReminder(action.title, action.triggerAtMillis)
                ActionResult(actionResponseFormatter.format(action, languageMix), true)
            }
            is LokaIntent.SaveNote -> {
                localActionExecutor.saveNote(action.content)
                ActionResult(ResponseFormatter.noteSaved(action.content, languageMix), true)
            }
            is LokaIntent.OpenApp -> {
                val launchedApp = localActionExecutor.launchApp(this, action.appQuery)
                if (launchedApp == null) ActionResult(ResponseFormatter.appNotFound(action.appQuery, languageMix), false)
                else ActionResult(actionResponseFormatter.format(action, languageMix), true)
            }
            is LokaIntent.SendWhatsAppMessage -> executeWhatsAppMessage(action, languageMix, canReadContacts = true)
            is LokaIntent.OpenMaps -> if (localActionExecutor.openMaps(this, action.query)) {
                ActionResult(actionResponseFormatter.format(action, languageMix), true)
            } else {
                ActionResult(ResponseFormatter.localActionFailed(languageMix), false)
            }
            is LokaIntent.DirectAnswer -> ActionResult(action.reply, true)
            is LokaIntent.GetNews,
            is LokaIntent.Clarify,
            is LokaIntent.Unknown -> ActionResult(actionResponseFormatter.format(action, languageMix), true)
        }
    } catch (_: Exception) {
        ActionResult(ResponseFormatter.localActionFailed(languageMix), false)
    }

    private fun executeWhatsAppMessage(
        action: LokaIntent.SendWhatsAppMessage,
        languageMix: org.loka.lite.engine.LanguageMix,
        canReadContacts: Boolean
    ): ActionResult = when (localActionExecutor.openWhatsAppPrefill(this, action.contactQuery, action.message, canReadContacts)) {
        WhatsAppOpenResult.PREFILLED_IN_WHATSAPP -> ActionResult(actionResponseFormatter.format(action, languageMix), true)
        WhatsAppOpenResult.SHARE_SHEET -> ActionResult(ResponseFormatter.messageShareFallback(action.contactQuery, languageMix), false)
        WhatsAppOpenResult.UNAVAILABLE -> ActionResult(ResponseFormatter.localActionFailed(languageMix), false)
    }

    private fun onActionPermissionResult(granted: Boolean, deniedMessage: (org.loka.lite.engine.LanguageMix) -> String) {
        val sequence = pendingActionSequence ?: return
        if (!granted) {
            sequence.responses += deniedMessage(sequence.utterance.languageMix)
            sequence.allActionsSucceeded = false
            sequence.nextActionIndex++
        }
        runNextAction()
    }

    private fun onContactsPermissionResult(granted: Boolean) {
        val sequence = pendingActionSequence ?: return
        val messageAction = sequence.actions.getOrNull(sequence.nextActionIndex) as? LokaIntent.SendWhatsAppMessage
            ?: return
        if (granted) {
            runNextAction()
        } else {
            val actionResult = executeWhatsAppMessage(
                messageAction,
                sequence.utterance.languageMix,
                canReadContacts = false
            )
            sequence.responses += actionResult.response
            sequence.allActionsSucceeded = sequence.allActionsSucceeded && actionResult.succeeded
            sequence.nextActionIndex++
            runNextAction()
        }
    }

    private fun showSavedNotes() {
        val notes = try {
            localActionExecutor.getNotes()
        } catch (_: Exception) {
            Toast.makeText(this, "Could not load saved notes.", Toast.LENGTH_LONG).show()
            return
        }

        if (notes.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Saved notes")
                .setMessage("No notes saved yet.")
                .setPositiveButton("Close", null)
                .show()
            return
        }

        val noteList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        notes.forEach { note -> noteList.addView(createNoteRow(note), matchWidthWrap()) }
        val scroll = ScrollView(this).apply {
            addView(noteList)
            isFillViewport = false
        }
        AlertDialog.Builder(this)
            .setTitle("Saved notes (${notes.size})")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun createNoteRow(note: NoteEntity): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        row.addView(TextView(this).apply {
            text = note.content
            textSize = 20f
            setTextColor(getColor(R.color.loka_navy))
        }, matchWidthWrap())
        row.addView(TextView(this).apply {
            text = Instant.ofEpochMilli(note.createdAtMillis)
                .atZone(ZoneId.systemDefault())
                .format(intentTimeFormatter)
            textSize = 14f
            setTextColor(getColor(R.color.loka_muted))
            setPadding(0, dp(4), 0, 0)
        }, matchWidthWrap())
        return row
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
        is LokaIntent.SendWhatsAppMessage -> "SendWhatsAppMessage(contact=\"${intent.contactQuery}\")"
        is LokaIntent.GetNews -> "GetNews(query=\"${intent.query}\")"
        is LokaIntent.OpenMaps -> "OpenMaps(query=\"${intent.query}\")"
        is LokaIntent.DirectAnswer -> "Answer"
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
