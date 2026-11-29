package org.loka.lite.device

import org.junit.Assert.*
import org.junit.Test
import org.loka.lite.accessibility.ScreenSnapshot
import org.loka.lite.accessibility.UiNodeSummary
import org.loka.lite.actions.AppCapabilityRegistry
import org.loka.lite.actions.CapabilityResolutionStatus
import org.loka.lite.actions.CapabilityResolver
import org.loka.lite.actions.InAppSearchResult
import org.loka.lite.actions.WhatsAppOpenResult
import org.loka.lite.engine.LanguageMix
import org.loka.lite.engine.LokaIntent
import org.loka.lite.engine.LokaPipeline
import org.loka.lite.execution.ExecutionOutcomeStatus
import org.loka.lite.execution.ExecutionStrategySelector
import org.loka.lite.execution.ExecutionVerifier

class DeviceCapabilityAndExecutionTest {

    private val defaultPermissions = PermissionSnapshot(
        recordAudioGranted = true,
        postNotificationsGranted = true,
        notificationsEnabled = true,
        readContactsGranted = true,
        accessibilityServiceEnabled = true,
        internetAvailable = true
    )

    private val sampleApps = listOf(
        InstalledAppEntry("com.android.vending", "Google Play Store", "google play store", supportsLaunch = true),
        InstalledAppEntry("com.google.android.apps.maps", "Maps", "maps", supportsLaunch = true, supportsGeoUrls = true),
        InstalledAppEntry("com.whatsapp", "WhatsApp", "whatsapp", supportsLaunch = true),
        InstalledAppEntry("com.brave.browser", "Brave", "brave", supportsLaunch = true, supportsWebUrls = true),
        InstalledAppEntry("org.malwarebytes.antimalware", "Malwarebytes", "malwarebytes", supportsLaunch = true),
        InstalledAppEntry("com.example.custom", "ShopLocal", "shoplocal", supportsLaunch = true, supportsSearchIntent = true),
        InstalledAppEntry("com.example.hidden", "Unlaunchable Helper", "unlaunchable", supportsLaunch = false),
        InstalledAppEntry("com.example.mybank", "SafeBank", "safebank", supportsLaunch = true)
    )

    private fun buildTestProfile(
        policy: DistributionPolicy = DistributionPolicy.PRIVATE_DEV,
        permissions: PermissionSnapshot = defaultPermissions,
        apps: List<InstalledAppEntry> = sampleApps
    ): DeviceProfile = DeviceCapabilityManager.buildProfile(
        sdkInt = 35,
        releaseVersion = "15",
        manufacturer = "Samsung",
        model = "SM-E156B",
        distributionPolicy = policy,
        permissions = permissions,
        installedApps = apps
    )

    @Test
    fun deviceCapabilityProfileAndInventoryFilteringRespectLaunchableAndPolicyRules() {
        val devProfile = buildTestProfile(policy = DistributionPolicy.PRIVATE_DEV)
        assertEquals(35, devProfile.sdkInt)
        assertTrue(ExecutionMethod.BOUNDED_ACCESSIBILITY in devProfile.availableExecutionMethods)
        assertNull(devProfile.findInstalledApp("com.example.hidden"))
        assertNotNull(devProfile.findInstalledApp("org.malwarebytes.antimalware"))

        val playProfile = buildTestProfile(policy = DistributionPolicy.PLAY_STORE)
        assertFalse(ExecutionMethod.BOUNDED_ACCESSIBILITY in playProfile.availableExecutionMethods)
        assertTrue(ExecutionMethod.ANDROID_INTENT in playProfile.availableExecutionMethods)
    }

    @Test
    fun capabilityRegistryDiscoversCapabilitiesDynamicallyFromDeviceApps() {
        val profile = buildTestProfile()
        val capabilities = AppCapabilityRegistry.capabilitiesForDevice(profile)

        assertTrue(capabilities.any { it.appPackage == "com.brave.browser" && it.capabilityId == "browser.web_search" })
        assertTrue(capabilities.any { it.appPackage == "com.example.custom" && it.capabilityId == "dynamic.search" })
        assertTrue(capabilities.any { it.appPackage == "org.malwarebytes.antimalware" && it.capabilityId == "ui.operate_controls" })
        // Banking apps never get dynamic UI automation capability registered.
        assertFalse(capabilities.any { it.appPackage == "com.example.mybank" && it.capabilityId == "ui.operate_controls" })
    }

    @Test
    fun capabilityResolverHandlesInstalledAvailableAuthorizedAndAbstractRequests() {
        val resolver = CapabilityResolver()
        val profile = buildTestProfile()

        val playResolution = resolver.resolve(LokaIntent.SearchInApp("Play Store", "hi"), profile)
        assertEquals(CapabilityResolutionStatus.RESOLVED, playResolution.status)
        assertTrue(playResolution.isAppInstalled && playResolution.isExecutable)

        val abstractLocation = resolver.resolveAbstractRequest("Open the location Rahul sent me", profile)
        assertNotNull(abstractLocation)
        assertEquals(CapabilityResolutionStatus.NEEDS_CLARIFICATION, abstractLocation!!.status)
        assertTrue(abstractLocation.isAppInstalled)
        assertFalse(abstractLocation.isAuthorized)

        val missingSpotify = resolver.resolve(LokaIntent.SearchInApp("Spotify", "lofi"), profile)
        assertEquals(CapabilityResolutionStatus.UNSUPPORTED, missingSpotify.status)
        assertFalse(missingSpotify.isAppInstalled)

        val genericBrowser = resolver.resolve(LokaIntent.OpenApp("Internet"), profile)
        assertEquals(CapabilityResolutionStatus.RESOLVED, genericBrowser.status)
        assertEquals("com.brave.browser", genericBrowser.matchedApp?.packageName)
    }

    @Test
    fun missingPermissionsAndPolicyBlocksAreReportedExplicitly() {
        val resolver = CapabilityResolver()
        val selector = ExecutionStrategySelector()

        val noContacts = buildTestProfile(permissions = defaultPermissions.copy(readContactsGranted = false))
        val waRes = resolver.resolve(LokaIntent.SendWhatsAppMessage("Mom", "Hi"), noContacts)
        assertEquals(CapabilityResolutionStatus.MISSING_PERMISSION, waRes.status)
        assertEquals(ExecutionOutcomeStatus.PERMISSION_REQUIRED, selector.select(waRes, noContacts).status)

        val noA11y = buildTestProfile(permissions = defaultPermissions.copy(accessibilityServiceEnabled = false))
        val uiRes = resolver.resolve(LokaIntent.UiAutomate("Malwarebytes", "check viruses"), noA11y)
        assertEquals(CapabilityResolutionStatus.MISSING_PERMISSION, uiRes.status)
        assertTrue(uiRes.requiresAccessibility)

        val playStoreBuild = buildTestProfile(policy = DistributionPolicy.PLAY_STORE)
        val blockedUi = resolver.resolve(LokaIntent.UiAutomate("Malwarebytes", "check viruses"), playStoreBuild)
        assertEquals(CapabilityResolutionStatus.BLOCKED_BY_POLICY, blockedUi.status)
        assertEquals(ExecutionOutcomeStatus.UNSUPPORTED, selector.select(blockedUi, playStoreBuild).status)
    }

    @Test
    fun strategySelectorEnforcesPriorityOrder() {
        val resolver = CapabilityResolver()
        val selector = ExecutionStrategySelector()
        val profile = buildTestProfile()

        val mapsRes = resolver.resolve(LokaIntent.OpenMaps("Bengaluru"), profile)
        assertEquals(ExecutionMethod.ANDROID_INTENT, selector.select(mapsRes, profile).selectedMethod)

        val playRes = resolver.resolve(LokaIntent.SearchInApp("Play Store", "hi"), profile)
        assertEquals(ExecutionMethod.DEEP_LINK, selector.select(playRes, profile).selectedMethod)

        val unknownAppRes = resolver.resolve(LokaIntent.UiAutomate("Malwarebytes", "scan now"), profile)
        assertEquals(ExecutionMethod.BOUNDED_ACCESSIBILITY, selector.select(unknownAppRes, profile).selectedMethod)
        assertFalse(unknownAppRes.requiresConfirmation)

        val deleteUiRes = resolver.resolve(LokaIntent.UiAutomate("Malwarebytes", "delete scan history"), profile)
        assertTrue(deleteUiRes.requiresConfirmation)
    }

    @Test
    fun verifierReportsStructuredEvidenceAndDistinguishesMismatches() {
        val resolver = CapabilityResolver()
        val profile = buildTestProfile()
        val mbRes = resolver.resolve(LokaIntent.OpenApp("Malwarebytes"), profile)

        val successVerifier = ExecutionVerifier(foregroundPackageReader = { "org.malwarebytes.antimalware" })
        assertEquals(
            ExecutionOutcomeStatus.SUCCESS,
            successVerifier.verifyAppLaunch("Malwarebytes", "Malwarebytes", mbRes).status
        )

        val mismatchVerifier = ExecutionVerifier(foregroundPackageReader = { "com.other.app" })
        assertEquals(
            ExecutionOutcomeStatus.VERIFICATION_FAILED,
            mismatchVerifier.verifyAppLaunch("Malwarebytes", "Malwarebytes", mbRes).status
        )

        val waRes = resolver.resolve(LokaIntent.SendWhatsAppMessage("Mom", "Hi"), profile)
        val waPrefill = successVerifier.verifyWhatsAppPrefill("Mom", "Hi", WhatsAppOpenResult.PREFILLED_IN_WHATSAPP, waRes)
        assertEquals(ExecutionOutcomeStatus.NEEDS_USER_ACTION, waPrefill.status)

        val searchUnsupported = successVerifier.verifyInAppSearch(
            "UnknownApp", "test", InAppSearchResult.UNSUPPORTED, ExecutionMethod.ANDROID_INTENT, mbRes
        )
        assertEquals(ExecutionOutcomeStatus.UNSUPPORTED, searchUnsupported.status)

        val uiSnapshot = ScreenSnapshot(
            packageName = "org.malwarebytes.antimalware",
            nodes = listOf(UiNodeSummary(1, "Scanning for threats", "TextView", false, false, false))
        )
        assertEquals(
            ExecutionOutcomeStatus.SUCCESS,
            successVerifier.verifyUiAutomationOutcome("scan for viruses", uiSnapshot, 1, "prev", mbRes).status
        )
    }

    @Test
    fun intentParserDynamicallyMatchesInstalledDeviceAppsWithoutHardcoding() {
        val installedOnThisPhone = listOf("ShopLocal", "Malwarebytes", "Brave")
        val pipeline = LokaPipeline(installedAppNamesProvider = { installedOnThisPhone })

        val parsed = pipeline.process("check ShopLocal for deals")
        assertTrue(parsed.intent is LokaIntent.UiAutomate)
        val ui = parsed.intent as LokaIntent.UiAutomate
        assertEquals("ShopLocal", ui.appQuery)
        assertEquals(LanguageMix.ENGLISH, parsed.languageMix)
    }
}
