package com.example.domain

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Schedule for a recurring note: a note (usually a checklist such as packing or chores) whose
 * ticks are cleared automatically at the start of each period, at local midnight.
 *
 * Stored on the note as a compact string, see [encode] and [parse]:
 * - `DAILY`
 * - `WEEKLY:<day>` where day is a [Calendar] day-of-week constant (1 = Sunday … 7 = Saturday)
 * - `MONTHLY:<day>` where day is a day of the month (1-31, clamped to the month's length)
 */
sealed class Recurrence {
    data object Daily : Recurrence()
    data class Weekly(val dayOfWeek: Int) : Recurrence() {
        init { require(dayOfWeek in Calendar.SUNDAY..Calendar.SATURDAY) }
    }
    data class Monthly(val dayOfMonth: Int) : Recurrence() {
        init { require(dayOfMonth in 1..31) }
    }

    fun encode(): String = when (this) {
        Daily -> "DAILY"
        is Weekly -> "WEEKLY:$dayOfWeek"
        is Monthly -> "MONTHLY:$dayOfMonth"
    }

    fun describe(locale: Locale = Locale.getDefault()): String = when (this) {
        Daily -> "Resets every day"
        is Weekly -> "Resets every ${dayName(dayOfWeek, locale)}"
        is Monthly -> "Resets monthly on day $dayOfMonth"
    }

    /** Short label for badges on note cards. */
    fun shortLabel(locale: Locale = Locale.getDefault()): String = when (this) {
        Daily -> "Daily"
        is Weekly -> "Weekly · ${dayName(dayOfWeek, locale).take(3)}"
        is Monthly -> "Monthly · $dayOfMonth"
    }

    /**
     * The first reset moment strictly after [afterMillis]: local midnight at the start of the
     * next matching day.
     */
    fun nextResetAfter(afterMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): Long {
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = afterMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        // Start from tomorrow's midnight; today's midnight is never strictly after a moment today.
        cal.add(Calendar.DAY_OF_MONTH, 1)
        when (this) {
            Daily -> Unit
            is Weekly -> while (cal.get(Calendar.DAY_OF_WEEK) != dayOfWeek) cal.add(Calendar.DAY_OF_MONTH, 1)
            is Monthly -> while (cal.get(Calendar.DAY_OF_MONTH) != clampedDay(cal)) cal.add(Calendar.DAY_OF_MONTH, 1)
        }
        return cal.timeInMillis
    }

    private fun Monthly.clampedDay(cal: Calendar): Int =
        minOf(dayOfMonth, cal.getActualMaximum(Calendar.DAY_OF_MONTH))

    companion object {
        fun parse(raw: String?): Recurrence? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.trim().split(":")
            return runCatching {
                when (parts[0].uppercase(Locale.ROOT)) {
                    "DAILY" -> Daily
                    "WEEKLY" -> Weekly(parts[1].toInt())
                    "MONTHLY" -> Monthly(parts[1].toInt())
                    else -> null
                }
            }.getOrNull()
        }

        fun dayName(dayOfWeek: Int, locale: Locale = Locale.getDefault()): String {
            val cal = Calendar.getInstance().apply { set(Calendar.DAY_OF_WEEK, dayOfWeek) }
            return cal.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, locale) ?: "day $dayOfWeek"
        }

        private val checkedMarkdownTask = Regex("""(?m)^(\s*[-*+]\s+)\[[xX]]""")

        /** Unticks Markdown task items (`- [x] …`) in a text note body. */
        fun uncheckMarkdownTasks(body: String): String = body.replace(checkedMarkdownTask, "$1[ ]")
    }
}
