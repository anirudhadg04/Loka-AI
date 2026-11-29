package org.loka.lite.execution

import android.content.Context
import org.loka.lite.actions.CapabilityResolution
import org.loka.lite.actions.InAppSearchResult
import org.loka.lite.actions.LocalActionExecutor
import org.loka.lite.device.ExecutionMethod
import org.loka.lite.engine.LokaIntent

/** Executes standard Android explicit/implicit intent operations (app launch, Maps, ACTION_SEARCH, share sheet). */
class IntentExecutionAdapter(
    private val localActionExecutor: LocalActionExecutor,
    private val verifier: ExecutionVerifier
) {
    fun execute(
        activityContext: Context,
        intent: LokaIntent,
        resolution: CapabilityResolution,
        canReadContacts: Boolean = true
    ): ExecutionResult? = when (intent) {
        is LokaIntent.OpenApp -> {
            val launched = localActionExecutor.launchApp(
                activityContext = activityContext,
                appQuery = intent.appQuery,
                resolvedPackageName = resolution.matchedApp?.packageName
            )
            verifier.verifyAppLaunch(intent.appQuery, launched, resolution)
        }
        is LokaIntent.OpenMaps -> {
            val launched = localActionExecutor.openMaps(activityContext, intent.query)
            verifier.verifyMapsSearch(intent.query, launched, resolution)
        }
        is LokaIntent.SearchInApp -> {
            val res = localActionExecutor.searchInApp(
                activityContext = activityContext,
                appQuery = intent.appQuery,
                searchQuery = intent.query,
                resolvedPackageName = resolution.matchedApp?.packageName
            )
            verifier.verifyInAppSearch(intent.appQuery, intent.query, res, ExecutionMethod.ANDROID_INTENT, resolution)
        }
        is LokaIntent.SendWhatsAppMessage -> {
            val res = localActionExecutor.openWhatsAppPrefill(activityContext, intent.contactQuery, intent.message, canReadContacts)
            verifier.verifyWhatsAppPrefill(intent.contactQuery, intent.message, res, resolution)
        }
        else -> null
    }
}
