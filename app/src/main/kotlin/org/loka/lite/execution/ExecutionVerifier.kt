package org.loka.lite.execution

import org.loka.lite.accessibility.ScreenSnapshot
import org.loka.lite.accessibility.UiAutomationPolicy
import org.loka.lite.actions.AppCapabilityRegistry
import org.loka.lite.actions.CapabilityResolution
import org.loka.lite.actions.InAppSearchResult
import org.loka.lite.actions.WhatsAppOpenResult
import org.loka.lite.device.ExecutionMethod

/** Verifies execution postconditions and produces structured [ExecutionResult] outcomes. */
class ExecutionVerifier(
    private val foregroundPackageReader: () -> String? = { null },
    private val foregroundSnapshotReader: () -> ScreenSnapshot? = { null }
) {

    fun verifyAppLaunch(
        appQuery: String,
        launchedLabel: String?,
        resolution: CapabilityResolution
    ): ExecutionResult {
        if (launchedLabel == null) {
            return ExecutionResult(
                status = ExecutionOutcomeStatus.FAILED,
                message = "Could not launch $appQuery.",
                methodUsed = ExecutionMethod.ANDROID_INTENT,
                resolution = resolution
            )
        }
        val expectedPkg = resolution.matchedApp?.packageName
        val observedPkg = foregroundPackageReader()
        if (expectedPkg != null && observedPkg != null && !observedPkg.equals(expectedPkg, ignoreCase = true)) {
            return ExecutionResult(
                status = ExecutionOutcomeStatus.VERIFICATION_FAILED,
                message = "Requested $launchedLabel, but $observedPkg remained in the foreground.",
                methodUsed = ExecutionMethod.ANDROID_INTENT,
                resolution = resolution,
                evidence = ExecutionEvidence("foreground_check", "Package mismatch", expectedPkg, observedPkg)
            )
        }
        return ExecutionResult(
            status = ExecutionOutcomeStatus.SUCCESS,
            message = "Opened $launchedLabel.",
            methodUsed = ExecutionMethod.ANDROID_INTENT,
            resolution = resolution,
            evidence = ExecutionEvidence(
                source = "activity_launch",
                detail = if (observedPkg != null) "Confirmed foreground app $observedPkg" else "Activity started for $launchedLabel",
                expectedPackage = expectedPkg,
                observedPackage = observedPkg
            )
        )
    }

    fun verifyInAppSearch(
        appQuery: String,
        searchQuery: String,
        searchResult: InAppSearchResult,
        method: ExecutionMethod,
        resolution: CapabilityResolution
    ): ExecutionResult = when (searchResult) {
        InAppSearchResult.OPENED -> {
            val expectedPkg = resolution.matchedApp?.packageName
            val observedPkg = foregroundPackageReader()
            val snapshot = foregroundSnapshotReader()
            val labels = snapshot?.nodes?.mapNotNull { it.text.takeIf(String::isNotBlank) }.orEmpty()
            val status = if (expectedPkg != null && observedPkg != null && !observedPkg.equals(expectedPkg, ignoreCase = true)) {
                ExecutionOutcomeStatus.VERIFICATION_FAILED
            } else {
                ExecutionOutcomeStatus.SUCCESS
            }
            ExecutionResult(
                status = status,
                message = if (status == ExecutionOutcomeStatus.SUCCESS) {
                    "Searched \"$searchQuery\" in $appQuery."
                } else {
                    "Dispatched search to $appQuery, but foreground package was $observedPkg."
                },
                methodUsed = method,
                resolution = resolution,
                evidence = ExecutionEvidence(
                    source = "search_dispatch",
                    detail = "Query \"$searchQuery\" opened via $method",
                    expectedPackage = expectedPkg,
                    observedPackage = observedPkg,
                    observedLabels = labels.take(10)
                )
            )
        }
        InAppSearchResult.UNSUPPORTED -> ExecutionResult(
            status = ExecutionOutcomeStatus.UNSUPPORTED,
            message = "In-app search is not supported for $appQuery.",
            methodUsed = method,
            resolution = resolution
        )
        InAppSearchResult.UNAVAILABLE -> ExecutionResult(
            status = ExecutionOutcomeStatus.FAILED,
            message = "$appQuery is unavailable for search on this device.",
            methodUsed = method,
            resolution = resolution
        )
    }

    fun verifyMapsSearch(
        query: String,
        launched: Boolean,
        resolution: CapabilityResolution
    ): ExecutionResult {
        if (!launched) {
            return ExecutionResult(
                status = ExecutionOutcomeStatus.FAILED,
                message = "No application on this device could open \"$query\" on the map.",
                methodUsed = ExecutionMethod.ANDROID_INTENT,
                resolution = resolution
            )
        }
        val observedPkg = foregroundPackageReader()
        val snapshot = foregroundSnapshotReader()
        val labels = snapshot?.nodes?.mapNotNull { it.text.takeIf(String::isNotBlank) }.orEmpty()
        val expectedPkg = resolution.matchedApp?.packageName ?: AppCapabilityRegistry.MAPS_PACKAGE
        if (observedPkg != null && !observedPkg.equals(expectedPkg, ignoreCase = true) && !observedPkg.contains("maps", true)) {
            return ExecutionResult(
                status = ExecutionOutcomeStatus.VERIFICATION_FAILED,
                message = "Maps intent started, but active package is $observedPkg.",
                methodUsed = ExecutionMethod.ANDROID_INTENT,
                resolution = resolution,
                evidence = ExecutionEvidence("maps_verify", "Unexpected foreground package", expectedPkg, observedPkg, labels.take(8))
            )
        }
        return ExecutionResult(
            status = ExecutionOutcomeStatus.SUCCESS,
            message = "Opened Maps for \"$query\".",
            methodUsed = ExecutionMethod.ANDROID_INTENT,
            resolution = resolution,
            evidence = ExecutionEvidence("maps_verify", "Maps intent opened for $query", expectedPkg, observedPkg, labels.take(8))
        )
    }

    fun verifyWhatsAppPrefill(
        contactQuery: String,
        message: String,
        openResult: WhatsAppOpenResult,
        resolution: CapabilityResolution
    ): ExecutionResult = when (openResult) {
        WhatsAppOpenResult.PREFILLED_IN_WHATSAPP -> ExecutionResult(
            status = ExecutionOutcomeStatus.NEEDS_USER_ACTION,
            message = "Pre-filled WhatsApp message for $contactQuery. Please review and tap Send yourself.",
            methodUsed = ExecutionMethod.DEEP_LINK,
            resolution = resolution,
            evidence = ExecutionEvidence(
                source = "whatsapp_prefill",
                detail = "Draft prepared for $contactQuery (${message.length} chars); not auto-sent.",
                expectedPackage = resolution.matchedApp?.packageName ?: "com.whatsapp",
                observedPackage = foregroundPackageReader()
            )
        )
        WhatsAppOpenResult.SHARE_SHEET -> ExecutionResult(
            status = ExecutionOutcomeStatus.PARTIAL_SUCCESS,
            message = "Opened Android share sheet with pre-filled message for $contactQuery.",
            methodUsed = ExecutionMethod.ANDROID_INTENT,
            resolution = resolution,
            evidence = ExecutionEvidence("share_sheet", "User must pick target app and send manually.")
        )
        WhatsAppOpenResult.UNAVAILABLE -> ExecutionResult(
            status = ExecutionOutcomeStatus.UNSUPPORTED,
            message = "No messaging or share handler is available on this device.",
            methodUsed = ExecutionMethod.ANDROID_INTENT,
            resolution = resolution
        )
    }

    fun verifyUiAutomationOutcome(
        goal: String,
        snapshot: ScreenSnapshot?,
        evidenceNodeId: Int?,
        beforeFingerprint: String?,
        resolution: CapabilityResolution?
    ): ExecutionResult {
        if (snapshot == null) {
            return ExecutionResult(
                status = ExecutionOutcomeStatus.VERIFICATION_FAILED,
                message = "Screen could not be inspected after automation.",
                methodUsed = ExecutionMethod.BOUNDED_ACCESSIBILITY,
                resolution = resolution
            )
        }
        val verified = UiAutomationPolicy.goalVerified(goal, snapshot, evidenceNodeId, beforeFingerprint)
        val observedLabels = snapshot.nodes.mapNotNull { it.text.takeIf(String::isNotBlank) }.take(10)
        return ExecutionResult(
            status = if (verified) ExecutionOutcomeStatus.SUCCESS else ExecutionOutcomeStatus.VERIFICATION_FAILED,
            message = if (verified) "Verified completion on ${snapshot.packageName}." else "Action ran, but expected evidence was not confirmed on screen.",
            methodUsed = ExecutionMethod.BOUNDED_ACCESSIBILITY,
            resolution = resolution,
            evidence = ExecutionEvidence(
                source = "accessibility_tree",
                detail = if (verified) "Evidence node $evidenceNodeId confirmed goal" else "Missing goal evidence on screen",
                expectedPackage = resolution?.matchedApp?.packageName,
                observedPackage = snapshot.packageName,
                observedLabels = observedLabels
            )
        )
    }
}
