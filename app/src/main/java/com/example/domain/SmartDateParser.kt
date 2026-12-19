package com.example.domain

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Finds a date or time written in plain English, such as "call mom tomorrow 6pm",
 * "dentist on friday at 3:30", "renew passport dec 24" or "in 20 minutes", so the editor can
 * offer to set a reminder. Uses [Calendar] rather than java.time because minSdk is 24.
 */
object SmartDateParser {

    data class Match(
        val triggerAtMillis: Long,
        /** The words that produced the date, as written, e.g. "tomorrow 6pm". */
        val phrase: String,
        val range: IntRange,
    )

    private const val DEFAULT_HOUR = 9

    private val WEEKDAYS = mapOf(
        "sunday" to Calendar.SUNDAY, "sun" to Calendar.SUNDAY,
        "monday" to Calendar.MONDAY, "mon" to Calendar.MONDAY,
        "tuesday" to Calendar.TUESDAY, "tue" to Calendar.TUESDAY, "tues" to Calendar.TUESDAY,
        "wednesday" to Calendar.WEDNESDAY, "wed" to Calendar.WEDNESDAY,
        "thursday" to Calendar.THURSDAY, "thu" to Calendar.THURSDAY, "thur" to Calendar.THURSDAY, "thurs" to Calendar.THURSDAY,
        "friday" to Calendar.FRIDAY, "fri" to Calendar.FRIDAY,
        "saturday" to Calendar.SATURDAY, "sat" to Calendar.SATURDAY,
    )

    private val MONTHS = mapOf(
        "january" to 0, "jan" to 0, "february" to 1, "feb" to 1, "march" to 2, "mar" to 2,
        "april" to 3, "apr" to 3, "may" to 4, "june" to 5, "jun" to 5, "july" to 6, "jul" to 6,
        "august" to 7, "aug" to 7, "september" to 8, "sep" to 8, "sept" to 8,
        "october" to 9, "oct" to 9, "november" to 10, "nov" to 10, "december" to 11, "dec" to 11,
    )

    private val weekdayAlt = WEEKDAYS.keys.sortedByDescending { it.length }.joinToString("|")
    private val monthAlt = MONTHS.keys.sortedByDescending { it.length }.joinToString("|")

    private val opts = setOf(RegexOption.IGNORE_CASE)

    private val relativeRegex = Regex(
        """\bin\s+(an?|\d{1,3})\s+(min|mins|minute|minutes|hr|hrs|hour|hours|day|days|week|weeks)\b""",
        opts,
    )
    private val dayWordRegex = Regex(
        """\b(day after tomorrow|today|tonight|tomorrow|tmrw|tmr|next week|this weekend|""" +
            """(?:(?:on|next|this)\s+)?(?:$weekdayAlt))\b""",
        opts,
    )
    private val monthDayRegex = Regex(
        """\b(?:on\s+)?(?:($monthAlt)\.?\s+(\d{1,2})(?:st|nd|rd|th)?|(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?($monthAlt))\b""",
        opts,
    )
    private val timeRegex = Regex(
        """\b(?:at\s+)?(?:(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)|(\d{1,2}):(\d{2})|(noon|midday|midnight))(?![\w:])""",
        opts,
    )
    private val atHourRegex = Regex("""\bat\s+(\d{1,2})\b(?![:\d])""", opts)
    private val partOfDayRegex = Regex("""\b(?:in the\s+|this\s+)?(morning|afternoon|evening)\b""", opts)

    private data class Span(val range: IntRange)
    private data class DayHit(val range: IntRange, val apply: (Calendar) -> Unit, val impliedHour: Int?)
    private data class TimeHit(val range: IntRange, val hour: Int, val minute: Int)

    /**
     * Returns the first date in [text] that lies in the future, relative to [nowMillis], or null.
     */
    fun parse(
        text: String,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Match? {
        if (text.isBlank()) return null
        val now = Calendar.getInstance(timeZone, Locale.US).apply { timeInMillis = nowMillis }

        // "in 20 minutes" style phrases stand on their own.
        relativeRegex.find(text)?.let { m ->
            val amount = m.groupValues[1].lowercase().let { if (it == "a" || it == "an") 1 else it.toInt() }
            if (amount > 0) {
                val cal = (now.clone() as Calendar)
                val unit = m.groupValues[2].lowercase()
                when {
                    unit.startsWith("min") -> cal.add(Calendar.MINUTE, amount)
                    unit.startsWith("h") -> cal.add(Calendar.HOUR_OF_DAY, amount)
                    unit.startsWith("day") -> {
                        cal.add(Calendar.DAY_OF_YEAR, amount)
                        setTime(cal, DEFAULT_HOUR, 0)
                    }
                    else -> {
                        cal.add(Calendar.WEEK_OF_YEAR, amount)
                        setTime(cal, DEFAULT_HOUR, 0)
                    }
                }
                return Match(cal.timeInMillis, m.value, m.range)
            }
        }

        val dayHits = findDayHits(text, now)
        val timeHits = findTimeHits(text)

        val day = dayHits.minByOrNull { it.range.first }
        val time = when {
            day != null -> timeHits.minByOrNull { distance(it.range, day.range) }
                ?.takeIf { distance(it.range, day.range) <= 24 }
            else -> timeHits.minByOrNull { it.range.first }
        }
        if (day == null && time == null) return null

        val cal = (now.clone() as Calendar)
        day?.apply?.invoke(cal)
        val hour = time?.hour ?: day?.impliedHour ?: DEFAULT_HOUR
        val minute = time?.minute ?: 0
        setTime(cal, hour, minute)

        if (day == null && cal.timeInMillis <= nowMillis) {
            // A bare time that already passed today means the same time tomorrow.
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        if (cal.timeInMillis <= nowMillis) return null

        val start = minOf(day?.range?.first ?: Int.MAX_VALUE, time?.range?.first ?: Int.MAX_VALUE)
        val end = maxOf(day?.range?.last ?: -1, time?.range?.last ?: -1)
        return Match(cal.timeInMillis, text.substring(start, end + 1), start..end)
    }

    private fun distance(a: IntRange, b: IntRange): Int = when {
        a.first > b.last -> a.first - b.last
        b.first > a.last -> b.first - a.last
        else -> 0
    }

    private fun setTime(cal: Calendar, hour: Int, minute: Int) {
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
    }

    private fun findDayHits(text: String, now: Calendar): List<DayHit> {
        val hits = mutableListOf<DayHit>()
        dayWordRegex.findAll(text).forEach { m ->
            val word = m.value.lowercase().replace(Regex("\\s+"), " ")
            val hit: DayHit = when (word) {
                "today" -> DayHit(m.range, {}, null)
                "tonight" -> DayHit(m.range, {}, 20)
                "tomorrow", "tmrw", "tmr" -> DayHit(m.range, { it.add(Calendar.DAY_OF_YEAR, 1) }, null)
                "day after tomorrow" -> DayHit(m.range, { it.add(Calendar.DAY_OF_YEAR, 2) }, null)
                "next week" -> DayHit(m.range, { moveToWeekday(it, Calendar.MONDAY, forceNextWeek = true) }, null)
                "this weekend" -> DayHit(m.range, { moveToWeekday(it, Calendar.SATURDAY, forceNextWeek = false) }, 10)
                else -> {
                    val parts = word.split(' ')
                    val modifier = if (parts.size > 1) parts[0] else ""
                    val weekday = WEEKDAYS[parts.last()] ?: return@forEach
                    // Short forms like "sat", "mon" or "wed" are common words; require "on/next/this".
                    if (parts.last().length <= 4 && modifier.isEmpty() && parts.last() !in setOf("tues", "thur")) {
                        return@forEach
                    }
                    DayHit(m.range, { moveToWeekday(it, weekday, forceNextWeek = modifier == "next") }, null)
                }
            }
            hits.add(hit)
        }
        monthDayRegex.findAll(text).forEach { m ->
            val monthWord = (m.groups[1]?.value ?: m.groups[4]?.value)?.lowercase() ?: return@forEach
            val dayNum = (m.groups[2]?.value ?: m.groups[3]?.value)?.toIntOrNull() ?: return@forEach
            val month = MONTHS[monthWord] ?: return@forEach
            if (dayNum !in 1..31) return@forEach
            // "may" is also a verb; only accept it as a month when it is next to a number.
            hits.add(
                DayHit(m.range, { cal ->
                    val nowCopy = cal.clone() as Calendar
                    cal.set(Calendar.MONTH, month)
                    cal.set(Calendar.DAY_OF_MONTH, minOf(dayNum, cal.getActualMaximum(Calendar.DAY_OF_MONTH)))
                    setTime(cal, 23, 59)
                    if (cal.before(nowCopy)) cal.add(Calendar.YEAR, 1)
                }, null)
            )
        }
        return hits
    }

    /**
     * Moves [cal] to [weekday]. Plain "friday" is the next Friday after today. "next friday" is
     * the Friday of next calendar week (weeks start on Monday), and "next week" is next Monday.
     */
    private fun moveToWeekday(cal: Calendar, weekday: Int, forceNextWeek: Boolean) {
        val today = cal.get(Calendar.DAY_OF_WEEK)
        val delta = if (forceNextWeek) {
            val toNextMonday = ((Calendar.MONDAY - today + 7) % 7).let { if (it == 0) 7 else it }
            toNextMonday + (weekday - Calendar.MONDAY + 7) % 7
        } else {
            ((weekday - today + 7) % 7).let { if (it == 0) 7 else it }
        }
        cal.add(Calendar.DAY_OF_YEAR, delta)
    }

    private fun findTimeHits(text: String): List<TimeHit> {
        val hits = mutableListOf<TimeHit>()
        timeRegex.findAll(text).forEach { m ->
            val named = m.groups[6]?.value?.lowercase()
            when {
                named != null -> hits.add(TimeHit(m.range, if (named == "midnight") 0 else 12, 0))
                m.groups[3] != null -> {
                    val h = m.groups[1]!!.value.toInt()
                    val min = m.groups[2]?.value?.toInt() ?: 0
                    if (h !in 1..12 || min !in 0..59) return@forEach
                    val pm = m.groups[3]!!.value.lowercase().startsWith("p")
                    val hour24 = when {
                        pm && h != 12 -> h + 12
                        !pm && h == 12 -> 0
                        else -> h
                    }
                    hits.add(TimeHit(m.range, hour24, min))
                }
                else -> {
                    val h = m.groups[4]!!.value.toInt()
                    val min = m.groups[5]!!.value.toInt()
                    if (h !in 0..23 || min !in 0..59) return@forEach
                    // "at 6:30" with no am/pm: early hours almost always mean the evening.
                    val hour = if (m.value.lowercase().startsWith("at") && h in 1..7) h + 12 else h
                    hits.add(TimeHit(m.range, hour, min))
                }
            }
        }
        atHourRegex.findAll(text).forEach { m ->
            if (hits.any { it.range.first == m.range.first }) return@forEach
            val h = m.groupValues[1].toInt()
            if (h !in 1..12) return@forEach
            val hour = if (h in 1..7) h + 12 else h
            hits.add(TimeHit(m.range, hour, 0))
        }
        partOfDayRegex.findAll(text).forEach { m ->
            val hour = when (m.groupValues[1].lowercase()) {
                "morning" -> 9
                "afternoon" -> 14
                else -> 18
            }
            hits.add(TimeHit(m.range, hour, 0))
        }
        return hits
    }
}
