package org.loka.lite.engine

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
        is LokaIntent.OpenApp -> formatOpenApp(intent, languageMix)
        is LokaIntent.GetNews -> formatNews(intent, languageMix)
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
        LanguageMix.ENGLISH -> "Got it. Note ready to save: \"${intent.content}\"."
        LanguageMix.HINGLISH -> "Theek hai, yeh note save kar raha hoon: \"${intent.content}\"."
        LanguageMix.KANNADA_ENGLISH -> "Aaythu, ee note save maaduttini: \"${intent.content}\"."
    }

    private fun formatOpenApp(intent: LokaIntent.OpenApp, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Opening ${intent.appQuery}."
        LanguageMix.HINGLISH -> "Theek hai, ${intent.appQuery} khol raha hoon."
        LanguageMix.KANNADA_ENGLISH -> "Aaythu, ${intent.appQuery} open maaduttini."
    }

    private fun formatNews(intent: LokaIntent.GetNews, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Checking the latest news for ${intent.query}."
        LanguageMix.HINGLISH -> "Theek hai, ${intent.query} ki taaza khabar dekh raha hoon."
        LanguageMix.KANNADA_ENGLISH -> "Aaythu, ${intent.query} bagge latest news noduttini."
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
