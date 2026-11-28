package org.loka.lite.actions

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import org.loka.lite.reminders.ReminderAlarmReceiver
import org.loka.lite.storage.LokaDatabase
import org.loka.lite.storage.NoteEntity
import org.loka.lite.storage.ReminderEntity
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class WhatsAppOpenResult { PREFILLED_IN_WHATSAPP, SHARE_SHEET, UNAVAILABLE }
enum class InAppSearchResult { OPENED, UNSUPPORTED, UNAVAILABLE }

/** Performs only the local operations authorized by Stage 3. */
class LocalActionExecutor(context: Context) {
    private val appContext = context.applicationContext
    private val database = LokaDatabase(appContext)
    private val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun saveNote(content: String): NoteEntity = database.saveNote(content.trim())

    fun getNotes(): List<NoteEntity> = database.getNotes()

    fun deleteNotes(query: String): Int = database.deleteNotesMatching(query)

    fun deleteReminders(query: String): Int {
        val deletedIds = database.deleteRemindersMatching(query)
        deletedIds.forEach { id ->
            val intent = Intent(appContext, ReminderAlarmReceiver::class.java).apply {
                action = ReminderAlarmReceiver.ACTION_SHOW_REMINDER
                data = Uri.parse("loka://reminder/$id")
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appContext,
                id.toInt(),
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pendingIntent != null) {
                alarmManager.cancel(pendingIntent)
                pendingIntent.cancel()
            }
        }
        return deletedIds.size
    }

    /** Stores first, then schedules; removes the row if Android rejects scheduling the alarm. */
    fun createReminder(title: String, triggerAtMillis: Long): ReminderEntity {
        val reminder = database.saveReminder(title.trim(), triggerAtMillis)
        try {
            val intent = Intent(appContext, ReminderAlarmReceiver::class.java).apply {
                action = ReminderAlarmReceiver.ACTION_SHOW_REMINDER
                data = Uri.parse("loka://reminder/${reminder.id}")
                putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_ID, reminder.id)
                putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_TITLE, reminder.title)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appContext,
                reminder.id.toInt(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                reminder.triggerAtMillis,
                pendingIntent
            )
        } catch (error: Exception) {
            database.deleteReminder(reminder.id)
            throw error
        }

        val reminderTime = Instant.ofEpochMilli(reminder.triggerAtMillis).atZone(ZoneId.systemDefault())
        val formattedTime = reminderTime.format(DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.ENGLISH))
        database.saveNote("Reminder: ${reminder.title} ($formattedTime)")
        setSystemClockAlarm(reminder.title, reminderTime.hour, reminderTime.minute)

        return reminder
    }

    private fun setSystemClockAlarm(message: String, hour: Int, minute: Int) {
        val clockIntent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(clockIntent)
        } catch (_: Exception) {
            // Device/emulator may not have a Clock app handling ACTION_SET_ALARM.
        }
    }

    fun launchApp(activityContext: Context, appQuery: String): String? {
        val normalizedQuery = normalizeAppName(appQuery)
        if (normalizedQuery.isEmpty()) return null
        val candidateQueries = appSearchCandidates(normalizedQuery)

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = appContext.packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            .mapNotNull { resolveInfo ->
                val label = resolveInfo.loadLabel(appContext.packageManager)?.toString()?.trim().orEmpty()
                val packageName = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
                if (label.isEmpty()) return@mapNotNull null
                val normalizedLabel = normalizeAppName(label)
                val score = candidateQueries.mapNotNull { query -> appMatchScore(normalizedLabel, query) }.minOrNull()
                    ?: return@mapNotNull null
                AppMatch(packageName, label, score)
            }
            .sortedWith(compareBy<AppMatch> { it.score }.thenBy { it.label.length })

        val match = matches.firstOrNull() ?: return null
        val launchIntent = appContext.packageManager.getLaunchIntentForPackage(match.packageName) ?: return null
        return try {
            activityContext.startActivity(launchIntent)
            match.label
        } catch (_: ActivityNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    fun openMaps(activityContext: Context, query: String): Boolean {
        if (query.isBlank()) return false
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("geo:0,0?q=${Uri.encode(query.trim())}")
        )
        return try {
            activityContext.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /** Runs an explicitly supported app capability; arbitrary app-screen automation is not attempted. */
    fun searchInApp(activityContext: Context, appQuery: String, searchQuery: String): InAppSearchResult {
        val intent = AppCapabilityRegistry.createSearchIntent(appQuery, searchQuery)
            ?: return InAppSearchResult.UNSUPPORTED
        return try {
            activityContext.startActivity(intent)
            InAppSearchResult.OPENED
        } catch (_: ActivityNotFoundException) {
            InAppSearchResult.UNAVAILABLE
        } catch (_: SecurityException) {
            InAppSearchResult.UNAVAILABLE
        }
    }

    /** Opens a pre-filled WhatsApp chat when a matching contact and WhatsApp are available.
     * Otherwise, opens Android's share sheet with the recipient and text pre-filled.
     * This never sends a message automatically.
     */
    fun openWhatsAppPrefill(
        activityContext: Context,
        contactQuery: String,
        message: String,
        canReadContacts: Boolean
    ): WhatsAppOpenResult {
        val phone = if (canReadContacts) runCatching { findContactPhone(contactQuery) }.getOrNull() else null
        val whatsappPackage = listOf("com.whatsapp", "com.whatsapp.w4b")
            .firstOrNull { appContext.packageManager.getLaunchIntentForPackage(it) != null }

        if (phone != null && whatsappPackage != null) {
            val uri = Uri.parse("https://wa.me/$phone?text=${Uri.encode(message)}")
            val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(whatsappPackage)
            try {
                activityContext.startActivity(intent)
                return WhatsAppOpenResult.PREFILLED_IN_WHATSAPP
            } catch (_: ActivityNotFoundException) {
                // Fall through to a user-selected share target.
            } catch (_: SecurityException) {
                // Fall through to a user-selected share target.
            }
        }

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "$contactQuery: $message")
        }
        return try {
            activityContext.startActivity(Intent.createChooser(shareIntent, "Share pre-filled message"))
            WhatsAppOpenResult.SHARE_SHEET
        } catch (_: ActivityNotFoundException) {
            WhatsAppOpenResult.UNAVAILABLE
        } catch (_: SecurityException) {
            WhatsAppOpenResult.UNAVAILABLE
        }
    }

    fun close() = database.close()

    private fun findContactPhone(contactQuery: String): String? {
        val normalizedQuery = normalizeContactName(contactQuery)
        if (normalizedQuery.isEmpty()) return null

        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("%$contactQuery%")
        val matches = mutableListOf<ContactMatch>()
        appContext.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            val nameColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameColumn)?.trim().orEmpty()
                val normalizedName = normalizeContactName(name)
                if (name.isEmpty() || !normalizedName.contains(normalizedQuery)) continue
                val score = when {
                    normalizedName == normalizedQuery -> 0
                    normalizedName.startsWith(normalizedQuery) -> 1
                    else -> 2
                }
                cursor.getString(numberColumn)?.let { rawNumber ->
                    normalizePhoneForWhatsApp(rawNumber)?.let { phone -> matches += ContactMatch(name, phone, score) }
                }
            }
        }
        return matches.minByOrNull { it.score }?.phone
    }

    private fun normalizePhoneForWhatsApp(rawNumber: String): String? {
        val international = if (rawNumber.trim().startsWith("+")) {
            rawNumber
        } else {
            PhoneNumberUtils.formatNumberToE164(rawNumber, Locale.getDefault().country).orEmpty()
        }
        val digits = international.filter(Char::isDigit)
        return digits.takeIf { it.length in 8..15 }
    }

    private fun appSearchCandidates(query: String): List<String> {
        val aliases = when (query) {
            "mail" -> listOf("gmail", "mail")
            "browser" -> listOf("chrome", "browser")
            "photos", "photo" -> listOf("gallery", "photos", "google photos")
            else -> emptyList()
        }
        return (listOf(query) + aliases).distinct()
    }

    private fun appMatchScore(label: String, query: String): Int? = when {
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
                val substitutionCost = if (left[leftIndex] == right[rightIndex]) 0 else 1
                current[rightIndex + 1] = minOf(
                    current[rightIndex] + 1,
                    previous[rightIndex + 1] + 1,
                    previous[rightIndex] + substitutionCost
                )
            }
            previous = current
        }
        return previous[right.length]
    }

    private fun normalizeAppName(value: String): String {
        val withoutFillers = value.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filterNot { it in APP_NAME_FILLERS }
            .joinToString(" ")
        return normalizeText(withoutFillers)
    }

    private fun normalizeContactName(value: String): String = normalizeText(value)

    private fun normalizeText(value: String): String = Normalizer.normalize(
        value.lowercase(Locale.ROOT),
        Normalizer.Form.NFD
    ).replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^\\p{L}\\p{N}]"), "")

    private data class AppMatch(val packageName: String, val label: String, val score: Int)
    private data class ContactMatch(val name: String, val phone: String, val score: Int)

    companion object {
        private val APP_NAME_FILLERS = setOf("open", "launch", "start", "the", "app", "application", "please", "plz")
    }
}
