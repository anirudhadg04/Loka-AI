package org.loka.lite.execution

import org.loka.lite.actions.CapabilityResolution
import org.loka.lite.device.ExecutionMethod

enum class ExecutionOutcomeStatus {
    SUCCESS,
    PARTIAL_SUCCESS,
    NEEDS_USER_ACTION,
    UNSUPPORTED,
    PERMISSION_REQUIRED,
    FAILED,
    VERIFICATION_FAILED
}

data class ExecutionEvidence(
    val source: String,
    val detail: String,
    val expectedPackage: String? = null,
    val observedPackage: String? = null,
    val observedLabels: List<String> = emptyList(),
    val verifiedAtMillis: Long = System.currentTimeMillis()
)

data class StrategyDecision(
    val selectedMethod: ExecutionMethod?,
    val status: ExecutionOutcomeStatus,
    val reason: String,
    val requiresConfirmation: Boolean = false
)

data class ExecutionResult(
    val status: ExecutionOutcomeStatus,
    val message: String,
    val methodUsed: ExecutionMethod? = null,
    val resolution: CapabilityResolution? = null,
    val evidence: ExecutionEvidence? = null,
    val affectedItemCount: Int? = null
) {
    val isSuccessful: Boolean
        get() = status == ExecutionOutcomeStatus.SUCCESS || status == ExecutionOutcomeStatus.NEEDS_USER_ACTION
}
