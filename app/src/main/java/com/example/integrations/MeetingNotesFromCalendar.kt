package com.example.integrations

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** A calendar event as needed for a meeting-notes note. */
data class MeetingEvent(
    val eventId: Long,
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val location: String = "",
    val description: String = "",
    val attendees: List<String> = emptyList(),
    val isAllDay: Boolean = false,
)

data class MeetingNoteDraft(
    val title: String,
    val body: String,
    val calendarEventId: Long,
)

/**
 * Builds meeting notes from the device calendar: finds the meeting that is on now (or the next
 * one coming up) through CalendarContract and fills a note with its time, place, attendees and
 * agenda, followed by sections for notes, decisions and action items.
 */
object MeetingNotesFromCalendar {

    /** How far around "now" to look for a meeting. */
    private const val LOOK_BACK_MS = 2 * 60 * 60 * 1000L
    private const val LOOK_AHEAD_MS = 12 * 60 * 60 * 1000L

    /**
     * Meetings overlapping the window from 2 hours ago to 12 hours ahead, ordered so the most
     * relevant comes first: meetings in progress, then upcoming ones, then those that just ended.
     * Requires READ_CALENDAR; returns an empty list without it.
     */
    fun findRelevantEvents(context: Context, now: Long = System.currentTimeMillis()): List<MeetingEvent> {
        if (!hasReadPermission(context)) return emptyList()
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, now - LOOK_BACK_MS)
        ContentUris.appendId(builder, now + LOOK_AHEAD_MS)
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.ALL_DAY,
        )
        val events = mutableListOf<MeetingEvent>()
        runCatching {
            context.contentResolver.query(builder.build(), projection, null, null, "${CalendarContract.Instances.BEGIN} ASC")
                ?.use { c ->
                    while (c.moveToNext()) {
                        val eventId = c.getLong(0)
                        events += MeetingEvent(
                            eventId = eventId,
                            title = c.getString(1).orEmpty(),
                            startMillis = c.getLong(2),
                            endMillis = c.getLong(3),
                            location = c.getString(4).orEmpty(),
                            description = c.getString(5).orEmpty(),
                            isAllDay = c.getInt(6) == 1,
                        )
                    }
                }
        }
        return rankEvents(events.filterNot { it.isAllDay }, now)
            .map { it.copy(attendees = loadAttendees(context, it.eventId)) }
    }

    fun hasReadPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun loadAttendees(context: Context, eventId: Long): List<String> = runCatching {
        val projection = arrayOf(
            CalendarContract.Attendees.ATTENDEE_NAME,
            CalendarContract.Attendees.ATTENDEE_EMAIL,
        )
        val out = mutableListOf<String>()
        CalendarContract.Attendees.query(context.contentResolver, eventId, projection)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0).orEmpty().trim()
                val email = c.getString(1).orEmpty().trim()
                val label = name.ifBlank { email }
                if (label.isNotBlank()) out += label
            }
        }
        out.distinct()
    }.getOrDefault(emptyList())

    /** In progress first (latest start first), then upcoming (soonest first), then recently ended. */
    fun rankEvents(events: List<MeetingEvent>, now: Long): List<MeetingEvent> {
        val ongoing = events.filter { it.startMillis <= now && it.endMillis > now }.sortedByDescending { it.startMillis }
        val upcoming = events.filter { it.startMillis > now }.sortedBy { it.startMillis }
        val ended = events.filter { it.endMillis <= now }.sortedByDescending { it.endMillis }
        return (ongoing + upcoming + ended).distinctBy { it.eventId to it.startMillis }
    }

    fun buildDraft(event: MeetingEvent, locale: Locale = Locale.getDefault()): MeetingNoteDraft {
        val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM, locale)
        val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT, locale)
        val title = event.title.ifBlank { "Meeting" }
        val agendaLines = event.description.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val body = buildString {
            append("**When:** ")
            append(dateFormat.format(Date(event.startMillis)))
            append(", ")
            append(timeFormat.format(Date(event.startMillis)))
            append(" – ")
            append(timeFormat.format(Date(event.endMillis)))
            append('\n')
            if (event.location.isNotBlank()) append("**Where:** ").append(event.location.trim()).append('\n')
            append("\n## Attendees\n")
            if (event.attendees.isEmpty()) append("- \n") else event.attendees.forEach { append("- ").append(it).append('\n') }
            append("\n## Agenda\n")
            if (agendaLines.isEmpty()) append("- \n") else agendaLines.forEach { line ->
                append(if (line.startsWith("-") || line.startsWith("*")) line else "- $line").append('\n')
            }
            append("\n## Notes\n\n")
            append("\n## Decisions\n> \n")
            append("\n## Action items\n- [ ] ")
        }
        return MeetingNoteDraft(title = "Meeting — $title", body = body, calendarEventId = event.eventId)
    }
}
