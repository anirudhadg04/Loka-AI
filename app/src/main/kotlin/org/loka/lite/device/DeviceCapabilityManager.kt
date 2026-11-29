package org.loka.lite.device

import android.content.Context
import android.os.Build
import org.loka.lite.BuildConfig
import org.loka.lite.actions.CapabilityResolver

/**
 * Constructs and maintains the current device capability profile dynamically from
 * OS metadata, runtime permissions, distribution policy, and visible installed apps.
 */
class DeviceCapabilityManager(
    private val context: Context,
    private val scanner: AppInventoryScanner = AppInventoryScanner(context),
    private val permissionStateManager: PermissionStateManager = PermissionStateManager(context),
    private val distributionPolicy: DistributionPolicy = DistributionPolicy.fromConfig(BuildConfig.DISTRIBUTION_POLICY)
) {
    @Volatile
    private var cachedProfile: DeviceProfile? = null

    fun currentProfile(forceRefresh: Boolean = false): DeviceProfile {
        if (!forceRefresh) {
            cachedProfile?.let { return it }
        }
        return refreshProfile()
    }

    fun domainSummaries(forceRefresh: Boolean = false): Map<AppCategory, DomainAccessSummary> =
        CapabilityResolver().resolveAllDomains(currentProfile(forceRefresh))

    fun refreshProfile(accessibilityEnabledOverride: Boolean? = null): DeviceProfile {
        val permissions = permissionStateManager.snapshot(accessibilityEnabledOverride)
        val apps = scanner.scanLaunchableApps()
        val profile = buildProfile(
            sdkInt = Build.VERSION.SDK_INT,
            releaseVersion = Build.VERSION.RELEASE ?: "unknown",
            manufacturer = Build.MANUFACTURER ?: "unknown",
            model = Build.MODEL ?: "unknown",
            distributionPolicy = distributionPolicy,
            permissions = permissions,
            installedApps = apps
        )
        cachedProfile = profile
        return profile
    }

    companion object {
        /** Pure profile builder used both at runtime and in unit tests. */
        fun buildProfile(
            sdkInt: Int,
            releaseVersion: String,
            manufacturer: String,
            model: String,
            distributionPolicy: DistributionPolicy,
            permissions: PermissionSnapshot,
            installedApps: List<InstalledAppEntry>
        ): DeviceProfile {
            val filteredApps = AppInventoryScanner.filterDiscoverableEntries(installedApps)
                .map { entry ->
                    if (entry.category == AppCategory.OTHER) {
                        entry.copy(category = AppCategorizer.categorize(entry))
                    } else {
                        entry
                    }
                }
            val methods = buildSet {
                add(ExecutionMethod.INTEGRATION_API)
                add(ExecutionMethod.ANDROID_INTENT)
                add(ExecutionMethod.DEEP_LINK)
                if (distributionPolicy != DistributionPolicy.PLAY_STORE && permissions.accessibilityServiceEnabled) {
                    add(ExecutionMethod.BOUNDED_ACCESSIBILITY)
                }
            }
            return DeviceProfile(
                sdkInt = sdkInt,
                releaseVersion = releaseVersion,
                manufacturer = manufacturer,
                model = model,
                distributionPolicy = distributionPolicy,
                permissions = permissions,
                installedApps = filteredApps,
                availableExecutionMethods = methods
            )
        }
    }
}
