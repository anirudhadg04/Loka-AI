package org.loka.lite.reminders

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.loka.lite.MainActivity
import org.loka.lite.storage.LokaDatabase

class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
        val title = intent.getStringExtra(EXTRA_REMINDER_TITLE)?.takeIf(String::isNotBlank) ?: return
        if (reminderId < 0) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.areNotificationsEnabled()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "LOKA reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Notifications for reminders you created with LOKA"
                }
            )
        }

        val openApp = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            reminderId.toInt(),
            openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("LOKA reminder")
            .setContentText(title)
            .setStyle(Notification.BigTextStyle().bigText(title))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        try {
            manager.notify(reminderId.toInt(), notification)
        } catch (_: SecurityException) {
            // Notification access may have been revoked after the alarm was scheduled.
            return
        }
        runCatching { LokaDatabase(context).use { it.markReminderDelivered(reminderId) } }
    }

    companion object {
        const val ACTION_SHOW_REMINDER = "org.loka.lite.action.SHOW_REMINDER"
        const val EXTRA_REMINDER_ID = "org.loka.lite.extra.REMINDER_ID"
        const val EXTRA_REMINDER_TITLE = "org.loka.lite.extra.REMINDER_TITLE"
        private const val CHANNEL_ID = "loka_reminders"
    }
}
