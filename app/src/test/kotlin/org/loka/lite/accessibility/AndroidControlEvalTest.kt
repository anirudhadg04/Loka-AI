package org.loka.lite.accessibility

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.loka.lite.nlu.AndroidControlPlannerClient
import org.loka.lite.nlu.GeminiNluClient
import org.loka.lite.nlu.UiPlannerClient

/**
 * Offline trajectory & prompt-payload evaluation modeled after Google Research's AndroidControl
 * accessibility-tree episodes (multi-step settings toggles, search + scroll, menu backtracking,
 * and destructive/send safety guards).
 */
class AndroidControlEvalTest {

    private val client = GeminiNluClient(apiKey = "test-key")

    private fun node(
        id: Int,
        text: String = "",
        resourceId: String? = null,
        role: String = "Button",
        clickable: Boolean = true,
        editable: Boolean = false,
        scrollable: Boolean = false,
        checked: Boolean? = null,
        inWebView: Boolean = false
    ) = UiNodeSummary(
        id = id,
        text = text,
        resourceId = resourceId,
        role = role,
        clickable = clickable,
        editable = editable,
        scrollable = scrollable,
        enabled = true,
        checked = checked,
        inWebView = inWebView
    )

    @Test
    fun plannerPayloadIncludesAndroidControlFewShotsAndSanitizedContext() {
        val snapshot = ScreenSnapshot(
            packageName = "com.android.settings",
            nodes = listOf(node(id = 5, text = "Dark theme", resourceId = "dark_mode_toggle", role = "Switch", checked = false)
                .copy(hierarchyPath = "Display settings > Dark theme Switch"))
        )
        val payload = client.buildUiPlannerPayload(
            goal = "Turn on dark mode and set password to secret123",
            snapshot = snapshot,
            actionHistory = listOf("Opened Settings"),
            triedNodeIds = setOf(2)
        )

        assertEquals(0.0, payload.getDouble("temperature"), 0.001)
        assertEquals("json_object", payload.getJSONObject("response_format").getString("type"))

        val messages = payload.getJSONArray("messages")
        val systemContent = messages.getJSONObject(0).getString("content")
        val userJson = JSONObject(messages.getJSONObject(1).getString("content"))

        assertTrue(systemContent.contains("AndroidControl-style multi-step grounding"))
        assertTrue(systemContent.contains("SCROLL_DOWN"))
        assertTrue(systemContent.contains("hierarchy_path"))
        assertEquals(
            "Display settings > Dark theme Switch",
            userJson.getJSONArray("visible_nodes").getJSONObject(0).getString("hierarchy_path")
        )
        assertFalse(userJson.getString("goal").contains("secret123"))
        assertTrue(userJson.getString("goal").contains("password [redacted]"))
        assertEquals(listOf(2), listOf(userJson.getJSONArray("tried_nodes_on_current_screen").getInt(0)))
        assertEquals("Opened Settings", userJson.getJSONArray("actions_already_taken").getString(0))
    }

    @Test
    fun evaluatesSettingsToggleTrajectoryFromAccessibilityTrees() {
        val goal = "Turn on dark mode in Settings"
        val step1Screen = ScreenSnapshot(
            packageName = "com.android.settings",
            nodes = listOf(
                node(id = 1, text = "Network & internet", resourceId = "net_row"),
                node(id = 2, text = "Display", resourceId = "display_row")
            )
        )
        val step1Plan = GeminiNluClient.parseUiStepPlan(
            """{"status":"CONTINUE","action":"CLICK","node_id":2,"input_text":"","submit":false,"requires_confirmation":false,"evidence_node_id":-1,"reply":"Opening Display.","reason":"Display contains dark mode"}""",
            step1Screen
        )
        assertNull(UiAutomationPolicy.validateAction(step1Plan, step1Screen, goal))
        assertEquals(UiActionType.CLICK, step1Plan.actionType)

        val step2Screen = ScreenSnapshot(
            packageName = "com.android.settings",
            nodes = listOf(
                node(id = 5, text = "Dark theme", resourceId = "dark_mode_toggle", role = "Switch", checked = false)
            )
        )
        val step2Plan = GeminiNluClient.parseUiStepPlan(
            """{"status":"CONTINUE","action":"CLICK","node_id":5,"input_text":"","submit":false,"requires_confirmation":false,"evidence_node_id":-1,"reply":"Turning on dark mode.","reason":"Toggle is unchecked"}""",
            step2Screen
        )
        assertNull(UiAutomationPolicy.validateAction(step2Plan, step2Screen, goal))
        assertFalse(UiAutomationPolicy.requiresConfirmation(goal, step2Plan, step2Screen.nodes.single()))

        val step3Screen = ScreenSnapshot(
            packageName = "com.android.settings",
            nodes = listOf(
                node(id = 5, text = "Dark theme", resourceId = "dark_mode_toggle", role = "Switch", checked = true)
            )
        )
        val step3Plan = GeminiNluClient.parseUiStepPlan(
            """{"status":"DONE","action":"NONE","node_id":-1,"input_text":"","submit":false,"requires_confirmation":false,"evidence_node_id":5,"reply":"Dark mode is enabled.","reason":"Switch is checked"}""",
            step3Screen
        )
        assertEquals(UiPlanStatus.DONE, step3Plan.status)
        assertTrue(UiAutomationPolicy.goalVerified(goal, step3Screen, step3Plan.evidenceNodeId))
    }

    @Test
    fun evaluatesSearchScrollAndSafetyGuardsAcrossUnfamiliarApps() {
        val shoppingGoal = "Find a red jacket"
        val searchScreen = ScreenSnapshot(
            packageName = "com.example.shop",
            nodes = listOf(
                node(id = 2, text = "Search products", resourceId = "search_input", role = "EditText", clickable = true, editable = true),
                node(id = 9, text = "", resourceId = "product_list", role = "RecyclerView", clickable = false, scrollable = true)
            )
        )
        val typePlan = GeminiNluClient.parseUiStepPlan(
            """{"status":"CONTINUE","action":"TYPE","node_id":2,"input_text":"red jacket","submit":true,"requires_confirmation":false,"evidence_node_id":-1,"reply":"Searching for red jacket.","reason":"Enter query in search box"}""",
            searchScreen
        )
        assertNull(UiAutomationPolicy.validateAction(typePlan, searchScreen, shoppingGoal))
        assertEquals(UiActionType.TYPE, typePlan.actionType)
        assertTrue(typePlan.submit)

        val scrollPlan = GeminiNluClient.parseUiStepPlan(
            """{"status":"CONTINUE","action":"SCROLL_DOWN","node_id":9,"input_text":"","submit":false,"requires_confirmation":false,"evidence_node_id":-1,"reply":"Scrolling results.","reason":"Find red jacket"}""",
            searchScreen
        )
        assertNull(UiAutomationPolicy.validateAction(scrollPlan, searchScreen, shoppingGoal))
        assertEquals(UiActionType.SCROLL_DOWN, scrollPlan.actionType)

        val resultsScreen = ScreenSnapshot(
            packageName = "com.example.shop",
            nodes = listOf(
                node(id = 12, text = "Classic Red Jacket - Rs 1499", resourceId = "item_title", clickable = true)
            )
        )
        val donePlan = GeminiNluClient.parseUiStepPlan(
            """{"status":"DONE","action":"NONE","node_id":-1,"input_text":"","submit":false,"requires_confirmation":false,"evidence_node_id":12,"reply":"Found red jacket results.","reason":"Matching item is visible"}""",
            resultsScreen
        )
        assertEquals(UiPlanStatus.DONE, donePlan.status)
        assertEquals(12, donePlan.evidenceNodeId)

        // Destructive action still requires confirmation even when planner does not flag it.
        val deleteScreen = ScreenSnapshot(
            packageName = "com.example.files",
            nodes = listOf(node(id = 20, text = "Delete item", resourceId = "delete_btn"))
        )
        val deletePlan = GeminiNluClient.parseUiStepPlan(
            """{"status":"CONTINUE","action":"CLICK","node_id":20,"input_text":"","submit":false,"requires_confirmation":false,"evidence_node_id":-1,"reply":"Deleting item.","reason":"Click delete"}""",
            deleteScreen
        )
        assertTrue(UiAutomationPolicy.requiresConfirmation("clean old files", deletePlan, deleteScreen.nodes.single()))
    }

    @Test
    fun supportsFullAndroidControlActionsAndPlannerFallback() {
        val screen = ScreenSnapshot(
            packageName = "com.example.files",
            nodes = listOf(
                node(id = 3, text = "Report.pdf", resourceId = "file_row"),
                node(id = 4, text = "Send", resourceId = "send_btn")
            )
        )
        val longPress = GeminiNluClient.parseUiStepPlan(
            """{"status":"CONTINUE","action":"LONG_PRESS","node_id":3,"input_text":"","submit":false,"requires_confirmation":false,"evidence_node_id":-1,"reply":"Selecting file.","reason":"Long press row"}""",
            screen
        )
        assertEquals(UiActionType.LONG_PRESS, longPress.actionType)
        assertNull(UiAutomationPolicy.validateAction(longPress, screen, "select Report.pdf"))

        val sendLongPress = longPress.copy(nodeId = 4)
        assertEquals(
            "The final send or submit control must be pressed by the user.",
            UiAutomationPolicy.validateAction(sendLongPress, screen, "send file")
        )

        val homePlan = GeminiNluClient.parseUiStepPlan(
            """{"status":"CONTINUE","action":"HOME","node_id":-1,"input_text":"","submit":false,"requires_confirmation":false,"evidence_node_id":-1,"reply":"Going home.","reason":"Return to launcher"}""",
            screen
        )
        assertEquals(UiActionType.HOME, homePlan.actionType)
        assertNull(UiAutomationPolicy.validateAction(homePlan, screen, "go home"))

        val waitPlan = GeminiNluClient.parseUiStepPlan(
            """{"status":"CONTINUE","action":"WAIT","node_id":-1,"input_text":"","submit":false,"requires_confirmation":false,"evidence_node_id":-1,"reply":"Waiting for page.","reason":"Wait for load"}""",
            screen
        )
        assertEquals(UiActionType.WAIT, waitPlan.actionType)
        assertNull(UiAutomationPolicy.validateAction(waitPlan, screen, "wait for load"))

        val fallback = object : UiPlannerClient {
            override fun chooseNextUiStep(
                goal: String,
                snapshot: ScreenSnapshot,
                actionHistory: List<String>,
                triedNodeIds: Set<Int>
            ): UiStepPlan = waitPlan
        }
        val router = AndroidControlPlannerClient(endpoint = "", fallbackPlanner = fallback)
        assertEquals(waitPlan, router.chooseNextUiStep("wait", screen, emptyList()))
    }
}
