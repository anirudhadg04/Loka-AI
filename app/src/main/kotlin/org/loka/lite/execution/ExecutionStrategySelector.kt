package org.loka.lite.execution

import org.loka.lite.actions.AppCapabilityRegistry
import org.loka.lite.actions.CapabilityResolution
import org.loka.lite.actions.CapabilityResolutionStatus
import org.loka.lite.device.DeviceProfile
import org.loka.lite.device.DistributionPolicy
import org.loka.lite.device.ExecutionMethod

/**
 * Selects the highest-priority valid execution method:
 * 1. INTEGRATION_API -> 2. ANDROID_INTENT -> 3. DEEP_LINK -> 4. BOUNDED_ACCESSIBILITY
 * without silently switching to a lower-safety or mismatched alternative.
 */
class ExecutionStrategySelector {

    fun select(resolution: CapabilityResolution, profile: DeviceProfile): StrategyDecision {
        return when (resolution.status) {
            CapabilityResolutionStatus.MISSING_PERMISSION -> StrategyDecision(
                selectedMethod = null,
                status = ExecutionOutcomeStatus.PERMISSION_REQUIRED,
                reason = resolution.reason,
                requiresConfirmation = resolution.requiresConfirmation
            )
            CapabilityResolutionStatus.BLOCKED_BY_POLICY -> StrategyDecision(
                selectedMethod = null,
                status = ExecutionOutcomeStatus.UNSUPPORTED,
                reason = resolution.reason
            )
            CapabilityResolutionStatus.NEEDS_CLARIFICATION -> StrategyDecision(
                selectedMethod = null,
                status = ExecutionOutcomeStatus.NEEDS_USER_ACTION,
                reason = resolution.reason
            )
            CapabilityResolutionStatus.UNSUPPORTED -> StrategyDecision(
                selectedMethod = null,
                status = ExecutionOutcomeStatus.UNSUPPORTED,
                reason = resolution.reason
            )
            CapabilityResolutionStatus.RESOLVED -> selectFromCapability(resolution, profile)
        }
    }

    private fun selectFromCapability(
        resolution: CapabilityResolution,
        profile: DeviceProfile
    ): StrategyDecision {
        val capability = resolution.capability
            ?: return StrategyDecision(
                selectedMethod = ExecutionMethod.INTEGRATION_API,
                status = ExecutionOutcomeStatus.SUCCESS,
                reason = resolution.reason,
                requiresConfirmation = resolution.requiresConfirmation
            )

        if (!AppCapabilityRegistry.isSatisfiedByDevice(capability, profile)) {
            return StrategyDecision(
                selectedMethod = null,
                status = ExecutionOutcomeStatus.UNSUPPORTED,
                reason = "Capability ${capability.capabilityId} is not satisfied on this device/policy."
            )
        }

        val chosen = METHOD_PRIORITY.firstOrNull { candidate ->
            candidate in capability.executionMethods &&
                candidate in profile.availableExecutionMethods &&
                (candidate != ExecutionMethod.BOUNDED_ACCESSIBILITY ||
                    profile.distributionPolicy != DistributionPolicy.PLAY_STORE)
        } ?: return StrategyDecision(
            selectedMethod = null,
            status = ExecutionOutcomeStatus.UNSUPPORTED,
            reason = "No permitted execution strategy is available for ${capability.capabilityId}."
        )

        return StrategyDecision(
            selectedMethod = chosen,
            status = ExecutionOutcomeStatus.SUCCESS,
            reason = "Selected $chosen for ${capability.capabilityId}.",
            requiresConfirmation = resolution.requiresConfirmation || capability.requiresConfirmation
        )
    }

    companion object {
        val METHOD_PRIORITY = listOf(
            ExecutionMethod.INTEGRATION_API,
            ExecutionMethod.ANDROID_INTENT,
            ExecutionMethod.DEEP_LINK,
            ExecutionMethod.BOUNDED_ACCESSIBILITY
        )
    }
}
