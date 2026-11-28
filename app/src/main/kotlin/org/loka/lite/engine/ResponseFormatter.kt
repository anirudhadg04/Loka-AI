package org.loka.lite.engine

import org.loka.lite.news.NewsItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Formats confirmation, clarification, and fallback messages in the user's detected [LanguageMix].
 */
class ResponseFormatter(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zoneId: ZoneId = ZoneId.systemDefault()
) {
    private val englishTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val shortDateFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
    private val verbTargetRegex = Regex("""(?i)^(call|message|text|email|wish|pay|meet|send)\s+(.+)$""")

    fun format(intent: LokaIntent, languageMix: LanguageMix): String = when (intent) {
        is LokaIntent.CreateReminder -> formatReminder(intent, languageMix)
        is LokaIntent.SaveNote -> formatNote(intent, languageMix)
        is LokaIntent.DeleteNote -> confirmDeletePrompt(intent, languageMix)
        is LokaIntent.DeleteReminder -> confirmDeletePrompt(intent, languageMix)
        is LokaIntent.OpenApp -> formatOpenApp(intent, languageMix)
        is LokaIntent.SearchInApp -> formatAppSearch(intent, languageMix)
        is LokaIntent.SendWhatsAppMessage -> formatWhatsAppMessage(intent, languageMix)
        is LokaIntent.GetNews -> formatNews(intent, languageMix)
        is LokaIntent.OpenMaps -> formatOpenMaps(intent, languageMix)
        is LokaIntent.DirectAnswer -> intent.reply
        is LokaIntent.Clarify -> intent.promptInUserMix
        is LokaIntent.Unknown -> intent.fallbackMessage
    }

    private fun formatReminder(intent: LokaIntent.CreateReminder, mix: LanguageMix): String {
        val targetTime = Instant.ofEpochMilli(intent.triggerAtMillis).atZone(zoneId)
        val today = Instant.ofEpochMilli(clock()).atZone(zoneId).toLocalDate()
        val whenPhrase = formatWhen(targetTime, today, mix)
        val actionPhrase = formatActionPhrase(intent.title, mix)

        return when (mix) {
            LanguageMix.ENGLISH ->
                "Reminder set for $whenPhrase to $actionPhrase."
            LanguageMix.HINGLISH ->
                "Theek hai, $whenPhrase $actionPhrase karne ka reminder set kar diya hai."
            LanguageMix.KANNADA_ENGLISH ->
                "Aaythu, $whenPhrase $actionPhrase maadoke reminder set maadiddini."
        }
    }

    private fun formatNote(intent: LokaIntent.SaveNote, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Note saved: \"${intent.content}\"."
        LanguageMix.HINGLISH -> "Theek hai, note save kar diya: \"${intent.content}\"."
        LanguageMix.KANNADA_ENGLISH -> "Aaythu, note save maadiddini: \"${intent.content}\"."
    }

    private fun formatOpenApp(intent: LokaIntent.OpenApp, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Opening ${intent.appQuery}."
        LanguageMix.HINGLISH -> "Theek hai, ${intent.appQuery} khol raha hoon."
        LanguageMix.KANNADA_ENGLISH -> "Aaythu, ${intent.appQuery} open maaduttini."
    }

    private fun formatAppSearch(intent: LokaIntent.SearchInApp, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Searching for ${intent.query} in ${intent.appQuery}."
        LanguageMix.HINGLISH -> "${intent.appQuery} mein ${intent.query} search kar raha hoon."
        LanguageMix.KANNADA_ENGLISH -> "${intent.appQuery} alli ${intent.query} search maaduttiddini."
    }

    private fun formatWhatsAppMessage(intent: LokaIntent.SendWhatsAppMessage, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Opening a pre-filled WhatsApp message for ${intent.contactQuery}. Review it before sending."
        LanguageMix.HINGLISH -> "${intent.contactQuery} ke liye WhatsApp message ready hai. Bhejne se pehle review kijiye."
        LanguageMix.KANNADA_ENGLISH -> "${intent.contactQuery} ge WhatsApp message ready ide. Send maaduva modalu review maadi."
    }

    private fun formatNews(intent: LokaIntent.GetNews, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Checking the latest news for ${intent.query}."
        LanguageMix.HINGLISH -> "Theek hai, ${intent.query} ki taaza khabar dekh raha hoon."
        LanguageMix.KANNADA_ENGLISH -> "Aaythu, ${intent.query} bagge latest news noduttini."
    }

    private fun formatOpenMaps(intent: LokaIntent.OpenMaps, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Searching maps for ${intent.query}."
        LanguageMix.HINGLISH -> "Maps mein ${intent.query} dhoondh raha hoon."
        LanguageMix.KANNADA_ENGLISH -> "Maps alli ${intent.query} hudukuttiddini."
    }

    private fun formatWhen(target: ZonedDateTime, today: LocalDate, mix: LanguageMix): String {
        val dayDiff = ChronoUnit.DAYS.between(today, target.toLocalDate())
        val hour24 = target.hour
        val minute = target.minute
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        val clockPart = if (minute == 0) "$hour12" else String.format(Locale.ENGLISH, "%d:%02d", hour12, minute)

        return when (mix) {
            LanguageMix.ENGLISH -> {
                val dayLabel = when (dayDiff) {
                    0L -> "today"
                    1L -> "tomorrow"
                    else -> "on ${target.format(shortDateFormatter)}"
                }
                "$dayLabel at ${target.format(englishTimeFormatter)}"
            }
            LanguageMix.HINGLISH -> {
                val dayLabel = when (dayDiff) {
                    0L -> "aaj"
                    1L -> "kal"
                    2L -> "parso"
                    else -> target.format(shortDateFormatter)
                }
                val period = when (hour24) {
                    in 4..11 -> "subah"
                    in 12..15 -> "dopahar"
                    in 16..19 -> "shaam"
                    else -> "raat"
                }
                "$dayLabel $period $clockPart baje"
            }
            LanguageMix.KANNADA_ENGLISH -> {
                val dayLabel = when (dayDiff) {
                    0L -> "ivattu"
                    1L -> "naale"
                    2L -> "naadiddu"
                    else -> target.format(shortDateFormatter)
                }
                val period = when (hour24) {
                    in 4..11 -> "morning"
                    in 12..15 -> "afternoon"
                    in 16..19 -> "evening"
                    else -> "night"
                }
                "$dayLabel $period $clockPart gantege"
            }
        }
    }

    private fun formatActionPhrase(title: String, mix: LanguageMix): String {
        val match = verbTargetRegex.matchEntire(title.trim())
        return when (mix) {
            LanguageMix.ENGLISH -> lowercaseLead(title)
            LanguageMix.HINGLISH -> if (match != null) {
                "${match.groupValues[2].trim()} ko ${match.groupValues[1].lowercase()}"
            } else {
                lowercaseLead(title)
            }
            LanguageMix.KANNADA_ENGLISH -> if (match != null) {
                "${match.groupValues[2].trim()} ge ${match.groupValues[1].lowercase()}"
            } else {
                lowercaseLead(title)
            }
        }
    }

    private fun lowercaseLead(text: String): String =
        text.trim().replaceFirstChar { if (it.isUpperCase()) it.lowercase(Locale.ENGLISH) else it.toString() }

    companion object {
        fun noteSaved(content: String, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Note saved: \"$content\"."
            LanguageMix.HINGLISH -> "Theek hai, note save kar diya: \"$content\"."
            LanguageMix.KANNADA_ENGLISH -> "Aaythu, note save maadiddini: \"$content\"."
        }

        fun confirmDeletePrompt(intent: LokaIntent, mix: LanguageMix): String {
            val targetLabel = when (intent) {
                is LokaIntent.DeleteNote -> if (intent.query.equals("all", ignoreCase = true) || intent.query.isBlank()) {
                    "all saved notes"
                } else {
                    "note matching \"${intent.query}\""
                }
                is LokaIntent.DeleteReminder -> if (intent.query.equals("all", ignoreCase = true) || intent.query.isBlank()) {
                    "all reminders"
                } else {
                    "reminder matching \"${intent.query}\""
                }
                else -> "that item"
            }
            return when (mix) {
                LanguageMix.ENGLISH -> "Are you sure you want to delete $targetLabel? Say yes to confirm or no to cancel."
                LanguageMix.HINGLISH -> "Kya aap pakka $targetLabel delete karna chahte hain? Confirm karne ke liye haan bolein, ya cancel karne ke liye nahi."
                LanguageMix.KANNADA_ENGLISH -> "$targetLabel delete maadbeka? Confirm maadalu haudu heli, illandre beda heli."
            }
        }

        fun deleteConfirmed(count: Int, isReminder: Boolean, mix: LanguageMix): String {
            val noun = if (isReminder) "reminder" else "note"
            return if (count <= 0) {
                when (mix) {
                    LanguageMix.ENGLISH -> "No matching $noun was found to delete."
                    LanguageMix.HINGLISH -> "Delete karne ke liye koi matching $noun nahi mila."
                    LanguageMix.KANNADA_ENGLISH -> "Delete maadalu matching $noun sigalilla."
                }
            } else {
                when (mix) {
                    LanguageMix.ENGLISH -> "Deleted $count $noun${if (count == 1) "" else "s"}."
                    LanguageMix.HINGLISH -> "$count $noun delete kar diya."
                    LanguageMix.KANNADA_ENGLISH -> "$count $noun delete maadiddini."
                }
            }
        }

        fun deleteCancelled(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Okay, nothing was deleted."
            LanguageMix.HINGLISH -> "Theek hai, kuch bhi delete nahi kiya."
            LanguageMix.KANNADA_ENGLISH -> "Aaythu, yenannu delete maadilla."
        }

        fun appNotFound(appName: String, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't find the $appName app on this device."
            LanguageMix.HINGLISH -> "$appName app is device par nahi mila."
            LanguageMix.KANNADA_ENGLISH -> "Ee device alli $appName app sigalilla."
        }

        fun appSearchUnsupported(appName: String, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I can open $appName, but in-app search is not supported there yet."
            LanguageMix.HINGLISH -> "$appName open kar sakta hoon, lekin us app ke andar search abhi supported nahi hai."
            LanguageMix.KANNADA_ENGLISH -> "$appName open maadabahudu, aadare app olage search innu support aagilla."
        }

        fun appSearchUnavailable(appName: String, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't open $appName search on this device."
            LanguageMix.HINGLISH -> "Is device par $appName search open nahi ho paaya."
            LanguageMix.KANNADA_ENGLISH -> "Ee device alli $appName search open maadakke aagalilla."
        }

        fun messageShareFallback(contact: String, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Choose an app to share the pre-filled message for $contact. Review it before sending."
            LanguageMix.HINGLISH -> "$contact ke liye pre-filled message share karne ke liye app chuniye. Bhejne se pehle review kijiye."
            LanguageMix.KANNADA_ENGLISH -> "$contact ge pre-filled message share maadalu app select maadi. Send maaduva modalu review maadi."
        }

        fun whatsappMessageClarification(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Who should I message, and what should the message say?"
            LanguageMix.HINGLISH -> "Kise message bhejna hai, aur message mein kya likhna hai?"
            LanguageMix.KANNADA_ENGLISH -> "Yaarige message kalisabeku, message alli yenu helabeku?"
        }

        fun contactsPermissionRequired(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Allow contact access to look up the recipient. You can still choose an app to share the message."
            LanguageMix.HINGLISH -> "Recipient dhoondhne ke liye contacts allow kijiye, ya message share karne ke liye app chuniye."
            LanguageMix.KANNADA_ENGLISH -> "Recipient hudukalu contacts allow maadi, athava message share maadalu app select maadi."
        }

        fun notificationPermissionRequired(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Allow notifications to set this reminder."
            LanguageMix.HINGLISH -> "Reminder set karne ke liye notifications allow kijiye."
            LanguageMix.KANNADA_ENGLISH -> "Reminder set maadalu notifications allow maadi."
        }

        fun localActionFailed(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't complete that action. Please try again."
            LanguageMix.HINGLISH -> "Yeh action nahi ho paaya. Please phir se try kijiye."
            LanguageMix.KANNADA_ENGLISH -> "Ee action maadakke aagalilla. Matte try maadi."
        }

        fun newsOffline(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Live news needs an internet connection. Please reconnect and try again."
            LanguageMix.HINGLISH -> "Live news ke liye internet connection chahiye. Connect karke phir try kijiye."
            LanguageMix.KANNADA_ENGLISH -> "Live news ge internet connection beku. Connect maadi matte try maadi."
        }

        fun newsUnavailable(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't retrieve news right now. Please try again later."
            LanguageMix.HINGLISH -> "Abhi news nahi mil paayi. Thodi der baad phir try kijiye."
            LanguageMix.KANNADA_ENGLISH -> "Iga news sigalilla. Swalpa hotte aadmele matte try maadi."
        }

        fun newsSummary(query: String, items: List<NewsItem>, mix: LanguageMix): String {
            val headlines = items.take(3).joinToString(". ") { item ->
                val summary = item.summary.take(160)
                if (summary.isBlank() || summary.startsWith(item.title, ignoreCase = true)) item.title
                else "${item.title}. $summary"
            }
            return when (mix) {
                LanguageMix.ENGLISH -> "Here are the latest headlines for $query. $headlines"
                LanguageMix.HINGLISH -> "$query ki latest headlines yeh hain. $headlines"
                LanguageMix.KANNADA_ENGLISH -> "$query bagge latest headlines illive. $headlines"
            }
        }

        fun clarifyReminderTime(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "What time should I set the reminder for?"
            LanguageMix.HINGLISH -> "Kis time ke liye reminder set karna hai?"
            LanguageMix.KANNADA_ENGLISH -> "Yaava time ge reminder set maadbeku?"
        }

        fun clarifyReminderTitle(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "What would you like me to remind you about?"
            LanguageMix.HINGLISH -> "Kis baat ka reminder set karna hai?"
            LanguageMix.KANNADA_ENGLISH -> "Yenu reminder maadbeku?"
        }

        fun clarifyNoteContent(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "What would you like me to write in your note?"
            LanguageMix.HINGLISH -> "Note mein kya likhna hai?"
            LanguageMix.KANNADA_ENGLISH -> "Note alli yenu save maadbeku?"
        }

        fun clarifyAppName(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Which app would you like me to open?"
            LanguageMix.HINGLISH -> "Kaunsa app kholna hai?"
            LanguageMix.KANNADA_ENGLISH -> "Yaava app open maadbeku?"
        }

        fun unknownFallback(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I can help with reminders, notes, opening apps, or news. Please try again."
            LanguageMix.HINGLISH -> "Main reminders, notes, apps kholne ya news mein madad kar sakta hoon. Phir se boliye."
            LanguageMix.KANNADA_ENGLISH -> "Naanu reminders, notes, apps open maadoke athva news ge help maaduttini. Matte heli."
        }
    }
}
