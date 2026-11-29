package org.loka.lite.execution

import android.content.Context
import org.loka.lite.actions.CapabilityResolution
import org.loka.lite.actions.CapabilityResolver
import org.loka.lite.actions.LocalActionExecutor
import org.loka.lite.device.DeviceCapabilityManager
import org.loka.lite.device.DeviceProfile
import org.loka.lite.device.ExecutionMethod
import org.loka.lite.engine.LokaIntent

/**
 * Coordinates device-aware capability resolution, execution strategy selection,
 * adapter dispatch, and postcondition verification.
 */
class ExecutionCoordinator(
    private val deviceCapabilityManager: DeviceCapabilityManager,
    private val localActionExecutor: LocalActionExecutor,
    private val verifier: ExecutionVerifier,
    private val resolver: CapabilityResolver = CapabilityResolver(),
    private val strategySelector: ExecutionStrategySelector = ExecutionStrategySelector(),
    private val integrationAdapter: IntegrationExecutionAdapter = IntegrationExecutionAdapter(localActionExecutor),
    private val intentAdapter: IntentExecutionAdapter = IntentExecutionAdapter(localActionExecutor, verifier),
    private val deepLinkAdapter: DeepLinkExecutionAdapter = DeepLinkExecutionAdapter(localActionExecutor, verifier),
    private val accessibilityAdapter: AccessibilityExecutionAdapter = AccessibilityExecutionAdapter()
) {

    fun currentDeviceProfile(forceRefresh: Boolean = false): DeviceProfile =
        deviceCapabilityManager.currentProfile(forceRefresh)

    fun planExecution(intent: LokaIntent, rawTranscript: String? = null): Pair<StrategyDecision, CapabilityResolution> {
        val profile = deviceCapabilityManager.currentProfile()
        val abstractGap = rawTranscript?.let { resolver.resolveAbstractRequest(it, profile) }
        val resolution = abstractGap ?: resolver.resolve(intent, profile)
        val decision = strategySelector.select(resolution, profile)
        return decision to resolution
    }

    fun execute(
        activityContext: Context,
        intent: LokaIntent,
        formattedResponse: String,
        rawTranscript: String? = null,
        canReadContacts: Boolean = true
    ): ExecutionResult {
        val (decision, resolution) = planExecution(intent, rawTranscript)
        val method = decision.selectedMethod ?: return ExecutionResult(
            status = decision.status,
            message = decision.reason,
            methodUsed = null,
            resolution = resolution
        )

        return when (method) {
            ExecutionMethod.INTEGRATION_API -> integrationAdapter.execute(intent, resolution, formattedResponse)
                ?: ExecutionResult(ExecutionOutcomeStatus.UNSUPPORTED, "Unsupported integration action.", method, resolution)
            ExecutionMethod.ANDROID_INTENT -> intentAdapter.execute(activityContext, intent, resolution, canReadContacts)
                ?: deepLinkAdapter.execute(activityContext, intent, resolution, canReadContacts)
                ?: ExecutionResult(ExecutionOutcomeStatus.UNSUPPORTED, "Unsupported intent action.", method, resolution)
            ExecutionMethod.DEEP_LINK -> deepLinkAdapter.execute(activityContext, intent, resolution, canReadContacts)
                ?: intentAdapter.execute(activityContext, intent, resolution, canReadContacts)
                ?: ExecutionResult(ExecutionOutcomeStatus.UNSUPPORTED, "Unsupported deep link action.", method, resolution)
            ExecutionMethod.BOUNDED_ACCESSIBILITY -> if (intent is LokaIntent.UiAutomate) {
                accessibilityAdapter.prepareExecution(intent, resolution)
            } else {
                ExecutionResult(
                    status = ExecutionOutcomeStatus.NEEDS_USER_ACTION,
                    message = "Delegate to bounded UI automation.",
                    methodUsed = ExecutionMethod.BOUNDED_ACCESSIBILITY,
                    resolution = resolution
                )
            }
        }
    }
}
