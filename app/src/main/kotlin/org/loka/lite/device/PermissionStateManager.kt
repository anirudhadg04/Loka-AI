package org.loka.lite.device

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import org.loka.lite.accessibility.LokaAccessibilityService

/**
 * Tracks relevant runtime permissions and system-level authorization states without silently
 * requesting excessive permissions.
 */
class PermissionStateManager(private val context: Context) {

    fun snapshot(accessibilityEnabledOverride: Boolean? = null): PermissionSnapshot {
        val recordAudio = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val postNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val notificationsEnabled = notificationManager?.areNotificationsEnabled() ?: true
        val readContacts = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        val accessibilityEnabled = accessibilityEnabledOverride ?: LokaAccessibilityService.isEnabled()

        return PermissionSnapshot(
            recordAudioGranted = recordAudio,
            postNotificationsGranted = postNotifications,
            notificationsEnabled = notificationsEnabled,
            readContactsGranted = readContacts,
            accessibilityServiceEnabled = accessibilityEnabled,
            internetAvailable = hasInternetConnection()
        )
    }

    private fun hasInternetConnection(): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
