package org.loka.lite.engine

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

data class ParsedTimeResult(
    val triggerAtMillis: Long,
    val remainingText: String
)

/**
 * Extracts English, Hinglish, and Kannada-English relative dates and clock times
 * into epoch milliseconds and returns the utterance with time expressions stripped.
 */
object RelativeTimeParser {

    private enum class DayPeriod { MORNING, AFTERNOON, EVENING, NIGHT }

    private val durationRegex = Regex(
        """(?i)(?:\bin\s+)?(\d{1,3})\s*(minutes?|mins?|min|nimisha|hours?|hrs?|hr)\b(?:\s*(?:mein|baad|dalli|aamele|later|from\s+now))?""" +
            """|(?i)(\d{1,3})\s*(ghante|gante)\s+(?:mein|baad|aamele|later)\b"""
    )

    private val dayAfterTomorrowRegex = Regex("""(?i)\b(day\s+after\s+tomorrow|parso|naadiddu|nadiddu)\b|(?<!\p{L})(?:परसों|ನಾಡಿದ್ದು)(?!\p{L})""")
    private val tomorrowRegex = Regex("""(?i)\b(tomorrow|tmrw|kal|naale|nale)\b|(?<!\p{L})(?:कल|ನಾಳೆ)(?!\p{L})""")
    private val todayRegex = Regex("""(?i)\b(today|tonight|aaj|ivattu|ivathu|ivattina)\b|(?<!\p{L})(?:आज|ಇವತ್ತು|ಇವತ್ತಿನ)(?!\p{L})""")

    private val morningRegex = Regex("""(?i)\b(morning|subah|subha|savere|beligge|belagge)\b|(?<!\p{L})(?:सुबह|सवेरे|ಬೆಳಿಗ್ಗೆ|ಬೆಳಗ್ಗೆ)(?!\p{L})""")
    private val afternoonRegex = Regex("""(?i)\b(afternoon|dopahar|madhyana)\b|(?<!\p{L})(?:दोपहर|ಮಧ್ಯಾಹ್ನ)(?!\p{L})""")
    private val eveningRegex = Regex("""(?i)\b(evening|shaam|sham|sanje)\b|(?<!\p{L})(?:शाम|ಸಂಜೆ)(?!\p{L})""")
    private val nightRegex = Regex("""(?i)\b(night|tonight|raat|raatri|ratri)\b|(?<!\p{L})(?:रात|ರಾತ್ರಿ)(?!\p{L})""")

    private val amPmTimeRegex = Regex("""(?i)\b(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)\b""")
    private val localUnitTimeRegex = Regex("""(?i)\b(\d{1,2})(?::(\d{2}))?\s*(?:baje|gantege|ghantege|gante|o'clock|oclock)\b|(?<!\p{N})(\d{1,2})(?::(\d{2}))?\s*(?:बजे|ಗಂಟೆಗೆ|ಗಂಟೆ)(?!\p{L})""")
    private val kannadaGeTimeRegex = Regex("""(?i)\b(\d{1,2})(?::(\d{2}))?\s*ge\b|(?<!\p{N})(\d{1,2})(?::(\d{2}))?\s*ಗೆ(?!\p{L})""")
    private val atTimeRegex = Regex("""(?i)(?:\bat\b|@)\s*(\d{1,2})(?::(\d{2}))?\b""")
    private val periodWithHourRegex = Regex(
        """(?i)\b(?:morning|subah|subha|savere|beligge|belagge|afternoon|dopahar|madhyana|evening|shaam|sham|sanje|night|raat|raatri|ratri)\s+(?:at\s+)?(\d{1,2})(?::(\d{2}))?\b"""
    )
    private val hourWithPeriodRegex = Regex(
        """(?i)\b(\d{1,2})(?::(\d{2}))?\s+(?:morning|subah|subha|savere|beligge|belagge|afternoon|dopahar|madhyana|evening|shaam|sham|sanje|night|raat|raatri|ratri)\b"""
    )

    private val wordNumbers = mapOf(
        "one" to 1, "ek" to 1, "ondu" to 1,
        "two" to 2, "do" to 2, "eradu" to 2,
        "three" to 3, "teen" to 3, "mooru" to 3,
        "four" to 4, "chaar" to 4, "char" to 4, "naalku" to 4,
        "five" to 5, "paanch" to 5, "panch" to 5, "aidu" to 5,
        "six" to 6, "chhe" to 6, "che" to 6, "aaru" to 6,
        "seven" to 7, "saat" to 7, "elu" to 7,
        "eight" to 8, "aath" to 8, "entu" to 8,
        "nine" to 9, "nau" to 9, "ombattu" to 9,
        "ten" to 10, "das" to 10, "hattu" to 10,
        "eleven" to 11, "gyarah" to 11, "hannondu" to 11,
        "twelve" to 12, "barah" to 12, "hanneradu" to 12
    )

    private val wordTimeRegex = Regex(
        """(?i)\b(${wordNumbers.keys.joinToString("|")})\s*(?:baje|gantege|ghantege|o'clock|oclock|ge)\b"""
    )
    private val minuteWordValues = mapOf(
        "zero" to 0, "oh" to 0, "o" to 0,
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14,
        "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18,
        "nineteen" to 19, "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50
    )
    private val minuteUnitWords = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9
    )
    private val spokenMinutePattern =
        """(?:(?:oh|zero)\s+(?:one|two|three|four|five|six|seven|eight|nine)|zero|oh|o|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty(?:[- ](?:one|two|three|four|five|six|seven|eight|nine))?|thirty(?:[- ](?:one|two|three|four|five|six|seven|eight|nine))?|forty(?:[- ](?:one|two|three|four|five|six|seven|eight|nine))?|fifty(?:[- ](?:one|two|three|four|five|six|seven|eight|nine))?)"""
    private val spokenClockRegex = Regex(
        """(?i)(?:\bat\s+)?\b(${wordNumbers.keys.joinToString("|")})\s+($spokenMinutePattern)\s*(a\.?\s*m\.?|p\.?\s*m\.?)?\b"""
    )
    private val spokenClockContextRegex =
        Regex("""(?i)\b(?:at|by|for|remind(?:er)?|alarm|remember)\b""")

    fun parse(text: String, nowMillis: Long, zoneId: ZoneId): ParsedTimeResult? {
        val nowInstant = Instant.ofEpochMilli(nowMillis)
        val nowZoned = nowInstant.atZone(zoneId)

        // 1. Relative offset durations ("in 30 minutes", "2 hours later", "15 nimisha dalli")
        durationRegex.find(text)?.let { match ->
            val amount = (match.groupValues[1].ifEmpty { match.groupValues[3] }).toLongOrNull()
            val unit = (match.groupValues[2].ifEmpty { match.groupValues[4] }).lowercase()
            if (amount != null && amount > 0) {
                val target = if (unit.startsWith("h") || unit.contains("gante") || unit.contains("ghante")) {
                    nowZoned.plusHours(amount)
                } else {
                    nowZoned.plusMinutes(amount)
                }
                val cleaned = removeSpan(text, match.range)
                return ParsedTimeResult(target.toInstant().toEpochMilli(), cleaned)
            }
        }

        var working = text
        var dayOffset: Long? = null

        dayAfterTomorrowRegex.find(working)?.let {
            dayOffset = 2L
            working = removeSpan(working, it.range)
        }
        if (dayOffset == null) {
            tomorrowRegex.find(working)?.let {
                dayOffset = 1L
                working = removeSpan(working, it.range)
            }
        }
        if (dayOffset == null) {
            todayRegex.find(working)?.let {
                dayOffset = 0L
                // Keep "tonight" period awareness before removing the token if needed.
                if (it.value.equals("tonight", ignoreCase = true)) {
                    working = working.replaceRange(it.range, "night")
                } else {
                    working = removeSpan(working, it.range)
                }
            }
        }

        val period = detectPeriod(working)

        var rawHour: Int? = null
        var minute = 0
        var explicitMeridiem: String? = null

        val spokenClockMatch = spokenClockRegex.find(working)
        if (spokenClockMatch != null &&
            (spokenClockMatch.groupValues[3].isNotEmpty() ||
                period != null ||
                spokenClockContextRegex.containsMatchIn(text))
        ) {
            rawHour = wordNumbers[spokenClockMatch.groupValues[1].lowercase(Locale.ROOT)] ?: return null
            minute = parseMinuteWords(spokenClockMatch.groupValues[2]) ?: return null
            explicitMeridiem = spokenClockMatch.groupValues[3]
                .takeIf { it.isNotEmpty() }
                ?.let {
                    if (it.trimStart().startsWith("a", ignoreCase = true)) "AM" else "PM"
                }
            working = removeSpan(working, spokenClockMatch.range)
        }

        val amPmMatch = amPmTimeRegex.find(working)
        if (rawHour == null && amPmMatch != null) {
            rawHour = amPmMatch.groupValues[1].toIntOrNull()
            minute = amPmMatch.groupValues[2].toIntOrNull() ?: 0
            explicitMeridiem = if (amPmMatch.groupValues[3].lowercase().startsWith("a")) "AM" else "PM"
            working = removeSpan(working, amPmMatch.range)
        }

        if (rawHour == null) {
            val localMatch = localUnitTimeRegex.find(working)
                ?: kannadaGeTimeRegex.find(working)
            if (localMatch != null) {
                rawHour = (localMatch.groupValues[1].ifEmpty { localMatch.groupValues[3] }).toIntOrNull()
                minute = (localMatch.groupValues[2].ifEmpty { localMatch.groupValues[4] }).toIntOrNull() ?: 0
                working = removeSpan(working, localMatch.range)
            }
        }

        if (rawHour == null) {
            val wordMatch = wordTimeRegex.find(working)
            if (wordMatch != null) {
                rawHour = wordNumbers[wordMatch.groupValues[1].lowercase()]
                working = removeSpan(working, wordMatch.range)
            }
        }

        if (rawHour == null) {
            val atMatch = atTimeRegex.find(working)
            if (atMatch != null) {
                rawHour = atMatch.groupValues[1].toIntOrNull()
                minute = atMatch.groupValues[2].toIntOrNull() ?: 0
                working = removeSpan(working, atMatch.range)
            }
        }

        if (rawHour == null) {
            val periodHourMatch = periodWithHourRegex.find(working) ?: hourWithPeriodRegex.find(working)
            if (periodHourMatch != null) {
                rawHour = periodHourMatch.groupValues[1].toIntOrNull()
                minute = periodHourMatch.groupValues[2].toIntOrNull() ?: 0
                working = removeSpan(working, periodHourMatch.range)
            }
        }

        // Strip period words after extracting hour so "morning 7" / "subah 10" was caught first.
        working = stripPeriods(working)

        if (rawHour == null && period == null) {
            return null
        }

        if (rawHour != null && (rawHour !in 0..23 || minute !in 0..59)) {
            return null
        }

        val resolvedHour = when {
            rawHour == null -> when (period) {
                DayPeriod.MORNING -> 9
                DayPeriod.AFTERNOON -> 14
                DayPeriod.EVENING -> 18
                DayPeriod.NIGHT -> 21
                null -> return null
            }
            explicitMeridiem == "AM" -> if (rawHour == 12) 0 else rawHour
            explicitMeridiem == "PM" -> if (rawHour in 1..11) rawHour + 12 else rawHour
            period == DayPeriod.MORNING -> if (rawHour == 12) 0 else rawHour
            period == DayPeriod.AFTERNOON || period == DayPeriod.EVENING || period == DayPeriod.NIGHT -> {
                if (rawHour in 1..11) rawHour + 12 else rawHour
            }
            rawHour in 1..6 -> rawHour + 12
            else -> rawHour
        }

        val effectiveDayOffset = dayOffset ?: 0L
        var target = nowZoned.toLocalDate()
            .plusDays(effectiveDayOffset)
            .atTime(resolvedHour, minute)
            .atZone(zoneId)

        if (dayOffset == null && !target.toInstant().isAfter(nowInstant)) {
            target = if (explicitMeridiem == null && period == null && resolvedHour < 12 &&
                target.plusHours(12).toInstant().isAfter(nowInstant)
            ) {
                target.plusHours(12)
            } else {
                target.plusDays(1)
            }
        }

        return ParsedTimeResult(
            triggerAtMillis = target.toInstant().toEpochMilli(),
            remainingText = normalizeSpaces(working)
        )
    }

    private fun detectPeriod(text: String): DayPeriod? = when {
        morningRegex.containsMatchIn(text) -> DayPeriod.MORNING
        afternoonRegex.containsMatchIn(text) -> DayPeriod.AFTERNOON
        eveningRegex.containsMatchIn(text) -> DayPeriod.EVENING
        nightRegex.containsMatchIn(text) -> DayPeriod.NIGHT
        else -> null
    }

    private fun parseMinuteWords(words: String): Int? {
        val parts = words.lowercase(Locale.ROOT).replace('-', ' ').split(Regex("""\s+"""))
        if (parts.size == 1) return minuteWordValues[parts.single()]
        if (parts.size == 2) {
            if (parts.first() == "oh" || parts.first() == "zero") {
                return minuteUnitWords[parts.last()]
            }
            val tens = minuteWordValues[parts.first()] ?: return null
            val unit = minuteUnitWords[parts.last()] ?: return null
            return (tens + unit).takeIf { tens >= 20 }
        }
        return null
    }

    private fun stripPeriods(text: String): String = text
        .replace(morningRegex, " ")
        .replace(afternoonRegex, " ")
        .replace(eveningRegex, " ")
        .replace(nightRegex, " ")
        .let(::normalizeSpaces)

    private fun removeSpan(text: String, range: IntRange): String =
        normalizeSpaces(text.replaceRange(range, " "))

    private fun normalizeSpaces(text: String): String =
        text.replace(Regex("""\s+"""), " ").trim()
}
