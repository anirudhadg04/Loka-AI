package org.loka.lite.device

/**
 * High-level application domains used to dynamically group a user's installed apps
 * and evaluate domain-level execution readiness.
 */
enum class AppCategory(val displayName: String) {
    FINANCE("Finance"),
    HEALTH("Health"),
    GAMES("Games"),
    COMMUNICATION("Communication"),
    SOCIAL("Social"),
    MEDIA("Media & Entertainment"),
    SHOPPING("Shopping"),
    TRAVEL_MAPS("Travel & Maps"),
    PRODUCTIVITY("Productivity"),
    SECURITY("Security"),
    UTILITIES("Utilities"),
    OTHER("Other")
}

/** Whether a domain can currently be accessed/operated under the active [DeviceProfile]. */
enum class DomainAccessStatus {
    ACCESS_READY,
    PERMISSION_NEEDED,
    RESTRICTED_BY_POLICY,
    NO_APPS_INSTALLED
}

/**
 * Per-domain readiness report built dynamically from the user's installed applications,
 * runtime permissions, distribution policy, and available [ExecutionMethod]s.
 */
data class DomainAccessSummary(
    val category: AppCategory,
    val status: DomainAccessStatus,
    val apps: List<InstalledAppEntry>,
    val launchReadyApps: List<InstalledAppEntry>,
    val actionReadyApps: List<InstalledAppEntry>,
    val restrictedApps: List<InstalledAppEntry>,
    val availableExecutionMethods: Set<ExecutionMethod>,
    val missingPermissions: Set<String> = emptySet(),
    val requiresAccessibilityForInApp: Boolean = false
) {
    val accessReady: Boolean
        get() = status == DomainAccessStatus.ACCESS_READY
}
