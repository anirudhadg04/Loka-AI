package org.loka.lite.device

/** Execution distribution policy separating private testing, Play Store, and enterprise builds. */
enum class DistributionPolicy {
    PRIVATE_DEV,
    PLAY_STORE,
    ENTERPRISE;

    companion object {
        fun fromConfig(raw: String?): DistributionPolicy = entries.firstOrNull {
            it.name.equals(raw?.trim(), ignoreCase = true)
        } ?: PRIVATE_DEV
    }
}

/** Ordered capability execution mechanisms supported by LOKA Lite. */
enum class ExecutionMethod {
    INTEGRATION_API,
    ANDROID_INTENT,
    DEEP_LINK,
    BOUNDED_ACCESSIBILITY
}

/** Snapshot of relevant runtime permissions and system-level interaction authorizations. */
data class PermissionSnapshot(
    val recordAudioGranted: Boolean,
    val postNotificationsGranted: Boolean,
    val notificationsEnabled: Boolean,
    val readContactsGranted: Boolean,
    val accessibilityServiceEnabled: Boolean,
    val internetAvailable: Boolean
) {
    val missingRuntimePermissions: Set<String>
        get() = buildSet {
            if (!recordAudioGranted) add(android.Manifest.permission.RECORD_AUDIO)
            if (!postNotificationsGranted) add(android.Manifest.permission.POST_NOTIFICATIONS)
            if (!readContactsGranted) add(android.Manifest.permission.READ_CONTACTS)
        }

    val grantedRuntimePermissions: Set<String>
        get() = buildSet {
            if (recordAudioGranted) add(android.Manifest.permission.RECORD_AUDIO)
            if (postNotificationsGranted) add(android.Manifest.permission.POST_NOTIFICATIONS)
            if (readContactsGranted) add(android.Manifest.permission.READ_CONTACTS)
        }
}

/** Minimal metadata discovered for a launchable application visible under Android package rules. */
data class InstalledAppEntry(
    val packageName: String,
    val appName: String,
    val normalizedName: String,
    val supportsLaunch: Boolean = true,
    val supportsSearchIntent: Boolean = false,
    val supportsWebUrls: Boolean = false,
    val supportsGeoUrls: Boolean = false,
    val isSystemApp: Boolean = false,
    val category: AppCategory = AppCategory.OTHER
)

/** Device-level capability profile constructed at runtime without device-specific hardcoding. */
data class DeviceProfile(
    val sdkInt: Int,
    val releaseVersion: String,
    val manufacturer: String,
    val model: String,
    val distributionPolicy: DistributionPolicy,
    val permissions: PermissionSnapshot,
    val installedApps: List<InstalledAppEntry>,
    val availableExecutionMethods: Set<ExecutionMethod>
) {
    fun findInstalledApp(packageName: String): InstalledAppEntry? =
        installedApps.firstOrNull { it.packageName.equals(packageName, ignoreCase = true) }

    fun installedAppNames(): List<String> = installedApps.map { it.appName }.distinct()

    fun appsInCategory(category: AppCategory): List<InstalledAppEntry> =
        installedApps.filter { it.category == category }

    fun categorizedApps(): Map<AppCategory, List<InstalledAppEntry>> =
        AppCategory.entries.associateWith { category -> appsInCategory(category) }
            .filterValues { it.isNotEmpty() }
}
