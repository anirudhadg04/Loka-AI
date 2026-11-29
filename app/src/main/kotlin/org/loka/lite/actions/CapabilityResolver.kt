package org.loka.lite.actions

import org.loka.lite.accessibility.UiAutomationPolicy
import org.loka.lite.device.AppCategory
import org.loka.lite.device.AppInventoryScanner
import org.loka.lite.device.DeviceProfile
import org.loka.lite.device.DistributionPolicy
import org.loka.lite.device.DomainAccessStatus
import org.loka.lite.device.DomainAccessSummary
import org.loka.lite.device.ExecutionMethod
import org.loka.lite.device.InstalledAppEntry
import org.loka.lite.engine.LokaIntent
import java.util.Locale

enum class CapabilityResolutionStatus {
    RESOLVED,
    MISSING_PERMISSION,
    BLOCKED_BY_POLICY,
    NEEDS_CLARIFICATION,
    UNSUPPORTED
}

/**
 * Distinguishes installed application, known capability, availability, authorization,
 * and final executability before selecting an execution strategy.
 */
data class CapabilityResolution(
    val status: CapabilityResolutionStatus,
    val isAppInstalled: Boolean,
    val isKnownCapability: Boolean,
    val isCurrentlyAvailable: Boolean,
    val isAuthorized: Boolean,
    val isExecutable: Boolean,
    val matchedApp: InstalledAppEntry? = null,
    val capability: AppCapability? = null,
    val missingPermissions: Set<String> = emptySet(),
    val requiresAccessibility: Boolean = false,
    val requiresConfirmation: Boolean = false,
    val reason: String
)

/**
 * Resolves spoken user intents and abstract multi-step requests into device-supported
 * capabilities based on the active [DeviceProfile].
 */
class CapabilityResolver {

    fun resolve(intent: LokaIntent, profile: DeviceProfile): CapabilityResolution {
        val deviceCapabilities = AppCapabilityRegistry.capabilitiesForDevice(profile)
        return when (intent) {
            is LokaIntent.OpenApp -> resolveOpenApp(intent.appQuery, profile, deviceCapabilities)
            is LokaIntent.SearchInApp -> resolveSearchInApp(intent.appQuery, profile, deviceCapabilities)
            is LokaIntent.UiAutomate -> resolveUiAutomate(intent.appQuery, intent.instruction, profile, deviceCapabilities)
            is LokaIntent.OpenMaps -> resolveMaps(intent.query, profile, deviceCapabilities)
            is LokaIntent.SendWhatsAppMessage -> resolveWhatsApp(profile, deviceCapabilities)
            is LokaIntent.CreateReminder -> resolveInternal(
                capabilityId = "loka.reminders",
                profile = profile,
                capabilities = deviceCapabilities,
                requiresConfirmation = false
            )
            is LokaIntent.DeleteReminder -> resolveInternal(
                capabilityId = "loka.reminders",
                profile = profile,
                capabilities = deviceCapabilities,
                requiresConfirmation = true
            )
            is LokaIntent.SaveNote -> resolveInternal(
                capabilityId = "loka.notes",
                profile = profile,
                capabilities = deviceCapabilities,
                requiresConfirmation = false
            )
            is LokaIntent.DeleteNote -> resolveInternal(
                capabilityId = "loka.notes",
                profile = profile,
                capabilities = deviceCapabilities,
                requiresConfirmation = true
            )
            is LokaIntent.GetNews -> resolveInternal(
                capabilityId = "loka.news",
                profile = profile,
                capabilities = deviceCapabilities,
                requiresConfirmation = false
            )
            is LokaIntent.DirectAnswer,
            is LokaIntent.Clarify,
            is LokaIntent.Unknown -> CapabilityResolution(
                status = CapabilityResolutionStatus.RESOLVED,
                isAppInstalled = true,
                isKnownCapability = true,
                isCurrentlyAvailable = true,
                isAuthorized = true,
                isExecutable = true,
                reason = "Conversational or clarification response."
            )
        }
    }

    fun resolveAllDomains(profile: DeviceProfile): Map<AppCategory, DomainAccessSummary> {
        val deviceCapabilities = AppCapabilityRegistry.capabilitiesForDevice(profile)
        return AppCategory.entries.associateWith { category ->
            resolveDomainAccess(category, profile, deviceCapabilities)
        }
    }

    fun resolveDomainAccess(
        category: AppCategory,
        profile: DeviceProfile,
        capabilities: List<AppCapability> = AppCapabilityRegistry.capabilitiesForDevice(profile)
    ): DomainAccessSummary {
        val apps = profile.appsInCategory(category)
        if (apps.isEmpty()) {
            return DomainAccessSummary(
                category = category,
                status = DomainAccessStatus.NO_APPS_INSTALLED,
                apps = emptyList(),
                launchReadyApps = emptyList(),
                actionReadyApps = emptyList(),
                restrictedApps = emptyList(),
                availableExecutionMethods = emptySet()
            )
        }

        val granted = profile.permissions.grantedRuntimePermissions
        val launchReadyApps = mutableListOf<InstalledAppEntry>()
        val actionReadyApps = mutableListOf<InstalledAppEntry>()
        val restrictedApps = mutableListOf<InstalledAppEntry>()
        val missingPermissions = linkedSetOf<String>()
        val availableMethods = linkedSetOf<ExecutionMethod>()
        var needsAccessibility = false

        for (app in apps) {
            if (app.supportsLaunch) {
                launchReadyApps += app
                availableMethods += ExecutionMethod.ANDROID_INTENT
            }
            val isSensitive = UiAutomationPolicy.isSensitivePackage(app.packageName) ||
                UiAutomationPolicy.isSensitiveTargetName(app.appName)
            if (isSensitive) {
                restrictedApps += app
            }

            val appCaps = capabilities.filter {
                it.appPackage.equals(app.packageName, ignoreCase = true) && it.capabilityId != "app.launch"
            }
            var appHasReadyAction = false
            for (cap in appCaps) {
                val capMissingPerms = cap.requiredPermissions - granted
                missingPermissions += capMissingPerms
                val policyAllowed = profile.distributionPolicy !in cap.availability.disallowedPolicies
                val accessibilityOk = !cap.availability.requiresAccessibility || profile.permissions.accessibilityServiceEnabled
                if (cap.availability.requiresAccessibility && !profile.permissions.accessibilityServiceEnabled &&
                    profile.distributionPolicy != DistributionPolicy.PLAY_STORE && !isSensitive
                ) {
                    needsAccessibility = true
                }
                val supportedMethods = cap.executionMethods.filter { it in profile.availableExecutionMethods }
                availableMethods += supportedMethods
                if (policyAllowed && accessibilityOk && capMissingPerms.isEmpty() && supportedMethods.isNotEmpty()) {
                    appHasReadyAction = true
                }
            }
            if (appHasReadyAction) {
                actionReadyApps += app
            }
        }

        val status = when {
            launchReadyApps.isNotEmpty() || actionReadyApps.isNotEmpty() -> DomainAccessStatus.ACCESS_READY
            missingPermissions.isNotEmpty() || needsAccessibility -> DomainAccessStatus.PERMISSION_NEEDED
            restrictedApps.isNotEmpty() -> DomainAccessStatus.RESTRICTED_BY_POLICY
            else -> DomainAccessStatus.NO_APPS_INSTALLED
        }

        return DomainAccessSummary(
            category = category,
            status = status,
            apps = apps,
            launchReadyApps = launchReadyApps,
            actionReadyApps = actionReadyApps,
            restrictedApps = restrictedApps,
            availableExecutionMethods = availableMethods,
            missingPermissions = missingPermissions,
            requiresAccessibilityForInApp = needsAccessibility
        )
    }

    /**
     * Resolves abstract multi-step requests that depend on unavailable integrations
     * (for example: "Open the location Rahul sent me").
     */
    fun resolveAbstractRequest(requestText: String, profile: DeviceProfile): CapabilityResolution? {
        val lower = requestText.lowercase(Locale.ROOT)
        val asksForSentLocation = Regex("""\b(location|address|place)\b.*\b(sent|shared|messaged|texted)\b""")
            .containsMatchIn(lower)
        if (!asksForSentLocation) return null

        val mapsCap = AppCapabilityRegistry.capabilitiesForDevice(profile)
            .firstOrNull { it.capabilityId == "maps.search_location" }
        return CapabilityResolution(
            status = CapabilityResolutionStatus.NEEDS_CLARIFICATION,
            isAppInstalled = mapsCap != null,
            isKnownCapability = mapsCap != null,
            isCurrentlyAvailable = false,
            isAuthorized = false,
            isExecutable = false,
            matchedApp = mapsCap?.let { profile.findInstalledApp(it.appPackage) },
            capability = mapsCap,
            reason = "LOKA cannot read private messages from other apps to retrieve the sender's location. Tell me the place name or address to open it in Maps."
        )
    }

    private fun resolveOpenApp(
        appQuery: String,
        profile: DeviceProfile,
        capabilities: List<AppCapability>
    ): CapabilityResolution {
        val app = matchInstalledApp(appQuery, profile)
            ?: return CapabilityResolution(
                status = CapabilityResolutionStatus.UNSUPPORTED,
                isAppInstalled = false,
                isKnownCapability = false,
                isCurrentlyAvailable = false,
                isAuthorized = false,
                isExecutable = false,
                reason = "$appQuery is not installed or visible on this device."
            )
        val cap = capabilities.firstOrNull {
            it.appPackage.equals(app.packageName, ignoreCase = true) && it.capabilityId == "app.launch"
        }
        return CapabilityResolution(
            status = CapabilityResolutionStatus.RESOLVED,
            isAppInstalled = true,
            isKnownCapability = cap != null,
            isCurrentlyAvailable = cap != null,
            isAuthorized = true,
            isExecutable = app.supportsLaunch,
            matchedApp = app,
            capability = cap,
            reason = "Launchable app found on device."
        )
    }

    private fun resolveSearchInApp(
        appQuery: String,
        profile: DeviceProfile,
        capabilities: List<AppCapability>
    ): CapabilityResolution {
        val curated = AppCapabilityRegistry.findCuratedForQuery(appQuery)
        val matchedApp = curated?.let { profile.findInstalledApp(it.appPackage) }
            ?: matchInstalledApp(appQuery, profile)

        val isSettings = AppCapabilityRegistry.normalizeAppKey(appQuery) in setOf("settings", "systemsettings")
        if (matchedApp == null && !isSettings) {
            return CapabilityResolution(
                status = CapabilityResolutionStatus.UNSUPPORTED,
                isAppInstalled = false,
                isKnownCapability = curated != null,
                isCurrentlyAvailable = false,
                isAuthorized = false,
                isExecutable = false,
                capability = curated,
                reason = "$appQuery is not installed or visible on this device."
            )
        }

        val cap = capabilities.firstOrNull { cap ->
            val pkgMatch = matchedApp != null && cap.appPackage.equals(matchedApp.packageName, ignoreCase = true)
            val settingsMatch = isSettings && cap.capabilityId == "settings.open_section"
            (pkgMatch || settingsMatch) &&
                cap.capabilityId != "app.launch" &&
                (cap.capabilityId.contains("search") || cap.capabilityId == "settings.open_section")
        }

        if (cap == null) {
            // Fall back to bounded UI automation on unknown/non-search-intent apps if permitted.
            val uiCap = matchedApp?.let { app ->
                capabilities.firstOrNull {
                    it.appPackage.equals(app.packageName, ignoreCase = true) && it.capabilityId == "ui.operate_controls"
                }
            }
            if (uiCap != null) {
                return resolveUiCapability(matchedApp, uiCap, "", profile)
            }
            return CapabilityResolution(
                status = CapabilityResolutionStatus.UNSUPPORTED,
                isAppInstalled = true,
                isKnownCapability = false,
                isCurrentlyAvailable = false,
                isAuthorized = true,
                isExecutable = false,
                matchedApp = matchedApp,
                reason = "${matchedApp?.appName ?: appQuery} does not expose a supported search capability."
            )
        }

        return CapabilityResolution(
            status = CapabilityResolutionStatus.RESOLVED,
            isAppInstalled = true,
            isKnownCapability = true,
            isCurrentlyAvailable = true,
            isAuthorized = true,
            isExecutable = true,
            matchedApp = matchedApp,
            capability = cap,
            reason = "Direct app search capability resolved."
        )
    }

    private fun resolveUiAutomate(
        appQuery: String,
        instruction: String,
        profile: DeviceProfile,
        capabilities: List<AppCapability>
    ): CapabilityResolution {
        val sensitive = (!appQuery.isBlank() &&
            (UiAutomationPolicy.isSensitiveTargetName(appQuery) || UiAutomationPolicy.isSensitivePackage(appQuery))) ||
            UiAutomationPolicy.containsCredentialValue(instruction)
        if (sensitive) {
            return CapabilityResolution(
                status = CapabilityResolutionStatus.BLOCKED_BY_POLICY,
                isAppInstalled = true,
                isKnownCapability = false,
                isCurrentlyAvailable = false,
                isAuthorized = false,
                isExecutable = false,
                reason = "Sensitive applications and credential values are blocked by security policy."
            )
        }

        val requiresConfirm = UiAutomationPolicy.isDeleteOrRemoveInstruction(instruction)
        if (appQuery.isBlank() || appQuery.equals("this app", true) || appQuery.contains("current app", true)) {
            if (profile.distributionPolicy == DistributionPolicy.PLAY_STORE) {
                return CapabilityResolution(
                    status = CapabilityResolutionStatus.BLOCKED_BY_POLICY,
                    isAppInstalled = true,
                    isKnownCapability = true,
                    isCurrentlyAvailable = false,
                    isAuthorized = false,
                    isExecutable = false,
                    reason = "General Accessibility automation is disabled under Google Play distribution policy."
                )
            }
            if (!profile.permissions.accessibilityServiceEnabled) {
                return CapabilityResolution(
                    status = CapabilityResolutionStatus.MISSING_PERMISSION,
                    isAppInstalled = true,
                    isKnownCapability = true,
                    isCurrentlyAvailable = false,
                    isAuthorized = false,
                    isExecutable = false,
                    requiresAccessibility = true,
                    requiresConfirmation = requiresConfirm,
                    reason = "LOKA Accessibility Agent must be enabled to operate the foreground app."
                )
            }
            return CapabilityResolution(
                status = CapabilityResolutionStatus.RESOLVED,
                isAppInstalled = true,
                isKnownCapability = true,
                isCurrentlyAvailable = true,
                isAuthorized = true,
                isExecutable = true,
                requiresAccessibility = true,
                requiresConfirmation = requiresConfirm,
                reason = "Foreground app controls can be inspected via bounded Accessibility."
            )
        }

        val app = matchInstalledApp(appQuery, profile)
            ?: return CapabilityResolution(
                status = CapabilityResolutionStatus.UNSUPPORTED,
                isAppInstalled = false,
                isKnownCapability = false,
                isCurrentlyAvailable = false,
                isAuthorized = false,
                isExecutable = false,
                reason = "$appQuery is not installed or visible on this device."
            )

        val uiCap = capabilities.firstOrNull {
            it.appPackage.equals(app.packageName, ignoreCase = true) && it.capabilityId == "ui.operate_controls"
        } ?: AppCapability(
            appPackage = app.packageName,
            capabilityId = "ui.operate_controls",
            description = "Operate visible controls inside ${app.appName}",
            executionMethods = listOf(ExecutionMethod.BOUNDED_ACCESSIBILITY),
            isDynamicallyDiscovered = true
        )
        return resolveUiCapability(app, uiCap, instruction, profile)
    }

    private fun resolveUiCapability(
        app: InstalledAppEntry,
        cap: AppCapability,
        instruction: String,
        profile: DeviceProfile
    ): CapabilityResolution {
        val requiresConfirm = UiAutomationPolicy.isDeleteOrRemoveInstruction(instruction)
        if (profile.distributionPolicy == DistributionPolicy.PLAY_STORE) {
            return CapabilityResolution(
                status = CapabilityResolutionStatus.BLOCKED_BY_POLICY,
                isAppInstalled = true,
                isKnownCapability = true,
                isCurrentlyAvailable = false,
                isAuthorized = false,
                isExecutable = false,
                matchedApp = app,
                capability = cap,
                reason = "General UI automation is disabled in Google Play distribution builds."
            )
        }
        if (!profile.permissions.accessibilityServiceEnabled) {
            return CapabilityResolution(
                status = CapabilityResolutionStatus.MISSING_PERMISSION,
                isAppInstalled = true,
                isKnownCapability = true,
                isCurrentlyAvailable = false,
                isAuthorized = false,
                isExecutable = false,
                matchedApp = app,
                capability = cap,
                requiresAccessibility = true,
                requiresConfirmation = requiresConfirm,
                reason = "LOKA Accessibility Agent is not enabled."
            )
        }
        return CapabilityResolution(
            status = CapabilityResolutionStatus.RESOLVED,
            isAppInstalled = true,
            isKnownCapability = true,
            isCurrentlyAvailable = true,
            isAuthorized = true,
            isExecutable = true,
            matchedApp = app,
            capability = cap,
            requiresAccessibility = true,
            requiresConfirmation = requiresConfirm,
            reason = "Unknown/UI capability resolved via bounded Accessibility."
        )
    }

    private fun resolveMaps(
        query: String,
        profile: DeviceProfile,
        capabilities: List<AppCapability>
    ): CapabilityResolution {
        if (query.isBlank()) {
            return CapabilityResolution(
                status = CapabilityResolutionStatus.NEEDS_CLARIFICATION,
                isAppInstalled = false,
                isKnownCapability = true,
                isCurrentlyAvailable = false,
                isAuthorized = true,
                isExecutable = false,
                reason = "Specify a location or place to search."
            )
        }
        val cap = capabilities.firstOrNull { it.capabilityId == "maps.search_location" }
            ?: return CapabilityResolution(
                status = CapabilityResolutionStatus.UNSUPPORTED,
                isAppInstalled = false,
                isKnownCapability = true,
                isCurrentlyAvailable = false,
                isAuthorized = true,
                isExecutable = false,
                reason = "No Maps or geo-URL handler is visible on this device."
            )
        val app = profile.findInstalledApp(cap.appPackage)
        return CapabilityResolution(
            status = CapabilityResolutionStatus.RESOLVED,
            isAppInstalled = true,
            isKnownCapability = true,
            isCurrentlyAvailable = true,
            isAuthorized = true,
            isExecutable = true,
            matchedApp = app,
            capability = cap,
            reason = "Maps location capability resolved."
        )
    }

    private fun resolveWhatsApp(
        profile: DeviceProfile,
        capabilities: List<AppCapability>
    ): CapabilityResolution {
        val whatsappApp = profile.findInstalledApp("com.whatsapp")
            ?: profile.findInstalledApp("com.whatsapp.w4b")
        val cap = capabilities.firstOrNull { it.capabilityId == "whatsapp.prefill_message" }
        val missing = if (profile.permissions.readContactsGranted) emptySet() else setOf(android.Manifest.permission.READ_CONTACTS)
        if (missing.isNotEmpty()) {
            return CapabilityResolution(
                status = CapabilityResolutionStatus.MISSING_PERMISSION,
                isAppInstalled = whatsappApp != null,
                isKnownCapability = true,
                isCurrentlyAvailable = whatsappApp != null,
                isAuthorized = false,
                isExecutable = false,
                matchedApp = whatsappApp,
                capability = cap,
                missingPermissions = missing,
                reason = "Contacts permission is required to look up recipient phone numbers."
            )
        }
        return CapabilityResolution(
            status = CapabilityResolutionStatus.RESOLVED,
            isAppInstalled = whatsappApp != null,
            isKnownCapability = true,
            isCurrentlyAvailable = true,
            isAuthorized = true,
            isExecutable = true,
            matchedApp = whatsappApp,
            capability = cap,
            reason = if (whatsappApp != null) "WhatsApp prefill ready." else "Share sheet fallback ready."
        )
    }

    private fun resolveInternal(
        capabilityId: String,
        profile: DeviceProfile,
        capabilities: List<AppCapability>,
        requiresConfirmation: Boolean
    ): CapabilityResolution {
        val cap = capabilities.firstOrNull { it.capabilityId == capabilityId }
            ?: return CapabilityResolution(
                status = CapabilityResolutionStatus.UNSUPPORTED,
                isAppInstalled = true,
                isKnownCapability = false,
                isCurrentlyAvailable = false,
                isAuthorized = false,
                isExecutable = false,
                reason = "Capability $capabilityId is not registered."
            )
        val missing = buildSet {
            if (android.Manifest.permission.POST_NOTIFICATIONS in cap.requiredPermissions &&
                (!profile.permissions.postNotificationsGranted || !profile.permissions.notificationsEnabled)
            ) {
                add(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (missing.isNotEmpty()) {
            return CapabilityResolution(
                status = CapabilityResolutionStatus.MISSING_PERMISSION,
                isAppInstalled = true,
                isKnownCapability = true,
                isCurrentlyAvailable = true,
                isAuthorized = false,
                isExecutable = false,
                capability = cap,
                missingPermissions = missing,
                requiresConfirmation = requiresConfirmation,
                reason = "Missing notification permission for reminders."
            )
        }
        if (cap.availability.requiresOnline && !profile.permissions.internetAvailable) {
            return CapabilityResolution(
                status = CapabilityResolutionStatus.UNSUPPORTED,
                isAppInstalled = true,
                isKnownCapability = true,
                isCurrentlyAvailable = false,
                isAuthorized = true,
                isExecutable = false,
                capability = cap,
                reason = "Internet connection is unavailable."
            )
        }
        return CapabilityResolution(
            status = CapabilityResolutionStatus.RESOLVED,
            isAppInstalled = true,
            isKnownCapability = true,
            isCurrentlyAvailable = true,
            isAuthorized = true,
            isExecutable = true,
            capability = cap,
            requiresConfirmation = requiresConfirmation,
            reason = "Internal capability resolved."
        )
    }

    companion object {
        fun matchInstalledApp(appQuery: String, profile: DeviceProfile): InstalledAppEntry? {
            val normalizedQuery = normalizeCompact(appQuery)
            if (normalizedQuery.isEmpty()) return null
            if (normalizedQuery in setOf("browser", "internet", "web")) {
                // A generic browser request is a capability request; labels such as "Internet"
                // are common on OEM devices and need not contain the word "browser".
                return profile.installedApps
                    .filter { it.supportsLaunch && it.supportsWebUrls }
                    .sortedWith(compareByDescending<InstalledAppEntry> { it.isSystemApp }.thenBy { it.appName.length })
                    .firstOrNull()
            }
            val candidates = appSearchCandidates(normalizedQuery)
            return profile.installedApps
                .mapNotNull { entry ->
                    val label = normalizeCompact(entry.appName)
                    val score = candidates.mapNotNull { q -> appMatchScore(label, q) }.minOrNull()
                        ?: return@mapNotNull null
                    entry to score
                }
                .minWithOrNull(compareBy<Pair<InstalledAppEntry, Int>> { it.second }.thenBy { it.first.appName.length })
                ?.first
        }

        private fun normalizeCompact(value: String): String =
            AppInventoryScanner.normalizeAppName(value).filter(Char::isLetterOrDigit)

        fun appSearchCandidates(query: String): List<String> {
            val compact = query.filter(Char::isLetterOrDigit)
            val aliases = when (compact) {
                "mail" -> listOf("gmail", "mail")
                "browser" -> listOf("chrome", "brave", "firefox", "edge", "samsunginternet", "browser")
                "photos", "photo" -> listOf("gallery", "photos", "googlephotos")
                "playstore" -> listOf("googleplaystore", "playstore")
                else -> emptyList()
            }
            return (listOf(compact) + aliases).distinct()
        }

        fun appMatchScore(label: String, query: String): Int? = when {
            label == query -> 0
            label.startsWith(query) -> 1
            query.startsWith(label) -> 2
            label.contains(query) -> 3
            query.contains(label) -> 4
            editDistance(label, query) <= maxOf(1, minOf(2, query.length / 5)) -> 5 + editDistance(label, query)
            else -> null
        }

        private fun editDistance(left: String, right: String): Int {
            if (left.isEmpty()) return right.length
            if (right.isEmpty()) return left.length
            var previous = IntArray(right.length + 1) { it }
            for (leftIndex in left.indices) {
                val current = IntArray(right.length + 1)
                current[0] = leftIndex + 1
                for (rightIndex in right.indices) {
                    val cost = if (left[leftIndex] == right[rightIndex]) 0 else 1
                    current[rightIndex + 1] = minOf(
                        current[rightIndex] + 1,
                        previous[rightIndex + 1] + 1,
                        previous[rightIndex] + cost
                    )
                }
                previous = current
            }
            return previous[right.length]
        }
    }
}
