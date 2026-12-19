package com.example.domain

import com.example.data.local.NoteWithDetails
import java.util.Calendar
import java.util.TimeZone

/** Groups notes by calendar day for the journal-like timeline view. */
object Timeline {

    enum class DateField { CREATED, EDITED }

    data class Day(
        /** Midnight at the start of this day, in the device time zone. */
        val dayStartMillis: Long,
        val notes: List<NoteWithDetails>,
    )

    fun startOfDay(millis: Long, timeZone: TimeZone = TimeZone.getDefault()): Long =
        Calendar.getInstance(timeZone).apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** Non-trashed notes grouped by day, newest day first, newest note first within a day. */
    fun group(
        notes: List<NoteWithDetails>,
        field: DateField,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): List<Day> {
        fun stamp(n: NoteWithDetails) = if (field == DateField.CREATED) n.note.createdAt else n.note.updatedAt
        return notes
            .filter { !it.note.isTrashed }
            .groupBy { startOfDay(stamp(it), timeZone) }
            .toSortedMap(compareByDescending { it })
            .map { (day, dayNotes) -> Day(day, dayNotes.sortedByDescending { stamp(it) }) }
    }

    /** Days between two day starts, robust to daylight-saving shifts. */
    fun daysBetween(fromDayStart: Long, toDayStart: Long): Int =
        Math.round((toDayStart - fromDayStart) / 86_400_000.0).toInt()
}
