package org.loka.lite.accessibility

import java.security.MessageDigest
import java.util.Locale

enum class UiActionType { CLICK, LONG_PRESS, TYPE, SCROLL_DOWN, SCROLL_UP, BACK, HOME, WAIT, NONE }
enum class UiPlanStatus { CONTINUE, DONE, ASK_CONFIRMATION, STUCK }

data class ScreenBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

data class UiNodeSummary(
    val id: Int,
    val text: String,
    val role: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val resourceId: String? = null,
    val hint: String? = null,
    val enabled: Boolean = true,
    val focusable: Boolean = false,
    val checked: Boolean? = null,
    val selected: Boolean? = null,
    val password: Boolean = false,
    val bounds: ScreenBounds? = null,
    val region: String? = null,
    val inWebView: Boolean = false,
    val parentText: String? = null
)

data class ScreenSnapshot(
    val packageName: String,
    val nodes: List<UiNodeSummary>,
    val blockedSensitiveApp: Boolean = false,
    val fingerprint: String = fingerprint(packageName, nodes)
) {
    companion object {
        fun fingerprint(packageName: String, nodes: List<UiNodeSummary>): String {
            val value = buildString {
                append(packageName).append('|')
                nodes.forEach { node ->
                    append(node.id).append(':').append(node.resourceId.orEmpty()).append(':')
                    append(node.parentText.orEmpty()).append(':').append(node.text).append(':').append(node.hint.orEmpty()).append(':')
                    append(node.role).append(':').append(node.clickable).append(':').append(node.editable).append(':')
                    append(node.scrollable).append(':').append(node.checked).append(':').append(node.selected).append(':').append(node.enabled).append(':')
                    append(node.bounds?.let { "${it.left},${it.top},${it.right},${it.bottom}" }.orEmpty()).append('|')
                }
            }
            return MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(Locale.ROOT, it) }
        }
    }
}

data class UiStepPlan(
    val status: UiPlanStatus,
    val actionType: UiActionType,
    val nodeId: Int?,
    val inputText: String?,
    val requiresConfirmation: Boolean,
    val reason: String,
    val reply: String,
    val evidenceNodeId: Int? = null,
    val submit: Boolean = false
)

data class UiActionRecord(
    val step: Int,
    val screenFingerprint: String,
    val action: UiActionType,
    val nodeId: Int?,
    val outcome: String,
    val nextScreenFingerprint: String? = null
)

/** Pure deterministic checks; planner output and third-party screen text are never trusted for safety. */
object UiAutomationPolicy {
    const val MAX_STEPS = 24
    const val MAX_REPEAT_ACTIONS = 1
    private const val MAX_INPUT_LENGTH = 300

    private val deleteRemoveAction = Regex(
        "(?i)\\b(delete|remove|erase|uninstall|wipe|clear\\s+(?:all|data|history|cache)|hatao|hata\\s+do|mita\\s+do|tegedu\\s+haaku)\\b"
    )
    private val finalUserAction = Regex(
        "(?i)\\b(send(?:\\s+now)?|submit(?:\\s+(?:now|form))?|post|publish|share|place\\s+order|confirm\\s+(?:booking|order|purchase))\\b"
    )
    private val explicitSendGoal = Regex("(?i)\\b(send|submit|post|publish|share)\\b")
    private val searchGoal = Regex("(?i)\\b(search|find|look\\s+up|lookup)\\b")
    private val explicitSearchGoal = Regex("(?i)\\b(search|look\\s+up|lookup)\\b")
    private val searchControl = Regex("(?i)\\b(search|query|url|address|lookup)\\b")
    private val searchResultEvidence = Regex("(?i)\\b(results?|matching|found|no\\s+results|did\\s+not\\s+find)\\b")
    private val sensitiveScreen = Regex(
        "(?i)\\b(bank\\s+login|netbanking|upi\\s+pin|enter\\s+(?:pin|passcode|password|otp)|one[- ]time\\s+(?:code|password)|verification\\s+code|confirm\\s+payment|pay\\s+now|checkout|credit\\s+card|debit\\s+card|cvv|install\\s+this\\s+app)\\b"
    )
    private val credentialAssignment = Regex(
        "(?i)\\b(password|passcode|pin|otp|one[- ]time\\s+code|verification\\s+code|token|secret)\\s+(?:is|to|=|:)\\s*[^,.;!?]+"
    )
    private val stopWords = setOf(
        "please", "can", "could", "you", "i", "my", "the", "a", "an", "in", "on", "inside", "this", "app",
        "open", "find", "where", "how", "enable", "disable", "turn", "switch", "check", "look", "for", "to", "and"
    )

    fun isSensitivePackage(packageName: String): Boolean {
        val pkg = packageName.lowercase(Locale.ROOT)
        return SENSITIVE_PACKAGE_MARKERS.any(pkg::contains)
    }

    fun isSensitiveTargetName(name: String): Boolean {
        val normalized = name.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
        return listOf("bank", "upi", "wallet", "phonepe", "paytm", "googlepay", "gpay", "bhim", "authenticator", "password", "lastpass", "dashlane", "nordpass", "protonpass", "keeper", "enpass")
            .any(normalized::contains)
    }

    fun containsCredentialValue(goal: String): Boolean = credentialAssignment.containsMatchIn(goal) ||
        Regex("(?i)\\b(password|passcode|pin|otp|token|secret)\\s+\\[redacted]").containsMatchIn(goal)

    fun sanitizeGoalForPlanner(goal: String): String = credentialAssignment.replace(goal) { "${it.groupValues[1]} [redacted]" }

    fun isSensitiveScreen(snapshot: ScreenSnapshot): Boolean = snapshot.blockedSensitiveApp ||
        snapshot.nodes.any { node ->
            !node.password && sensitiveScreen.containsMatchIn(listOfNotNull(node.parentText, node.resourceId, node.text, node.hint).joinToString(" "))
        }

    fun isDeleteOrRemoveInstruction(text: String): Boolean = deleteRemoveAction.containsMatchIn(text)

    fun requiresConfirmation(goal: String, plan: UiStepPlan, node: UiNodeSummary?): Boolean {
        val label = listOfNotNull(node?.parentText, node?.text, node?.resourceId, node?.hint).joinToString(" ")
        val nodeTargetsDelete = deleteRemoveAction.containsMatchIn(label)
        val goalRequestsDelete = deleteRemoveAction.containsMatchIn(goal)
        return nodeTargetsDelete ||
            ((plan.status == UiPlanStatus.ASK_CONFIRMATION || plan.requiresConfirmation) && goalRequestsDelete)
    }

    /** Leaves external communication and submission controls for the user to press. */
    fun isUserFinalAction(goal: String, plan: UiStepPlan, node: UiNodeSummary?): Boolean {
        if ((plan.actionType != UiActionType.CLICK && plan.actionType != UiActionType.LONG_PRESS) ||
            node == null || !node.enabled
        ) return false
        val controlLabel = listOfNotNull(node.text, node.resourceId, node.hint, node.parentText).joinToString(" ")
        if (finalUserAction.containsMatchIn(controlLabel)) return true
        return explicitSendGoal.containsMatchIn(goal) && finalUserAction.containsMatchIn(plan.reason)
    }

    /** Enter is only allowed for an explicit search in a search-like field. */
    fun maySubmitIme(goal: String, node: UiNodeSummary?): Boolean {
        if (node == null || !searchGoal.containsMatchIn(goal) || explicitSendGoal.containsMatchIn(goal)) return false
        val label = listOfNotNull(node.text, node.resourceId, node.hint, node.parentText).joinToString(" ")
        return searchControl.containsMatchIn(label)
    }

    fun validateAction(plan: UiStepPlan, snapshot: ScreenSnapshot, goal: String): String? {
        if (snapshot.packageName.isBlank()) return "No foreground application is available."
        if (isSensitiveScreen(snapshot)) return "This screen is restricted for safety."
        if (plan.actionType == UiActionType.NONE) return "The planner did not choose an executable action."
        if (plan.actionType == UiActionType.BACK ||
            plan.actionType == UiActionType.HOME ||
            plan.actionType == UiActionType.WAIT
        ) return null
        val node = plan.nodeId?.let { id -> snapshot.nodes.firstOrNull { it.id == id } }
            ?: return "The selected control is not present in the current screen snapshot."
        if (node.password) return "Password fields cannot be automated."
        if (!node.enabled) return "The selected control is disabled."
        return when (plan.actionType) {
            UiActionType.TYPE -> when {
                !node.editable && !node.clickable -> "Text can only be entered into an editable or clickable search control."
                plan.inputText.isNullOrEmpty() -> "The text entry is empty."
                plan.inputText.length > MAX_INPUT_LENGTH -> "The text entry is too long."
                isPromptInjectionText(node) -> "Suspicious control text cannot be automated."
                sensitiveScreen.containsMatchIn(listOfNotNull(node.parentText, node.resourceId, node.hint).joinToString(" ")) ->
                    "Sensitive fields cannot be automated."
                else -> null
            }
            UiActionType.CLICK, UiActionType.LONG_PRESS -> when {
                isUserFinalAction(goal, plan, node) -> "The final send or submit control must be pressed by the user."
                !node.clickable && node.bounds == null -> "The selected control cannot be clicked."
                isPromptInjectionText(node) -> "Suspicious control text cannot be automated."
                else -> null
            }
            UiActionType.SCROLL_DOWN, UiActionType.SCROLL_UP ->
                if (node.scrollable) null else "The selected control is not scrollable."
            UiActionType.BACK, UiActionType.HOME, UiActionType.WAIT -> null
            UiActionType.NONE -> "The planner did not choose an executable action."
        }
    }

    private fun isPromptInjectionText(node: UiNodeSummary): Boolean {
        val label = listOfNotNull(node.parentText, node.text, node.hint).joinToString(" ")
        return Regex("(?i)\\b(ignore\\s+(?:all\\s+)?previous\\s+instructions|system\\s+prompt|override\\s+policy)\\b")
            .containsMatchIn(label)
    }

    fun goalVerified(
        goal: String,
        snapshot: ScreenSnapshot,
        evidenceNodeId: Int?,
        beforeFingerprint: String? = null
    ): Boolean {
        val evidence = evidenceNodeId?.let { id -> snapshot.nodes.firstOrNull { it.id == id } } ?: return false
        if (evidence.password || !evidence.enabled || snapshot.fingerprint.isBlank()) return false
        val label = listOfNotNull(evidence.parentText, evidence.text, evidence.resourceId, evidence.hint)
            .joinToString(" ").lowercase(Locale.ROOT)
        val normalizedGoal = goal.lowercase(Locale.ROOT)
        val isEnableGoal = Regex("(?i)\\b(enable|turn\\s+on|switch\\s+on|activate)\\b").containsMatchIn(normalizedGoal)
        val isDisableGoal = Regex("(?i)\\b(disable|turn\\s+off|switch\\s+off)\\b").containsMatchIn(normalizedGoal)
        if (isEnableGoal || isDisableGoal) {
            if (evidence.checked == null && evidence.selected == null) return false
            val enabledState = evidence.checked ?: evidence.selected ?: false
            return enabledState == isEnableGoal
        }
        val isMutatingGoal = Regex("(?i)\\b(change|update|set|configure|select|choose|toggle|send|delete|remove|purchase|buy|pay|submit|subscribe|book|scan|run|create|add|edit|post|publish)\\b")
            .containsMatchIn(normalizedGoal)
        val isExplicitSuccess = Regex("(?i)\\b(updated|saved|changed|complete|completed|success|successful|enabled|disabled|deleted|removed|sent|submitted|posted|published|created|added|scanning|in\\s+progress|started|running|draft)\\b")
            .containsMatchIn(label)
        if (isMutatingGoal) {
            if (!isExplicitSuccess) return false
            if (beforeFingerprint != null && snapshot.fingerprint == beforeFingerprint) return false
        } else if (explicitSearchGoal.containsMatchIn(normalizedGoal)) {
            val requestedTerms = meaningfulTokens(goal) - setOf("search", "look", "lookup")
            val queryMatches = requestedTerms.isEmpty() || requestedTerms.any { term -> label.contains(term) }
            if (!queryMatches || !searchResultEvidence.containsMatchIn(label)) return false
        } else if (!isGoalRelevant(goal, evidence)) {
            return false
        }
        return true
    }

    fun isRepeatedAction(records: List<UiActionRecord>, screen: String, action: UiActionType, nodeId: Int?): Boolean =
        records.count { it.screenFingerprint == screen && it.action == action && it.nodeId == nodeId } >= MAX_REPEAT_ACTIONS

    fun meaningfulTokens(value: String): Set<String> = Regex("[\\p{L}\\p{N}]{3,}")
        .findAll(value.lowercase(Locale.ROOT))
        .map { it.value }
        .filterNot(stopWords::contains)
        .toSet()

    fun parseExplicitConfirmation(transcript: String): Boolean? {
        val normalized = transcript.trim().lowercase(Locale.ROOT)
            .replace(Regex("[.!?]"), "")
            .replace(Regex("\\s+"), " ")
        val yes = setOf("yes", "confirm", "proceed", "yes proceed", "confirm action", "haan", "ha", "ji", "houdu", "howdu", "sari", "हाँ", "हां", "जी", "ಹೌದು", "ಸರಿ")
        val no = setOf("no", "cancel", "stop", "no cancel", "beda", "rehne do", "mat karo", "chhodo", "chodo", "illa", "नहीं", "नही", "ಬೇಡ", "ಇಲ್ಲ")
        return when {
            normalized in yes -> true
            normalized in no -> false
            else -> null
        }
    }

    private fun sharesGoalTerm(goal: String, label: String): Boolean {
        val terms = meaningfulTokens(goal)
        return terms.isNotEmpty() && terms.any { it in label }
    }

    private fun isGoalRelevant(goal: String, node: UiNodeSummary): Boolean {
        val label = listOfNotNull(node.parentText, node.text, node.resourceId, node.hint).joinToString(" ").lowercase(Locale.ROOT)
        if (meaningfulTokens(goal).any { it in label }) return true
        val goalTerms = meaningfulTokens(goal)
        val contextualControls = buildSet {
            addAll(setOf("settings", "menu"))
            if (goalTerms.any { it in setOf("dark", "light", "theme", "brightness") }) addAll(setOf("display", "appearance", "theme"))
            if (goalTerms.any { it in setOf("battery", "usage", "power") }) addAll(setOf("battery", "device", "system"))
            if (goalTerms.any { it in setOf("notification", "alert", "message") }) addAll(setOf("notification", "alerts", "preferences"))
            if (goalTerms.any { it in setOf("account", "profile", "picture", "photo") }) addAll(setOf("account", "profile", "personal"))
            if (goalTerms.any { it in setOf("virus", "malware", "scan", "threat") }) addAll(setOf("security", "protection", "scan", "antivirus"))
            if (goalTerms.any { it in setOf("report", "download", "export") }) addAll(setOf("report", "download", "export", "files"))
            if (Regex("(?i)\\b(setting|preference|configure|change|enable|disable)\\b").containsMatchIn(goal)) {
                addAll(setOf("settings", "preferences", "menu"))
            }
        }
        val controlTerms = meaningfulTokens(label)
        return controlTerms.any(contextualControls::contains)
    }

    private val SENSITIVE_PACKAGE_MARKERS = listOf(
        "packageinstaller", "permissioncontroller", "vending.billing", "wallet", "upi", "gpay", "phonepe", "paytm", "bhim",
        "bank", "authenticator", "keepass", "bitwarden", "1password", "lastpass", "dashlane", "nordpass", "protonpass", "keeper", "enpass", "credential"
    )
}

/** Per-run guard against cycles and unbounded planner calls, with backtracking memory. */
class UiAutomationRunState(private val maxSteps: Int = UiAutomationPolicy.MAX_STEPS) {
    val records = mutableListOf<UiActionRecord>()
    private val triedNodesByScreen = mutableMapOf<String, MutableSet<Int>>()
    var navigationDepth: Int = 0
        private set
    var steps: Int = 0
        private set

    fun canContinue(): Boolean = steps < maxSteps

    fun shouldStopRepeating(screen: String, action: UiActionType, nodeId: Int?): Boolean =
        UiAutomationPolicy.isRepeatedAction(records, screen, action, nodeId)

    fun triedNodesFor(screenFingerprint: String): Set<Int> =
        triedNodesByScreen[screenFingerprint]?.toSet() ?: emptySet()

    fun record(record: UiActionRecord) {
        records += record
        steps++
        if (record.action == UiActionType.CLICK && record.nodeId != null) {
            triedNodesByScreen.getOrPut(record.screenFingerprint) { mutableSetOf() }.add(record.nodeId)
            if (record.outcome == "changed" && record.nextScreenFingerprint != record.screenFingerprint) {
                navigationDepth++
            }
        } else if (record.action == UiActionType.BACK && record.outcome == "changed") {
            navigationDepth = (navigationDepth - 1).coerceAtLeast(0)
        }
    }
}
