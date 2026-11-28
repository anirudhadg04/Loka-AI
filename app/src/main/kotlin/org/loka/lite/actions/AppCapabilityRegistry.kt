package org.loka.lite.actions

import android.app.SearchManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import org.loka.lite.accessibility.UiAutomationPolicy
import org.loka.lite.device.DeviceProfile
import org.loka.lite.device.DistributionPolicy
import org.loka.lite.device.ExecutionMethod
import org.loka.lite.device.InstalledAppEntry
import java.util.Locale

enum class VerificationRequirement {
    FOREGROUND_PACKAGE,
    VISIBLE_UI_EVIDENCE,
    PREFILL_CONFIRMATION,
    LOCAL_STORE_COMMIT
}

data class AvailabilityCondition(
    val minSdk: Int = 26,
    val requiresOnline: Boolean = false,
    val requiresAccessibility: Boolean = false,
    val disallowedPolicies: Set<DistributionPolicy> = emptySet()
)

/** Structured, extensible capability definition discovered or registered for an application. */
data class AppCapability(
    val appPackage: String,
    val capabilityId: String,
    val description: String,
    val executionMethods: List<ExecutionMethod>,
    val requiredPermissions: Set<String> = emptySet(),
    val requiresConfirmation: Boolean = false,
    val availability: AvailabilityCondition = AvailabilityCondition(),
    val verification: VerificationRequirement = VerificationRequirement.FOREGROUND_PACKAGE,
    val appAliases: Set<String> = emptySet(),
    val isDynamicallyDiscovered: Boolean = false
)

/**
 * Device-aware capability registry combining curated app capabilities with runtime capabilities
 * dynamically discovered from the individual user's installed applications.
 */
object AppCapabilityRegistry {

    private const val MAX_QUERY_LENGTH = 160
    private val blockedPatternRegex = Regex(
        """(?i)(?:javascript:|intent:|file:|content:|data:|vbscript:|about:|https?://|<script|</script)"""
    )

    private val curatedCapabilities: List<AppCapability> = listOf(
        AppCapability(
            appPackage = PLAY_STORE_PACKAGE,
            capabilityId = "playstore.search_apps",
            description = "Search Google Play Store for apps",
            executionMethods = listOf(ExecutionMethod.DEEP_LINK, ExecutionMethod.BOUNDED_ACCESSIBILITY),
            appAliases = setOf("playstore", "googleplay", "googleplaystore")
        ),
        AppCapability(
            appPackage = YOUTUBE_PACKAGE,
            capabilityId = "youtube.search_videos",
            description = "Search YouTube videos",
            executionMethods = listOf(ExecutionMethod.DEEP_LINK, ExecutionMethod.BOUNDED_ACCESSIBILITY),
            appAliases = setOf("youtube", "yt")
        ),
        AppCapability(
            appPackage = MAPS_PACKAGE,
            capabilityId = "maps.search_location",
            description = "Search for a location or place",
            executionMethods = listOf(ExecutionMethod.ANDROID_INTENT, ExecutionMethod.DEEP_LINK),
            appAliases = setOf("maps", "googlemaps"),
            verification = VerificationRequirement.VISIBLE_UI_EVIDENCE
        ),
        AppCapability(
            appPackage = SPOTIFY_PACKAGE,
            capabilityId = "spotify.search_music",
            description = "Search songs or podcasts on Spotify",
            executionMethods = listOf(ExecutionMethod.DEEP_LINK, ExecutionMethod.BOUNDED_ACCESSIBILITY),
            appAliases = setOf("spotify")
        ),
        AppCapability(
            appPackage = AMAZON_PACKAGE,
            capabilityId = "amazon.search_products",
            description = "Search products on Amazon",
            executionMethods = listOf(ExecutionMethod.DEEP_LINK, ExecutionMethod.BOUNDED_ACCESSIBILITY),
            appAliases = setOf("amazon")
        ),
        AppCapability(
            appPackage = FLIPKART_PACKAGE,
            capabilityId = "flipkart.search_products",
            description = "Search products on Flipkart",
            executionMethods = listOf(ExecutionMethod.DEEP_LINK, ExecutionMethod.BOUNDED_ACCESSIBILITY),
            appAliases = setOf("flipkart")
        ),
        AppCapability(
            appPackage = "com.whatsapp",
            capabilityId = "whatsapp.prefill_message",
            description = "Pre-fill a WhatsApp message without auto-sending",
            executionMethods = listOf(ExecutionMethod.DEEP_LINK, ExecutionMethod.ANDROID_INTENT),
            requiredPermissions = setOf(android.Manifest.permission.READ_CONTACTS),
            verification = VerificationRequirement.PREFILL_CONFIRMATION,
            appAliases = setOf("whatsapp")
        ),
        AppCapability(
            appPackage = "com.android.settings",
            capabilityId = "settings.open_section",
            description = "Open Android system settings sections",
            executionMethods = listOf(ExecutionMethod.ANDROID_INTENT, ExecutionMethod.BOUNDED_ACCESSIBILITY),
            appAliases = setOf("settings", "systemsettings")
        )
    )

    private val internalCapabilities: List<AppCapability> = listOf(
        AppCapability(
            appPackage = INTERNAL_LOKA_PACKAGE,
            capabilityId = "loka.notes",
            description = "Save or manage local notes",
            executionMethods = listOf(ExecutionMethod.INTEGRATION_API),
            verification = VerificationRequirement.LOCAL_STORE_COMMIT
        ),
        AppCapability(
            appPackage = INTERNAL_LOKA_PACKAGE,
            capabilityId = "loka.reminders",
            description = "Create or delete local reminders",
            executionMethods = listOf(ExecutionMethod.INTEGRATION_API),
            requiredPermissions = setOf(android.Manifest.permission.POST_NOTIFICATIONS),
            verification = VerificationRequirement.LOCAL_STORE_COMMIT
        ),
        AppCapability(
            appPackage = INTERNAL_LOKA_PACKAGE,
            capabilityId = "loka.news",
            description = "Fetch headlines via Restricted News Gateway",
            executionMethods = listOf(ExecutionMethod.INTEGRATION_API),
            availability = AvailabilityCondition(requiresOnline = true),
            verification = VerificationRequirement.LOCAL_STORE_COMMIT
        )
    )

    /** Builds the full capability catalog adapted to the current device's installed apps. */
    fun capabilitiesForDevice(profile: DeviceProfile): List<AppCapability> {
        val result = mutableListOf<AppCapability>()
        result += internalCapabilities

        curatedCapabilities.forEach { cap ->
            if (cap.appPackage == "com.android.settings" || profile.findInstalledApp(cap.appPackage) != null) {
                result += cap
            }
        }

        profile.installedApps.forEach { app ->
            result += discoverCapabilitiesForApp(app, profile)
        }
        return result.distinctBy { "${it.appPackage}:${it.capabilityId}" }
    }

    /** Dynamically infers supported capabilities from an installed application's manifest handlers. */
    fun discoverCapabilitiesForApp(app: InstalledAppEntry, profile: DeviceProfile): List<AppCapability> {
        val discovered = mutableListOf<AppCapability>()
        discovered += AppCapability(
            appPackage = app.packageName,
            capabilityId = "app.launch",
            description = "Launch ${app.appName}",
            executionMethods = listOf(ExecutionMethod.ANDROID_INTENT),
            appAliases = setOf(normalize(app.appName)),
            isDynamicallyDiscovered = true
        )

        if (app.supportsSearchIntent) {
            discovered += AppCapability(
                appPackage = app.packageName,
                capabilityId = "dynamic.search",
                description = "Search within ${app.appName}",
                executionMethods = listOf(ExecutionMethod.ANDROID_INTENT),
                appAliases = setOf(normalize(app.appName)),
                isDynamicallyDiscovered = true
            )
        }

        if (app.supportsWebUrls) {
            discovered += AppCapability(
                appPackage = app.packageName,
                capabilityId = "browser.web_search",
                description = "Search the web in ${app.appName}",
                executionMethods = listOf(ExecutionMethod.DEEP_LINK),
                appAliases = setOf(normalize(app.appName), "browser"),
                isDynamicallyDiscovered = true
            )
        }

        if (app.supportsGeoUrls && app.packageName != MAPS_PACKAGE) {
            discovered += AppCapability(
                appPackage = app.packageName,
                capabilityId = "maps.search_location",
                description = "Open location in ${app.appName}",
                executionMethods = listOf(ExecutionMethod.ANDROID_INTENT, ExecutionMethod.DEEP_LINK),
                appAliases = setOf(normalize(app.appName)),
                isDynamicallyDiscovered = true
            )
        }

        val sensitive = UiAutomationPolicy.isSensitivePackage(app.packageName) ||
            UiAutomationPolicy.isSensitiveTargetName(app.appName)
        if (!sensitive) {
            discovered += AppCapability(
                appPackage = app.packageName,
                capabilityId = "ui.operate_controls",
                description = "Operate visible controls inside ${app.appName}",
                executionMethods = listOf(ExecutionMethod.BOUNDED_ACCESSIBILITY),
                availability = AvailabilityCondition(
                    requiresAccessibility = true,
                    disallowedPolicies = setOf(DistributionPolicy.PLAY_STORE)
                ),
                verification = VerificationRequirement.VISIBLE_UI_EVIDENCE,
                appAliases = setOf(normalize(app.appName)),
                isDynamicallyDiscovered = true
            )
        }
        return discovered
    }

    fun isSatisfiedByDevice(capability: AppCapability, profile: DeviceProfile): Boolean {
        val cond = capability.availability
        if (profile.sdkInt < cond.minSdk) return false
        if (cond.requiresOnline && !profile.permissions.internetAvailable) return false
        if (profile.distributionPolicy in cond.disallowedPolicies) return false
        if (cond.requiresAccessibility && !profile.permissions.accessibilityServiceEnabled) return false
        return capability.executionMethods.any { it in profile.availableExecutionMethods }
    }

    fun findCuratedForQuery(appQuery: String): AppCapability? {
        val normalized = normalizeAppKey(appQuery)
        if (normalized.isEmpty()) return null
        return curatedCapabilities.firstOrNull { normalized in it.appAliases }
    }

    fun createSearchIntent(
        appQuery: String,
        searchQuery: String,
        packageManager: PackageManager? = null,
        resolvedPackageName: String? = null
    ): Intent? {
        val safeQuery = sanitizeQuery(searchQuery) ?: return null
        val normalizedApp = normalizeAppKey(appQuery)
        if (normalizedApp.isEmpty() && resolvedPackageName.isNullOrBlank()) return null

        return when (normalizedApp) {
            "playstore", "googleplay", "googleplaystore" -> {
                val uri = Uri.parse("market://search")
                    .buildUpon()
                    .appendQueryParameter("q", safeQuery)
                    .appendQueryParameter("c", "apps")
                    .build()
                Intent(Intent.ACTION_VIEW, uri).setPackage(PLAY_STORE_PACKAGE)
            }
            "youtube", "yt" -> {
                val uri = Uri.parse("https://www.youtube.com/results")
                    .buildUpon()
                    .appendQueryParameter("search_query", safeQuery)
                    .build()
                Intent(Intent.ACTION_VIEW, uri).setPackage(YOUTUBE_PACKAGE)
            }
            "maps", "googlemaps" -> {
                Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(safeQuery)}"))
                    .setPackage(MAPS_PACKAGE)
            }
            "spotify" -> {
                Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com/search/${Uri.encode(safeQuery)}"))
                    .setPackage(SPOTIFY_PACKAGE)
            }
            "amazon" -> {
                val uri = Uri.parse("https://www.amazon.in/s")
                    .buildUpon()
                    .appendQueryParameter("k", safeQuery)
                    .build()
                Intent(Intent.ACTION_VIEW, uri).setPackage(AMAZON_PACKAGE)
            }
            "flipkart" -> {
                val uri = Uri.parse("https://www.flipkart.com/search")
                    .buildUpon()
                    .appendQueryParameter("q", safeQuery)
                    .build()
                Intent(Intent.ACTION_VIEW, uri).setPackage(FLIPKART_PACKAGE)
            }
            "google", "googlesearch" -> {
                Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, safeQuery)
            }
            "settings", "systemsettings" -> createSafeSettingsIntent(safeQuery)
            else -> createPinnedPackageSearchIntent(normalizedApp, safeQuery, packageManager, resolvedPackageName)
        }
    }

    fun sanitizeQuery(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_QUERY_LENGTH) return null
        if (trimmed.any { it.isISOControl() }) return null
        if (blockedPatternRegex.containsMatchIn(trimmed)) return null
        return trimmed
    }

    fun createSafeSettingsIntent(query: String): Intent {
        val q = query.lowercase(Locale.ROOT)
        val action = when {
            q.contains("wifi") || q.contains("wi-fi") || q.contains("internet") -> Settings.ACTION_WIFI_SETTINGS
            q.contains("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS
            q.contains("display") || q.contains("brightness") || q.contains("dark") -> Settings.ACTION_DISPLAY_SETTINGS
            q.contains("sound") || q.contains("volume") -> Settings.ACTION_SOUND_SETTINGS
            q.contains("app") -> Settings.ACTION_APPLICATION_SETTINGS
            q.contains("battery") -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return Intent(action)
    }

    private fun createPinnedPackageSearchIntent(
        normalizedApp: String,
        safeQuery: String,
        packageManager: PackageManager?,
        resolvedPackageName: String?
    ): Intent? {
        val pm = packageManager ?: return null
        val pkg = resolvedPackageName ?: findPackageByAppName(normalizedApp, pm) ?: return null

        val searchIntent = Intent(Intent.ACTION_SEARCH)
            .setPackage(pkg)
            .putExtra(SearchManager.QUERY, safeQuery)
        if (pm.resolveActivity(searchIntent, 0) != null) return searchIntent

        val webSearchUri = Uri.parse("https://www.google.com/search")
            .buildUpon()
            .appendQueryParameter("q", safeQuery)
            .build()
        val browserIntent = Intent(Intent.ACTION_VIEW, webSearchUri).setPackage(pkg)
        return if (pm.resolveActivity(browserIntent, 0) != null) browserIntent else null
    }

    private fun findPackageByAppName(normalizedApp: String, pm: PackageManager): String? {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            .firstOrNull { info ->
                val label = info.loadLabel(pm)?.toString().orEmpty()
                normalize(label) == normalizedApp || normalize(label).contains(normalizedApp)
            }
            ?.activityInfo
            ?.packageName
    }

    fun normalizeAppKey(value: String): String = value.lowercase(Locale.ROOT)
        .replace(Regex("""\b(the|app|application)\b"""), "")
        .filter(Char::isLetterOrDigit)

    private fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        .filter(Char::isLetterOrDigit)

    const val INTERNAL_LOKA_PACKAGE = "org.loka.lite"
    const val PLAY_STORE_PACKAGE = "com.android.vending"
    const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    const val MAPS_PACKAGE = "com.google.android.apps.maps"
    const val SPOTIFY_PACKAGE = "com.spotify.music"
    const val AMAZON_PACKAGE = "in.amazon.mShop.android.shopping"
    const val FLIPKART_PACKAGE = "com.flipkart.android"
}
