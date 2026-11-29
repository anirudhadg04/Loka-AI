package org.loka.lite.nlu

import org.loka.lite.accessibility.ScreenSnapshot
import org.loka.lite.accessibility.UiStepPlan

/**
 * Abstraction for UI navigation step planning (e.g., [GeminiNluClient] or an
 * AndroidControl fine-tuned planner endpoint via [AndroidControlPlannerClient]).
 */
interface UiPlannerClient {
    fun chooseNextUiStep(
        goal: String,
        snapshot: ScreenSnapshot,
        actionHistory: List<String>,
        triedNodeIds: Set<Int> = emptySet()
    ): UiStepPlan
}
