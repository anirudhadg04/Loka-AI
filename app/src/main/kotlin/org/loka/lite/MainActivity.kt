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
import org.loka.lite.actions.InAppSearchResult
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
    private var awaitingDeleteConfirmation: Boolean = false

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
        window.statusBarColor = getColor(R.color.loka_background)
        window.navigationBarColor = getColor(R.color.loka_background)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0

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
            setBackgroundResource(R.drawable.loka_screen_background)
            isFillViewport = true
            clipToPadding = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(28))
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
            content.setPadding(dp(24), dp(20) + topInset, dp(24), dp(28) + bottomInset)
            insets
        }

        content.addView(TextView(this).apply {
            text = "✦  L O K A"
            textSize = 18f
            setTextColor(getColor(R.color.loka_teal_dark))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "LOKA Lite"
            setPadding(0, dp(8), 0, dp(32))
        }, matchWidthWrap())

        content.addView(TextView(this).apply {
            text = "Namaskara!"
            textSize = 30f
            setTextColor(getColor(R.color.loka_navy))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }, matchWidthWrap())

        content.addView(TextView(this).apply {
            text = "How can I help you today?"
            textSize = 18f
            setTextColor(getColor(R.color.loka_muted))
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(20))
        }, matchWidthWrap())

        statusText = TextView(this).apply {
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setTextColor(getColor(R.color.loka_navy))
            background = roundedSurface(getColor(R.color.loka_surface_alt), dp(24))
        }
        content.addView(statusText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
            bottomMargin = dp(18)
        })

        pushToTalkButton = Button(this).apply {
            text = "🎙"
            textSize = 42f
            minHeight = 0
            minWidth = 0
            isAllCaps = false
            setTextColor(getColor(android.R.color.white))
            background = getDrawable(R.drawable.loka_mic_button)
            elevation = dp(12).toFloat()
            setPadding(0, 0, 0, 0)
            contentDescription = "Push to talk. Tap once to start listening and tap again to stop."
            setOnClickListener { onPushToTalkClicked() }
        }
        content.addView(pushToTalkButton, LinearLayout.LayoutParams(dp(132), dp(132)).apply {
            gravity = Gravity.CENTER
            bottomMargin = dp(8)
        })
        content.addView(TextView(this).apply {
            text = "Tap to speak"
            textSize = 15f
            setTextColor(getColor(R.color.loka_muted))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
        }, matchWidthWrap())
        content.addView(TextView(this).apply {
            text = "∿  ∿  ∿  ∿  ∿  ∿  ∿"
            textSize = 24f
            letterSpacing = 0.12f
            setTextColor(getColor(R.color.loka_teal_dark))
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(18))
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(20))
            setBackgroundResource(R.drawable.conversation_card)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        card.addView(sectionLabel("YOUR WORDS"), matchWidthWrap())
        transcriptText = TextView(this).apply {
            text = "Your recognized words will appear here."
            textSize = 18f
            setTextColor(getColor(R.color.loka_navy))
            setPadding(0, dp(8), 0, dp(16))
        }
        card.addView(transcriptText, matchWidthWrap())

        card.addView(sectionLabel("UNDERSTANDING"), matchWidthWrap())
        intentSummaryText = TextView(this).apply {
            text = "Language mix and intent will appear here."
            textSize = 16f
            setTextColor(getColor(R.color.loka_muted))
            setPadding(0, dp(6), 0, dp(16))
        }
        card.addView(intentSummaryText, matchWidthWrap())

        card.addView(sectionLabel("LOKA SAYS"), matchWidthWrap())
        responseText = TextView(this).apply {
            text = "Hi, I’m LOKA. Tap the button and tell me what you need."
            textSize = 20f
            setTextColor(getColor(R.color.loka_navy))
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(responseText, matchWidthWrap())
        content.addView(card, matchWidthWrap())

        notesButton = Button(this).apply {
            text = "▤    My saved notes"
            textSize = 16f
            isAllCaps = false
            setTextColor(getColor(R.color.loka_navy))
            background = getDrawable(R.drawable.loka_pill_button)
            setPadding(dp(18), 0, dp(18), 0)
            contentDescription = "View notes saved on this device"
            setOnClickListener { showSavedNotes() }
        }
        content.addView(notesButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)).apply {
            topMargin = dp(16)
        })

        gatewayLogToggleButton = Button(this).apply {
            text = "⌁    News connection details"
            textSize = 14f
            isAllCaps = false
            setTextColor(getColor(R.color.loka_muted))
            background = getDrawable(R.drawable.loka_pill_button)
            setPadding(dp(18), 0, dp(18), 0)
            contentDescription = "Show the exact sanitized query and URL used for the last news request"
            setOnClickListener {
                val show = gatewayLogText.visibility != View.VISIBLE
                gatewayLogText.visibility = if (show) View.VISIBLE else View.GONE
                gatewayLogToggleButton.text = if (show) "⌁    Hide connection details" else "⌁    News connection details"
            }
        }
        content.addView(gatewayLogToggleButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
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
        if (awaitingDeleteConfirmation && pendingActionSequence != null) {
            handleDeleteConfirmationReply(transcript)
            return
        }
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
                is LokaIntent.DeleteNote,
                is LokaIntent.DeleteReminder -> {
                    awaitingDeleteConfirmation = true
                    val prompt = ResponseFormatter.confirmDeletePrompt(action, sequence.utterance.languageMix)
                    val combined = (sequence.responses + prompt).joinToString(" ")
                    responseText.text = combined
                    voiceResponder.speak(prompt, sequence.utterance.languageMix, isOnline = isOnline)
                    return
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
            is LokaIntent.SearchInApp -> when (
                localActionExecutor.searchInApp(this, action.appQuery, action.query)
            ) {
                InAppSearchResult.OPENED -> ActionResult(actionResponseFormatter.format(action, languageMix), true)
                InAppSearchResult.UNSUPPORTED -> ActionResult(
                    ResponseFormatter.appSearchUnsupported(action.appQuery, languageMix),
                    false
                )
                InAppSearchResult.UNAVAILABLE -> ActionResult(
                    ResponseFormatter.appSearchUnavailable(action.appQuery, languageMix),
                    false
                )
            }
            is LokaIntent.SendWhatsAppMessage -> executeWhatsAppMessage(action, languageMix, canReadContacts = true)
            is LokaIntent.OpenMaps -> if (localActionExecutor.openMaps(this, action.query)) {
                ActionResult(actionResponseFormatter.format(action, languageMix), true)
            } else {
                ActionResult(ResponseFormatter.localActionFailed(languageMix), false)
            }
            is LokaIntent.DirectAnswer -> ActionResult(action.reply, true)
            is LokaIntent.DeleteNote -> {
                val count = localActionExecutor.deleteNotes(action.query)
                ActionResult(ResponseFormatter.deleteConfirmed(count, isReminder = false, languageMix), count > 0)
            }
            is LokaIntent.DeleteReminder -> {
                val count = localActionExecutor.deleteReminders(action.query)
                ActionResult(ResponseFormatter.deleteConfirmed(count, isReminder = true, languageMix), count > 0)
            }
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

    private fun handleDeleteConfirmationReply(transcript: String) {
        recordingState = RecordingState.READY
        val sequence = pendingActionSequence ?: run {
            awaitingDeleteConfirmation = false
            renderState()
            return
        }
        val action = sequence.actions.getOrNull(sequence.nextActionIndex)
        val mix = sequence.utterance.languageMix
        transcriptText.text = transcript
        val lower = transcript.trim().lowercase()
        val isYes = Regex("""(?i)\b(yes|yeah|yep|sure|confirm|ok|okay|delete|haan|ha|kar\s+do|houdu|howdu|haudu|maadu)\b""").containsMatchIn(lower)
        val isNo = Regex("""(?i)\b(no|nope|nah|cancel|stop|don't|dont|nahi|mat\s+karo|rehne\s+do|beda)\b""").containsMatchIn(lower)

        when {
            isYes && !isNo && (action is LokaIntent.DeleteNote || action is LokaIntent.DeleteReminder) -> {
                awaitingDeleteConfirmation = false
                val result = executeLocalAction(action, mix)
                sequence.responses += result.response
                sequence.allActionsSucceeded = sequence.allActionsSucceeded && result.succeeded
                sequence.nextActionIndex++
                runNextAction()
            }
            isNo -> {
                awaitingDeleteConfirmation = false
                sequence.responses += ResponseFormatter.deleteCancelled(mix)
                sequence.allActionsSucceeded = false
                sequence.nextActionIndex++
                runNextAction()
            }
            else -> {
                val rePrompt = ResponseFormatter.confirmDeletePrompt(action ?: LokaIntent.Unknown(""), mix)
                responseText.text = rePrompt
                voiceResponder.speak(rePrompt, mix, isOnline = isOnline)
            }
        }
        renderState()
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
            val dialog = AlertDialog.Builder(this)
                .setTitle("Saved notes")
                .setMessage("No notes saved yet.")
                .setPositiveButton("Close", null)
                .create()
            dialog.setOnShowListener { styleLokaDialog(dialog) }
            dialog.show()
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
        val dialog = AlertDialog.Builder(this)
            .setTitle("Saved notes (${notes.size})")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .create()
        dialog.setOnShowListener { styleLokaDialog(dialog) }
        dialog.show()
    }

    private fun styleLokaDialog(dialog: AlertDialog) {
        dialog.window?.setBackgroundDrawable(roundedSurface(getColor(R.color.loka_surface), dp(24)))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(getColor(R.color.loka_teal_dark))
    }

    private fun createNoteRow(note: NoteEntity): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = roundedSurface(getColor(R.color.loka_surface_alt), dp(18))
        }
        row.addView(TextView(this).apply {
            text = note.content
            textSize = 17f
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
        row.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        }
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
        is LokaIntent.DeleteNote -> "DeleteNote(query=\"${intent.query}\")"
        is LokaIntent.DeleteReminder -> "DeleteReminder(query=\"${intent.query}\")"
        is LokaIntent.OpenApp -> "OpenApp(appQuery=\"${intent.appQuery}\")"
        is LokaIntent.SearchInApp -> "SearchInApp(app=\"${intent.appQuery}\", query=\"${intent.query}\")"
        is LokaIntent.SendWhatsAppMessage -> "SendWhatsAppMessage(contact=\"${intent.contactQuery}\")"
        is LokaIntent.GetNews -> "GetNews(query=\"${intent.query}\")"
        is LokaIntent.OpenMaps -> "OpenMaps(query=\"${intent.query}\")"
        is LokaIntent.DirectAnswer -> "Answer"
        is LokaIntent.Clarify -> "Clarify"
        is LokaIntent.Unknown -> "Unknown"
    }

    private fun renderState() {
        val (label, listening) = when (recordingState) {
            RecordingState.READY -> (if (isOnline) "Ready" else "Offline mode · Ready") to false
            RecordingState.LISTENING -> "Listening… Tap again to stop" to true
            RecordingState.PROCESSING -> "Processing…" to false
        }
        statusText.text = label
        pushToTalkButton.text = when (recordingState) {
            RecordingState.READY -> "🎙"
            RecordingState.LISTENING -> "■"
            RecordingState.PROCESSING -> "…"
        }
        pushToTalkButton.isEnabled = recordingState != RecordingState.PROCESSING
        pushToTalkButton.alpha = if (recordingState == RecordingState.PROCESSING) 0.65f else 1f
        pushToTalkButton.contentDescription = when (recordingState) {
            RecordingState.READY -> "Push to talk. Tap once to start listening."
            RecordingState.LISTENING -> "Listening. Tap to stop."
            RecordingState.PROCESSING -> "Processing your request."
        }
        statusText.setTextColor(getColor(if (listening) R.color.loka_recording else R.color.loka_navy))
        statusText.background = roundedSurface(
            getColor(if (listening) R.color.loka_surface_alt else R.color.loka_surface),
            dp(24)
        )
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

    private fun roundedSurface(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = radius.toFloat()
        setStroke(dp(1), 0x303F426A)
    }

    private fun matchWidthWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
}
