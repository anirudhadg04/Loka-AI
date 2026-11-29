package org.loka.lite.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque

/** Provides bounded, privacy-filtered observations and revalidates each action against the live tree. */
class LokaAccessibilityService : AccessibilityService() {
    private val eventMonitor = Object()
    @Volatile private var eventGeneration = 0L
    @Volatile private var lastExternalPackage: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val packageName = event?.packageName?.toString().orEmpty()
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            packageName.isNotBlank() && packageName != this.packageName && !isSystemSurface(packageName)
        ) lastExternalPackage = packageName
        synchronized(eventMonitor) {
            eventGeneration++
            eventMonitor.notifyAll()
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun foregroundPackageName(): String? {
        val current = contentRoot()?.packageName?.toString()?.takeIf {
            it.isNotBlank() && it != packageName && !isSystemSurface(it)
        }
        if (current != null) {
            lastExternalPackage = current
            return current
        }
        return lastExternalPackage
    }

    fun captureScreenNodes(): ScreenSnapshot? = runCatching { captureScreenNodesSafely() }.getOrNull()

    private fun captureScreenNodesSafely(): ScreenSnapshot? {
        val root = contentRoot() ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isBlank()) return null
        if (pkg != packageName) lastExternalPackage = pkg
        if (UiAutomationPolicy.isSensitivePackage(pkg)) {
            return ScreenSnapshot(pkg, emptyList(), blockedSensitiveApp = true)
        }

        val pairs = collectNodePairs(root)
        return ScreenSnapshot(pkg, pairs.map { it.second })
    }

    /** Prefer an app window when the IME or system chrome temporarily owns the active window. */
    private fun contentRoot(): AccessibilityNodeInfo? {
        val activeRoot = rootInActiveWindow
        val activePackage = activeRoot?.packageName?.toString().orEmpty()
        if (activeRoot != null && !isImeSurface(activePackage)) return activeRoot

        val appWindow = runCatching {
            windows.asSequence()
                .filter { window ->
                    val windowPackage = window.root?.packageName?.toString().orEmpty()
                    window.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
                        windowPackage.isNotBlank() && windowPackage != packageName && !isSystemSurface(windowPackage)
                }
                .sortedByDescending { window -> (if (window.isActive) 2 else 0) + (if (window.isFocused) 1 else 0) }
                .firstOrNull()
                ?.root
        }.getOrNull()
        return appWindow ?: activeRoot
    }

    private fun isImeSurface(packageName: String): Boolean =
        packageName.contains("keyboard", true) || packageName.contains("inputmethod", true) ||
            packageName.contains(".ime", true)

    private fun isSystemSurface(packageName: String): Boolean = isImeSurface(packageName) ||
        packageName.contains("systemui", true) || packageName.contains("launcher", true)

    /** Waits for accessibility events to settle, then returns a fresh snapshot. Must be called off main. */
    fun awaitScreenUpdate(previousFingerprint: String?, timeoutMillis: Long = DEFAULT_SETTLE_TIMEOUT_MS): ScreenSnapshot? {
        val deadline = System.currentTimeMillis() + timeoutMillis
        var observedGeneration = eventGeneration
        var lastChangeAt = System.currentTimeMillis()
        while (System.currentTimeMillis() < deadline) {
            val nowGeneration = eventGeneration
            if (nowGeneration != observedGeneration) {
                observedGeneration = nowGeneration
                lastChangeAt = System.currentTimeMillis()
            }
            val quietFor = System.currentTimeMillis() - lastChangeAt
            if (quietFor >= EVENT_QUIET_PERIOD_MS) {
                val snapshot = captureScreenNodes()
                if (snapshot != null && snapshot.fingerprint != previousFingerprint) return snapshot
            }
            synchronized(eventMonitor) {
                val waitFor = (EVENT_QUIET_PERIOD_MS - quietFor).coerceIn(30L, 250L)
                eventMonitor.wait(waitFor)
            }
        }
        return captureScreenNodes()
    }

    fun awaitForegroundPackage(timeoutMillis: Long = APP_LAUNCH_TIMEOUT_MS): ScreenSnapshot? {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            val snapshot = captureScreenNodes()
            val pkg = snapshot?.packageName.orEmpty()
            val transientSurface = pkg == packageName ||
                pkg.contains("systemui", true) ||
                pkg.contains("launcher", true) ||
                pkg.contains("inputmethod", true)
            if (snapshot != null && !transientSurface && snapshot.nodes.isNotEmpty()) return snapshot
            synchronized(eventMonitor) { eventMonitor.wait(250L) }
        }
        return captureScreenNodes()
    }

    fun executeAction(
        actionType: UiActionType,
        nodeId: Int?,
        inputText: String?,
        expectedFingerprint: String,
        expectedResourceId: String? = null,
        expectedText: String? = null,
        submit: Boolean = false
    ): Boolean = runCatching {
        executeActionSafely(actionType, nodeId, inputText, expectedFingerprint, expectedResourceId, expectedText, submit)
    }.getOrDefault(false)

    private fun executeActionSafely(
        actionType: UiActionType,
        nodeId: Int?,
        inputText: String?,
        expectedFingerprint: String,
        expectedResourceId: String?,
        expectedText: String?,
        submit: Boolean
    ): Boolean {
        val liveSnapshot = captureScreenNodes() ?: return false
        if (liveSnapshot.blockedSensitiveApp) return false
        if (UiAutomationPolicy.isSensitiveScreen(liveSnapshot)) return false
        if (liveSnapshot.fingerprint != expectedFingerprint) return false
        if (actionType == UiActionType.BACK) return performGlobalAction(GLOBAL_ACTION_BACK)
        if (actionType == UiActionType.HOME) return performGlobalAction(GLOBAL_ACTION_HOME)
        if (actionType == UiActionType.WAIT) {
            synchronized(eventMonitor) { eventMonitor.wait(800L) }
            return true
        }
        val root = contentRoot() ?: return false
        val nodes = collectNodePairs(root).map { it.first }
        val target = resolveLiveTarget(nodes, nodeId, expectedResourceId, expectedText) ?: return false
        if (!target.isVisibleToUser || !target.isEnabled || target.isPassword) return false

        return when (actionType) {
            UiActionType.CLICK -> clickNodeOrClickableParent(target)
            UiActionType.LONG_PRESS -> longPressNode(target)
            UiActionType.TYPE -> {
                if (inputText.isNullOrEmpty() || inputText.length > MAX_TYPE_LENGTH) return false
                val targetContext = listOfNotNull(
                    nodeLabel(target),
                    target.viewIdResourceName?.substringAfterLast('/')?.substringAfterLast(':'),
                    if (android.os.Build.VERSION.SDK_INT >= 26) target.hintText?.toString() else null
                ).joinToString(" ")
                val localEditable = findEditableDescendants(target)
                var editTarget: AccessibilityNodeInfo? = when {
                    target.isEditable -> target
                    localEditable.size == 1 -> localEditable.single()
                    else -> null
                }
                if (editTarget == null && (target.isClickable || hasClickableAncestor(target))) {
                    if (!clickNodeOrClickableParent(target)) return false
                    Thread.sleep(350L)
                    val refreshedRoot = contentRoot() ?: return false
                    editTarget = findRelevantEditable(refreshedRoot, targetContext)
                }
                val finalTarget = editTarget ?: return false
                finalTarget.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, inputText)
                }
                val typed = finalTarget.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (!typed) return false
                finalTarget.refresh()
                val verifiedText = finalTarget.isFocused && finalTarget.text?.toString() == inputText
                if (!verifiedText) return false
                if (typed && submit && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    Thread.sleep(300L)
                    finalTarget.refresh()
                    val entered = finalTarget.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    android.util.Log.d("LokaAccessibility", "TYPE set='$inputText' imeEnter=$entered")
                }
                true
            }
            UiActionType.SCROLL_DOWN -> performDynamicScroll(target, forward = true)
            UiActionType.SCROLL_UP -> performDynamicScroll(target, forward = false)
            UiActionType.BACK, UiActionType.HOME, UiActionType.WAIT -> false
            UiActionType.NONE -> false
        }
    }

    private fun longPressNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 4) {
            if (current.isLongClickable && current.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                return true
            }
            current = current.parent
            depth++
        }
        val rect = android.graphics.Rect()
        node.getBoundsInScreen(rect)
        if (rect.isEmpty) return false
        val path = android.graphics.Path().apply {
            moveTo(rect.exactCenterX(), rect.exactCenterY())
        }
        val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 550L)
        val gesture = android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    private fun collectNodePairs(root: AccessibilityNodeInfo): List<Pair<AccessibilityNodeInfo, UiNodeSummary>> {
        val dimensions = resources.displayMetrics
        val interactive = mutableListOf<Pair<AccessibilityNodeInfo, UiNodeSummary>>()
        val passive = mutableListOf<Pair<AccessibilityNodeInfo, UiNodeSummary>>()
        val seen = mutableSetOf<String>()
        val queue = ArrayDeque<Triple<AccessibilityNodeInfo, Boolean, String?>>()
        queue.add(Triple(root, false, null))
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_TRAVERSED_NODES && (interactive.size + passive.size) < MAX_CANDIDATE_NODES) {
            val (node, parentInWeb, ancestorPath) = queue.removeFirst()
            visited++
            val contentDesc = node.contentDescription?.toString()?.trim().orEmpty()
            val resourceId = node.viewIdResourceName
                ?.substringAfterLast('/')
                ?.substringAfterLast(':')
                ?.takeIf(String::isNotBlank)
                ?.take(100)
            val inWeb = parentInWeb ||
                node.className?.toString()?.contains("WebView", ignoreCase = true) == true ||
                contentDesc.equals("Web View", ignoreCase = true) ||
                resourceId.equals("compositor_view_holder", ignoreCase = true)
            val editable = node.isEditable
            val rawLabel = nodeLabel(node)
            val safeLabel = sanitizeVisibleLabel(rawLabel)
            val hint = if (android.os.Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.trim() else null
            val safeHint = sanitizeVisibleLabel(hint.orEmpty()).takeIf(String::isNotEmpty)
            val isInteractive = node.isClickable || editable || node.isScrollable || node.isCheckable
            val relevant = safeLabel.isNotEmpty() || safeHint != null || resourceId != null || isInteractive
            if (node.isVisibleToUser && !node.isPassword && relevant) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val key = listOf(
                    resourceId.orEmpty(), safeLabel, safeHint.orEmpty(), node.className?.toString().orEmpty(),
                    ancestorPath.orEmpty(), bounds.left.toString(), bounds.top.toString(), bounds.right.toString(), bounds.bottom.toString()
                ).joinToString("|")
                if (seen.add(key)) {
                    val region = when {
                        bounds.centerY() < dimensions.heightPixels / 3 -> "top"
                        bounds.centerY() > dimensions.heightPixels * 2 / 3 -> "bottom"
                        else -> "middle"
                    }
                    val summary = UiNodeSummary(
                        id = 0,
                        text = safeLabel.take(120),
                        role = node.className?.toString()?.substringAfterLast('.')?.take(50) ?: "View",
                        clickable = node.isClickable || hasClickableAncestor(node),
                        editable = editable,
                        scrollable = node.isScrollable,
                        resourceId = resourceId,
                        hint = safeHint?.take(100),
                        enabled = node.isEnabled,
                        focusable = node.isFocusable,
                        checked = if (node.isCheckable) node.isChecked else null,
                        selected = if (node.isSelected || node.isCheckable ||
                            node.className?.toString()?.let { it.contains("Tab", true) || it.contains("RadioButton", true) } == true
                        ) node.isSelected else null,
                        password = false,
                        bounds = ScreenBounds(bounds.left, bounds.top, bounds.right, bounds.bottom),
                        region = region,
                        inWebView = inWeb,
                        parentText = ancestorPath?.substringAfterLast(" > ")?.take(100),
                        hierarchyPath = ancestorPath?.take(300)
                    )
                    if (isInteractive || summary.clickable) {
                        interactive += node to summary
                    } else {
                        passive += node to summary
                    }
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { child ->
                    val ancestor = buildList {
                        ancestorPath?.takeIf(String::isNotBlank)?.let(::add)
                        val id = node.viewIdResourceName?.substringAfterLast('/')?.substringAfterLast(':')
                        val role = node.className?.toString()?.substringAfterLast('.')
                        val safeId = id?.takeIf(String::isNotBlank)?.take(80)
                        val segment = listOfNotNull(safeLabel.takeIf(String::isNotBlank), safeId, role).joinToString(" ")
                        segment.takeIf(String::isNotBlank)?.let(::add)
                    }.joinToString(" > ").take(300).ifBlank { null }
                    queue.addLast(Triple(child, inWeb, ancestor))
                }
            }
        }
        val webInteractive = interactive.filter { it.second.inWebView }
        val nativeInteractive = interactive.filterNot { it.second.inWebView }
        return (webInteractive + nativeInteractive + passive)
            .take(MAX_RELEVANT_NODES)
            .mapIndexed { index, (node, summary) -> node to summary.copy(id = index) }
    }

    private fun findEditableDescendants(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val editable = mutableListOf<AccessibilityNodeInfo>()
        var visited = 0
        while (queue.isNotEmpty() && visited < 200) {
            val node = queue.removeFirst()
            visited++
            if (node.isEditable && node.isVisibleToUser && !node.isPassword) editable += node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let(queue::addLast)
            }
        }
        return editable
    }

    private fun findRelevantEditable(
        root: AccessibilityNodeInfo,
        targetContext: String
    ): AccessibilityNodeInfo? {
        val candidates = collectNodePairs(root).filter { (node, _) ->
            node.isEditable && node.isVisibleToUser && !node.isPassword
        }
        if (candidates.size == 1) return candidates.single().first
        if (candidates.isEmpty()) return null

        val contextTokens = Regex("[\\p{L}\\p{N}]{3,}")
            .findAll(targetContext)
            .map { it.value.lowercase() }
            .filterNot { it in setOf("button", "field", "input", "text", "view", "edit") }
            .toSet()
        if (contextTokens.isEmpty()) return null
        val ranked = candidates.map { (node, summary) ->
            val candidateLabel = listOfNotNull(
                nodeLabel(node), summary.hint, summary.resourceId, summary.parentText
            ).joinToString(" ").lowercase()
            node to contextTokens.count { token -> candidateLabel.contains(token) }
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return null
        if (ranked.getOrNull(1)?.second == best.second) return null
        return best.first
    }

    private fun resolveLiveTarget(
        nodes: List<AccessibilityNodeInfo>,
        nodeId: Int?,
        expectedResourceId: String?,
        expectedText: String?
    ): AccessibilityNodeInfo? {
        fun matches(node: AccessibilityNodeInfo): Boolean {
            val actualId = node.viewIdResourceName?.substringAfterLast('/')?.substringAfterLast(':')
            val idOk = expectedResourceId == null || actualId == expectedResourceId
            val textOk = expectedText == null || nodeLabel(node).equals(expectedText, ignoreCase = true)
            return idOk && textOk
        }
        val byIndex = nodeId?.let(nodes::getOrNull)
        if (byIndex != null && matches(byIndex)) return byIndex
        if (expectedResourceId != null || expectedText != null) {
            return nodes.firstOrNull(::matches)
        }
        return byIndex
    }

    private fun clickNodeOrClickableParent(node: AccessibilityNodeInfo): Boolean {
        var clickTarget: AccessibilityNodeInfo = node
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < MAX_PARENT_DEPTH) {
            if (current.isClickable) {
                clickTarget = current
                break
            }
            current = current.parent
            depth++
        }
        val bounds = Rect()
        clickTarget.getBoundsInScreen(bounds)
        if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0) {
            val tapX = bounds.centerX().toFloat().coerceAtLeast(1f)
            val tapY = bounds.centerY().toFloat().coerceAtLeast(1f)
            val path = Path().apply { moveTo(tapX, tapY) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 50L))
                .build()
            if (dispatchGesture(gesture, null, null)) return true
        }
        return clickTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun performDynamicScroll(target: AccessibilityNodeInfo, forward: Boolean): Boolean {
        if (!target.isScrollable) return false
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (target.performAction(action)) return true
        val bounds = Rect()
        target.getBoundsInScreen(bounds)
        if (bounds.isEmpty || bounds.height() < 20) return false
        val x = bounds.centerX().toFloat().coerceAtLeast(1f)
        val startY = (if (forward) bounds.top + bounds.height() * 0.75f else bounds.top + bounds.height() * 0.25f).coerceAtLeast(1f)
        val endY = (if (forward) bounds.top + bounds.height() * 0.25f else bounds.top + bounds.height() * 0.75f).coerceAtLeast(1f)
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 250L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun hasClickableAncestor(node: AccessibilityNodeInfo): Boolean {
        var current = node.parent
        repeat(MAX_PARENT_DEPTH) {
            val candidate = current ?: return false
            if (candidate.isClickable) return true
            current = candidate.parent
        }
        return false
    }

    private fun nodeLabel(node: AccessibilityNodeInfo): String =
        node.text?.toString()?.trim()?.takeIf(String::isNotEmpty)
            ?: node.contentDescription?.toString()?.trim().orEmpty()

    private fun sanitizeVisibleLabel(value: String): String {
        val text = value.trim().replace(WHITESPACE, " ")
        if (text.length > MAX_LABEL_LENGTH || EMAIL_OR_PHONE.containsMatchIn(text) || URL_TEXT.containsMatchIn(text)) return ""
        return text
    }

    companion object {
        private const val MAX_RELEVANT_NODES = 120
        private const val MAX_CANDIDATE_NODES = 240
        private const val MAX_TRAVERSED_NODES = 1500
        private const val MAX_PARENT_DEPTH = 20
        private const val MAX_LABEL_LENGTH = 120
        private const val MAX_TYPE_LENGTH = 300
        private const val EVENT_QUIET_PERIOD_MS = 280L
        private const val DEFAULT_SETTLE_TIMEOUT_MS = 2_500L
        private const val APP_LAUNCH_TIMEOUT_MS = 8_000L
        private val WHITESPACE = Regex("\\s+")
        private val EMAIL_OR_PHONE = Regex("(?i)(?:[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}|(?:\\+?\\d[\\d .()-]{7,}\\d))")
        private val URL_TEXT = Regex("(?i)(?:https?://|www\\.)\\S+")

        @Volatile
        var instance: LokaAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null
    }
}
