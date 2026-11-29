package org.loka.lite.device

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.util.Locale

/**
 * Discovers launchable applications visible on the current device using Android's `<queries>`
 * package visibility rules, avoiding unnecessary collection or scanning of non-launchable packages.
 */
class AppInventoryScanner(private val context: Context) {

    fun scanLaunchableApps(): List<InstalledAppEntry> {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        }

        val entriesByPackage = linkedMapOf<String, InstalledAppEntry>()
        for (info in resolveInfos) {
            val activityInfo = info.activityInfo ?: continue
            val pkg = activityInfo.packageName?.takeIf(String::isNotBlank) ?: continue
            if (pkg == context.packageName || entriesByPackage.containsKey(pkg)) continue

            val label = info.loadLabel(pm)?.toString()?.trim()?.takeIf(String::isNotEmpty) ?: continue
            val appInfo = activityInfo.applicationInfo
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            @Suppress("DEPRECATION")
            val isLegacyGame = (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            val osCategory = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appInfo.category
            } else {
                ApplicationInfo.CATEGORY_UNDEFINED
            }

            val supportsSearch = canResolve(
                pm,
                Intent(Intent.ACTION_SEARCH).setPackage(pkg).putExtra(SearchManager.QUERY, "test")
            )
            val supportsWeb = canResolve(
                pm,
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=test")).setPackage(pkg)
            )
            val supportsGeo = canResolve(
                pm,
                Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=test")).setPackage(pkg)
            )

            entriesByPackage[pkg] = InstalledAppEntry(
                packageName = pkg,
                appName = label,
                normalizedName = normalizeAppName(label),
                supportsLaunch = pm.getLaunchIntentForPackage(pkg) != null,
                supportsSearchIntent = supportsSearch,
                supportsWebUrls = supportsWeb,
                supportsGeoUrls = supportsGeo,
                isSystemApp = isSystem,
                category = AppCategorizer.categorize(
                    packageName = pkg,
                    appName = label,
                    osCategory = osCategory,
                    isLegacyGame = isLegacyGame,
                    supportsGeoUrls = supportsGeo,
                    supportsWebUrls = supportsWeb
                )
            )
        }
        return filterDiscoverableEntries(entriesByPackage.values.toList())
    }

    private fun canResolve(pm: PackageManager, intent: Intent): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0L)) != null
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, 0) != null
        }

    companion object {
        fun normalizeAppName(name: String): String = name.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotBlank() && it !in FILLERS }
            .joinToString(" ")
            .trim()

        /** Pure filtering helper for deterministic unit tests across simulated inventories. */
        fun filterDiscoverableEntries(entries: List<InstalledAppEntry>): List<InstalledAppEntry> = entries
            .filter { it.packageName.isNotBlank() && it.appName.isNotBlank() && it.supportsLaunch }
            .distinctBy { it.packageName.lowercase(Locale.ROOT) }
            .sortedBy { it.appName.lowercase(Locale.ROOT) }

        private val FILLERS = setOf("the", "app", "application", "please", "plz", "open", "launch", "start")
    }
}
