package org.loka.lite.engine

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Deterministic parser for date, time, day-of-week, and relative date/time offset questions
 * (for example: "time", "2 days from now", "3 weeks ago", "in 4 hours", "tomorrow's date").
 */
object DateTimeQuestionParser {

    private val timeFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val dateFormat = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.ENGLISH)

    private val offsetRegex = Regex(
        """(?i)(?:in\s+)?(\d+)\s+(minutes?|mins?|hours?|hrs?|days?|weeks?|months?|years?)\s*(from\s+now|from\s+today|later|after|hence|ago|before|back)?"""
    )
    private val offsetQuestionRegex = Regex(
        """(?i)^\s*(?:(?:what(?:'s|\s+is)\s+)?(?:the\s+)?(?:time|date|day)\s+(?:(?:is\s+it|will\s+it\s+be)\s+)?|what\s+(?:time|date|day)\s+(?:is\s+it|will\s+it\s+be)\s+)?(?:in\s+)?\d+\s+(?:minutes?|mins?|hours?|hrs?|days?|weeks?|months?|years?)\s*(?:from\s+now|from\s+today|later|after|hence|ago|before|back)?\s*[.!?]*$"""
    )
    private val simpleTimeQueryRegex = Regex(
        """(?i)^(?:(?:what(?:'s|\s+is)\s+(?:the\s+)?)?(?:current\s+)?time(?:\s+(?:right\s+now|now))?|what\s+time\s+is\s+it(?:\s+now)?|tell\s+me\s+(?:the\s+)?time|kitne\s+baje(?:\s+hain)?|time\s+eshtu)\??$"""
    )
    private val simpleDateQueryRegex = Regex(
        """(?i)^(?:(?:what(?:'s|\s+is)\s+(?:the\s+)?)?(?:today(?:'s)?\s+date|(?:current\s+)?date(?:\s+today)?)|the\s+date(?:\s+today)?|what\s+date\s+is\s+it|aaj\s+(?:kya\s+)?(?:tarikh|tareekh|date)\s*(?:hai)?|ivattu\s+(?:yaava\s+)?date)\??$"""
    )
    private val simpleDayQueryRegex = Regex(
        """(?i)^(?:what\s+day\s+(?:is\s+it|is\s+today|of\s+the\s+week\s+is\s+it)(?:\s+today)?|today(?:'s)?\s+day|aaj\s+(?:kya|kaun\s*sa)\s+(?:din|vaar)\s*(?:hai)?|ivattu\s+(?:yaava\s+)?dina)\??$"""
    )
    private val namedRelativeDayRegex = Regex(
        """(?i)\b(day\s+after\s+tomorrow|day\s+before\s+yesterday|tomorrow|yesterday|parso|kal|naale|ninne)\b"""
    )
    private val dateOrTimeContextRegex = Regex(
        """(?i)\b(date|day|time|baje|tarikh|tareekh|dina|calendar|week|month|year|from\s+now|from\s+today|ago)\b"""
    )

    fun parse(text: String, nowMillis: Long, zoneId: ZoneId, mix: LanguageMix): LokaIntent.DirectAnswer? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val now = Instant.ofEpochMilli(nowMillis).atZone(zoneId)

        if (simpleTimeQueryRegex.matches(trimmed)) {
            val formatted = now.format(timeFormat)
            return LokaIntent.DirectAnswer(formatCurrentTime(formatted, mix))
        }
        if (simpleDateQueryRegex.matches(trimmed)) {
            val formatted = now.format(dateFormat)
            return LokaIntent.DirectAnswer(formatDateReply("Today is $formatted.", formatted, mix))
        }
        if (simpleDayQueryRegex.matches(trimmed)) {
            val dayName = now.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            val formatted = now.format(dateFormat)
            return LokaIntent.DirectAnswer(formatDateReply("Today is $dayName ($formatted).", formatted, mix))
        }

        val offsetMatch = if (offsetQuestionRegex.matches(trimmed)) offsetRegex.find(trimmed) else null
        if (offsetMatch != null) {
            val amount = offsetMatch.groupValues[1].toLongOrNull() ?: return null
            val unit = offsetMatch.groupValues[2].lowercase(Locale.ROOT)
            val dir = offsetMatch.groupValues[3].lowercase(Locale.ROOT)
            val isPast = dir in setOf("ago", "before", "back")
            val isFutureCue = dir in setOf("from now", "from today", "later", "after", "hence") ||
                offsetMatch.value.startsWith("in ", ignoreCase = true)
            if (!isPast && !isFutureCue) return null

            val signed = if (isPast) -amount else amount
            val target: ZonedDateTime = when {
                unit.startsWith("min") -> now.plusMinutes(signed)
                unit.startsWith("h") -> now.plusHours(signed)
                unit.startsWith("day") -> now.plusDays(signed)
                unit.startsWith("week") -> now.plusWeeks(signed)
                unit.startsWith("month") -> now.plusMonths(signed)
                unit.startsWith("year") -> now.plusYears(signed)
                else -> return null
            }
            val isTimeUnit = unit.startsWith("min") || unit.startsWith("h")
            val reply = if (isTimeUnit) {
                "${target.format(timeFormat)} on ${target.format(dateFormat)}."
            } else {
                "${target.format(dateFormat)}."
            }
            return LokaIntent.DirectAnswer(reply)
        }

        val relativeDayMatch = namedRelativeDayRegex.find(trimmed)
        if (dateOrTimeContextRegex.containsMatchIn(trimmed) && relativeDayMatch != null) {
            val token = relativeDayMatch.groupValues[1].lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
            val deltaDays = when (token) {
                "day after tomorrow", "parso" -> 2L
                "day before yesterday" -> -2L
                "tomorrow", "naale" -> 1L
                "yesterday", "ninne" -> -1L
                "kal" -> if (trimmed.contains("tha", ignoreCase = true) || trimmed.contains("yesterday", ignoreCase = true)) -1L else 1L
                else -> 0L
            }
            val target = now.plusDays(deltaDays)
            val formatted = target.format(dateFormat)
            return LokaIntent.DirectAnswer(formatRelativeDate(formatted, mix))
        }
        return null
    }

    private fun formatCurrentTime(timeStr: String, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "It is $timeStr."
        LanguageMix.HINGLISH -> "अभी $timeStr हो रहे हैं।"
        LanguageMix.KANNADA_ENGLISH -> "ಈಗ ಸಮಯ $timeStr."
    }

    private fun formatDateReply(englishReply: String, dateStr: String, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> englishReply
        LanguageMix.HINGLISH -> "आज $dateStr है।"
        LanguageMix.KANNADA_ENGLISH -> "ಇವತ್ತು $dateStr."
    }

    private fun formatRelativeDate(dateStr: String, mix: LanguageMix): String = when (mix) {
        LanguageMix.ENGLISH -> "$dateStr."
        LanguageMix.HINGLISH -> "तारीख $dateStr है।"
        LanguageMix.KANNADA_ENGLISH -> "ದಿನಾಂಕ $dateStr."
    }
}
