package org.loka.lite.device

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.loka.lite.actions.CapabilityResolver

class AppCategorizationTest {

    private val fullPermissions = PermissionSnapshot(
        recordAudioGranted = true,
        postNotificationsGranted = true,
        notificationsEnabled = true,
        readContactsGranted = true,
        accessibilityServiceEnabled = true,
        internetAvailable = true
    )

    @Test
    fun categorizesUserAppsDynamicallyIntoExpectedDomains() {
        assertEquals(
            AppCategory.FINANCE,
            AppCategorizer.categorize("com.google.android.apps.nbu.paisa.user", "GPay")
        )
        assertEquals(
            AppCategory.FINANCE,
            AppCategorizer.categorize("com.example.mybank", "SafeBank")
        )
        assertEquals(
            AppCategory.HEALTH,
            AppCategorizer.categorize("com.sec.android.app.shealth", "Samsung Health")
        )
        assertEquals(
            AppCategory.GAMES,
            AppCategorizer.categorize(
                packageName = "com.custom.arcade",
                appName = "Space Runner",
                osCategory = ApplicationInfo.CATEGORY_GAME
            )
        )
        assertEquals(
            AppCategory.GAMES,
            AppCategorizer.categorize(
                packageName = "com.custom.puzzle",
                appName = "Block Blast",
                isLegacyGame = true
            )
        )
        assertEquals(
            AppCategory.COMMUNICATION,
            AppCategorizer.categorize("com.whatsapp", "WhatsApp")
        )
        assertEquals(
            AppCategory.MEDIA,
            AppCategorizer.categorize("com.google.android.youtube", "YouTube")
        )
        assertEquals(
            AppCategory.SHOPPING,
            AppCategorizer.categorize("in.amazon.mShop.android.shopping", "Amazon")
        )
        assertEquals(
            AppCategory.TRAVEL_MAPS,
            AppCategorizer.categorize("com.google.android.apps.maps", "Maps", supportsGeoUrls = true)
        )
        assertEquals(
            AppCategory.SECURITY,
            AppCategorizer.categorize("org.malwarebytes.antimalware", "Malwarebytes")
        )
        assertEquals(
            AppCategory.UTILITIES,
            AppCategorizer.categorize("com.android.vending", "Google Play Store")
        )
        assertEquals(
            AppCategory.UTILITIES,
            AppCategorizer.categorize("com.brave.browser", "Brave", supportsWebUrls = true)
        )
    }

    @Test
    fun deviceProfileGroupsAppsAndResolvesDomainAccessReadiness() {
        val userApps = listOf(
            InstalledAppEntry("com.phonepe.app", "PhonePe", "phonepe", supportsLaunch = true),
            InstalledAppEntry("com.sec.android.app.shealth", "Samsung Health", "samsung health", supportsLaunch = true),
            InstalledAppEntry("com.chess", "Chess", "chess", supportsLaunch = true),
            InstalledAppEntry("com.whatsapp", "WhatsApp", "whatsapp", supportsLaunch = true),
            InstalledAppEntry("com.google.android.apps.maps", "Maps", "maps", supportsLaunch = true, supportsGeoUrls = true),
            InstalledAppEntry("com.brave.browser", "Brave", "brave", supportsLaunch = true, supportsWebUrls = true)
        )

        val profile = DeviceCapabilityManager.buildProfile(
            sdkInt = 35,
            releaseVersion = "15",
            manufacturer = "Samsung",
            model = "SM-E156B",
            distributionPolicy = DistributionPolicy.PRIVATE_DEV,
            permissions = fullPermissions,
            installedApps = userApps
        )

        val grouped = profile.categorizedApps()
        assertEquals(listOf("PhonePe"), grouped[AppCategory.FINANCE]?.map { it.appName })
        assertEquals(listOf("Samsung Health"), grouped[AppCategory.HEALTH]?.map { it.appName })
        assertEquals(listOf("Chess"), grouped[AppCategory.GAMES]?.map { it.appName })

        val resolver = CapabilityResolver()
        val domains = resolver.resolveAllDomains(profile)

        val finance = domains.getValue(AppCategory.FINANCE)
        assertTrue(finance.accessReady)
        assertEquals(DomainAccessStatus.ACCESS_READY, finance.status)
        assertEquals(listOf("PhonePe"), finance.launchReadyApps.map { it.appName })
        assertEquals(listOf("PhonePe"), finance.restrictedApps.map { it.appName })
        assertTrue(finance.actionReadyApps.isEmpty())

        val health = domains.getValue(AppCategory.HEALTH)
        assertTrue(health.accessReady)
        assertEquals(listOf("Samsung Health"), health.actionReadyApps.map { it.appName })

        val maps = domains.getValue(AppCategory.TRAVEL_MAPS)
        assertTrue(maps.accessReady)
        assertTrue(ExecutionMethod.ANDROID_INTENT in maps.availableExecutionMethods)

        val shopping = domains.getValue(AppCategory.SHOPPING)
        assertFalse(shopping.accessReady)
        assertEquals(DomainAccessStatus.NO_APPS_INSTALLED, shopping.status)
    }

    @Test
    fun domainReadinessReportsMissingPermissionsAndAccessibilityNeeds() {
        val restrictedPerms = fullPermissions.copy(
            readContactsGranted = false,
            accessibilityServiceEnabled = false
        )
        val userApps = listOf(
            InstalledAppEntry("com.whatsapp", "WhatsApp", "whatsapp", supportsLaunch = true),
            InstalledAppEntry("com.sec.android.app.shealth", "Samsung Health", "samsung health", supportsLaunch = true)
        )
        val profile = DeviceCapabilityManager.buildProfile(
            sdkInt = 35,
            releaseVersion = "15",
            manufacturer = "Samsung",
            model = "SM-E156B",
            distributionPolicy = DistributionPolicy.PRIVATE_DEV,
            permissions = restrictedPerms,
            installedApps = userApps
        )

        val resolver = CapabilityResolver()
        val comm = resolver.resolveDomainAccess(AppCategory.COMMUNICATION, profile)
        assertTrue(comm.launchReadyApps.isNotEmpty())
        assertTrue(android.Manifest.permission.READ_CONTACTS in comm.missingPermissions)

        val health = resolver.resolveDomainAccess(AppCategory.HEALTH, profile)
        assertTrue(health.requiresAccessibilityForInApp)
        assertTrue(health.actionReadyApps.isEmpty())
    }
}
