package org.loka.lite.execution

import org.loka.lite.actions.CapabilityResolution
import org.loka.lite.device.ExecutionMethod
import org.loka.lite.engine.LokaIntent

/** Coordinates bounded accessibility automation delegation and post-execution verification reporting. */
class AccessibilityExecutionAdapter {
    fun prepareExecution(
        intent: LokaIntent.UiAutomate,
        resolution: CapabilityResolution
    ): ExecutionResult {
        if (!resolution.isExecutable) {
            val status = when {
                resolution.requiresAccessibility -> ExecutionOutcomeStatus.PERMISSION_REQUIRED
                else -> ExecutionOutcomeStatus.UNSUPPORTED
            }
            return ExecutionResult(
                status = status,
                message = resolution.reason,
                methodUsed = ExecutionMethod.BOUNDED_ACCESSIBILITY,
                resolution = resolution
            )
        }
        return ExecutionResult(
            status = ExecutionOutcomeStatus.NEEDS_USER_ACTION,
            message = "Delegating \"${intent.instruction}\" to bounded UI automation.",
            methodUsed = ExecutionMethod.BOUNDED_ACCESSIBILITY,
            resolution = resolution
        )
    }
}
