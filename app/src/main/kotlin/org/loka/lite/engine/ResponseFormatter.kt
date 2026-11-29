package org.loka.lite.engine

import org.loka.lite.news.NewsItem
import org.loka.lite.speech.AssistantLanguage
import org.loka.lite.speech.AssistantReplyStrings
import org.loka.lite.speech.SnakeGameStrings
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private fun renderReplyTemplate(template: String, vararg values: Pair<String, String>): String {
    val replacements = values.toMap()
    return Regex("\\{([A-Za-z]+)\\}").replace(template) { match ->
        replacements[match.groupValues[1]] ?: match.value
    }
}

/**
 * Formats assistant replies using the selected language unless the user deliberately code-mixes.
 */
class ResponseFormatter(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zoneId: ZoneId = ZoneId.systemDefault()
) {
    private val englishTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val shortDateFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
    private val verbTargetRegex = Regex("""(?i)^(call|message|text|email|wish|pay|meet|send)\s+(.+)$""")

    fun format(
        intent: LokaIntent,
        languageMix: LanguageMix,
        assistantLanguage: AssistantLanguage? = null,
        mirrorMixedLanguage: Boolean = false
    ): String {
        val selectedLanguageCanMirrorMix = when (languageMix) {
            LanguageMix.HINGLISH -> assistantLanguage == AssistantLanguage.HINDI
            LanguageMix.KANNADA_ENGLISH -> assistantLanguage == AssistantLanguage.KANNADA
            LanguageMix.ENGLISH -> true
        }
        if (assistantLanguage != null &&
            (!mirrorMixedLanguage || languageMix == LanguageMix.ENGLISH || !selectedLanguageCanMirrorMix)
        ) {
            return formatInAssistantLanguage(intent, assistantLanguage)
        }
        return when (intent) {
        is LokaIntent.CreateReminder -> formatReminder(intent, languageMix)
        is LokaIntent.SaveNote -> formatNote(intent, languageMix)
        is LokaIntent.DeleteNote -> confirmDeletePrompt(intent, languageMix)
        is LokaIntent.DeleteReminder -> confirmDeletePrompt(intent, languageMix)
        is LokaIntent.OpenApp -> formatOpenApp(intent, languageMix)
        LokaIntent.OpenSnakeGame -> SnakeGameStrings.forLanguage(AssistantLanguage.ENGLISH).opened
        is LokaIntent.SearchInApp -> formatAppSearch(intent, languageMix)
        is LokaIntent.UiAutomate -> formatUiAutomate(intent, languageMix)
        is LokaIntent.SendWhatsAppMessage -> formatWhatsAppMessage(intent, languageMix)
        is LokaIntent.GetNews -> formatNews(intent, languageMix)
        is LokaIntent.OpenMaps -> formatOpenMaps(intent, languageMix)
        is LokaIntent.DirectAnswer -> intent.reply
        is LokaIntent.Clarify -> intent.promptInUserMix
        is LokaIntent.Unknown -> intent.fallbackMessage
        }
    }

    private fun formatInAssistantLanguage(intent: LokaIntent, language: AssistantLanguage): String {
        if (language == AssistantLanguage.ENGLISH) return format(intent, LanguageMix.ENGLISH)
        val copy = AssistantReplyStrings.forLanguage(language)
        return when (intent) {
            is LokaIntent.CreateReminder -> {
                val target = Instant.ofEpochMilli(intent.triggerAtMillis).atZone(zoneId)
                val formattedTime = target.format(
                    DateTimeFormatter.ofPattern("EEE, d MMM yyyy h:mm a", Locale.forLanguageTag(language.code))
                )
                renderReplyTemplate(copy.reminderSet, "time" to formattedTime, "action" to intent.title)
            }
            is LokaIntent.SaveNote -> renderReplyTemplate(copy.noteSaved, "content" to intent.content)
            is LokaIntent.DeleteNote,
            is LokaIntent.DeleteReminder -> renderReplyTemplate(
                copy.deleteConfirmation,
                "target" to localizedDeleteTarget(intent, language)
            )
            is LokaIntent.OpenApp -> renderReplyTemplate(copy.openingApp, "app" to intent.appQuery)
            LokaIntent.OpenSnakeGame -> SnakeGameStrings.forLanguage(language).opened
            is LokaIntent.SearchInApp -> renderReplyTemplate(
                copy.searchingApp,
                "query" to intent.query,
                "app" to intent.appQuery
            )
            is LokaIntent.UiAutomate -> renderReplyTemplate(
                copy.runningAutomation,
                "instruction" to intent.instruction,
                "appSuffix" to localizedAppSuffix(intent.appQuery, language)
            )
            is LokaIntent.SendWhatsAppMessage -> renderReplyTemplate(copy.whatsappReady, "contact" to intent.contactQuery)
            is LokaIntent.GetNews -> renderReplyTemplate(copy.checkingNews, "query" to intent.query)
            is LokaIntent.OpenMaps -> renderReplyTemplate(copy.searchingMaps, "query" to intent.query)
            is LokaIntent.DirectAnswer -> intent.reply
            is LokaIntent.Clarify -> intent.promptInUserMix
            is LokaIntent.Unknown -> copy.unknownFallback
        }
    }

    private fun localizedDeleteTarget(intent: LokaIntent, language: AssistantLanguage): String {
        val query = when (intent) {
            is LokaIntent.DeleteNote -> intent.query
            is LokaIntent.DeleteReminder -> intent.query
            else -> ""
        }
        if (query.isNotBlank() && !query.equals("all", ignoreCase = true)) return query
        return when (language) {
            AssistantLanguage.ENGLISH -> if (intent is LokaIntent.DeleteReminder) "all reminders" else "all saved notes"
            AssistantLanguage.HINDI -> if (intent is LokaIntent.DeleteReminder) "सभी रिमाइंडर" else "सभी सहेजे गए नोट"
            AssistantLanguage.BENGALI -> if (intent is LokaIntent.DeleteReminder) "সব রিমাইন্ডার" else "সব সংরক্ষিত নোট"
            AssistantLanguage.GUJARATI -> if (intent is LokaIntent.DeleteReminder) "બધા રિમાઇન્ડર" else "બધી સાચવેલી નોંધો"
            AssistantLanguage.KANNADA -> if (intent is LokaIntent.DeleteReminder) "ಎಲ್ಲಾ ರಿಮೈಂಡರ್‌ಗಳು" else "ಉಳಿಸಿದ ಎಲ್ಲಾ ನೋಟ್‌ಗಳು"
            AssistantLanguage.MALAYALAM -> if (intent is LokaIntent.DeleteReminder) "എല്ലാ റിമൈൻഡറുകളും" else "സൂക്ഷിച്ച എല്ലാ കുറിപ്പുകളും"
            AssistantLanguage.MARATHI -> if (intent is LokaIntent.DeleteReminder) "सर्व रिमाइंडर" else "सर्व जतन केलेल्या नोट्स"
            AssistantLanguage.ODIA -> if (intent is LokaIntent.DeleteReminder) "ସମସ୍ତ ରିମାଇଣ୍ଡର" else "ସମସ୍ତ ସେଭ୍ ନୋଟ୍"
            AssistantLanguage.PUNJABI -> if (intent is LokaIntent.DeleteReminder) "ਸਾਰੇ ਰਿਮਾਈਂਡਰ" else "ਸਾਰੇ ਸੰਭਾਲੇ ਨੋਟ"
            AssistantLanguage.TAMIL -> if (intent is LokaIntent.DeleteReminder) "எல்லா நினைவூட்டல்களையும்" else "சேமித்த எல்லா குறிப்புகளையும்"
            AssistantLanguage.TELUGU -> if (intent is LokaIntent.DeleteReminder) "అన్ని రిమైండర్‌లు" else "సేవ్ చేసిన అన్ని నోట్స్"
        }
    }

    private fun localizedAppSuffix(appQuery: String, language: AssistantLanguage): String {
        if (appQuery.isBlank()) return ""
        val suffix = when (language) {
            AssistantLanguage.ENGLISH -> " in {app}"
            AssistantLanguage.HINDI -> " {app} में"
            AssistantLanguage.BENGALI -> " {app}-এ"
            AssistantLanguage.GUJARATI -> " {app} માં"
            AssistantLanguage.KANNADA -> " {app} ನಲ್ಲಿ"
            AssistantLanguage.MALAYALAM -> " {app}-ൽ"
            AssistantLanguage.MARATHI -> " {app} मध्ये"
            AssistantLanguage.ODIA -> " {app} ରେ"
            AssistantLanguage.PUNJABI -> " {app} ਵਿੱਚ"
            AssistantLanguage.TAMIL -> " {app}-இல்"
            AssistantLanguage.TELUGU -> " {app}లో"
        }
        return suffix.replace("{app}", appQuery)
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
                "ठीक है, $whenPhrase $actionPhrase करने का reminder set कर दिया है।"
            LanguageMix.KANNADA_ENGLISH ->
                "ಆಯ್ತು, $whenPhrase $actionPhrase ಮಾಡೋಕೆ reminder set ಮಾಡಿದ್ದೀನಿ."
        }
    }

    private fun formatNote(intent: LokaIntent.SaveNote, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Note saved: \"${intent.content}\"."
        LanguageMix.HINGLISH -> "ठीक है, note save कर दिया: \"${intent.content}\"।"
        LanguageMix.KANNADA_ENGLISH -> "ಆಯ್ತು, note save ಮಾಡಿದ್ದೀನಿ: \"${intent.content}\"."
    }

    private fun formatOpenApp(intent: LokaIntent.OpenApp, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Opening ${intent.appQuery}."
        LanguageMix.HINGLISH -> "ठीक है, ${intent.appQuery} खोल रहा हूँ।"
        LanguageMix.KANNADA_ENGLISH -> "ಆಯ್ತು, ${intent.appQuery} open ಮಾಡುತ್ತೀನಿ."
    }

    private fun formatAppSearch(intent: LokaIntent.SearchInApp, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Searching for ${intent.query} in ${intent.appQuery}."
        LanguageMix.HINGLISH -> "${intent.appQuery} में ${intent.query} search कर रहा हूँ।"
        LanguageMix.KANNADA_ENGLISH -> "${intent.appQuery} ಅಲ್ಲಿ ${intent.query} search ಮಾಡುತ್ತಿದ್ದೀನಿ."
    }

    private fun formatUiAutomate(intent: LokaIntent.UiAutomate, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Running \"${intent.instruction}\"${if (intent.appQuery.isNotBlank()) " in ${intent.appQuery}" else ""}."
        LanguageMix.HINGLISH -> "${if (intent.appQuery.isNotBlank()) "${intent.appQuery} में " else ""}\"${intent.instruction}\" कर रहा हूँ।"
        LanguageMix.KANNADA_ENGLISH -> "${if (intent.appQuery.isNotBlank()) "${intent.appQuery} ಅಲ್ಲಿ " else ""}\"${intent.instruction}\" ಮಾಡುತ್ತಿದ್ದೀನಿ."
    }

    private fun formatWhatsAppMessage(intent: LokaIntent.SendWhatsAppMessage, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Opening a pre-filled WhatsApp message for ${intent.contactQuery}. Review it before sending."
        LanguageMix.HINGLISH -> "${intent.contactQuery} के लिए WhatsApp message ready है। भेजने से पहले review कीजिए।"
        LanguageMix.KANNADA_ENGLISH -> "${intent.contactQuery} ಗೆ WhatsApp message ready ಇದೆ. Send ಮಾಡುವ ಮೊದಲು review ಮಾಡಿ."
    }

    private fun formatNews(intent: LokaIntent.GetNews, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Checking the latest news for ${intent.query}."
        LanguageMix.HINGLISH -> "ठीक है, ${intent.query} की ताज़ा खबर देख रहा हूँ।"
        LanguageMix.KANNADA_ENGLISH -> "ಆಯ್ತು, ${intent.query} ಬಗ್ಗೆ latest news ನೋಡುತ್ತೀನಿ."
    }

    private fun formatOpenMaps(intent: LokaIntent.OpenMaps, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "Searching maps for ${intent.query}."
        LanguageMix.HINGLISH -> "Maps में ${intent.query} ढूँढ रहा हूँ।"
        LanguageMix.KANNADA_ENGLISH -> "Maps ಅಲ್ಲಿ ${intent.query} ಹುಡುಕುತ್ತಿದ್ದೀನಿ."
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
                    0L -> "आज"
                    1L -> "कल"
                    2L -> "परसों"
                    else -> target.format(shortDateFormatter)
                }
                val period = when (hour24) {
                    in 4..11 -> "सुबह"
                    in 12..15 -> "दोपहर"
                    in 16..19 -> "शाम"
                    else -> "रात"
                }
                "$dayLabel $period $clockPart बजे"
            }
            LanguageMix.KANNADA_ENGLISH -> {
                val dayLabel = when (dayDiff) {
                    0L -> "ಇವತ್ತು"
                    1L -> "ನಾಳೆ"
                    2L -> "ನಾಡಿದ್ದು"
                    else -> target.format(shortDateFormatter)
                }
                val period = when (hour24) {
                    in 4..11 -> "morning"
                    in 12..15 -> "afternoon"
                    in 16..19 -> "evening"
                    else -> "night"
                }
                "$dayLabel $period $clockPart ಗಂಟೆಗೆ"
            }
        }
    }

    private fun formatActionPhrase(title: String, mix: LanguageMix): String {
        val match = verbTargetRegex.matchEntire(title.trim())
        return when (mix) {
            LanguageMix.ENGLISH -> lowercaseLead(title)
            LanguageMix.HINGLISH -> if (match != null) {
                "${match.groupValues[2].trim()} को ${match.groupValues[1].lowercase()}"
            } else {
                lowercaseLead(title)
            }
            LanguageMix.KANNADA_ENGLISH -> if (match != null) {
                "${match.groupValues[2].trim()} ಗೆ ${match.groupValues[1].lowercase()}"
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
            LanguageMix.HINGLISH -> "ठीक है, note save कर दिया: \"$content\"।"
            LanguageMix.KANNADA_ENGLISH -> "ಆಯ್ತು, note save ಮಾಡಿದ್ದೀನಿ: \"$content\"."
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
                LanguageMix.HINGLISH -> "क्या आप पक्का $targetLabel delete करना चाहते हैं? Confirm करने के लिए हाँ बोलें, या cancel करने के लिए नहीं।"
                LanguageMix.KANNADA_ENGLISH -> "$targetLabel delete ಮಾಡಬೇಕಾ? Confirm ಮಾಡಲು ಹೌದು ಹೇಳಿ, ಇಲ್ಲ ಅಂದರೆ ಬೇಡ ಹೇಳಿ."
            }
        }

        fun deleteConfirmed(count: Int, isReminder: Boolean, mix: LanguageMix): String {
            val noun = if (isReminder) "reminder" else "note"
            return if (count <= 0) {
                when (mix) {
                    LanguageMix.ENGLISH -> "No matching $noun was found to delete."
                    LanguageMix.HINGLISH -> "Delete करने के लिए कोई matching $noun नहीं मिला।"
                    LanguageMix.KANNADA_ENGLISH -> "Delete ಮಾಡಲು matching $noun ಸಿಗಲಿಲ್ಲ."
                }
            } else {
                when (mix) {
                    LanguageMix.ENGLISH -> "Deleted $count $noun${if (count == 1) "" else "s"}."
                    LanguageMix.HINGLISH -> "$count $noun delete कर दिया।"
                    LanguageMix.KANNADA_ENGLISH -> "$count $noun delete ಮಾಡಿದ್ದೀನಿ."
                }
            }
        }

        fun deleteConfirmed(
            count: Int,
            isReminder: Boolean,
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String {
            if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
                return deleteConfirmed(count, isReminder, mix)
            }
            val language = assistantLanguage
            val item = when (language) {
                AssistantLanguage.ENGLISH -> when {
                    isReminder && count == 1 -> "reminder"
                    isReminder -> "reminders"
                    count == 1 -> "note"
                    else -> "notes"
                }
                AssistantLanguage.HINDI -> if (isReminder) "रिमाइंडर" else "नोट"
                AssistantLanguage.BENGALI -> if (isReminder) "রিমাইন্ডার" else "নোট"
                AssistantLanguage.GUJARATI -> if (isReminder) "રિમાઇન્ડર" else "નોંધ"
                AssistantLanguage.KANNADA -> if (isReminder) "ರಿಮೈಂಡರ್" else "ನೋಟ್"
                AssistantLanguage.MALAYALAM -> if (isReminder) "റിമൈൻഡർ" else "കുറിപ്പ്"
                AssistantLanguage.MARATHI -> if (isReminder) "रिमाइंडर" else "नोट"
                AssistantLanguage.ODIA -> if (isReminder) "ରିମାଇଣ୍ଡର" else "ନୋଟ୍"
                AssistantLanguage.PUNJABI -> if (isReminder) "ਰਿਮਾਈਂਡਰ" else "ਨੋਟ"
                AssistantLanguage.TAMIL -> if (isReminder) "நினைவூட்டல்" else "குறிப்பு"
                AssistantLanguage.TELUGU -> if (isReminder) "రిమైండర్" else "నోట్"
            }
            val copy = AssistantReplyStrings.forLanguage(language)
            val template = if (count > 0) copy.deleteCompleted else copy.deleteNotFound
            return renderReplyTemplate(template, "count" to count.toString(), "item" to item)
        }

        fun deleteCancelled(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Okay, nothing was deleted."
            LanguageMix.HINGLISH -> "ठीक है, कुछ भी delete नहीं किया।"
            LanguageMix.KANNADA_ENGLISH -> "ಆಯ್ತು, ಏನನ್ನೂ delete ಮಾಡಿಲ್ಲ."
        }

        fun deleteCancelled(
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            deleteCancelled(mix)
        } else {
            AssistantReplyStrings.forLanguage(assistantLanguage).deleteCancelled
        }

        fun clarificationCancelled(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Okay, cancelled that request."
            LanguageMix.HINGLISH -> "ठीक है, वह request cancel कर दिया।"
            LanguageMix.KANNADA_ENGLISH -> "ಆಯ್ತು, ಆ request cancel ಮಾಡಿದ್ದೀನಿ."
        }

        fun clarificationCancelled(
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            clarificationCancelled(mix)
        } else {
            AssistantReplyStrings.forLanguage(assistantLanguage).clarificationCancelled
        }

        fun appNotFound(appName: String, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't find the $appName app on this device."
            LanguageMix.HINGLISH -> "$appName app इस device पर नहीं मिला।"
            LanguageMix.KANNADA_ENGLISH -> "ಈ device ಅಲ್ಲಿ $appName app ಸಿಗಲಿಲ್ಲ."
        }

        fun appNotFound(
            appName: String,
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            appNotFound(appName, mix)
        } else {
            renderReplyTemplate(AssistantReplyStrings.forLanguage(assistantLanguage).appNotFound, "app" to appName)
        }

        fun appSearchUnsupported(appName: String, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I can open $appName, but in-app search is not supported there yet."
            LanguageMix.HINGLISH -> "$appName open कर सकता हूँ, लेकिन उस app के अंदर search अभी supported नहीं है।"
            LanguageMix.KANNADA_ENGLISH -> "$appName open ಮಾಡಬಹುದು, ಆದರೆ app ಒಳಗೆ search ಇನ್ನೂ support ಆಗಿಲ್ಲ."
        }

        fun appSearchUnsupported(
            appName: String,
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            appSearchUnsupported(appName, mix)
        } else {
            renderReplyTemplate(
                AssistantReplyStrings.forLanguage(assistantLanguage).appSearchUnsupported,
                "app" to appName
            )
        }

        fun appSearchUnavailable(appName: String, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't open $appName search on this device."
            LanguageMix.HINGLISH -> "इस device पर $appName search open नहीं हो पाया।"
            LanguageMix.KANNADA_ENGLISH -> "ಈ device ಅಲ್ಲಿ $appName search open ಮಾಡಕ್ಕೆ ಆಗಲಿಲ್ಲ."
        }

        fun appSearchUnavailable(
            appName: String,
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            appSearchUnavailable(appName, mix)
        } else {
            renderReplyTemplate(
                AssistantReplyStrings.forLanguage(assistantLanguage).appSearchUnavailable,
                "app" to appName
            )
        }

        fun uiAutomationEnableService(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "To operate controls in other apps, enable LOKA Accessibility Agent in Android Settings."
            LanguageMix.HINGLISH -> "दूसरे apps के controls चलाने के लिए Android Settings में LOKA Accessibility Agent enable कीजिए।"
            LanguageMix.KANNADA_ENGLISH -> "ಬೇರೆ apps ಒಳಗಿನ controls ಬಳಸಲು Android Settings ನಲ್ಲಿ LOKA Accessibility Agent enable ಮಾಡಿ."
        }

        fun uiAutomationTargetClarification(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Which app should I work in? Name the app and the result you want."
            LanguageMix.HINGLISH -> "किस app में काम करना है? App का नाम और जो काम चाहिए, बताइए।"
            LanguageMix.KANNADA_ENGLISH -> "ಯಾವ app ನಲ್ಲಿ ಕೆಲಸ ಮಾಡಲಿ? App ಹೆಸರು ಮತ್ತು ಬೇಕಾದ ಕೆಲಸ ಹೇಳಿ."
        }

        fun uiAutomationTargetUnavailable(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't bring that app to the foreground. Please open it and try again."
            LanguageMix.HINGLISH -> "वह app सामने नहीं खोल पाया। कृपया उसे खोलकर फिर try कीजिए।"
            LanguageMix.KANNADA_ENGLISH -> "ಆ app ಅನ್ನು ಮುಂದೆ ತರಲು ಆಗಲಿಲ್ಲ. ಅದನ್ನು ತೆರೆದು ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ."
        }

        fun uiAutomationConfirmation(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "This step may change or send information. Return to LOKA and say ‘yes’ or ‘confirm’ to continue, or ‘no’ or ‘cancel’ to stop."
            LanguageMix.HINGLISH -> "यह step जानकारी बदल या भेज सकता है। जारी रखने के लिए ‘हाँ’ या ‘confirm’, रोकने के लिए ‘नहीं’ या ‘cancel’ कहें।"
            LanguageMix.KANNADA_ENGLISH -> "ಈ ಹಂತ ಮಾಹಿತಿ ಬದಲಾಯಿಸಬಹುದು ಅಥವಾ ಕಳುಹಿಸಬಹುದು. ಮುಂದುವರಿಸಲು ‘ಹೌದು’ ಅಥವಾ ‘confirm’, ನಿಲ್ಲಿಸಲು ‘ಬೇಡ’ ಅಥವಾ ‘cancel’ ಹೇಳಿ."
        }

        fun uiAutomationStarting(appName: String?, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> if (appName.isNullOrBlank()) "I’m checking the current app for the right place." else "I’m opening $appName and looking for the right place."
            LanguageMix.HINGLISH -> if (appName.isNullOrBlank()) "मैं current app में सही जगह ढूँढ रहा हूँ।" else "मैं $appName खोलकर सही जगह ढूँढ रहा हूँ।"
            LanguageMix.KANNADA_ENGLISH -> if (appName.isNullOrBlank()) "ಈ app ನಲ್ಲಿ ಸರಿಯಾದ ಜಾಗ ಹುಡುಕುತ್ತಿದ್ದೇನೆ." else "$appName open ಮಾಡಿ ಸರಿಯಾದ ಜಾಗ ಹುಡುಕುತ್ತಿದ್ದೇನೆ."
        }

        fun uiAutomationConfirmationClarification(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Please say ‘yes’ or ‘confirm’ to continue, or ‘no’ or ‘cancel’ to stop."
            LanguageMix.HINGLISH -> "जारी रखने के लिए ‘हाँ’ या ‘confirm’, रोकने के लिए ‘नहीं’ या ‘cancel’ कहें।"
            LanguageMix.KANNADA_ENGLISH -> "ಮುಂದುವರಿಸಲು ‘ಹೌದು’ ಅಥವಾ ‘confirm’, ನಿಲ್ಲಿಸಲು ‘ಬೇಡ’ ಅಥವಾ ‘cancel’ ಹೇಳಿ."
        }

        fun uiAutomationVerified(goal: String, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I verified the requested result: $goal."
            LanguageMix.HINGLISH -> "मैंने आपका result verify किया: $goal."
            LanguageMix.KANNADA_ENGLISH -> "ನೀವು ಕೇಳಿದ result verify ಮಾಡಿದ್ದೇನೆ: $goal."
        }

        fun uiAutomationFinalActionReady(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Everything is ready. Review it, then tap Send or Submit when you decide."
            LanguageMix.HINGLISH -> "सब तैयार है। Review करके, जब आप तय करें तब Send या Submit दबाइए।"
            LanguageMix.KANNADA_ENGLISH -> "ಎಲ್ಲವೂ ಸಿದ್ಧವಾಗಿದೆ. Review ಮಾಡಿ, ನೀವು ತೀರ್ಮಾನಿಸಿದಾಗ Send ಅಥವಾ Submit ಒತ್ತಿ."
        }

        fun uiAutomationStuck(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't find a safe next step, so I stopped without claiming the task was done."
            LanguageMix.HINGLISH -> "Safe अगला step नहीं मिला, इसलिए मैंने रुककर task को complete नहीं कहा।"
            LanguageMix.KANNADA_ENGLISH -> "ಸುರಕ್ಷಿತ ಮುಂದಿನ step ಸಿಗಲಿಲ್ಲ, ಆದ್ದರಿಂದ task ಆಯಿತು ಎಂದು ಹೇಳದೆ ನಿಲ್ಲಿಸಿದ್ದೇನೆ."
        }

        fun uiAutomationCancelled(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I stopped the in-app task."
            LanguageMix.HINGLISH -> "मैंने app के अंदर का काम रोक दिया।"
            LanguageMix.KANNADA_ENGLISH -> "App ಒಳಗಿನ ಕೆಲಸವನ್ನು ನಿಲ್ಲಿಸಿದ್ದೇನೆ."
        }

        fun uiAutomationUnreadable(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't read the app's accessible screen. No action was taken."
            LanguageMix.HINGLISH -> "App की accessible screen नहीं पढ़ पाया। कोई action नहीं किया।"
            LanguageMix.KANNADA_ENGLISH -> "App ನ accessible screen ಓದಲು ಆಗಲಿಲ್ಲ. ಯಾವುದೇ action ಮಾಡಿಲ್ಲ."
        }

        fun uiAutomationSensitiveBlocked(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "For your safety, I stopped at a sensitive screen."
            LanguageMix.HINGLISH -> "आपकी सुरक्षा के लिए sensitive screen पर रुक गया।"
            LanguageMix.KANNADA_ENGLISH -> "ನಿಮ್ಮ ಸುರಕ್ಷತೆಗಾಗಿ sensitive screen ನಲ್ಲಿ ನಿಲ್ಲಿಸಿದ್ದೇನೆ."
        }

        fun uiAutomationCredentialBlocked(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "For your privacy, LOKA can't handle spoken passwords, passcodes, or verification codes."
            LanguageMix.HINGLISH -> "आपकी privacy के लिए LOKA बोले गए password, passcode या verification code को handle नहीं करेगा।"
            LanguageMix.KANNADA_ENGLISH -> "ನಿಮ್ಮ privacy ಗಾಗಿ LOKA spoken password, passcode ಅಥವಾ verification code ಅನ್ನು handle ಮಾಡುವುದಿಲ್ಲ."
        }

        fun uiAutomationAppChanged(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "The foreground app changed, so I stopped before acting on a different app."
            LanguageMix.HINGLISH -> "सामने वाला app बदल गया, इसलिए दूसरे app में action से पहले रुक गया।"
            LanguageMix.KANNADA_ENGLISH -> "ಮುಂದಿರುವ app ಬದಲಾಗಿದೆ, ಬೇರೆ app ನಲ್ಲಿ action ಮಾಡುವ ಮೊದಲು ನಿಲ್ಲಿಸಿದ್ದೇನೆ."
        }

        fun uiAutomationFailed(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "The in-app task failed safely. I couldn't verify a result."
            LanguageMix.HINGLISH -> "App के अंदर का task safely नहीं हो पाया। Result verify नहीं हुआ।"
            LanguageMix.KANNADA_ENGLISH -> "App ಒಳಗಿನ task ಸುರಕ್ಷಿತವಾಗಿ ಪೂರ್ಣವಾಗಲಿಲ್ಲ. Result verify ಆಗಿಲ್ಲ."
        }

        fun uiAutomationTimeout(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I stopped because the app took too long to respond. I couldn't verify the result."
            LanguageMix.HINGLISH -> "App ने जवाब देने में बहुत समय लिया, इसलिए रुक गया। Result verify नहीं हुआ।"
            LanguageMix.KANNADA_ENGLISH -> "App ಪ್ರತಿಕ್ರಿಯಿಸಲು ಹೆಚ್ಚು ಸಮಯ ತೆಗೆದುಕೊಂಡಿತು. Result verify ಆಗದ ಕಾರಣ ನಿಲ್ಲಿಸಿದ್ದೇನೆ."
        }

        fun uiAutomationLimit(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I reached the navigation limit before I could verify the result."
            LanguageMix.HINGLISH -> "Result verify करने से पहले navigation limit आ गई।"
            LanguageMix.KANNADA_ENGLISH -> "Result verify ಮಾಡುವ ಮೊದಲು navigation limit ತಲುಪಿದೆ."
        }

        fun messageShareFallback(contact: String, mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Choose an app to share the pre-filled message for $contact. Review it before sending."
            LanguageMix.HINGLISH -> "$contact के लिए pre-filled message share करने के लिए app चुनिए। भेजने से पहले review कीजिए।"
            LanguageMix.KANNADA_ENGLISH -> "$contact ಗೆ pre-filled message share ಮಾಡಲು app select ಮಾಡಿ. Send ಮಾಡುವ ಮೊದಲು review ಮಾಡಿ."
        }

        fun messageShareFallback(
            contact: String,
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            messageShareFallback(contact, mix)
        } else {
            renderReplyTemplate(
                AssistantReplyStrings.forLanguage(assistantLanguage).messageShareFallback,
                "contact" to contact
            )
        }

        fun whatsappMessageClarification(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Who should I message, and what should the message say?"
            LanguageMix.HINGLISH -> "किसे message भेजना है, और message में क्या लिखना है?"
            LanguageMix.KANNADA_ENGLISH -> "ಯಾರಿಗೆ message ಕಳಿಸಬೇಕು, message ಅಲ್ಲಿ ಏನು ಹೇಳಬೇಕು?"
        }

        fun contactsPermissionRequired(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Allow contact access to look up the recipient. You can still choose an app to share the message."
            LanguageMix.HINGLISH -> "Recipient ढूँढने के लिए contacts allow कीजिए, या message share करने के लिए app चुनिए।"
            LanguageMix.KANNADA_ENGLISH -> "Recipient ಹುಡುಕಲು contacts allow ಮಾಡಿ, ಅಥವಾ message share ಮಾಡಲು app select ಮಾಡಿ."
        }

        fun contactsPermissionRequired(
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            contactsPermissionRequired(mix)
        } else {
            AssistantReplyStrings.forLanguage(assistantLanguage).contactsPermissionRequired
        }

        fun notificationPermissionRequired(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Allow notifications to set this reminder."
            LanguageMix.HINGLISH -> "Reminder set करने के लिए notifications allow कीजिए।"
            LanguageMix.KANNADA_ENGLISH -> "Reminder set ಮಾಡಲು notifications allow ಮಾಡಿ."
        }

        fun notificationPermissionRequired(
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            notificationPermissionRequired(mix)
        } else {
            AssistantReplyStrings.forLanguage(assistantLanguage).notificationPermissionRequired
        }

        fun localActionFailed(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't complete that action. Please try again."
            LanguageMix.HINGLISH -> "यह action नहीं हो पाया। Please फिर से try कीजिए।"
            LanguageMix.KANNADA_ENGLISH -> "ಈ action ಮಾಡಕ್ಕೆ ಆಗಲಿಲ್ಲ. ಮತ್ತೆ try ಮಾಡಿ."
        }

        fun localActionFailed(
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            localActionFailed(mix)
        } else {
            AssistantReplyStrings.forLanguage(assistantLanguage).localActionFailed
        }

        fun newsOffline(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Live news needs an internet connection. Please reconnect and try again."
            LanguageMix.HINGLISH -> "Live news के लिए internet connection चाहिए। Connect करके फिर try कीजिए।"
            LanguageMix.KANNADA_ENGLISH -> "Live news ಗೆ internet connection ಬೇಕು. Connect ಮಾಡಿ ಮತ್ತೆ try ಮಾಡಿ."
        }

        fun newsOffline(
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            newsOffline(mix)
        } else {
            AssistantReplyStrings.forLanguage(assistantLanguage).newsOffline
        }

        fun newsUnavailable(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I couldn't retrieve news right now. Please try again later."
            LanguageMix.HINGLISH -> "अभी news नहीं मिल पाई। थोड़ी देर बाद फिर try कीजिए।"
            LanguageMix.KANNADA_ENGLISH -> "ಈಗ news ಸಿಗಲಿಲ್ಲ. ಸ್ವಲ್ಪ ಹೊತ್ತು ಆದ್ಮೇಲೆ ಮತ್ತೆ try ಮಾಡಿ."
        }

        fun newsUnavailable(
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String = if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
            newsUnavailable(mix)
        } else {
            AssistantReplyStrings.forLanguage(assistantLanguage).newsUnavailable
        }

        fun newsSummary(query: String, items: List<NewsItem>, mix: LanguageMix): String {
            val headlines = items.take(3).joinToString(". ") { item ->
                val summary = item.summary.take(160)
                if (summary.isBlank() || summary.startsWith(item.title, ignoreCase = true)) item.title
                else "${item.title}. $summary"
            }
            return when (mix) {
                LanguageMix.ENGLISH -> "Here are the latest headlines for $query. $headlines"
                LanguageMix.HINGLISH -> "$query की latest headlines यह हैं। $headlines"
                LanguageMix.KANNADA_ENGLISH -> "$query ಬಗ್ಗೆ latest headlines ಇಲ್ಲಿವೆ. $headlines"
            }
        }

        fun newsSummary(
            query: String,
            items: List<NewsItem>,
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String {
            if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) return newsSummary(query, items, mix)
            val headlines = items.take(3).joinToString(". ") { item ->
                val summary = item.summary.take(160)
                if (summary.isBlank() || summary.startsWith(item.title, ignoreCase = true)) item.title
                else "${item.title}. $summary"
            }
            return renderReplyTemplate(
                AssistantReplyStrings.forLanguage(assistantLanguage).newsSummary,
                "query" to query,
                "headlines" to headlines
            )
        }

        fun newsHeader(
            query: String,
            mix: LanguageMix,
            assistantLanguage: AssistantLanguage,
            mirrorMixedLanguage: Boolean
        ): String {
            if (mirrorMixedLanguage && mix != LanguageMix.ENGLISH) {
                return when (mix) {
                    LanguageMix.ENGLISH -> "Latest headlines for $query:"
                    LanguageMix.HINGLISH -> "$query की latest headlines:"
                    LanguageMix.KANNADA_ENGLISH -> "$query ಬಗ್ಗೆ latest headlines:"
                }
            }
            return renderReplyTemplate(
                AssistantReplyStrings.forLanguage(assistantLanguage).newsSummary.substringBefore("{headlines}"),
                "query" to query
            ).trim()
        }

        fun clarifyReminderTime(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "What time should I set the reminder for?"
            LanguageMix.HINGLISH -> "किस time के लिए reminder set करना है?"
            LanguageMix.KANNADA_ENGLISH -> "ಯಾವ time ಗೆ reminder set ಮಾಡಬೇಕು?"
        }

        fun clarifyReminderTitle(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "What would you like me to remind you about?"
            LanguageMix.HINGLISH -> "किस बात का reminder set करना है?"
            LanguageMix.KANNADA_ENGLISH -> "ಏನು reminder ಮಾಡಬೇಕು?"
        }

        fun clarifyNoteContent(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "What would you like me to write in your note?"
            LanguageMix.HINGLISH -> "Note में क्या लिखना है?"
            LanguageMix.KANNADA_ENGLISH -> "Note ಅಲ್ಲಿ ಏನು save ಮಾಡಬೇಕು?"
        }

        fun clarifyAppName(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "Which app would you like me to open?"
            LanguageMix.HINGLISH -> "कौनसा app खोलना है?"
            LanguageMix.KANNADA_ENGLISH -> "ಯಾವ app open ಮಾಡಬೇಕು?"
        }

        fun unknownFallback(mix: LanguageMix): String = when (mix) {
            LanguageMix.ENGLISH -> "I can help with reminders, notes, opening apps, or news. Please try again."
            LanguageMix.HINGLISH -> "Main reminders, notes, apps kholne ya news mein madad kar sakta hoon. Phir se boliye."
            LanguageMix.KANNADA_ENGLISH -> "Naanu reminders, notes, apps open maadoke athva news ge help maaduttini. Matte heli."
        }
    }
}
