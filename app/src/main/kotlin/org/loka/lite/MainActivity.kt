package org.loka.lite

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.loka.lite.BuildConfig
import org.loka.lite.accessibility.LokaAccessibilityService
import org.loka.lite.accessibility.ScreenSnapshot
import org.loka.lite.accessibility.UiActionRecord
import org.loka.lite.accessibility.UiActionType
import org.loka.lite.accessibility.UiAutomationPolicy
import org.loka.lite.accessibility.UiAutomationRunState
import org.loka.lite.accessibility.UiPlanStatus
import org.loka.lite.accessibility.UiStepPlan
import org.loka.lite.actions.LocalActionExecutor
import org.loka.lite.actions.InAppSearchResult
import org.loka.lite.actions.WhatsAppOpenResult
import org.loka.lite.device.DeviceCapabilityManager
import org.loka.lite.engine.ClarificationSession
import org.loka.lite.engine.ConfirmationReply
import org.loka.lite.engine.ConfirmationReplyParser
import org.loka.lite.engine.DynamicNluRouter
import org.loka.lite.engine.LanguageMix
import org.loka.lite.engine.LanguageMixDetector
import org.loka.lite.engine.LokaIntent
import org.loka.lite.engine.LokaPipeline
import org.loka.lite.engine.MedicalSafetyAnalyzer
import org.loka.lite.engine.MedicalSafetyLevel
import org.loka.lite.engine.OfflineLanguageNormalizer
import org.loka.lite.engine.ParsedUtterance
import org.loka.lite.engine.ResponseFormatter
import org.loka.lite.execution.ExecutionCoordinator
import org.loka.lite.execution.ExecutionOutcomeStatus
import org.loka.lite.execution.ExecutionVerifier
import org.loka.lite.nlu.AiProvider
import org.loka.lite.nlu.AiProviderPreferences
import org.loka.lite.nlu.AiProviderSettings
import org.loka.lite.nlu.DynamicAiClientRouter
import org.loka.lite.nlu.SarvamNluClient
import org.loka.lite.news.NewsFetchResult
import org.loka.lite.news.NewsImageLoader
import org.loka.lite.news.NewsItem
import org.loka.lite.news.RestrictedNewsGateway
import org.loka.lite.speech.SpeechToTextManager
import org.loka.lite.speech.AssistantLanguage
import org.loka.lite.speech.UiCopy
import org.loka.lite.speech.UiStrings
import org.loka.lite.speech.VoiceResponder
import org.loka.lite.storage.NoteEntity
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.sin

class MainActivity : Activity() {
    companion object {
        private const val MICROPHONE_PERMISSION_REQUEST = 1001
        private const val NOTIFICATION_PERMISSION_REQUEST = 1002
        private const val CONTACTS_PERMISSION_REQUEST = 1003
        private const val LANGUAGE_PREFERENCE_KEY = "assistant_language"
        private const val CHAT_HISTORY_KEY = "chat_history_json"
        private const val CHAT_THREADS_KEY = "chat_threads_json"
        private const val ACTIVE_CHAT_ID_KEY = "active_chat_id"
        private const val ACTION_PLAYBACK_KEY = "action-reply"
        private const val CHAT_PLAYBACK_PREFIX = "chat:"
        private const val MAX_CHAT_MESSAGES = 30
        private const val UI_AUTOMATION_TIMEOUT_MS = 180_000L
        private const val UI_AUTOMATION_APP_WAIT_MS = 8_000L
    }

    private enum class RecordingState { READY, LISTENING, PROCESSING }
    private enum class WorkspaceTab { ACTIONS, CHAT }

    private data class ChatEntry(
        val role: String,
        val text: String,
        val medicalSafetyLevel: MedicalSafetyLevel? = null
    )
    private data class ChatThread(
        val id: String,
        var title: String,
        val messages: MutableList<ChatEntry> = mutableListOf()
    )

    private var recordingState = RecordingState.READY
    private var activeTab = WorkspaceTab.ACTIONS
    private var isVoicePlaybackActive = false
    private var activePlaybackKey: String? = null
    @Volatile private var isOnline = true
    private var isChatSending = false
    private val chatThreads = mutableListOf<ChatThread>()
    private val chatPlaybackRows = mutableMapOf<String, MutableList<LinearLayout>>()
    private var activeChatId: String = ""
    private val recordingTimeoutHandler = Handler(Looper.getMainLooper())
    private val recordingLimitRunnable = Runnable {
        if (recordingState == RecordingState.LISTENING) {
            transcriptText.visibility = View.VISIBLE
            transcriptText.text = "Maximum clip length reached. Transcribing…"
            stopListening()
        }
    }

    private lateinit var deviceCapabilityManager: DeviceCapabilityManager
    private lateinit var executionVerifier: ExecutionVerifier
    private lateinit var executionCoordinator: ExecutionCoordinator
    /** On-device parser used whenever Sarvam is not configured, offline, or failing. */
    private val offlinePipeline = LokaPipeline(
        installedAppNamesProvider = {
            if (::deviceCapabilityManager.isInitialized) {
                deviceCapabilityManager.currentProfile().installedAppNames()
            } else {
                emptyList()
            }
        },
        assistantLanguageProvider = { selectedAssistantLanguage }
    )
    private val languagePreferences by lazy { getSharedPreferences("loka_preferences", MODE_PRIVATE) }
    private val selectedAssistantLanguage: AssistantLanguage
        get() = AssistantLanguage.fromPreference(languagePreferences.getString(LANGUAGE_PREFERENCE_KEY, null))
    private var appliedAssistantLanguage: AssistantLanguage? = null
    private fun activeAiProviderSettings(): AiProviderSettings = AiProviderPreferences.load(
        prefs = languagePreferences,
        buildSarvamKey = SarvamKeyStore.getApiKey(this),
        buildSarvamBackupKey = SarvamKeyStore.getBackupApiKey(this)
    )
    private fun hasRemoteAiClient(): Boolean {
        val settings = activeAiProviderSettings()
        return settings.provider != AiProvider.ON_DEVICE && settings.hasUsableKey
    }
    private val aiClientRouter: DynamicAiClientRouter by lazy {
        DynamicAiClientRouter(
            settingsProvider = ::activeAiProviderSettings,
            preferredLanguageCode = { selectedAssistantLanguage.code }
        )
    }
    private fun buildNluRouter(): DynamicNluRouter = DynamicNluRouter(
        localPipeline = offlinePipeline,
        remoteClient = if (hasRemoteAiClient()) aiClientRouter else null,
        allowHindiRepliesProvider = { selectedAssistantLanguage == AssistantLanguage.HINDI },
        assistantLanguageProvider = { selectedAssistantLanguage },
        isLocalModeSelected = { activeAiProviderSettings().provider == AiProvider.ON_DEVICE }
    )
    private lateinit var nluRouter: DynamicNluRouter
    private val nluExecutor = Executors.newSingleThreadExecutor()
    private val newsExecutor = Executors.newSingleThreadExecutor()
    private val newsImageExecutor = Executors.newFixedThreadPool(2)
    private val restrictedNewsGateway = RestrictedNewsGateway()
    private val intentTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.ENGLISH)

    private lateinit var localActionExecutor: LocalActionExecutor
    private lateinit var speechToTextManager: SpeechToTextManager
    private lateinit var voiceResponder: VoiceResponder
    private lateinit var statusText: TextView
    private lateinit var statusDot: View
    private lateinit var brandTitle: TextView
    private lateinit var greetingText: TextView
    private lateinit var apiKeyButton: TextView
    private lateinit var actionsTabButton: TextView
    private lateinit var chatTabButton: TextView
    private lateinit var actionsPane: ScrollView
    private lateinit var chatPane: LinearLayout
    private lateinit var pushToTalkButton: AnimatedVoiceButton
    private lateinit var micHaloView: View
    private lateinit var micCaptionText: TextView
    private lateinit var transcriptText: TextView
    private lateinit var intentSummaryText: TextView
    private lateinit var responseText: TextView
    private lateinit var responseActionsLayout: LinearLayout
    private lateinit var medicalSafetyLayout: LinearLayout
    private lateinit var newsResultsLayout: LinearLayout
    private lateinit var notesButton: Button
    private lateinit var gatewayLogToggleButton: Button
    private lateinit var gatewayLogText: TextView
    private lateinit var memoryBadge: TextView
    private lateinit var chatThreadButton: TextView
    private lateinit var clearChatButton: TextView
    private lateinit var chatScrollView: ScrollView
    private lateinit var chatMessagesLayout: LinearLayout
    private lateinit var chatInputEdit: EditText
    private lateinit var chatMicButton: ImageButton
    private lateinit var chatSendButton: ImageButton
    private var micPulseAnimator: ObjectAnimator? = null
    private lateinit var connectivityManager: ConnectivityManager
    private val actionResponseFormatter = ResponseFormatter()
    private var lastActionReplyText = ""
    private var lastActionReplyMix = LanguageMix.ENGLISH
    private var lastActionSpeechLanguageCode: String? = null
    private var lastCompletedActionSequence: ActionSequence? = null
    private var pendingActionSequence: ActionSequence? = null
    private var latestNewsItems: List<NewsItem> = emptyList()
    private var displayedNewsItems: List<NewsItem> = emptyList()
    private var latestNewsQuery: String? = null
    private var latestNewsSequence: ActionSequence? = null
    private var latestNewsResponseIndex: Int? = null
    private var newsTranslationGeneration = 0
    private var currentMedicalSafetyLevel: MedicalSafetyLevel? = null
    private var awaitingDeleteConfirmation: Boolean = false
    private val clarificationSession = ClarificationSession()
    @Volatile private var uiAutomationActive = false
    @Volatile private var uiAutomationCancelRequested = false
    private var pendingUiConfirmation: PendingUiConfirmation? = null

    private data class PendingUiConfirmation(
        val sequence: ActionSequence,
        val action: LokaIntent.UiAutomate,
        val targetPackage: String,
        val snapshot: ScreenSnapshot,
        val plan: UiStepPlan
    )

    private data class UiAutomationOutcome(
        val response: String,
        val succeeded: Boolean,
        val confirmation: PendingUiConfirmation? = null,
        val finalActionReady: Boolean = false
    )

    private data class ActionSequence(
        val utterance: ParsedUtterance,
        val actions: List<LokaIntent>,
        val preferredReply: String?,
        val sttLanguageCode: String? = null,
        val responses: MutableList<String> = mutableListOf(),
        var nextActionIndex: Int = 0,
        var allActionsSucceeded: Boolean = true
    )

    private data class ActionResult(val response: String, val succeeded: Boolean)

    private val connectivityCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = updateConnectivity(hasInternetConnection(network))
        override fun onLost(network: Network) = updateConnectivity(hasInternetConnection())
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            updateConnectivity(
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nluRouter = buildNluRouter()
        localActionExecutor = LocalActionExecutor(applicationContext)
        deviceCapabilityManager = DeviceCapabilityManager(applicationContext)
        executionVerifier = ExecutionVerifier(
            foregroundPackageReader = { LokaAccessibilityService.instance?.foregroundPackageName() },
            foregroundSnapshotReader = { LokaAccessibilityService.instance?.captureScreenNodes() }
        )
        executionCoordinator = ExecutionCoordinator(
            deviceCapabilityManager = deviceCapabilityManager,
            localActionExecutor = localActionExecutor,
            verifier = executionVerifier
        )
        deviceCapabilityManager.refreshProfile()
        voiceResponder = VoiceResponder(applicationContext, ::activeAiProviderSettings)
        voiceResponder.onPlaybackStateChanged = ::handleSpeechPlaybackState
        window.statusBarColor = getColor(R.color.loka_background)
        window.navigationBarColor = getColor(R.color.loka_background)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0

        speechToTextManager = SpeechToTextManager(
            context = this,
            onPartialTranscript = { partial ->
                if (activeTab == WorkspaceTab.CHAT) {
                    chatInputEdit.setText(partial)
                    chatInputEdit.setSelection(partial.length)
                } else {
                    transcriptText.visibility = View.VISIBLE
                    transcriptText.text = partial
                }
            },
            onFinalTranscript = { finalTranscript, detectedLangCode ->
                if (activeTab == WorkspaceTab.CHAT) {
                    recordingState = RecordingState.READY
                    renderState()
                    sendChatMessage(overrideMessage = finalTranscript, fromVoice = true, sttLanguageCode = detectedLangCode)
                } else {
                    handleTranscript(finalTranscript, detectedLangCode)
                }
            },
            onRecognitionError = { message ->
                if (activeTab == WorkspaceTab.CHAT) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                } else {
                    intentSummaryText.visibility = View.GONE
                    responseText.text = message
                    lastActionReplyText = message
                    lastActionReplyMix = LanguageMix.ENGLISH
                    lastActionSpeechLanguageCode = preferredSpeechLanguage()
                }
                voiceResponder.speak(
                    message,
                    isOnline = isOnline,
                    sttLanguageCode = preferredSpeechLanguage()
                )
                recordingState = RecordingState.READY
                renderState()
            },
            providerSettingsProvider = ::activeAiProviderSettings
        )

        loadChatHistory()
        setContentView(createContentView(showSplash = savedInstanceState == null))

        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        isOnline = hasInternetConnection()
        connectivityManager.registerDefaultNetworkCallback(connectivityCallback)
        renderState()
        switchTab(WorkspaceTab.ACTIONS)
        if (BuildConfig.DEBUG) {
            intent?.getStringExtra("debug_transcript")?.takeIf { it.isNotBlank() }?.let { debugTranscript ->
                window.decorView.post {
                    handleTranscript(debugTranscript, preferredSpeechLanguage())
                }
            }
        }
    }

    override fun onDestroy() {
        micPulseAnimator?.cancel()
        recordingTimeoutHandler.removeCallbacks(recordingLimitRunnable)
        connectivityManager.unregisterNetworkCallback(connectivityCallback)
        speechToTextManager.destroy()
        voiceResponder.onPlaybackStateChanged = null
        voiceResponder.destroy()
        nluExecutor.shutdownNow()
        newsExecutor.shutdownNow()
        newsImageExecutor.shutdownNow()
        localActionExecutor.close()
        super.onDestroy()
    }

    private fun createContentView(showSplash: Boolean): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.loka_screen_background)
            layoutTransition = android.animation.LayoutTransition().apply {
                enableTransitionType(android.animation.LayoutTransition.CHANGING)
            }
        }

        root.setOnApplyWindowInsetsListener { _, insets ->
            val (topInset, bottomInset) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                bars.top to bars.bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop to insets.systemWindowInsetBottom
            }
            root.setPadding(dp(20), dp(14) + topInset, dp(20), dp(16) + bottomInset)
            insets
        }

        // Airy top bar: the wordmark opens language selection, with a localized greeting below.
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(12))
        }
        val brandBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brandMark = ImageView(this).apply {
            setImageResource(R.drawable.ic_voice_waveform)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(3), dp(3), dp(3), dp(3))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        brandTitle = TextView(this).apply {
            text = "LOKA AI"
            textSize = 22f
            letterSpacing = 0.08f
            setTextColor(getColor(R.color.loka_navy))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            isClickable = true
            isFocusable = true
            contentDescription = "Loka AI. Choose assistant language."
            setOnClickListener { showLanguagePicker() }
        }
        brandBlock.addView(brandTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        greetingText = TextView(this).apply {
            textSize = 13f
            setTextColor(getColor(R.color.loka_muted))
        }
        brandBlock.addView(greetingText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        topBar.addView(brandMark, LinearLayout.LayoutParams(dp(36), dp(36)).apply {
            marginEnd = dp(10)
        })
        topBar.addView(brandBlock, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        apiKeyButton = TextView(this).apply {
            textSize = 12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(8), dp(12), dp(8))
            gravity = Gravity.CENTER
            minHeight = dp(36)
            isClickable = true
            isFocusable = true
            setOnClickListener { showApiKeyDialog() }
        }
        updateApiKeyButtonLabel()
        topBar.addView(apiKeyButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        })
        updateLanguagePreferenceLabel()
        root.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        // Sleek glass segmented control: Actions (stateless) vs Chat (memory)
        val segmentBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = getDrawable(R.drawable.glass_segment_container)
        }
        actionsTabButton = TextView(this).apply {
            text = "Actions"
            textSize = 15f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            isClickable = true
            isFocusable = true
            contentDescription = "Voice actions mode. Does not retain conversation memory."
            setOnClickListener { switchTab(WorkspaceTab.ACTIONS) }
        }
        chatTabButton = TextView(this).apply {
            text = "Chat"
            textSize = 15f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            isClickable = true
            isFocusable = true
            contentDescription = "Chat mode. Retains conversation memory in this thread."
            setOnClickListener { switchTab(WorkspaceTab.CHAT) }
        }
        segmentBar.addView(actionsTabButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        segmentBar.addView(chatTabButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(segmentBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        // Actions remain stateless; the voice control is the primary focus.
        actionsPane = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            clipChildren = false
            isVerticalScrollBarEnabled = false
        }
        val actionsContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(6), dp(4), dp(20))
            clipChildren = false
            layoutTransition = android.animation.LayoutTransition().apply {
                enableTransitionType(android.animation.LayoutTransition.CHANGING)
            }
        }
        actionsPane.addView(actionsContent, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val voiceSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
            clipChildren = false
            clipToPadding = false
        }

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        statusDot = View(this).apply {
            background = ovalDrawable(getColor(R.color.loka_cyan))
        }
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply {
            marginEnd = dp(8)
        })
        statusText = TextView(this).apply {
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_navy))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        statusRow.addView(statusText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        voiceSection.addView(statusRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(18)
        })

        val orbContainer = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        micHaloView = View(this).apply {
            background = ovalDrawable(0x2E856BFA)
            alpha = 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        orbContainer.addView(micHaloView, FrameLayout.LayoutParams(dp(144), dp(144), Gravity.CENTER))

        pushToTalkButton = AnimatedVoiceButton(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(24), dp(24), dp(24), dp(24))
            background = getDrawable(R.drawable.loka_mic_button)
            elevation = dp(12).toFloat()
            contentDescription = "Push to talk. Tap once to start listening and tap again to stop."
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onPushToTalkClicked()
            }
        }
        orbContainer.addView(pushToTalkButton, FrameLayout.LayoutParams(dp(112), dp(112), Gravity.CENTER))
        voiceSection.addView(orbContainer, LinearLayout.LayoutParams(dp(152), dp(152)).apply {
            bottomMargin = dp(4)
        })

        micCaptionText = TextView(this).apply {
            text = "Tap to speak · No memory saved"
            textSize = 14f
            setTextColor(getColor(R.color.loka_muted))
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), dp(2))
        }
        voiceSection.addView(micCaptionText, matchWidthWrap())
        actionsContent.addView(voiceSection, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(20))
            setBackgroundResource(R.drawable.conversation_card)
            elevation = dp(5).toFloat()
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            layoutTransition = android.animation.LayoutTransition().apply {
                enableTransitionType(android.animation.LayoutTransition.CHANGING)
            }
        }
        transcriptText = TextView(this).apply {
            textSize = 15f
            setTextColor(getColor(R.color.loka_muted))
            setPadding(0, 0, 0, dp(10))
            visibility = View.GONE
        }
        card.addView(transcriptText, matchWidthWrap())

        intentSummaryText = TextView(this).apply {
            textSize = 13f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_teal_dark))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = roundedSurface(0x33856BFA, dp(999))
            visibility = View.GONE
        }
        card.addView(intentSummaryText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })

        responseText = TextView(this).apply {
            text = "Tap the button to set reminders, save notes, message, or open apps."
            textSize = 18f
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextColor(getColor(R.color.loka_navy))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        card.addView(responseText, matchWidthWrap())
        responseActionsLayout = createMessageActionRow(
            playbackKey = ACTION_PLAYBACK_KEY,
            onPlay = { replayLastActionReply() },
            onCopy = { copyMessageToClipboard(lastActionReplyText) }
        ).apply {
            visibility = View.GONE
        }
        card.addView(responseActionsLayout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })
        medicalSafetyLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        card.addView(medicalSafetyLayout, matchWidthWrap())
        newsResultsLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        card.addView(newsResultsLayout, matchWidthWrap())
        actionsContent.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(20)
        })

        // Saved notes shortcut.
        notesButton = Button(this).apply {
            text = "Saved notes"
            textSize = 15f
            isAllCaps = false
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_navy))
            background = getDrawable(R.drawable.loka_pill_button)
            minHeight = dp(50)
            setPadding(dp(20), 0, dp(20), 0)
            contentDescription = "View notes saved on this device"
            setOnClickListener { showSavedNotes() }
        }
        actionsContent.addView(notesButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))

        // News connection log (hidden until a news request is made)
        gatewayLogToggleButton = Button(this).apply {
            text = "News connection details"
            textSize = 14f
            isAllCaps = false
            setTextColor(getColor(R.color.loka_muted))
            background = getDrawable(R.drawable.loka_pill_button)
            minHeight = dp(48)
            setPadding(dp(18), 0, dp(18), 0)
            visibility = View.GONE
            contentDescription = "Show the sanitized query and URL used for the last news request"
            setOnClickListener {
                val show = gatewayLogText.visibility != View.VISIBLE
                gatewayLogText.visibility = if (show) View.VISIBLE else View.GONE
                val copy = uiCopy()
                gatewayLogToggleButton.text = if (show) copy.hideNewsDetails else copy.newsDetails
            }
        }
        actionsContent.addView(gatewayLogToggleButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
            topMargin = dp(12)
        })

        gatewayLogText = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(getColor(R.color.loka_muted))
            setTextIsSelectable(true)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setBackgroundResource(R.drawable.glass_panel)
            visibility = View.GONE
        }
        actionsContent.addView(gatewayLogText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        root.addView(actionsPane, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // 2) Chat Pane (opt-in conversation memory column)
        chatPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val chatHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(10))
        }
        chatThreadButton = TextView(this).apply {
            text = "${activeChat().title}  ▾"
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_navy))
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(40)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = getDrawable(R.drawable.loka_pill_button)
            isClickable = true
            isFocusable = true
            contentDescription = "Manage chats: create, switch, rename, or delete"
            setOnClickListener { showChatThreadsDialog() }
        }
        chatHeader.addView(chatThreadButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(8)
        })

        val memoryBadgeView = TextView(this).apply {
            text = "Memory on · Saved locally"
            textSize = 11f
            setTextColor(getColor(R.color.loka_muted))
            setPadding(dp(6), dp(2), dp(6), dp(2))
            gravity = Gravity.CENTER_VERTICAL
        }
        memoryBadge = memoryBadgeView
        chatHeader.addView(memoryBadgeView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val clearBtn = TextView(this).apply {
            text = "Clear"
            textSize = 13f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_navy))
            gravity = Gravity.CENTER
            minHeight = dp(40)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = null
            isClickable = true
            isFocusable = true
            contentDescription = "Clear conversation memory"
            setOnClickListener { confirmClearChatHistory() }
        }
        clearChatButton = clearBtn
        chatHeader.addView(clearBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        chatPane.addView(chatHeader, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })

        chatScrollView = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            setPadding(0, dp(10), 0, dp(8))
        }
        chatMessagesLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(14))
            layoutTransition = android.animation.LayoutTransition().apply {
                enableTransitionType(android.animation.LayoutTransition.CHANGING)
            }
        }
        chatScrollView.addView(chatMessagesLayout, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        chatPane.addView(chatScrollView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Glass chat composer bar
        val composerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(7), dp(8), dp(7))
            background = getDrawable(R.drawable.glass_composer)
        }
        chatInputEdit = EditText(this).apply {
            hint = "Ask a follow-up…"
            setHintTextColor(0x88B8B9D2.toInt())
            setTextColor(getColor(R.color.loka_navy))
            textSize = 16f
            background = null
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(0, dp(8), dp(8), dp(8))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendChatMessage()
                    true
                } else {
                    false
                }
            }
        }
        composerBar.addView(chatInputEdit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        chatMicButton = ImageButton(this).apply {
            setImageResource(R.drawable.ic_voice_waveform)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = getDrawable(R.drawable.loka_pill_button)
            contentDescription = "Voice input for chat"
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onPushToTalkClicked()
            }
        }
        composerBar.addView(chatMicButton, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            marginEnd = dp(8)
        })

        chatSendButton = ImageButton(this).apply {
            setImageResource(R.drawable.ic_send)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = getDrawable(R.drawable.loka_mic_button)
            contentDescription = "Send chat message"
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                sendChatMessage()
            }
        }
        composerBar.addView(chatSendButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        chatPane.addView(composerBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        root.addView(chatPane, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        renderChatMessages()

        val contentFrame = FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.loka_background))
            addView(root, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        if (!showSplash) return contentFrame

        val splash = createLoadingScreen()
        contentFrame.addView(splash, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        splash.post {
            val brand = splash.getChildAt(0) as? LinearLayout ?: return@post
            val tagline = brand.getChildAt(2)
            brand.alpha = 0f
            brand.translationY = dp(12).toFloat()
            brand.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(620L)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .start()
            tagline.alpha = 0f
            tagline.translationY = dp(8).toFloat()
            tagline.postDelayed({
                tagline.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(520L)
                    .setInterpolator(AccelerateDecelerateInterpolator())
                    .start()
            }, 180L)
            splash.postDelayed({
                splash.animate()
                    .alpha(0f)
                    .setDuration(360L)
                    .setInterpolator(AccelerateDecelerateInterpolator())
                    .withEndAction { contentFrame.removeView(splash) }
                    .start()
            }, 1_000L)
        }
        return contentFrame
    }

    private fun createLoadingScreen(): FrameLayout {
        val splash = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.loka_screen_background)
            isClickable = true
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        val mark = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xFF11152B.toInt())
                setStroke(dp(1), 0x6658C7F7)
            }
            addView(
                LoadingWaveformView(
                    this@MainActivity,
                    getColor(R.color.loka_teal),
                    getColor(R.color.loka_cyan)
                ).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(dp(82), dp(64), Gravity.CENTER)
            )
        }
        content.addView(mark, LinearLayout.LayoutParams(dp(156), dp(156)).apply {
            bottomMargin = dp(26)
        })

        val wordmark = TextView(this).apply {
            val label = "LOKA AI"
            text = android.text.SpannableString(label).apply {
                setSpan(
                    android.text.style.ForegroundColorSpan(getColor(R.color.loka_teal_dark)),
                    5,
                    label.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            textSize = 30f
            letterSpacing = 0.18f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(getColor(R.color.loka_navy))
            gravity = Gravity.CENTER
        }
        content.addView(wordmark, matchWidthWrap())

        val taglineText = "Your instruction. My command."
        val tagline = TextView(this).apply {
            text = android.text.SpannableString(taglineText).apply {
                val accentStart = taglineText.indexOf("My command.")
                setSpan(
                    android.text.style.ForegroundColorSpan(getColor(R.color.loka_cyan)),
                    accentStart,
                    taglineText.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            textSize = 17f
            letterSpacing = 0.025f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
            setTextColor(getColor(R.color.loka_muted))
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
            contentDescription = taglineText
        }
        content.addView(tagline, matchWidthWrap())
        splash.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
        return splash
    }

    private fun switchTab(tab: WorkspaceTab) {
        if (tab != activeTab && isVoicePlaybackActive) stopActiveVoicePlayback()
        activeTab = tab
        val isActions = tab == WorkspaceTab.ACTIONS
        actionsPane.visibility = if (isActions) View.VISIBLE else View.GONE
        chatPane.visibility = if (isActions) View.GONE else View.VISIBLE

        actionsTabButton.background = if (isActions) getDrawable(R.drawable.glass_segment_active) else null
        actionsTabButton.setTextColor(getColor(if (isActions) R.color.loka_navy else R.color.loka_muted))

        chatTabButton.background = if (!isActions) getDrawable(R.drawable.glass_segment_active) else null
        chatTabButton.setTextColor(getColor(if (!isActions) R.color.loka_navy else R.color.loka_muted))

        if (!isActions) {
            chatScrollView.post { chatScrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun uiCopy(): UiCopy = UiStrings.forLanguage(selectedAssistantLanguage)

    private fun updateLanguagePreferenceLabel() {
        if (!::brandTitle.isInitialized || !::greetingText.isInitialized) return
        val language = selectedAssistantLanguage
        val languageChanged = appliedAssistantLanguage != null && appliedAssistantLanguage != language
        appliedAssistantLanguage = language
        greetingText.text = uiCopy().greeting
        brandTitle.contentDescription = "Loka AI. Choose assistant language. Current selection: ${language.displayName}."
        applyLocalizedUi()
        currentMedicalSafetyLevel?.let(::applyMedicalSafetyCopy)
        if (languageChanged &&
            ::newsResultsLayout.isInitialized &&
            newsResultsLayout.visibility == View.VISIBLE &&
            latestNewsItems.isNotEmpty()
        ) {
            translateLatestNewsForSelectedLanguage()
        }
    }

    private fun applyLocalizedUi() {
        val copy = uiCopy()
        if (::actionsTabButton.isInitialized) actionsTabButton.text = copy.actionsTab
        if (::chatTabButton.isInitialized) chatTabButton.text = copy.chatTab
        if (::notesButton.isInitialized) notesButton.text = copy.savedNotes
        if (::memoryBadge.isInitialized) memoryBadge.text = copy.memoryOn
        if (::clearChatButton.isInitialized) clearChatButton.text = copy.clear
        if (::chatInputEdit.isInitialized) chatInputEdit.hint = copy.chatHint
        if (::gatewayLogToggleButton.isInitialized && ::gatewayLogText.isInitialized) {
            val showing = gatewayLogText.visibility == View.VISIBLE
            gatewayLogToggleButton.text = if (showing) copy.hideNewsDetails else copy.newsDetails
        }
        if (::responseText.isInitialized && ::transcriptText.isInitialized && transcriptText.visibility != View.VISIBLE) {
            responseText.text = copy.initialPrompt
        }
        if (::statusText.isInitialized) renderState()
        if (::responseActionsLayout.isInitialized) updateMessageActionRowLabels(responseActionsLayout)
        if (::chatMessagesLayout.isInitialized) renderChatMessages()
    }

    private fun providerShortLabel(provider: AiProvider): String = when (provider) {
        AiProvider.GEMINI -> "Gemini"
        AiProvider.GROQ -> "Groq"
        AiProvider.OPENROUTER -> "OpenRtr"
        AiProvider.MISTRAL -> "Mistral"
        AiProvider.SARVAM -> "Sarvam"
        AiProvider.ON_DEVICE -> "Local"
    }

    private fun updateApiKeyButtonLabel() {
        if (!::apiKeyButton.isInitialized) return
        val settings = activeAiProviderSettings()
        val isCloudReady = settings.provider != AiProvider.ON_DEVICE && settings.hasUsableKey
        val autoFallbackLocal = !isOnline && settings.provider != AiProvider.ON_DEVICE
        apiKeyButton.text = when {
            settings.provider == AiProvider.ON_DEVICE -> "Local"
            autoFallbackLocal -> "Local (Offline)"
            isCloudReady -> "${providerShortLabel(settings.provider)} ✓"
            else -> "AI Key"
        }
        val highlightCloud = isCloudReady && isOnline
        apiKeyButton.setTextColor(getColor(if (highlightCloud) R.color.loka_cyan else R.color.loka_muted))
        apiKeyButton.background = roundedSurface(
            getColor(if (highlightCloud) R.color.loka_surface_alt else R.color.loka_surface),
            dp(16)
        )
        apiKeyButton.contentDescription = when {
            settings.provider == AiProvider.ON_DEVICE ->
                "On-device AI mode active. Tap to pick a free cloud AI provider or add your API key."
            autoFallbackLocal ->
                "No internet connection. Auto-fallback to Local on-device mode active."
            isCloudReady ->
                "${settings.provider.displayName} active. Tap to switch provider or update API key."
            else ->
                "${settings.provider.displayName} key not set. Tap to add your API key."
        }
    }

    private fun showApiKeyDialog() {
        val currentSettings = activeAiProviderSettings()
        var selectedProvider = currentSettings.provider
        val buildSarvamKey = SarvamKeyStore.getApiKey(this)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val helper = TextView(this).apply {
            text = "Choose a free or BYO AI provider for multi-step UI automation, NLU, and chat. Stored only on this device."
            textSize = 13f
            setTextColor(getColor(R.color.loka_muted))
        }
        container.addView(helper, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        val providerRows = mutableMapOf<AiProvider, Pair<TextView, TextView>>()
        val apiKeyInput = EditText(this).apply {
            hint = "Paste API Key"
            setText(
                if (selectedProvider == AiProvider.ON_DEVICE) ""
                else AiProviderPreferences.loadKeyForProvider(languagePreferences, selectedProvider, buildSarvamKey)
            )
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            setSingleLine(true)
            setTextColor(getColor(R.color.loka_navy))
            setHintTextColor(getColor(R.color.loka_muted))
        }
        val modelInput = EditText(this).apply {
            hint = "Model ID (optional override)"
            setText(AiProviderPreferences.loadModelForProvider(languagePreferences, selectedProvider))
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setTextColor(getColor(R.color.loka_navy))
            setHintTextColor(getColor(R.color.loka_muted))
        }

        fun refreshProviderSelectionUi() {
            AiProvider.entries.forEach { provider ->
                val pair = providerRows[provider] ?: return@forEach
                val isSelected = provider == selectedProvider
                pair.first.text = if (isSelected) "✓  ${provider.displayName}" else provider.displayName
                pair.first.setTextColor(getColor(if (isSelected) R.color.loka_teal_dark else R.color.loka_navy))
                pair.first.typeface = if (isSelected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                pair.second.text = provider.description
                (pair.first.parent as? LinearLayout)?.background = roundedSurface(
                    getColor(if (isSelected) R.color.loka_surface_alt else R.color.loka_surface),
                    dp(12)
                )
            }
            val needsKey = selectedProvider != AiProvider.ON_DEVICE
            apiKeyInput.isEnabled = needsKey
            modelInput.isEnabled = needsKey
            apiKeyInput.alpha = if (needsKey) 1f else 0.45f
            modelInput.alpha = if (needsKey) 1f else 0.45f
            if (needsKey) {
                apiKeyInput.hint = "${providerShortLabel(selectedProvider)} API Key"
                modelInput.hint = "Model (default: ${selectedProvider.defaultModel})"
            } else {
                apiKeyInput.hint = "No API key needed in On-Device mode"
                modelInput.hint = "No model needed in On-Device mode"
            }
        }

        AiProvider.entries.forEach { provider ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedProvider = provider
                    apiKeyInput.setText(
                        if (provider == AiProvider.ON_DEVICE) ""
                        else AiProviderPreferences.loadKeyForProvider(languagePreferences, provider, buildSarvamKey)
                    )
                    modelInput.setText(AiProviderPreferences.loadModelForProvider(languagePreferences, provider))
                    refreshProviderSelectionUi()
                }
            }
            val title = TextView(this).apply { textSize = 15f }
            val desc = TextView(this).apply {
                textSize = 11.5f
                setTextColor(getColor(R.color.loka_muted))
                setPadding(0, dp(2), 0, 0)
            }
            card.addView(title, matchWidthWrap())
            card.addView(desc, matchWidthWrap())
            providerRows[provider] = title to desc
            container.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
        }

        container.addView(apiKeyInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
            bottomMargin = dp(8)
        })
        container.addView(modelInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        refreshProviderSelectionUi()

        val scroll = ScrollView(this).apply {
            isFillViewport = false
            addView(container)
        }

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("AI Provider & API Key")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                val enteredKey = apiKeyInput.text.toString().trim()
                val enteredModel = modelInput.text.toString().trim()
                if (selectedProvider == AiProvider.ON_DEVICE) {
                    AiProviderPreferences.save(languagePreferences, AiProvider.ON_DEVICE, "", "")
                    Toast.makeText(this, "Switched to On-Device Only mode", Toast.LENGTH_SHORT).show()
                } else {
                    AiProviderPreferences.save(languagePreferences, selectedProvider, enteredKey, enteredModel)
                    if (selectedProvider == AiProvider.SARVAM) {
                        if (enteredKey.isEmpty()) SarvamKeyStore.clearKeys(this)
                        else SarvamKeyStore.saveKeys(this, enteredKey, "")
                    }
                    val statusMsg = if (enteredKey.isEmpty()) {
                        "${selectedProvider.displayName} saved without key — using on-device fallback"
                    } else {
                        "${selectedProvider.displayName} saved on device"
                    }
                    Toast.makeText(this, statusMsg, Toast.LENGTH_SHORT).show()
                }
                nluRouter = buildNluRouter()
                updateApiKeyButtonLabel()
            }
            .setNeutralButton("Use Local") { _, _ ->
                AiProviderPreferences.clearKey(languagePreferences, selectedProvider)
                if (selectedProvider == AiProvider.SARVAM) {
                    SarvamKeyStore.clearKeys(this)
                }
                AiProviderPreferences.save(languagePreferences, AiProvider.ON_DEVICE, "", "")
                nluRouter = buildNluRouter()
                updateApiKeyButtonLabel()
                Toast.makeText(this, "Switched to On-Device Only mode", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            styleLokaDialog(dialog)
            dialog.window?.clearFlags(
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            )
        }
        dialog.show()
    }

    private fun showLanguagePicker() {
        var pickerDialog: AlertDialog? = null
        val languageList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val languageScroll = ScrollView(this).apply {
            isFillViewport = false
            addView(languageList)
        }
        AssistantLanguage.values().forEach { language ->
            val isSelected = language == selectedAssistantLanguage
            val row = TextView(this).apply {
                text = if (isSelected) "✓    ${language.displayName}" else language.displayName
                textSize = 17f
                typeface = if (isSelected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                setTextColor(getColor(if (isSelected) R.color.loka_teal_dark else R.color.loka_navy))
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(52)
                setPadding(dp(16), 0, dp(16), 0)
                background = roundedSurface(
                    getColor(if (isSelected) R.color.loka_surface_alt else R.color.loka_surface),
                    dp(16)
                )
                isClickable = true
                isFocusable = true
                contentDescription = "Select ${language.displayName}${if (isSelected) ", selected" else ""}"
                setOnClickListener {
                    languagePreferences.edit().putString(LANGUAGE_PREFERENCE_KEY, language.name).apply()
                    updateLanguagePreferenceLabel()
                    pickerDialog?.dismiss()
                }
            }
            languageList.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }
        val availableHeight = (resources.displayMetrics.heightPixels - dp(240)).coerceAtLeast(dp(280))
        languageScroll.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            minOf(dp(480), availableHeight)
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle(uiCopy().languageDialogTitle)
            .setView(languageScroll)
            .setNegativeButton("Cancel", null)
            .create()
        pickerDialog = dialog
        dialog.setOnShowListener { styleLokaDialog(dialog) }
        dialog.show()
    }

    private fun preferredSpeechLanguage(): String = selectedAssistantLanguage.code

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
            RecordingState.PROCESSING -> if (uiAutomationActive) {
                uiAutomationCancelRequested = true
                responseText.text = "Stopping the current in-app task…"
            }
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
                deniedMessage = { mix ->
                    ResponseFormatter.notificationPermissionRequired(
                        mix,
                        selectedAssistantLanguage,
                        isDeliberatelyMixed(pendingActionSequence)
                    )
                }
            )
            CONTACTS_PERMISSION_REQUEST -> onContactsPermissionResult(
                granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            )
        }
    }

    private fun startListening() {
        voiceResponder.stop()
        lastActionReplyText = ""
        recordingState = RecordingState.LISTENING
        transcriptText.visibility = View.VISIBLE
        transcriptText.text = "Listening…"
        intentSummaryText.visibility = View.GONE
        renderState()
        speechToTextManager.startListening(
            isOnline = isOnline,
            preferredLanguageCode = selectedAssistantLanguage.code
        )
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
        if (pendingUiConfirmation != null) {
            handleUiConfirmationReply(transcript, sttLanguageCode)
            return
        }
        if (awaitingDeleteConfirmation && pendingActionSequence != null) {
            handleDeleteConfirmationReply(transcript, sttLanguageCode)
            return
        }
        lastActionReplyText = ""
        val activeClarification = clarificationSession.pending
        val effectiveTranscript: String
        val effectiveLangCode: String?
        if (activeClarification != null) {
            if (clarificationSession.isCancellation(transcript)) {
                clarificationSession.clear()
                val replyMix = resolveReplyMix(transcript, sttLanguageCode, activeClarification.languageMix)
                val replyLangCode = sttLanguageCode ?: activeClarification.sttLanguageCode
                val cancelledMsg = ResponseFormatter.clarificationCancelled(
                    replyMix,
                    selectedAssistantLanguage,
                    LanguageMixDetector.isDeliberatelyMixed(transcript)
                )
                transcriptText.text = transcript
                intentSummaryText.text = "${replyMix.displayName} · Cancelled"
                responseText.text = cancelledMsg
                voiceResponder.speak(
                    cancelledMsg,
                    replyMix,
                    isOnline = isOnline,
                    sttLanguageCode = replyLangCode ?: preferredSpeechLanguage()
                )
                recordingState = RecordingState.READY
                renderState()
                return
            }
            effectiveTranscript = clarificationSession.mergeFollowUp(transcript)
            effectiveLangCode = sttLanguageCode ?: activeClarification.sttLanguageCode
            clarificationSession.clear()
        } else {
            effectiveTranscript = transcript
            effectiveLangCode = sanitizeSttLanguageCode(transcript, sttLanguageCode)
        }

        transcriptText.text = transcript
        intentSummaryText.text = "Understanding your voice command…"
        responseText.text = ""
        clearLatestNewsPresentation()
        clearMedicalSafetyNotice()
        recordingState = RecordingState.PROCESSING
        renderState()
        nluExecutor.execute {
            deviceCapabilityManager.refreshProfile()
            val result = nluRouter.process(effectiveTranscript, effectiveLangCode, isOnline = isOnline)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                recordingState = RecordingState.READY
                applyParsedUtterance(result, effectiveLangCode, displayTranscript = transcript)
                renderState()
            }
        }
    }

    private fun applyParsedUtterance(
        result: ParsedUtterance,
        sttLanguageCode: String?,
        displayTranscript: String = result.originalText
    ) {
        MedicalSafetyAnalyzer.classify(
            result.originalText,
            sttLanguageCode,
            selectedAssistantLanguage
        )?.let { level ->
            showMedicalSafetyResponse(result, level, displayTranscript)
            return
        }
        lastActionReplyText = result.formattedResponse
        lastActionReplyMix = result.languageMix
        lastActionSpeechLanguageCode = sttLanguageCode ?: preferredSpeechLanguage()
        transcriptText.visibility = View.VISIBLE
        transcriptText.text = "“$displayTranscript”"
        intentSummaryText.visibility = View.VISIBLE
        intentSummaryText.text = result.intents.joinToString("  ·  ") { describeIntent(it) }
        responseText.text = result.formattedResponse
        if (result.intents.size == 1 && result.intents.first() is LokaIntent.Clarify) {
            clarificationSession.start(result.originalText, result.languageMix, sttLanguageCode)
        } else {
            clarificationSession.clear()
        }
        pendingActionSequence = ActionSequence(result, result.intents, result.assistantReply, sttLanguageCode)
        runNextAction()
    }

    private fun showMedicalSafetyResponse(
        result: ParsedUtterance,
        level: MedicalSafetyLevel,
        displayTranscript: String
    ) {
        pendingActionSequence = null
        lastCompletedActionSequence = null
        clarificationSession.clear()
        if (isVoicePlaybackActive) stopActiveVoicePlayback()
        transcriptText.visibility = View.VISIBLE
        transcriptText.text = "“$displayTranscript”"
        currentMedicalSafetyLevel = level
        applyMedicalSafetyCopy(level)
        lastActionReplyMix = result.languageMix
        lastActionSpeechLanguageCode = selectedAssistantLanguage.code
        voiceResponder.speak(
            lastActionReplyText,
            result.languageMix,
            isOnline = isOnline,
            sttLanguageCode = selectedAssistantLanguage.code
        )
        renderState()
    }

    private fun applyMedicalSafetyCopy(level: MedicalSafetyLevel) {
        val copy = uiCopy()
        val emergency = level == MedicalSafetyLevel.EMERGENCY
        val reply = if (emergency) copy.medicalEmergencyResponse else copy.medicalAdviceUnavailable
        intentSummaryText.visibility = View.VISIBLE
        intentSummaryText.text = copy.healthSafetyTitle
        responseText.text = reply
        lastActionReplyText = reply
        lastActionSpeechLanguageCode = selectedAssistantLanguage.code
        responseActionsLayout.visibility = View.VISIBLE

        medicalSafetyLayout.removeAllViews()
        medicalSafetyLayout.visibility = if (emergency) View.VISIBLE else View.GONE
        if (emergency) {
            medicalSafetyLayout.addView(createNearbyHospitalsAction(), matchWidthWrap())
        }
    }

    private fun clearMedicalSafetyNotice() {
        currentMedicalSafetyLevel = null
        if (::medicalSafetyLayout.isInitialized) {
            medicalSafetyLayout.removeAllViews()
            medicalSafetyLayout.visibility = View.GONE
        }
    }

    private fun createNearbyHospitalsAction(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(12), 0, dp(2))
        addView(TextView(this@MainActivity).apply {
            text = uiCopy().findNearbyHospitals
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.loka_teal_dark))
            minHeight = dp(48)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = roundedSurface(0x227C6AFF, dp(999))
            isClickable = true
            isFocusable = true
            contentDescription = uiCopy().findNearbyHospitals
            setOnClickListener { openNearbyHospitalsInMaps() }
        }, matchWidthWrap())
        addView(TextView(this@MainActivity).apply {
            text = uiCopy().mapsShowsPhotos
            textSize = 12f
            setTextColor(getColor(R.color.loka_muted))
            setPadding(dp(4), dp(7), dp(4), 0)
        }, matchWidthWrap())
    }

    private fun openNearbyHospitalsInMaps() {
        val uri = android.net.Uri.parse(
            "geo:0,0?q=${android.net.Uri.encode("hospital near me")}"
        )
        val googleMapsIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
            .setPackage("com.google.android.apps.maps")
        try {
            startActivity(googleMapsIntent)
            return
        } catch (_: android.content.ActivityNotFoundException) {
            val genericMapsIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
            try {
                startActivity(android.content.Intent.createChooser(genericMapsIntent, uiCopy().findNearbyHospitals))
            } catch (_: android.content.ActivityNotFoundException) {
                Toast.makeText(this, uiCopy().mapsUnavailable, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun runNextAction() {
        val sequence = pendingActionSequence ?: return
        while (sequence.nextActionIndex < sequence.actions.size) {
            val action = sequence.actions[sequence.nextActionIndex]
            if (action is LokaIntent.GetNews) {
                if (!isOnline) {
                    sequence.responses += ResponseFormatter.newsOffline(
                        sequence.utterance.languageMix,
                        selectedAssistantLanguage,
                        LanguageMixDetector.isDeliberatelyMixed(sequence.utterance.originalText)
                    )
                    sequence.allActionsSucceeded = false
                    sequence.nextActionIndex++
                    continue
                }
                fetchNews(sequence, action)
                return
            }
            if (action is LokaIntent.UiAutomate) {
                executeUiAutomate(sequence, action)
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
                        sequence.responses += ResponseFormatter.notificationPermissionRequired(
                            sequence.utterance.languageMix,
                            selectedAssistantLanguage,
                            isDeliberatelyMixed(sequence)
                        )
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
                    val prompt = actionResponseFormatter.format(
                        action,
                        sequence.utterance.languageMix,
                        selectedAssistantLanguage,
                        isDeliberatelyMixed(sequence)
                    )
                    val combined = (sequence.responses + prompt).joinToString(" ")
                    responseText.text = combined
                    lastActionReplyText = combined
                    lastActionReplyMix = sequence.utterance.languageMix
                    lastActionSpeechLanguageCode = sequence.sttLanguageCode ?: preferredSpeechLanguage()
                    voiceResponder.speak(
                        prompt,
                        sequence.utterance.languageMix,
                        isOnline = isOnline,
                        sttLanguageCode = sequence.sttLanguageCode ?: preferredSpeechLanguage()
                    )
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
            sequence.actions.none {
                it is LokaIntent.GetNews ||
                    it is LokaIntent.UiAutomate ||
                    it is LokaIntent.DeleteNote ||
                    it is LokaIntent.DeleteReminder
            } && sequence.preferredReply != null
        ) {
            sequence.preferredReply
        } else {
            sequence.responses.joinToString(" ")
        }
        lastActionReplyText = spokenResponse
        lastActionReplyMix = sequence.utterance.languageMix
        lastActionSpeechLanguageCode = sequence.sttLanguageCode ?: preferredSpeechLanguage()
        lastCompletedActionSequence = sequence
        val newsQuery = sequence.actions.filterIsInstance<LokaIntent.GetNews>().firstOrNull()?.query
        responseText.text = if (newsQuery != null && newsResultsLayout.visibility == View.VISIBLE) {
            ResponseFormatter.newsHeader(
                newsQuery,
                sequence.utterance.languageMix,
                selectedAssistantLanguage,
                isDeliberatelyMixed(sequence)
            )
        } else {
            spokenResponse
        }
        voiceResponder.speak(
            spokenResponse,
            sequence.utterance.languageMix,
            isOnline = isOnline,
            sttLanguageCode = sequence.sttLanguageCode ?: preferredSpeechLanguage()
        )
        pendingActionSequence = null
    }

    private fun executeUiAutomate(sequence: ActionSequence, action: LokaIntent.UiAutomate) {
        val service = LokaAccessibilityService.instance
        if (service == null) {
            val msg = ResponseFormatter.uiAutomationEnableService(sequence.utterance.languageMix)
            finishUiAutomation(sequence, msg, false)
            val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Enable Accessibility Agent")
                .setMessage("LOKA needs your permission to inspect and operate accessible controls in other apps. You can turn it off in Android Accessibility Settings at any time.")
                .setPositiveButton("Open Settings") { _, _ ->
                    startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                .setNegativeButton("Later", null)
                .create()
            dialog.setOnShowListener { styleLokaDialog(dialog) }
            dialog.show()
            return
        }

        if (UiAutomationPolicy.containsCredentialValue(action.instruction)) {
            finishUiAutomation(sequence, ResponseFormatter.uiAutomationCredentialBlocked(sequence.utterance.languageMix), false)
            return
        }

        val useCurrentApp = action.appQuery.isBlank() || action.appQuery.equals("this app", true) ||
            action.appQuery.contains("current app", true)
        if (!useCurrentApp && (UiAutomationPolicy.isSensitiveTargetName(action.appQuery) ||
                UiAutomationPolicy.isSensitivePackage(action.appQuery))) {
            finishUiAutomation(sequence, ResponseFormatter.uiAutomationSensitiveBlocked(sequence.utterance.languageMix), false)
            return
        }
        val requestedPackage = if (useCurrentApp) service.foregroundPackageName() else null
        if (requestedPackage != null && UiAutomationPolicy.isSensitivePackage(requestedPackage)) {
            finishUiAutomation(sequence, ResponseFormatter.uiAutomationSensitiveBlocked(sequence.utterance.languageMix), false)
            return
        }
        if (useCurrentApp && (requestedPackage.isNullOrBlank() || requestedPackage == packageName)) {
            val msg = ResponseFormatter.uiAutomationTargetClarification(sequence.utterance.languageMix)
            finishUiAutomation(sequence, msg, false)
            return
        }
        if (useCurrentApp) {
            val launcher = packageManager.getLaunchIntentForPackage(requestedPackage!!)
            if (launcher == null) {
                val msg = ResponseFormatter.uiAutomationTargetUnavailable(sequence.utterance.languageMix)
                finishUiAutomation(sequence, msg, false)
                return
            }
            launcher.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { startActivity(launcher) }.isFailure) {
                val msg = ResponseFormatter.uiAutomationTargetUnavailable(sequence.utterance.languageMix)
                finishUiAutomation(sequence, msg, false)
                return
            }
        } else {
            val launched = localActionExecutor.launchApp(this, action.appQuery)
            if (launched == null) {
                sequence.responses += ResponseFormatter.appNotFound(
                    action.appQuery,
                    sequence.utterance.languageMix,
                    selectedAssistantLanguage,
                    isDeliberatelyMixed(sequence)
                )
                sequence.allActionsSucceeded = false
                sequence.nextActionIndex++
                runNextAction()
                return
            }
        }

        uiAutomationCancelRequested = false
        uiAutomationActive = true
        recordingState = RecordingState.PROCESSING
        intentSummaryText.text = "In-app task · ${action.instruction}"
        responseText.text = ResponseFormatter.uiAutomationStarting(action.appQuery.takeUnless { useCurrentApp }, sequence.utterance.languageMix)
        voiceResponder.speak(responseText.text.toString(), sequence.utterance.languageMix, isOnline,
            sequence.sttLanguageCode ?: preferredSpeechLanguage())
        renderState()
        nluExecutor.execute {
            val outcome = runCatching { runUiAutomationLoop(sequence, action, service, requestedPackage) }
                .getOrElse { error ->
                    android.util.Log.e(
                        "LokaAccessibility",
                        "UI automation failed (${error.javaClass.simpleName})"
                    )
                    UiAutomationOutcome(ResponseFormatter.uiAutomationFailed(sequence.utterance.languageMix), false)
                }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                uiAutomationActive = false
                if (outcome.confirmation != null) {
                    pendingUiConfirmation = outcome.confirmation
                    responseText.text = ResponseFormatter.uiAutomationConfirmation(sequence.utterance.languageMix)
                    recordingState = RecordingState.READY
                    startActivity(android.content.Intent(this, MainActivity::class.java).addFlags(
                        android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                    ))
                    voiceResponder.speak(responseText.text.toString(), sequence.utterance.languageMix, isOnline,
                        sequence.sttLanguageCode ?: preferredSpeechLanguage())
                    intentSummaryText.text = "Confirmation required"
                    renderState()
                } else {
                    finishUiAutomation(sequence, outcome.response, outcome.succeeded, stopSequence = outcome.finalActionReady)
                }
            }
        }
    }

    private fun runUiAutomationLoop(
        sequence: ActionSequence,
        action: LokaIntent.UiAutomate,
        service: LokaAccessibilityService,
        expectedPackage: String?,
        approvedStep: PendingUiConfirmation? = null
    ): UiAutomationOutcome {
        val run = UiAutomationRunState()
        val history = mutableListOf<String>()
        val deadline = System.currentTimeMillis() + UI_AUTOMATION_TIMEOUT_MS
        var snapshot = if (expectedPackage == null) service.awaitForegroundPackage() else {
            service.awaitScreenUpdate(null)
        }
        if (expectedPackage != null) {
            val launchDeadline = System.currentTimeMillis() + UI_AUTOMATION_APP_WAIT_MS
            while (snapshot?.packageName != expectedPackage && System.currentTimeMillis() < launchDeadline && !uiAutomationCancelRequested) {
                snapshot = service.awaitScreenUpdate(snapshot?.fingerprint, 700L)
            }
            if (snapshot?.packageName != expectedPackage) {
                return UiAutomationOutcome(ResponseFormatter.uiAutomationTargetUnavailable(sequence.utterance.languageMix), false)
            }
        }
        snapshot ?: return UiAutomationOutcome(ResponseFormatter.uiAutomationUnreadable(sequence.utterance.languageMix), false)
        android.util.Log.d("LokaAccessibility", "Loop start initialPkg=${snapshot.packageName} nodes=${snapshot.nodes.size}")
        if (snapshot.packageName == packageName) {
            return UiAutomationOutcome(ResponseFormatter.uiAutomationTargetUnavailable(sequence.utterance.languageMix), false)
        }
        val targetPackage = snapshot.packageName
        val automationPackage = targetPackage
        if (UiAutomationPolicy.isSensitivePackage(targetPackage) || UiAutomationPolicy.isSensitiveScreen(snapshot)) {
            return UiAutomationOutcome(ResponseFormatter.uiAutomationSensitiveBlocked(sequence.utterance.languageMix), false)
        }
        val startingFingerprint = snapshot.fingerprint
        var approvedSignature: String? = if (approvedStep != null && approvedStep.snapshot.fingerprint == snapshot.fingerprint) {
            uiPlanSignature(approvedStep.snapshot, approvedStep.plan)
        } else null

        while (run.canContinue() && System.currentTimeMillis() < deadline) {
            if (uiAutomationCancelRequested) {
                return UiAutomationOutcome(ResponseFormatter.uiAutomationCancelled(sequence.utterance.languageMix), false)
            }
            val current = service.captureScreenNodes()
                ?: return UiAutomationOutcome(ResponseFormatter.uiAutomationUnreadable(sequence.utterance.languageMix), false)
            if (current.packageName != automationPackage) {
                return UiAutomationOutcome(ResponseFormatter.uiAutomationAppChanged(sequence.utterance.languageMix), false)
            }
            if (UiAutomationPolicy.isSensitivePackage(current.packageName) || UiAutomationPolicy.isSensitiveScreen(current)) {
                return UiAutomationOutcome(ResponseFormatter.uiAutomationSensitiveBlocked(sequence.utterance.languageMix), false)
            }
            var activeSnapshot: ScreenSnapshot = current
            android.util.Log.d(
                "LokaAccessibility",
                "Step ${run.steps + 1} screen pkg=${activeSnapshot.packageName} nodes=${activeSnapshot.nodes.size}"
            )

            val triedOnScreen = run.triedNodesFor(activeSnapshot.fingerprint)
            val rawPlan = if (approvedStep != null && run.steps == 0 && approvedStep.snapshot.fingerprint == activeSnapshot.fingerprint) {
                approvedStep.plan
            } else if (isOnline && hasRemoteAiClient()) {
                try {
                    aiClientRouter.chooseNextUiStep(action.instruction, activeSnapshot, history, triedOnScreen)
                } catch (err: Exception) {
                    android.util.Log.w(
                        "LokaAccessibility",
                        "Planner step failed (${err.javaClass.simpleName}); retrying once on fresh snapshot"
                    )
                    val fresh = service.captureScreenNodes()
                    if (fresh != null) {
                        activeSnapshot = fresh
                        try {
                            aiClientRouter.chooseNextUiStep(action.instruction, fresh, history, run.triedNodesFor(fresh.fingerprint))
                        } catch (_: Exception) {
                            chooseLocalUiStep(action.instruction, fresh, run.triedNodesFor(fresh.fingerprint), run.navigationDepth, hasTypedSearch = history.any { it.contains("TYPE ") })
                        }
                    } else {
                        chooseLocalUiStep(action.instruction, activeSnapshot, triedOnScreen, run.navigationDepth, hasTypedSearch = history.any { it.contains("TYPE ") })
                    }
                }
            } else {
                chooseLocalUiStep(action.instruction, activeSnapshot, triedOnScreen, run.navigationDepth, hasTypedSearch = history.any { it.contains("TYPE ") })
            }
            snapshot = activeSnapshot
            var plan = if (rawPlan.status == UiPlanStatus.STUCK) {
                val localPlan = chooseLocalUiStep(
                    action.instruction,
                    activeSnapshot,
                    triedOnScreen,
                    run.navigationDepth,
                    hasTypedSearch = history.any { it.contains("TYPE ") }
                )
                if (localPlan.status != UiPlanStatus.STUCK) {
                    android.util.Log.d("LokaAccessibility", "Planner stuck; exploring locally with ${localPlan.actionType} node=${localPlan.nodeId}")
                    localPlan
                } else rawPlan
            } else rawPlan
            android.util.Log.d(
                "LokaAccessibility",
                "Step ${run.steps + 1} plan status=${plan.status} action=${plan.actionType} node=${plan.nodeId} inputPresent=${plan.inputText != null}"
            )
            if (uiAutomationCancelRequested) {
                return UiAutomationOutcome(ResponseFormatter.uiAutomationCancelled(sequence.utterance.languageMix), false)
            }
            when (plan.status) {
                UiPlanStatus.DONE -> {
                    val evidenceNode = plan.evidenceNodeId?.let { id -> snapshot.nodes.firstOrNull { it.id == id } }
                    val finalActionPlan = evidenceNode?.let { evidence ->
                        UiStepPlan(UiPlanStatus.CONTINUE, UiActionType.CLICK, evidence.id, null, false, plan.reason, "")
                    }
                    if (finalActionPlan != null && UiAutomationPolicy.isUserFinalAction(action.instruction, finalActionPlan, evidenceNode)) {
                        return UiAutomationOutcome(
                            ResponseFormatter.uiAutomationFinalActionReady(sequence.utterance.languageMix),
                            true,
                            finalActionReady = true
                        )
                    }
                    if (UiAutomationPolicy.goalVerified(action.instruction, snapshot, plan.evidenceNodeId, startingFingerprint)) {
                        return UiAutomationOutcome(ResponseFormatter.uiAutomationVerified(action.instruction, sequence.utterance.languageMix), true)
                    }
                    history += "Planner reported DONE without matching observable evidence; continue checking."
                    run.record(UiActionRecord(run.steps + 1, snapshot.fingerprint, UiActionType.NONE, plan.evidenceNodeId, "unverified_done"))
                    continue
                }
                UiPlanStatus.STUCK -> return UiAutomationOutcome(ResponseFormatter.uiAutomationStuck(sequence.utterance.languageMix), false)
                UiPlanStatus.ASK_CONFIRMATION, UiPlanStatus.CONTINUE -> Unit
            }

            var node = plan.nodeId?.let { id -> snapshot.nodes.firstOrNull { it.id == id } }
            if (UiAutomationPolicy.isUserFinalAction(action.instruction, plan, node)) {
                android.util.Log.i("LokaAccessibility", "Leaving final user action for user")
                return UiAutomationOutcome(
                    ResponseFormatter.uiAutomationFinalActionReady(sequence.utterance.languageMix),
                    true,
                    finalActionReady = true
                )
            }
            val signature = uiPlanSignature(snapshot, plan)
            if (run.shouldStopRepeating(snapshot.fingerprint, plan.actionType, plan.nodeId)) {
                android.util.Log.w("LokaAccessibility", "Step ${run.steps + 1} repeat detected for node=${plan.nodeId}")
                val alreadyWarned = run.records.count {
                    it.screenFingerprint == snapshot.fingerprint &&
                        it.action == plan.actionType &&
                        it.nodeId == plan.nodeId &&
                        it.outcome == "skipped_repeat"
                } > 0
                if (!alreadyWarned) {
                    run.record(UiActionRecord(run.steps + 1, snapshot.fingerprint, plan.actionType, plan.nodeId, "skipped_repeat"))
                    val hintMsg = if (plan.actionType == UiActionType.CLICK && node?.editable == true) {
                        "Node ${plan.nodeId} is an already-open editable input! Use action=TYPE with input_text instead of CLICK."
                    } else {
                        "Node ${plan.nodeId} was already executed without a screen change. Pick a different control or use TYPE."
                    }
                    history += "Step ${run.steps}: $hintMsg"
                    continue
                }
                val fallbackPlan = chooseLocalUiStep(action.instruction, snapshot, triedOnScreen, navigationDepth = 0)
                if (fallbackPlan.status == UiPlanStatus.CONTINUE && fallbackPlan.nodeId != plan.nodeId) {
                    android.util.Log.d("LokaAccessibility", "Step ${run.steps + 1} advancing via local fallback node=${fallbackPlan.nodeId}")
                    plan = fallbackPlan
                    node = plan.nodeId?.let { id -> snapshot.nodes.firstOrNull { it.id == id } }
                } else {
                    return UiAutomationOutcome(ResponseFormatter.uiAutomationStuck(sequence.utterance.languageMix), false)
                }
            }
            if (signature != approvedSignature && UiAutomationPolicy.requiresConfirmation(action.instruction, plan, node)) {
                return UiAutomationOutcome(
                    response = "",
                    succeeded = false,
                    confirmation = PendingUiConfirmation(sequence, action, targetPackage, snapshot, plan)
                )
            }
            val validationError = UiAutomationPolicy.validateAction(plan, snapshot, action.instruction)
            if (validationError != null) {
                android.util.Log.w("LokaAccessibility", "Step ${run.steps + 1} validationError=$validationError")
                history += "Rejected ${plan.actionType}: $validationError"
                run.record(UiActionRecord(run.steps + 1, snapshot.fingerprint, plan.actionType, plan.nodeId, "rejected"))
                if (plan.status == UiPlanStatus.ASK_CONFIRMATION) {
                    return UiAutomationOutcome(ResponseFormatter.uiAutomationStuck(sequence.utterance.languageMix), false)
                }
                continue
            }
            if (signature == approvedSignature) approvedSignature = null
            val target = node
            val safeImeSubmit = plan.submit && UiAutomationPolicy.maySubmitIme(action.instruction, target)
            runOnUiThread { responseText.text = "Looking for the relevant control…" }
            val succeeded = service.executeAction(
                actionType = plan.actionType,
                nodeId = plan.nodeId,
                inputText = plan.inputText,
                expectedFingerprint = snapshot.fingerprint,
                expectedResourceId = target?.resourceId,
                expectedText = target?.text?.takeIf(String::isNotBlank),
                submit = safeImeSubmit
            )
            val isUrlSubmit = plan.actionType == UiActionType.TYPE &&
                safeImeSubmit &&
                plan.inputText?.contains('.') == true &&
                !plan.inputText.contains(' ')
            if (succeeded && isUrlSubmit) {
                Thread.sleep(1_400L)
            }
            val waitTimeout = if (isUrlSubmit) 4_500L else if (safeImeSubmit) 3_500L else 2_500L
            val nextSnapshot = if (succeeded) service.awaitScreenUpdate(snapshot.fingerprint, waitTimeout) else service.captureScreenNodes()
            if (nextSnapshot != null && UiAutomationPolicy.isSensitivePackage(nextSnapshot.packageName)) {
                return UiAutomationOutcome(ResponseFormatter.uiAutomationSensitiveBlocked(sequence.utterance.languageMix), false)
            }
            if (nextSnapshot != null && nextSnapshot.packageName != automationPackage) {
                return UiAutomationOutcome(ResponseFormatter.uiAutomationAppChanged(sequence.utterance.languageMix), false)
            }
            val changed = succeeded && nextSnapshot != null && nextSnapshot.fingerprint != snapshot.fingerprint
            val outcome = when {
                !succeeded -> "failed"
                changed -> "changed"
                else -> "unchanged"
            }
            android.util.Log.d("LokaAccessibility", "Step ${run.steps + 1} executed=$succeeded outcome=$outcome nextPkg=${nextSnapshot?.packageName}")
            run.record(UiActionRecord(run.steps + 1, snapshot.fingerprint, plan.actionType, plan.nodeId, outcome,
                nextSnapshot?.fingerprint))
            val typedPart = plan.inputText?.let { " [text entered]" }.orEmpty()
            history += "Step ${run.steps}: ${plan.actionType}$typedPart on node ${plan.nodeId ?: -1} -> $outcome."
            if (nextSnapshot != null) snapshot = nextSnapshot
        }
        return if (uiAutomationCancelRequested) {
            UiAutomationOutcome(ResponseFormatter.uiAutomationCancelled(sequence.utterance.languageMix), false)
        } else if (System.currentTimeMillis() >= deadline) {
            UiAutomationOutcome(ResponseFormatter.uiAutomationTimeout(sequence.utterance.languageMix), false)
        } else {
            UiAutomationOutcome(ResponseFormatter.uiAutomationLimit(sequence.utterance.languageMix), false)
        }
    }

    private fun uiPlanSignature(snapshot: ScreenSnapshot, plan: UiStepPlan): String =
        "${snapshot.fingerprint}|${plan.actionType}|${plan.nodeId}"

    private fun chooseLocalUiStep(
        goal: String,
        snapshot: ScreenSnapshot,
        triedNodeIds: Set<Int> = emptySet(),
        navigationDepth: Int = 0,
        hasTypedSearch: Boolean = true
    ): UiStepPlan {
        val requiresSearchType = Regex("""(?i)\bsearch\b""").containsMatchIn(goal)
        val evidence = if (!requiresSearchType || hasTypedSearch) {
            snapshot.nodes.firstOrNull { UiAutomationPolicy.goalVerified(goal, snapshot, it.id) }
        } else null
        if (evidence != null) return UiStepPlan(UiPlanStatus.DONE, UiActionType.NONE, null, null, false,
            "The current screen exposes matching goal evidence.", "", evidence.id)
        val terms = UiAutomationPolicy.meaningfulTokens(goal)
        val untriedEnabled = snapshot.nodes.filter { it.enabled && it.id !in triedNodeIds }
        val candidates = untriedEnabled.mapNotNull { node ->
            val label = listOfNotNull(node.parentText, node.text, node.resourceId, node.hint).joinToString(" ").lowercase(Locale.ROOT)
            val score = terms.count { it in label }
            if (score == 0) null else node to score
        }.sortedByDescending { it.second }
        val match = candidates.firstOrNull()?.first
        if (match != null) {
            val step = when {
                match.clickable -> UiActionType.CLICK
                match.scrollable -> UiActionType.SCROLL_DOWN
                else -> null
            }
            if (step != null) return UiStepPlan(UiPlanStatus.CONTINUE, step, match.id, null, false,
                "A visible control matches part of the goal.", "")
        }
        val searchOrNav = untriedEnabled.firstOrNull { node ->
            node.clickable && listOfNotNull(node.parentText, node.text, node.resourceId, node.hint).joinToString(" ")
                .contains(Regex("(?i)\\b(search|settings|menu|preferences|more|advanced|general|system)\\b"))
        }
        if (searchOrNav != null) {
            return UiStepPlan(UiPlanStatus.CONTINUE, UiActionType.CLICK, searchOrNav.id, null, false,
                "Exploring search or navigation menu.", "")
        }
        val scrollable = untriedEnabled.firstOrNull { it.scrollable }
        if (scrollable != null) return UiStepPlan(UiPlanStatus.CONTINUE, UiActionType.SCROLL_DOWN, scrollable.id,
            null, false, "Searching another visible section.", "")
        if (navigationDepth > 0) {
            return UiStepPlan(UiPlanStatus.CONTINUE, UiActionType.BACK, null, null, false,
                "Backtracking from current submenu.", "")
        }
        return UiStepPlan(UiPlanStatus.STUCK, UiActionType.NONE, null, null, false,
            "No relevant accessible control is visible.", "")
    }

    private fun finishUiAutomation(sequence: ActionSequence, message: String, succeeded: Boolean, stopSequence: Boolean = false) {
        uiAutomationActive = false
        uiAutomationCancelRequested = false
        recordingState = RecordingState.READY
        sequence.responses += message
        sequence.allActionsSucceeded = sequence.allActionsSucceeded && succeeded
        sequence.nextActionIndex = if (stopSequence) sequence.actions.size else sequence.nextActionIndex + 1
        responseText.text = (sequence.responses).joinToString(" ")
        renderState()
        runNextAction()
    }

    private fun handleUiConfirmationReply(transcript: String, sttLanguageCode: String?) {
        val pending = pendingUiConfirmation ?: return
        when (UiAutomationPolicy.parseExplicitConfirmation(transcript)) {
            null -> {
                val prompt = ResponseFormatter.uiAutomationConfirmationClarification(pending.sequence.utterance.languageMix)
                responseText.text = prompt
                recordingState = RecordingState.READY
                renderState()
                voiceResponder.speak(prompt, pending.sequence.utterance.languageMix, isOnline,
                    sttLanguageCode ?: pending.sequence.sttLanguageCode ?: preferredSpeechLanguage())
            }
            false -> {
                pendingUiConfirmation = null
                finishUiAutomation(
                    pending.sequence,
                    ResponseFormatter.uiAutomationCancelled(pending.sequence.utterance.languageMix),
                    false
                )
            }
            true -> {
                pendingUiConfirmation = null
                uiAutomationCancelRequested = false
                uiAutomationActive = true
                recordingState = RecordingState.PROCESSING
                renderState()
                packageManager.getLaunchIntentForPackage(pending.targetPackage)?.let { intent ->
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { startActivity(intent) }
                }
                nluExecutor.execute {
                    val resumedService = LokaAccessibilityService.instance
                    val resumed = if (resumedService == null) {
                        UiAutomationOutcome(ResponseFormatter.uiAutomationUnreadable(pending.sequence.utterance.languageMix), false)
                    } else runUiAutomationLoop(
                        pending.sequence, pending.action, resumedService, pending.targetPackage, pending
                    )
                    runOnUiThread {
                        if (resumed.confirmation != null) {
                            uiAutomationActive = false
                            pendingUiConfirmation = resumed.confirmation
                            recordingState = RecordingState.READY
                            responseText.text = ResponseFormatter.uiAutomationConfirmation(pending.sequence.utterance.languageMix)
                            startActivity(android.content.Intent(this, MainActivity::class.java).addFlags(
                                android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                            ))
                            voiceResponder.speak(responseText.text.toString(), pending.sequence.utterance.languageMix, isOnline,
                                pending.sequence.sttLanguageCode ?: preferredSpeechLanguage())
                            renderState()
                        } else finishUiAutomation(
                            pending.sequence,
                            resumed.response,
                            resumed.succeeded,
                            stopSequence = resumed.finalActionReady
                        )
                    }
                }
            }
        }
    }

    private fun clearLatestNewsPresentation() {
        newsTranslationGeneration++
        latestNewsItems = emptyList()
        displayedNewsItems = emptyList()
        latestNewsQuery = null
        latestNewsSequence = null
        latestNewsResponseIndex = null
        if (::newsResultsLayout.isInitialized) {
            newsResultsLayout.removeAllViews()
            newsResultsLayout.visibility = View.GONE
        }
    }

    private fun fetchNews(sequence: ActionSequence, action: LokaIntent.GetNews) {
        responseText.text = actionResponseFormatter.format(
            action,
            sequence.utterance.languageMix,
            selectedAssistantLanguage,
            isDeliberatelyMixed(sequence)
        )
        clearLatestNewsPresentation()
        recordingState = RecordingState.PROCESSING
        renderState()
        val newsLanguageCode = selectedAssistantLanguage.code
        newsExecutor.execute {
            val result = restrictedNewsGateway.fetch(action.query, newsLanguageCode)
            runOnUiThread {
                if (isFinishing || isDestroyed || pendingActionSequence !== sequence) return@runOnUiThread
                when (result) {
                    is NewsFetchResult.Success -> {
                        gatewayLogToggleButton.visibility = View.VISIBLE
                        gatewayLogText.text = "Query sent: ${result.query}\nURL sent: ${result.requestUrl}"
                        latestNewsItems = result.items
                        displayedNewsItems = result.items
                        latestNewsQuery = result.query
                        latestNewsSequence = sequence
                        latestNewsResponseIndex = sequence.responses.size
                        showNewsItems(result.items, uiCopy().newsTranslating)
                        translateLatestNewsForSelectedLanguage()
                    }
                    is NewsFetchResult.Failure -> {
                        recordingState = RecordingState.READY
                        gatewayLogToggleButton.visibility = View.VISIBLE
                        gatewayLogText.text = if (result.requestUrl.isBlank()) {
                            "No request sent. The news query was empty after sanitization."
                        } else {
                            "Query sent: ${result.query}\nURL sent: ${result.requestUrl}\nResult: ${result.reason.name.lowercase(Locale.ROOT)}"
                        }
                        sequence.responses += if (!isOnline || result.reason == NewsFetchResult.Reason.NETWORK) {
                            ResponseFormatter.newsOffline(
                                sequence.utterance.languageMix,
                                selectedAssistantLanguage,
                                LanguageMixDetector.isDeliberatelyMixed(sequence.utterance.originalText)
                            )
                        } else {
                            ResponseFormatter.newsUnavailable(
                                sequence.utterance.languageMix,
                                selectedAssistantLanguage,
                                LanguageMixDetector.isDeliberatelyMixed(sequence.utterance.originalText)
                            )
                        }
                        sequence.allActionsSucceeded = false
                    }
                }
                if (result is NewsFetchResult.Failure) {
                    sequence.nextActionIndex++
                    runNextAction()
                    renderState()
                }
            }
        }
    }

    private fun translateLatestNewsForSelectedLanguage() {
        val items = latestNewsItems
        val query = latestNewsQuery ?: return
        if (items.isEmpty()) return
        val language = selectedAssistantLanguage
        val requestGeneration = ++newsTranslationGeneration
        val useRemote = isOnline && hasRemoteAiClient()
        // Without a key the original headlines are shown; non-English users are told a key is needed.
        val keyMissingNote = if (!useRemote && language != AssistantLanguage.ENGLISH) {
            org.loka.lite.speech.AssistantReplyStrings.forLanguage(language).apiKeyMissing
        } else {
            null
        }
        showNewsItems(displayedNewsItems.ifEmpty { items }, if (!useRemote) keyMissingNote else uiCopy().newsTranslating)

        newsExecutor.execute {
            val translationResult = if (!useRemote) {
                Result.success(items)
            } else {
                try {
                    Result.success(aiClientRouter.translateNewsItems(items, language))
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
            translationResult.exceptionOrNull()?.let { error ->
                android.util.Log.w("LokaAI", "News translation failed: ${error.javaClass.simpleName}", error)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed ||
                    requestGeneration != newsTranslationGeneration ||
                    language != selectedAssistantLanguage ||
                    items !== latestNewsItems ||
                    query != latestNewsQuery
                ) return@runOnUiThread

                val translatedItems = translationResult.getOrNull()
                displayedNewsItems = translatedItems ?: items
                showNewsItems(
                    displayedNewsItems,
                    keyMissingNote ?: if (translatedItems == null) uiCopy().newsTranslationUnavailable else null
                )
                val sequence = latestNewsSequence
                val responseIndex = latestNewsResponseIndex
                val response = translatedItems?.let {
                    val summary = ResponseFormatter.newsSummary(
                        query,
                        it,
                        sequence?.utterance?.languageMix ?: LanguageMix.ENGLISH,
                        language,
                        sequence?.let(::isDeliberatelyMixed) ?: false
                    )
                    if (keyMissingNote != null) "$summary $keyMissingNote" else summary
                } ?: uiCopy().newsTranslationUnavailable
                if (sequence != null && responseIndex != null) {
                    when {
                        responseIndex == sequence.responses.size -> sequence.responses += response
                        responseIndex in sequence.responses.indices -> sequence.responses[responseIndex] = response
                        else -> android.util.Log.w("LokaAI", "News response index is no longer available")
                    }
                    if (translatedItems == null) sequence.allActionsSucceeded = false
                }

                if (sequence != null &&
                    pendingActionSequence === sequence &&
                    sequence.actions.getOrNull(sequence.nextActionIndex) is LokaIntent.GetNews
                ) {
                    recordingState = RecordingState.READY
                    sequence.nextActionIndex++
                    runNextAction()
                } else {
                    updateCompletedNewsReply(sequence, query)
                }
                renderState()
            }
        }
    }

    private fun updateCompletedNewsReply(sequence: ActionSequence?, query: String) {
        if (sequence == null || lastCompletedActionSequence !== sequence) return
        lastActionReplyText = sequence.responses.joinToString(" ")
        lastActionSpeechLanguageCode = selectedAssistantLanguage.code
        responseText.text = ResponseFormatter.newsHeader(
            query,
            sequence.utterance.languageMix,
            selectedAssistantLanguage,
            isDeliberatelyMixed(sequence)
        )
    }

    private fun showNewsItems(items: List<NewsItem>, translationNotice: String? = null) {
        newsResultsLayout.removeAllViews()
        if (items.isEmpty()) {
            newsResultsLayout.visibility = View.GONE
            return
        }
        newsResultsLayout.visibility = View.VISIBLE
        translationNotice?.let { notice ->
            newsResultsLayout.addView(TextView(this).apply {
                text = notice
                textSize = 12f
                setTextColor(getColor(R.color.loka_muted))
                setPadding(dp(4), dp(10), dp(4), dp(2))
            }, matchWidthWrap())
        }
        items.take(3).forEachIndexed { index, item ->
            val card = createNewsCard(item, index)
            newsResultsLayout.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = if (index == 0) dp(12) else dp(8)
            })
        }

        if (items.size > 3) {
            val copy = uiCopy()
            val viewMoreButton = TextView(this).apply {
                text = copy.viewAllStories.replace("{count}", items.size.coerceAtMost(10).toString())
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(getColor(R.color.loka_teal_dark))
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = roundedSurface(0x227C6AFF, dp(999))
                isClickable = true
                isFocusable = true
                setOnClickListener { showMoreNewsDialog(items.take(10)) }
            }
            newsResultsLayout.addView(viewMoreButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            })
        }
    }

    private fun createNewsCard(item: NewsItem, index: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedSurface(getColor(R.color.loka_surface_alt), dp(18))
            elevation = dp(2).toFloat()
            isClickable = item.articleUrl != null
            isFocusable = item.articleUrl != null
            contentDescription = buildString {
                append("Story ${index + 1}: ${item.title}.")
                if (item.summary.isNotBlank()) append(" ${item.summary}.")
                if (item.source.isNotBlank()) append(" Source: ${item.source}.")
                if (item.articleUrl != null) append(" Open article.")
            }
            item.articleUrl?.let { articleUrl -> setOnClickListener { openNewsArticle(articleUrl) } }
            if (item.articleUrl != null) {
                foreground = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x22FFFFFF),
                    null,
                    null
                )
            }
        }
        val image = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_menu_gallery)
            setColorFilter(getColor(R.color.loka_muted))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setBackgroundColor(getColor(R.color.loka_surface))
            contentDescription = if (item.imageIsPublisherIcon) {
                "Publisher icon for ${item.source}"
            } else {
                "News image for ${item.title}"
            }
            clipToOutline = true
            background = roundedSurface(getColor(R.color.loka_surface), dp(12))
        }
        row.addView(image, LinearLayout.LayoutParams(dp(96), dp(96)).apply { rightMargin = dp(14) })

        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        details.addView(TextView(this).apply {
            text = "${index + 1}. ${item.title}"
            textSize = 15.5f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_navy))
            setLineSpacing(dp(2).toFloat(), 1f)
        }, matchWidthWrap())
        if (item.summary.isNotBlank()) {
            details.addView(TextView(this).apply {
                text = item.summary
                textSize = 13f
                setTextColor(getColor(R.color.loka_muted))
                setPadding(0, dp(5), 0, 0)
                setLineSpacing(dp(2).toFloat(), 1f)
            }, matchWidthWrap())
        }
        if (item.source.isNotBlank()) {
            details.addView(TextView(this).apply {
                text = if (item.articleUrl != null) "${item.source}  ↗" else item.source
                textSize = 11f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(getColor(R.color.loka_teal_dark))
                setPadding(dp(9), dp(5), dp(9), dp(5))
                background = roundedSurface(0x227C6AFF, dp(999))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
        }
        row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        item.imageUrl?.let { imageUrl ->
            newsImageExecutor.execute {
                val bitmap = NewsImageLoader.load(imageUrl)
                if (bitmap != null) runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        image.clearColorFilter()
                        image.scaleType = ImageView.ScaleType.CENTER_CROP
                        image.setImageBitmap(bitmap)
                    }
                }
            }
        }
        return row
    }

    private fun createSpeechStopButton(): ImageButton = ImageButton(this).apply {
        setImageResource(R.drawable.ic_stop)
        imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
        scaleType = ImageView.ScaleType.CENTER
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = getDrawable(R.drawable.loka_stop_button)
        contentDescription = "Stop Loka's voice"
        setOnClickListener { voiceResponder.stop() }
    }

    private fun showMoreNewsDialog(items: List<NewsItem>) {
        val copy = uiCopy()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(6))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(TextView(this).apply {
            text = copy.moreNews
            textSize = 20f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_navy))
        }, matchWidthWrap())
        heading.addView(TextView(this).apply {
            text = copy.latestStories
            textSize = 13f
            setTextColor(getColor(R.color.loka_muted))
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        }, matchWidthWrap())
        header.addView(heading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(10)
        })
        header.addView(TextView(this).apply {
            text = copy.storiesCount.replace("{count}", items.size.coerceAtMost(10).toString())
            textSize = 11f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_teal_dark))
            setPadding(dp(9), dp(6), dp(9), dp(6))
            background = roundedSurface(0x227C6AFF, dp(999))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = dp(8)
        })
        header.addView(createSpeechStopButton(), LinearLayout.LayoutParams(dp(42), dp(42)))
        content.addView(header, matchWidthWrap())
        content.addView(TextView(this).apply {
            text = copy.tapStoryToOpenSource
            textSize = 12f
            setTextColor(getColor(R.color.loka_muted))
            setPadding(0, dp(8), 0, dp(12))
        }, matchWidthWrap())
        content.addView(View(this).apply {
            setBackgroundColor(0x22FFFFFF)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            bottomMargin = dp(12)
        })

        val cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.take(10).forEachIndexed { index, item ->
            cards.addView(createNewsCard(item, index), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(9)
            })
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            addView(cards, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        content.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, minOf(dp(520), (resources.displayMetrics.heightPixels * 0.58f).toInt())))

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setView(content)
            .setPositiveButton(copy.close, null)
            .create()
        dialog.setOnShowListener {
            styleLokaDialog(dialog)
            dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    private fun openNewsArticle(url: String) {
        try {
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open this news article.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun executeLocalAction(action: LokaIntent, languageMix: org.loka.lite.engine.LanguageMix): ActionResult = try {
        val rawTranscript = pendingActionSequence?.utterance?.originalText
        val isMixed = rawTranscript?.let(LanguageMixDetector::isDeliberatelyMixed) == true
        val formatted = actionResponseFormatter.format(
            action,
            languageMix,
            selectedAssistantLanguage,
            isMixed
        )
        when (action) {
            is LokaIntent.DirectAnswer -> ActionResult(action.reply, true)
            LokaIntent.OpenSnakeGame -> {
                startActivity(android.content.Intent(this, SnakeGameActivity::class.java))
                ActionResult(formatted, true)
            }
            is LokaIntent.UiAutomate,
            is LokaIntent.GetNews,
            is LokaIntent.Clarify,
            is LokaIntent.Unknown -> ActionResult(formatted, true)
            else -> {
                val execResult = executionCoordinator.execute(
                    activityContext = this,
                    intent = action,
                    formattedResponse = formatted,
                    rawTranscript = rawTranscript,
                    canReadContacts = true
                )
                val deleteCount = execResult.affectedItemCount
                val uiMessage = if (
                    deleteCount != null &&
                    (action is LokaIntent.DeleteNote || action is LokaIntent.DeleteReminder)
                ) {
                    ResponseFormatter.deleteConfirmed(
                        deleteCount,
                        action is LokaIntent.DeleteReminder,
                        languageMix,
                        selectedAssistantLanguage,
                        isMixed
                    )
                } else when (execResult.status) {
                    ExecutionOutcomeStatus.UNSUPPORTED -> when (action) {
                        is LokaIntent.OpenApp -> ResponseFormatter.appNotFound(action.appQuery, languageMix, selectedAssistantLanguage, isMixed)
                        is LokaIntent.SearchInApp -> ResponseFormatter.appSearchUnsupported(action.appQuery, languageMix, selectedAssistantLanguage, isMixed)
                        else -> execResult.message
                    }
                    ExecutionOutcomeStatus.FAILED -> when (action) {
                        is LokaIntent.OpenApp -> ResponseFormatter.appNotFound(action.appQuery, languageMix, selectedAssistantLanguage, isMixed)
                        is LokaIntent.SearchInApp -> ResponseFormatter.appSearchUnavailable(action.appQuery, languageMix, selectedAssistantLanguage, isMixed)
                        else -> ResponseFormatter.localActionFailed(languageMix, selectedAssistantLanguage, isMixed)
                    }
                    ExecutionOutcomeStatus.PARTIAL_SUCCESS -> when (action) {
                        is LokaIntent.SendWhatsAppMessage -> ResponseFormatter.messageShareFallback(action.contactQuery, languageMix, selectedAssistantLanguage, isMixed)
                        else -> execResult.message
                    }
                    ExecutionOutcomeStatus.NEEDS_USER_ACTION -> when (action) {
                        is LokaIntent.SendWhatsAppMessage -> formatted
                        else -> execResult.message
                    }
                    ExecutionOutcomeStatus.SUCCESS -> formatted
                    ExecutionOutcomeStatus.PERMISSION_REQUIRED,
                    ExecutionOutcomeStatus.VERIFICATION_FAILED -> execResult.message
                }
                ActionResult(uiMessage, execResult.isSuccessful)
            }
        }
    } catch (_: Exception) {
        ActionResult(ResponseFormatter.localActionFailed(languageMix, selectedAssistantLanguage, isDeliberatelyMixed(pendingActionSequence)), false)
    }

    private fun executeWhatsAppMessage(
        action: LokaIntent.SendWhatsAppMessage,
        languageMix: org.loka.lite.engine.LanguageMix,
        canReadContacts: Boolean
    ): ActionResult = when (localActionExecutor.openWhatsAppPrefill(this, action.contactQuery, action.message, canReadContacts)) {
        WhatsAppOpenResult.PREFILLED_IN_WHATSAPP -> ActionResult(actionResponseFormatter.format(action, languageMix), true)
        WhatsAppOpenResult.SHARE_SHEET -> ActionResult(
            ResponseFormatter.messageShareFallback(action.contactQuery, languageMix, selectedAssistantLanguage, isDeliberatelyMixed(pendingActionSequence)),
            false
        )
        WhatsAppOpenResult.UNAVAILABLE -> ActionResult(
            ResponseFormatter.localActionFailed(languageMix, selectedAssistantLanguage, isDeliberatelyMixed(pendingActionSequence)),
            false
        )
    }

    private fun handleDeleteConfirmationReply(transcript: String, sttLanguageCode: String? = null) {
        recordingState = RecordingState.READY
        val sequence = pendingActionSequence ?: run {
            awaitingDeleteConfirmation = false
            renderState()
            return
        }
        val action = sequence.actions.getOrNull(sequence.nextActionIndex)
        val mix = resolveReplyMix(transcript, sttLanguageCode, sequence.utterance.languageMix)
        val replyLangCode = sttLanguageCode ?: sequence.sttLanguageCode
        transcriptText.text = transcript
        fun reprompt() {
            val rePrompt = actionResponseFormatter.format(
                action ?: LokaIntent.Unknown(""),
                mix,
                selectedAssistantLanguage,
                isDeliberatelyMixed(sequence)
            )
            responseText.text = rePrompt
            voiceResponder.speak(
                rePrompt,
                mix,
                isOnline = isOnline,
                sttLanguageCode = replyLangCode ?: preferredSpeechLanguage()
            )
        }

        when (ConfirmationReplyParser.parse(transcript)) {
            ConfirmationReply.CONFIRM -> if (action is LokaIntent.DeleteNote || action is LokaIntent.DeleteReminder) {
                awaitingDeleteConfirmation = false
                val result = executeLocalAction(action, mix)
                sequence.responses += result.response
                sequence.allActionsSucceeded = sequence.allActionsSucceeded && result.succeeded
                sequence.nextActionIndex++
                pendingActionSequence = sequence.copy(
                    utterance = sequence.utterance.copy(languageMix = mix),
                    sttLanguageCode = replyLangCode
                )
                runNextAction()
            } else {
                reprompt()
            }
            ConfirmationReply.CANCEL -> {
                awaitingDeleteConfirmation = false
                sequence.responses += ResponseFormatter.deleteCancelled(mix, selectedAssistantLanguage, isDeliberatelyMixed(sequence))
                sequence.allActionsSucceeded = false
                sequence.nextActionIndex++
                pendingActionSequence = sequence.copy(
                    utterance = sequence.utterance.copy(languageMix = mix),
                    sttLanguageCode = replyLangCode
                )
                runNextAction()
            }
            ConfirmationReply.UNKNOWN -> reprompt()
        }
        renderState()
    }

    private fun sanitizeSttLanguageCode(transcript: String, sttLanguageCode: String?): String? {
        val isPureAsciiEnglish = selectedAssistantLanguage == AssistantLanguage.ENGLISH &&
            LanguageMixDetector.detect(transcript) == LanguageMix.ENGLISH &&
            transcript.none { it.code > 127 }
        return if (isPureAsciiEnglish && sttLanguageCode?.startsWith("hi", ignoreCase = true) == true) {
            AssistantLanguage.ENGLISH.code
        } else {
            sttLanguageCode
        }
    }

    private fun resolveReplyMix(
        transcript: String,
        sttLanguageCode: String?,
        fallback: LanguageMix
    ): LanguageMix {
        val detected = LanguageMixDetector.detect(transcript)
        if (detected != LanguageMix.ENGLISH) return detected
        val hasNonAscii = transcript.any { it.code > 127 }
        return when {
            sttLanguageCode?.startsWith("kn", ignoreCase = true) == true &&
                (hasNonAscii || selectedAssistantLanguage == AssistantLanguage.KANNADA) -> LanguageMix.KANNADA_ENGLISH
            sttLanguageCode?.startsWith("hi", ignoreCase = true) == true &&
                (hasNonAscii || selectedAssistantLanguage == AssistantLanguage.HINDI) -> LanguageMix.HINGLISH
            sttLanguageCode?.startsWith("en", ignoreCase = true) == true -> LanguageMix.ENGLISH
            else -> fallback
        }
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
            val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Saved notes")
                .setMessage("No notes saved yet.")
                .setPositiveButton("Close", null)
                .create()
            dialog.setOnShowListener { styleLokaDialog(dialog) }
            dialog.show()
            return
        }

        var notesDialog: AlertDialog? = null
        val noteList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        notes.forEach { note ->
            noteList.addView(createNoteRow(note) {
                notesDialog?.dismiss()
                showNoteOptions(note)
            }, matchWidthWrap())
        }
        val scroll = ScrollView(this).apply {
            addView(noteList)
            isFillViewport = false
        }
        notesDialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Saved notes (${notes.size})")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .create()
        notesDialog.setOnShowListener { styleLokaDialog(notesDialog) }
        notesDialog.show()
    }

    private fun showNoteOptions(note: NoteEntity) {
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Note")
            .setMessage(note.content)
            .setPositiveButton("Copy") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("LOKA Note", note.content))
                Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Delete") { _, _ ->
                localActionExecutor.deleteNotes(note.content)
                Toast.makeText(this, "Note deleted", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Back") { _, _ -> showSavedNotes() }
            .create()
        dialog.setOnShowListener { styleLokaDialog(dialog) }
        dialog.show()
    }

    private fun styleLokaDialog(dialog: AlertDialog) {
        dialog.window?.setBackgroundDrawable(getDrawable(R.drawable.conversation_card))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(getColor(R.color.loka_teal_dark))
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(getColor(R.color.loka_recording))
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(getColor(R.color.loka_muted))
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(getColor(R.color.loka_muted))
    }

    private fun createNoteRow(note: NoteEntity, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = getDrawable(R.drawable.conversation_card)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        row.addView(TextView(this).apply {
            text = note.content
            textSize = 16f
            setTextColor(getColor(R.color.loka_navy))
        }, matchWidthWrap())
        row.addView(TextView(this).apply {
            text = Instant.ofEpochMilli(note.createdAtMillis)
                .atZone(ZoneId.systemDefault())
                .format(intentTimeFormatter)
            textSize = 13f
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
            "Reminder · ${intent.title} · $formattedTime"
        }
        is LokaIntent.SaveNote -> "Note saved"
        is LokaIntent.DeleteNote -> "Delete note"
        is LokaIntent.DeleteReminder -> "Delete reminder"
        is LokaIntent.OpenApp -> "Open ${intent.appQuery}"
        LokaIntent.OpenSnakeGame -> "Open Snake game"
        is LokaIntent.SearchInApp -> "Search ${intent.appQuery}"
        is LokaIntent.UiAutomate -> "In-app · ${intent.instruction}"
        is LokaIntent.SendWhatsAppMessage -> "WhatsApp · ${intent.contactQuery}"
        is LokaIntent.GetNews -> "News · ${intent.query}"
        is LokaIntent.OpenMaps -> "Maps · ${intent.query}"
        is LokaIntent.DirectAnswer -> "Answer"
        is LokaIntent.Clarify -> "Clarifying"
        is LokaIntent.Unknown -> "Unrecognized"
    }

    private fun renderState() {
        val copy = uiCopy()
        val (label, listening) = when (recordingState) {
            RecordingState.READY -> (if (isOnline) copy.ready else copy.offlineReady) to false
            RecordingState.LISTENING -> (if (isOnline) copy.listening else "${copy.listening} · ${copy.offlineReady}") to true
            RecordingState.PROCESSING -> (if (isOnline) copy.working else "${copy.offlineReady} · ${copy.working}") to false
        }
        statusText.text = label
        statusDot.background = ovalDrawable(
            getColor(
                when {
                    listening -> R.color.loka_recording
                    !isOnline -> R.color.loka_muted
                    recordingState == RecordingState.PROCESSING -> R.color.loka_teal_dark
                    else -> R.color.loka_cyan
                }
            )
        )
        pushToTalkButton.isEnabled = recordingState != RecordingState.PROCESSING || uiAutomationActive
        pushToTalkButton.alpha = if (recordingState == RecordingState.PROCESSING && !uiAutomationActive) 0.6f else 1f
        pushToTalkButton.setStopState(listening || uiAutomationActive)
        pushToTalkButton.background = getDrawable(
            when (recordingState) {
                RecordingState.READY -> R.drawable.loka_mic_button
                RecordingState.LISTENING -> R.drawable.loka_mic_button_listening
                RecordingState.PROCESSING -> R.drawable.loka_mic_button_processing
            }
        )
        pushToTalkButton.contentDescription = when (recordingState) {
            RecordingState.READY -> "Push to talk. Tap once to start listening."
            RecordingState.LISTENING -> "Listening. Tap to stop."
            RecordingState.PROCESSING -> if (uiAutomationActive) "Tap to stop in-app navigation." else "Processing your request."
        }
        micCaptionText.text = when (recordingState) {
            RecordingState.READY -> copy.tapToSpeak
            RecordingState.LISTENING -> copy.listeningTapToFinish
            RecordingState.PROCESSING -> if (uiAutomationActive) "Working in another app · Tap to stop" else copy.processingAction
        }
        if (listening) {
            startMicPulse()
        } else {
            stopMicPulse()
            val haloColor = getColor(
                if (recordingState == RecordingState.READY) R.color.loka_teal else R.color.loka_cyan
            )
            micHaloView.background = ovalDrawable(
                Color.argb(32, Color.red(haloColor), Color.green(haloColor), Color.blue(haloColor))
            )
            micHaloView.alpha = 0.45f
        }
        if (::chatMicButton.isInitialized) {
            chatMicButton.isEnabled = recordingState != RecordingState.PROCESSING
        }
        if (::responseActionsLayout.isInitialized) {
            responseActionsLayout.visibility = if (
                activeTab == WorkspaceTab.ACTIONS &&
                recordingState == RecordingState.READY &&
                lastActionReplyText.isNotBlank()
            ) View.VISIBLE else View.GONE
            chatMicButton.alpha = if (recordingState == RecordingState.PROCESSING) 0.55f else 1f
            chatMicButton.setImageResource(
                if (listening) R.drawable.ic_stop else R.drawable.ic_voice_waveform
            )
            chatMicButton.background = getDrawable(
                when (recordingState) {
                    RecordingState.READY -> R.drawable.loka_pill_button
                    RecordingState.LISTENING -> R.drawable.loka_mic_button_listening
                    RecordingState.PROCESSING -> R.drawable.loka_mic_button_processing
                }
            )
        }
    }

    private fun startMicPulse() {
        if (micPulseAnimator?.isRunning == true) return
        micHaloView.background = ovalDrawable(0x3D_FB7185)
        micHaloView.alpha = 0.85f
        micPulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            micHaloView,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1.18f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.18f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.85f, 0.15f)
        ).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun stopMicPulse() {
        micPulseAnimator?.cancel()
        micPulseAnimator = null
        micHaloView.scaleX = 1f
        micHaloView.scaleY = 1f
        micHaloView.alpha = 0f
    }

    private fun activeChat(): ChatThread {
        if (chatThreads.isEmpty()) {
            chatThreads += ChatThread(id = "chat-1", title = "Chat 1")
            activeChatId = "chat-1"
        }
        return chatThreads.firstOrNull { it.id == activeChatId } ?: chatThreads.first().also {
            activeChatId = it.id
        }
    }

    private fun updateChatThreadLabel() {
        if (::chatThreadButton.isInitialized) {
            chatThreadButton.text = "${activeChat().title}  ▾"
        }
    }

    private fun loadChatHistory() {
        chatThreads.clear()
        val threadsRaw = languagePreferences.getString(CHAT_THREADS_KEY, null)
        if (threadsRaw != null) {
            try {
                val arr = JSONArray(threadsRaw)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id").ifBlank { "chat-${i + 1}" }
                    val title = obj.optString("title").ifBlank { "Chat ${i + 1}" }
                    val msgs = mutableListOf<ChatEntry>()
                    val msgArr = obj.optJSONArray("messages")
                    if (msgArr != null) {
                        for (j in 0 until msgArr.length()) {
                            val m = msgArr.getJSONObject(j)
                            val role = m.optString("role")
                            val text = m.optString("text")
                            if ((role == "user" || role == "assistant") && text.isNotBlank()) {
                                val safetyName = m.optString("medicalSafetyLevel")
                                val safetyLevel = MedicalSafetyLevel.values().firstOrNull { it.name == safetyName }
                                msgs += ChatEntry(role, text, safetyLevel)
                            }
                        }
                    }
                    chatThreads += ChatThread(id, title, msgs)
                }
            } catch (_: Exception) {
                chatThreads.clear()
            }
        }
        if (chatThreads.isEmpty()) {
            val legacy = mutableListOf<ChatEntry>()
            val legacyRaw = languagePreferences.getString(CHAT_HISTORY_KEY, null)
            if (legacyRaw != null) {
                try {
                    val array = JSONArray(legacyRaw)
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        val role = obj.optString("role")
                        val text = obj.optString("text")
                        if ((role == "user" || role == "assistant") && text.isNotBlank()) {
                            legacy += ChatEntry(role, text)
                        }
                    }
                } catch (_: Exception) {
                }
            }
            chatThreads += ChatThread("chat-1", "Chat 1", legacy)
        }
        activeChatId = languagePreferences.getString(ACTIVE_CHAT_ID_KEY, null)
            ?.takeIf { id -> chatThreads.any { it.id == id } }
            ?: chatThreads.first().id
    }

    private fun saveChatHistory() {
        val arr = JSONArray()
        chatThreads.forEach { thread ->
            val msgs = JSONArray()
            thread.messages.takeLast(MAX_CHAT_MESSAGES).forEach { entry ->
                msgs.put(
                    JSONObject()
                        .put("role", entry.role)
                        .put("text", entry.text)
                        .put("medicalSafetyLevel", entry.medicalSafetyLevel?.name ?: JSONObject.NULL)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", thread.id)
                    .put("title", thread.title)
                    .put("messages", msgs)
            )
        }
        languagePreferences.edit()
            .putString(CHAT_THREADS_KEY, arr.toString())
            .putString(ACTIVE_CHAT_ID_KEY, activeChatId)
            .apply()
    }

    private fun renderChatMessages() {
        updateChatThreadLabel()
        if (!::chatMessagesLayout.isInitialized) return
        chatMessagesLayout.removeAllViews()
        chatPlaybackRows.clear()
        val thread = activeChat()
        val messages = thread.messages
        val threadPlaybackPrefix = "$CHAT_PLAYBACK_PREFIX${thread.id}:"
        val currentPlaybackKey = activePlaybackKey
        val playbackMessageIndex = currentPlaybackKey?.substringAfterLast(':')?.toIntOrNull()
        if (
            isVoicePlaybackActive &&
            currentPlaybackKey?.startsWith(CHAT_PLAYBACK_PREFIX) == true &&
            (!currentPlaybackKey.startsWith(threadPlaybackPrefix) ||
                playbackMessageIndex == null ||
                playbackMessageIndex !in messages.indices)
        ) {
            stopActiveVoicePlayback()
        }
        if (messages.isEmpty()) {
            val emptyCard = TextView(this).apply {
                text = "This chat remembers your thread so you can ask follow-up questions by voice or text.\n\nThe main Actions button stays stateless and never retains memory."
                textSize = 15f
                setLineSpacing(dp(4).toFloat(), 1f)
                setTextColor(getColor(R.color.loka_muted))
                setPadding(dp(20), dp(20), dp(20), dp(20))
                setBackgroundResource(R.drawable.conversation_card)
            }
            chatMessagesLayout.addView(emptyCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
            return
        }
        messages.forEachIndexed { index, entry ->
            val playbackKey = chatPlaybackKey(thread.id, index)
            chatMessagesLayout.addView(createChatBubble(entry, playbackKey))
        }
        chatScrollView.post { chatScrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun createChatBubble(entry: ChatEntry, playbackKey: String): View {
        val isUser = entry.role == "user"
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isUser) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }
        val bubble = TextView(this).apply {
            text = entry.text
            textSize = 15f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(getColor(R.color.loka_navy))
            setTextIsSelectable(true)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            maxWidth = (resources.displayMetrics.widthPixels * (if (isUser) 0.78f else 0.70f)).toInt()
            setBackgroundResource(if (isUser) R.drawable.chat_bubble_user else R.drawable.chat_bubble_assistant)
        }
        val messageColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        messageColumn.addView(bubble, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        if (!isUser) {
            messageColumn.addView(createMessageActionRow(
                playbackKey = playbackKey,
                onPlay = { replayChatMessage(entry.text, playbackKey) },
                onCopy = { copyMessageToClipboard(entry.text) },
                trackChatPlayback = true
            ), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
            if (entry.medicalSafetyLevel == MedicalSafetyLevel.EMERGENCY) {
                messageColumn.addView(createNearbyHospitalsAction(), LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(4)
                })
            }
        }
        if (isUser) {
            wrapper.addView(messageColumn)
        } else {
            val assistantMark = ImageView(this).apply {
                setImageResource(R.drawable.ic_voice_waveform)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(4), dp(4), dp(4), dp(4))
                background = getDrawable(R.drawable.chat_avatar_glass)
                contentDescription = "Loka AI"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            }
            wrapper.addView(assistantMark, LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                marginEnd = dp(8)
                topMargin = dp(2)
            })
            wrapper.addView(messageColumn)
        }
        return wrapper
    }

    private fun createMessageActionRow(
        playbackKey: String,
        onPlay: () -> Unit,
        onCopy: () -> Unit,
        trackChatPlayback: Boolean = false
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = playbackKey
            setPadding(0, dp(2), 0, dp(2))
            addView(messageActionButton("play", onPlay))
            addView(messageActionButton("copy", onCopy),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8)
                })
        }
        if (trackChatPlayback) {
            chatPlaybackRows.getOrPut(playbackKey) { mutableListOf() }.add(row)
        }
        updateMessageActionRowLabels(row)
        return row
    }

    private fun messageActionButton(actionName: String, action: () -> Unit): TextView =
        TextView(this).apply {
            textSize = 13f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.loka_teal_dark))
            gravity = Gravity.CENTER
            minHeight = dp(40)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = getDrawable(R.drawable.message_action_button)
            isClickable = true
            isFocusable = true
            tag = actionName
            setOnClickListener { action() }
        }

    private fun updateMessageActionRowLabels(row: LinearLayout) {
        val copy = uiCopy()
        val rowKey = row.tag as? String
        val isPlaying = isVoicePlaybackActive && rowKey == activePlaybackKey
        for (index in 0 until row.childCount) {
            val button = row.getChildAt(index) as? TextView ?: continue
            val isPlay = button.tag == "play"
            val label = when {
                !isPlay -> copy.copy
                isPlaying -> copy.stop
                else -> copy.play
            }
            button.text = when {
                !isPlay -> "▣ $label"
                isPlaying -> "■ $label"
                else -> "▶ $label"
            }
            button.setTextColor(getColor(
                if (isPlay && isPlaying) R.color.loka_recording else R.color.loka_teal_dark
            ))
            button.contentDescription = if (isPlay) {
                if (isPlaying) "$label playback" else "$label message"
            } else {
                "$label entire message"
            }
        }
    }

    private fun handleSpeechPlaybackState(isPlaying: Boolean) {
        isVoicePlaybackActive = isPlaying
        if (isPlaying) {
            if (activePlaybackKey == null) {
                activePlaybackKey = when (activeTab) {
                    WorkspaceTab.ACTIONS -> ACTION_PLAYBACK_KEY
                    WorkspaceTab.CHAT -> {
                        val thread = activeChat()
                        val replyIndex = thread.messages.indexOfLast { it.role == "assistant" }
                        if (replyIndex >= 0) chatPlaybackKey(thread.id, replyIndex) else null
                    }
                }
            }
        } else {
            activePlaybackKey = null
        }
        updatePlaybackActionRows()
    }

    private fun updatePlaybackActionRows() {
        if (::responseActionsLayout.isInitialized) {
            updateMessageActionRowLabels(responseActionsLayout)
        }
        chatPlaybackRows.values.flatten().forEach(::updateMessageActionRowLabels)
    }

    private fun toggleVoicePlayback(
        playbackKey: String,
        text: String,
        languageMix: LanguageMix,
        speechLanguageCode: String?
    ) {
        if (text.isBlank()) return
        if (isVoicePlaybackActive && activePlaybackKey == playbackKey) {
            stopActiveVoicePlayback()
            return
        }
        activePlaybackKey = playbackKey
        isVoicePlaybackActive = true
        updatePlaybackActionRows()
        voiceResponder.speak(text, languageMix, isOnline, speechLanguageCode)
    }

    private fun stopActiveVoicePlayback() {
        activePlaybackKey = null
        isVoicePlaybackActive = false
        voiceResponder.stop()
        updatePlaybackActionRows()
    }

    private fun chatPlaybackKey(threadId: String, messageIndex: Int): String =
        "$CHAT_PLAYBACK_PREFIX$threadId:$messageIndex"

    private fun replayLastActionReply() {
        if (lastActionReplyText.isBlank()) return
        toggleVoicePlayback(
            playbackKey = ACTION_PLAYBACK_KEY,
            text = lastActionReplyText,
            languageMix = lastActionReplyMix,
            speechLanguageCode = lastActionSpeechLanguageCode ?: preferredSpeechLanguage()
        )
    }

    private fun replayChatMessage(text: String, playbackKey: String) {
        val mix = resolveReplyMix(text, null, LanguageMix.ENGLISH)
        val speechLanguage = if (LanguageMixDetector.isDeliberatelyMixed(text)) {
            when (mix) {
                LanguageMix.HINGLISH -> AssistantLanguage.HINDI.code
                LanguageMix.KANNADA_ENGLISH -> AssistantLanguage.KANNADA.code
                LanguageMix.ENGLISH -> selectedAssistantLanguage.code
            }
        } else {
            selectedAssistantLanguage.code
        }
        toggleVoicePlayback(playbackKey, text, mix, speechLanguage)
    }

    private fun copyMessageToClipboard(text: String) {
        if (text.isBlank()) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("LOKA message", text))
        Toast.makeText(this, uiCopy().copied, Toast.LENGTH_SHORT).show()
    }

    private fun sendChatMessage(
        overrideMessage: String? = null,
        fromVoice: Boolean = false,
        sttLanguageCode: String? = null
    ) {
        if (isChatSending) return
        val message = (overrideMessage ?: chatInputEdit.text.toString()).trim()
        if (message.isEmpty()) return
        val thread = activeChat()
        val medicalSafetyLevel = MedicalSafetyAnalyzer.classify(
            message,
            selectedLanguage = selectedAssistantLanguage
        )
        if (medicalSafetyLevel != null) {
            chatInputEdit.setText("")
            thread.messages += ChatEntry("user", message)
            val reply = if (medicalSafetyLevel == MedicalSafetyLevel.EMERGENCY) {
                uiCopy().medicalEmergencyResponse
            } else {
                uiCopy().medicalAdviceUnavailable
            }
            thread.messages += ChatEntry("assistant", reply, medicalSafetyLevel)
            saveChatHistory()
            renderChatMessages()
            if (fromVoice) {
                voiceResponder.speak(
                    reply,
                    LanguageMixDetector.detect(message),
                    isOnline = isOnline,
                    sttLanguageCode = selectedAssistantLanguage.code
                )
            }
            return
        }
        val hasRemoteAi = hasRemoteAiClient()
        // Always execute concrete local device actions (notes, reminders, apps, maps, news, snake)
        // even when using Cloud AI in Chat mode.
        val preParsedLocal = offlinePipeline.process(
            message,
            sttLanguageCode ?: selectedAssistantLanguage.code
        )
        val hasConcreteLocalAction = preParsedLocal.intents.any {
            it !is LokaIntent.Unknown && it !is LokaIntent.DirectAnswer && it !is LokaIntent.Clarify
        }
        if (hasConcreteLocalAction) {
            chatInputEdit.setText("")
            thread.messages += ChatEntry("user", message)
            applyParsedUtterance(preParsedLocal, sttLanguageCode, displayTranscript = message)
            val summary = preParsedLocal.formattedResponse.ifBlank { "Executed on device." }
            thread.messages += ChatEntry("assistant", summary)
            saveChatHistory()
            renderChatMessages()
            return
        }
        if (!isOnline || !hasRemoteAi) {
            chatInputEdit.setText("")
            thread.messages += ChatEntry("user", message)
            val localParsed = nluRouter.process(
                message,
                sttLanguageCode ?: selectedAssistantLanguage.code,
                isOnline = false
            )
            val reply = if (localParsed.intent is LokaIntent.Unknown &&
                activeAiProviderSettings().provider != AiProvider.ON_DEVICE &&
                !hasRemoteAi
            ) {
                org.loka.lite.speech.AssistantReplyStrings.forLanguage(selectedAssistantLanguage).apiKeyMissing
            } else {
                localParsed.formattedResponse
            }
            thread.messages += ChatEntry("assistant", reply)
            saveChatHistory()
            renderChatMessages()
            if (fromVoice) {
                voiceResponder.speak(
                    reply,
                    localParsed.languageMix,
                    isOnline = false,
                    sttLanguageCode = selectedAssistantLanguage.code
                )
            }
            return
        }
        chatInputEdit.setText("")
        val priorHistory = thread.messages.map { it.role to it.text }
        thread.messages += ChatEntry("user", message)
        saveChatHistory()
        renderChatMessages()

        isChatSending = true
        chatSendButton.isEnabled = false
        chatSendButton.alpha = 0.55f

        nluExecutor.execute {
            val reply = try {
                val rawReply = aiClientRouter.chat(priorHistory, message, OffsetDateTime.now().toString())
                val userDeliberatelyMixed = LanguageMixDetector.isDeliberatelyMixed(message)
                val unexpectedNativeScript = !userDeliberatelyMixed &&
                    OfflineLanguageNormalizer.containsForeignNativeScript(rawReply, selectedAssistantLanguage)
                if (unexpectedNativeScript) {
                    aiClientRouter.chat(
                        priorHistory,
                        "$message (Reply strictly in ${selectedAssistantLanguage.displayName} using its native script.)",
                        OffsetDateTime.now().toString()
                    )
                } else {
                    rawReply
                }
            } catch (_: Exception) {
                org.loka.lite.speech.AssistantReplyStrings
                    .forLanguage(selectedAssistantLanguage).chatUnavailable
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                isChatSending = false
                chatSendButton.isEnabled = true
                chatSendButton.alpha = 1f
                thread.messages += ChatEntry("assistant", reply)
                if (fromVoice) {
                    activePlaybackKey = chatPlaybackKey(thread.id, thread.messages.lastIndex)
                }
                saveChatHistory()
                renderChatMessages()
                if (fromVoice) {
                    val safeLangCode = sanitizeSttLanguageCode(message, sttLanguageCode)
                    val replyMix = resolveReplyMix(reply, safeLangCode, LanguageMix.ENGLISH)
                    voiceResponder.speak(
                        reply,
                        replyMix,
                        isOnline = isOnline,
                        sttLanguageCode = safeLangCode ?: preferredSpeechLanguage()
                    )
                }
            }
        }
    }

    private fun showChatThreadsDialog() {
        val current = activeChat()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        var dialog: AlertDialog? = null
        chatThreads.forEach { thread ->
            val selected = thread.id == current.id
            val row = TextView(this).apply {
                text = if (selected) "✓  ${thread.title} (${thread.messages.size})" else "${thread.title} (${thread.messages.size})"
                textSize = 16f
                typeface = if (selected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                setTextColor(getColor(if (selected) R.color.loka_teal_dark else R.color.loka_navy))
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundedSurface(getColor(if (selected) R.color.loka_surface_alt else R.color.loka_surface), dp(14))
                setOnClickListener {
                    activeChatId = thread.id
                    saveChatHistory()
                    renderChatMessages()
                    dialog?.dismiss()
                }
            }
            container.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }
        val scroll = ScrollView(this).apply { addView(container) }
        dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Chats")
            .setView(scroll)
            .setPositiveButton("+ New chat") { _, _ ->
                val newIndex = chatThreads.size + 1
                val newThread = ChatThread(id = "chat-${System.currentTimeMillis()}", title = "Chat $newIndex")
                chatThreads += newThread
                activeChatId = newThread.id
                saveChatHistory()
                renderChatMessages()
            }
            .setNeutralButton("Rename") { _, _ ->
                showRenameChatDialog(current)
            }
            .setNegativeButton("Delete") { _, _ ->
                confirmDeleteChatThread(current)
            }
            .create()
        dialog.setOnShowListener { styleLokaDialog(dialog) }
        dialog.show()
    }

    private fun showRenameChatDialog(thread: ChatThread) {
        val input = EditText(this).apply {
            setText(thread.title)
            setTextColor(getColor(R.color.loka_navy))
            setSelection(text.length)
        }
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Rename chat")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val updated = input.text.toString().trim()
                if (updated.isNotEmpty()) {
                    thread.title = updated
                    saveChatHistory()
                    renderChatMessages()
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener { styleLokaDialog(dialog) }
        dialog.show()
    }

    private fun confirmDeleteChatThread(thread: ChatThread) {
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Delete \"${thread.title}\"?")
            .setMessage("This permanently removes this chat thread from your device.")
            .setPositiveButton("Delete") { _, _ ->
                chatThreads.removeAll { it.id == thread.id }
                if (chatThreads.isEmpty()) {
                    chatThreads += ChatThread(id = "chat-1", title = "Chat 1")
                }
                activeChatId = chatThreads.first().id
                saveChatHistory()
                renderChatMessages()
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener { styleLokaDialog(dialog) }
        dialog.show()
    }

    private fun confirmClearChatHistory() {
        val thread = activeChat()
        if (thread.messages.isEmpty()) return
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Clear \"${thread.title}\"?")
            .setMessage("This removes the messages in this conversation thread from this device.")
            .setPositiveButton("Clear") { _, _ ->
                thread.messages.clear()
                saveChatHistory()
                renderChatMessages()
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener { styleLokaDialog(dialog) }
        dialog.show()
    }

    private fun updateConnectivity(online: Boolean? = null) {
        runOnUiThread {
            isOnline = online ?: hasInternetConnection()
            updateApiKeyButtonLabel()
            renderState()
        }
    }

    private fun isDeliberatelyMixed(sequence: ActionSequence?): Boolean =
        sequence?.utterance?.originalText?.let(LanguageMixDetector::isDeliberatelyMixed) == true

    private fun hasInternetConnection(network: Network? = connectivityManager.activeNetwork): Boolean {
        val activeNetwork = network ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun ovalDrawable(color: Int) = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.OVAL
        setColor(color)
    }

    private fun roundedSurface(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = radius.toFloat()
        setStroke(dp(1), 0x30FFFFFF)
    }

    private fun matchWidthWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private class AnimatedVoiceButton(context: Context) : ImageButton(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fluidClipPath = android.graphics.Path()
        private var phase = 0f
        private var showingStop = false
        private val waveformAnimator = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
            duration = 1_800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
        }

        fun setStopState(showStop: Boolean) {
            if (showingStop == showStop) return
            showingStop = showStop
            updateWaveformAnimation()
            invalidate()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            updateWaveformAnimation()
        }

        override fun onDetachedFromWindow() {
            waveformAnimator.cancel()
            super.onDetachedFromWindow()
        }

        override fun onVisibilityChanged(changedView: View, visibility: Int) {
            super.onVisibilityChanged(changedView, visibility)
            updateWaveformAnimation()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val contentWidth = width - paddingLeft - paddingRight
            val contentHeight = height - paddingTop - paddingBottom
            if (contentWidth <= 0 || contentHeight <= 0) return

            if (showingStop) {
                val saveCount = canvas.save()
                canvas.translate(paddingLeft.toFloat(), paddingTop.toFloat())
                paint.shader = null
                paint.color = Color.WHITE
                val side = minOf(contentWidth, contentHeight) * 0.28f
                val centerX = contentWidth / 2f
                val centerY = contentHeight / 2f
                canvas.drawRoundRect(
                    RectF(
                        centerX - side / 2f,
                        centerY - side / 2f,
                        centerX + side / 2f,
                        centerY + side / 2f
                    ),
                    side * 0.12f,
                    side * 0.12f,
                    paint
                )
                canvas.restoreToCount(saveCount)
            } else {
                drawLavaLampGlow(canvas)
                val saveCount = canvas.save()
                canvas.translate(paddingLeft.toFloat(), paddingTop.toFloat())
                drawAnimatedWaveform(canvas, contentWidth.toFloat(), contentHeight.toFloat())
                canvas.restoreToCount(saveCount)
            }
        }

        private fun drawLavaLampGlow(canvas: Canvas) {
            val side = minOf(width, height).toFloat()
            val centerX = width / 2f
            val centerY = height / 2f
            val radius = side * 0.46f
            fluidClipPath.reset()
            fluidClipPath.addCircle(centerX, centerY, side / 2f, android.graphics.Path.Direction.CW)
            val saveCount = canvas.save()
            canvas.clipPath(fluidClipPath)

            val violetX = centerX + sin(phase * 0.7f).toFloat() * side * 0.16f
            val violetY = centerY + cos(phase * 0.55f).toFloat() * side * 0.12f
            paint.shader = android.graphics.RadialGradient(
                violetX,
                violetY,
                radius,
                intArrayOf(Color.argb(92, 181, 139, 255), Color.TRANSPARENT),
                null,
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawCircle(violetX, violetY, radius, paint)

            val cyanX = centerX + cos(phase * 0.62f + 2f).toFloat() * side * 0.16f
            val cyanY = centerY + sin(phase * 0.48f + 2f).toFloat() * side * 0.12f
            paint.shader = android.graphics.RadialGradient(
                cyanX,
                cyanY,
                radius,
                intArrayOf(Color.argb(78, 88, 199, 247), Color.TRANSPARENT),
                null,
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cyanX, cyanY, radius, paint)
            paint.shader = null
            canvas.restoreToCount(saveCount)
        }

        private fun drawAnimatedWaveform(canvas: Canvas, contentWidth: Float, contentHeight: Float) {
            val count = 5
            val slotWidth = contentWidth / count
            val barWidth = slotWidth * 0.32f
            val centerY = contentHeight / 2f
            val purple = Color.rgb(201, 177, 255)
            val cyan = Color.rgb(119, 222, 255)
            for (index in 0 until count) {
                val pulse = (0.5 + 0.5 * sin(phase + index * 0.72)).toFloat()
                val barHeight = contentHeight * (0.24f + 0.5f * pulse)
                val centerX = slotWidth * (index + 0.5f) +
                    sin(phase * 0.55f + index * 0.68f).toFloat() * slotWidth * 0.05f
                val y = centerY + cos(phase * 0.64f + index * 0.7f).toFloat() * contentHeight * 0.035f
                val tint = ((index / (count - 1f)) + sin(phase * 0.35f).toFloat() * 0.08f).coerceIn(0f, 1f)
                val color = blend(purple, cyan, tint)
                paint.shader = android.graphics.LinearGradient(
                    centerX,
                    y - barHeight / 2f,
                    centerX,
                    y + barHeight / 2f,
                    blend(color, Color.WHITE, 0.3f),
                    color,
                    android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(
                    RectF(
                        centerX - barWidth / 2f,
                        y - barHeight / 2f,
                        centerX + barWidth / 2f,
                        y + barHeight / 2f
                    ),
                    barWidth / 2f,
                    barWidth / 2f,
                    paint
                )
            }
            paint.shader = null
        }

        private fun blend(start: Int, end: Int, fraction: Float): Int {
            val inverse = 1f - fraction
            return Color.argb(
                (Color.alpha(start) * inverse + Color.alpha(end) * fraction).toInt(),
                (Color.red(start) * inverse + Color.red(end) * fraction).toInt(),
                (Color.green(start) * inverse + Color.green(end) * fraction).toInt(),
                (Color.blue(start) * inverse + Color.blue(end) * fraction).toInt()
            )
        }

        private fun updateWaveformAnimation() {
            val shouldAnimate = isAttachedToWindow && isShown && !showingStop
            if (shouldAnimate && !waveformAnimator.isStarted) {
                waveformAnimator.start()
            } else if (!shouldAnimate && waveformAnimator.isStarted) {
                waveformAnimator.cancel()
            }
        }
    }

    private class LoadingWaveformView(
        context: Context,
        private val purple: Int,
        private val cyan: Int
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var phase = 0f
        private val animator = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
            duration = 1_300L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            animator.start()
        }

        override fun onDetachedFromWindow() {
            animator.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val count = 7
            val slotWidth = width.toFloat() / count
            val barWidth = slotWidth * 0.34f
            val centerY = height / 2f
            for (index in 0 until count) {
                val pulse = (0.5 + 0.5 * sin(phase + index * 0.72)).toFloat()
                val barHeight = height * (0.24f + 0.62f * pulse)
                val centerX = slotWidth * (index + 0.5f)
                paint.color = blend(purple, cyan, index.toFloat() / (count - 1))
                canvas.drawRoundRect(
                    RectF(
                        centerX - barWidth / 2f,
                        centerY - barHeight / 2f,
                        centerX + barWidth / 2f,
                        centerY + barHeight / 2f
                    ),
                    barWidth / 2f,
                    barWidth / 2f,
                    paint
                )
            }
        }

        private fun blend(start: Int, end: Int, fraction: Float): Int {
            val inverse = 1f - fraction
            return Color.argb(
                (Color.alpha(start) * inverse + Color.alpha(end) * fraction).toInt(),
                (Color.red(start) * inverse + Color.red(end) * fraction).toInt(),
                (Color.green(start) * inverse + Color.green(end) * fraction).toInt(),
                (Color.blue(start) * inverse + Color.blue(end) * fraction).toInt()
            )
        }
    }
}
