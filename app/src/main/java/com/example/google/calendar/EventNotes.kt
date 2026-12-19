package com.example.google.calendar

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteEntity
import com.example.google.GoogleAppsSettings
import com.example.integrations.MeetingEvent
import com.example.integrations.MeetingNotesFromCalendar
import com.example.integrations.NotificationChannels
import com.example.integrations.postRespectingVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Notes attached to Google Calendar events. A note can be attached to one event; MyKeep then
 * reminds you 5 minutes before the event starts and opens the note from the notification, so
 * the agenda or prep notes are in front of you as the meeting begins. If the event moves, the
 * reminder moves with it; if it is deleted, the note is detached. Events are read from the
 * device calendar (CalendarContract), which Google Calendar keeps in sync, so no Cloud API is used.
 */
object EventNotes {
    const val LEAD_TIME_MS = 5 * 60 * 1000L
    private const val PICKER_DAYS = 14L
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    /** How far ahead to look for the next occurrence of a (possibly recurring) attached event. */
    private const val FOLLOW_AHEAD_MS = 366 * DAY_MS

    /** When the reminder for an event starting at [eventStart] fires. */
    fun reminderTime(eventStart: Long): Long = eventStart - LEAD_TIME_MS

    /** Upcoming timed events in the next two weeks, soonest first. Empty without calendar access. */
    suspend fun upcomingEvents(context: Context, now: Long = System.currentTimeMillis()): List<MeetingEvent> =
        withContext(Dispatchers.IO) {
            queryInstances(context, now - 60 * 60 * 1000L, now + PICKER_DAYS * DAY_MS)
                .filter { !it.isAllDay && it.endMillis > now }
                .sortedBy { it.startMillis }
                .distinctBy { it.eventId to it.startMillis }
        }

    /** Every event (all-day ones too) between [from] and [to], soonest first. Empty without calendar access. */
    fun eventsBetween(context: Context, from: Long, to: Long): List<MeetingEvent> =
        queryInstances(context, from, to).sortedBy { it.startMillis }.distinctBy { it.eventId to it.startMillis }

    /** Attaches [noteId] to [event] and schedules the 5-minute reminder. */
    suspend fun attach(context: Context, noteId: String, event: MeetingEvent) {
        val dao = MyKeepDatabase.getInstance(context).dao()
        dao.setAttachedEvent(noteId, event.eventId, event.title.ifBlank { "Event" }, event.startMillis)
        dao.touchNote(noteId)
        schedule(context, noteId, event.title, event.startMillis)
        EventNotesWatcher.watch(context)
    }

    suspend fun detach(context: Context, noteId: String) {
        val dao = MyKeepDatabase.getInstance(context).dao()
        dao.setAttachedEvent(noteId, null, null, null)
        dao.touchNote(noteId)
        cancel(context, noteId)
    }

    /**
     * Brings every attached note up to date with its event: follows moved or recurring events to
     * their next start, detaches notes whose event was deleted, and (re)schedules reminders.
     * Returns how many notes changed.
     */
    suspend fun refreshAll(context: Context, now: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        if (!MeetingNotesFromCalendar.hasReadPermission(context)) return@withContext 0
        val dao = MyKeepDatabase.getInstance(context).dao()
        val remindersOn = GoogleAppsSettings(context).current().eventRemindersEnabled
        var changed = 0
        for (note in dao.getNotesAttachedToEvents()) {
            val eventId = note.attachedEventId ?: continue
            val exists = eventExists(context, eventId)
            if (!exists) {
                dao.setAttachedEvent(note.id, null, null, null)
                cancel(context, note.id)
                changed++
                continue
            }
            val next = nextStart(context, eventId, now)
            val title = next?.title?.ifBlank { null } ?: note.attachedEventTitle
            val start = next?.startMillis ?: note.attachedEventStart
            if (start != note.attachedEventStart || title != note.attachedEventTitle) {
                dao.setAttachedEvent(note.id, eventId, title, start)
                changed++
            }
            if (remindersOn && start != null && reminderTime(start) > now) {
                schedule(context, note.id, title.orEmpty(), start)
            } else {
                cancel(context, note.id)
            }
        }
        changed
    }

    /** Text such as "Standup · Fri, Dec 19, 10:00 AM" for the note's event chip. */
    fun describe(note: NoteEntity): String? {
        val title = note.attachedEventTitle ?: return null
        val start = note.attachedEventStart ?: return title
        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        return "$title · ${df.format(Date(start))}"
    }

    /** Opens the event in Google Calendar (or whichever calendar app handles it). */
    fun openEventIntent(eventId: Long): Intent =
        Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun queryInstances(context: Context, from: Long, to: Long, eventId: Long? = null): List<MeetingEvent> {
        if (!MeetingNotesFromCalendar.hasReadPermission(context)) return emptyList()
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, from)
        ContentUris.appendId(builder, to)
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.ALL_DAY,
        )
        val selection = eventId?.let { "${CalendarContract.Instances.EVENT_ID} = ?" }
        val args = eventId?.let { arrayOf(it.toString()) }
        val out = mutableListOf<MeetingEvent>()
        runCatching {
            context.contentResolver.query(builder.build(), projection, selection, args, "${CalendarContract.Instances.BEGIN} ASC")
                ?.use { c ->
                    while (c.moveToNext()) {
                        out += MeetingEvent(
                            eventId = c.getLong(0),
                            title = c.getString(1).orEmpty(),
                            startMillis = c.getLong(2),
                            endMillis = c.getLong(3),
                            location = c.getString(4).orEmpty(),
                            isAllDay = c.getInt(5) == 1,
                        )
                    }
                }
        }
        return out
    }

    /** The next occurrence of [eventId] that hasn't ended, or null if none is coming up. */
    private fun nextStart(context: Context, eventId: Long, now: Long): MeetingEvent? =
        queryInstances(context, now - DAY_MS, now + FOLLOW_AHEAD_MS, eventId)
            .filter { it.endMillis > now }
            .minByOrNull { it.startMillis }

    private fun eventExists(context: Context, eventId: Long): Boolean = runCatching {
        context.contentResolver.query(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
            arrayOf(CalendarContract.Events._ID, CalendarContract.Events.DELETED),
            null, null, null,
        )?.use { c -> c.moveToFirst() && c.getInt(1) == 0 } ?: false
    }.getOrDefault(true) // If the calendar can't be read, keep the attachment.

    private fun pendingIntent(context: Context, noteId: String, title: String?, start: Long?): PendingIntent {
        val intent = Intent(context, EventNoteReminderReceiver::class.java).apply {
            putExtra(NotificationChannels.EXTRA_NOTE_ID, noteId)
            putExtra(EXTRA_EVENT_TITLE, title)
            putExtra(EXTRA_EVENT_START, start ?: 0L)
        }
        return PendingIntent.getBroadcast(
            context,
            ("event:$noteId").hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun schedule(context: Context, noteId: String, title: String, start: Long) {
        val at = reminderTime(start)
        if (at <= System.currentTimeMillis()) return
        NotificationChannels.ensureCreated(context)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        runCatching { alarm.set(AlarmManager.RTC_WAKEUP, at, pendingIntent(context, noteId, title, start)) }
    }

    private fun cancel(context: Context, noteId: String) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        runCatching { alarm.cancel(pendingIntent(context, noteId, null, null)) }
    }

    const val EXTRA_EVENT_TITLE = "extra_event_title"
    const val EXTRA_EVENT_START = "extra_event_start"
}

/** Posts "Standup starts in 5 minutes" with the attached note; tapping it opens the note. */
class EventNoteReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val pending = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try { EventNotes.refreshAll(context.applicationContext) } finally { pending?.finish() }
            }
            return
        }
        val noteId = intent.getStringExtra(NotificationChannels.EXTRA_NOTE_ID) ?: return
        val eventTitle = intent.getStringExtra(EventNotes.EXTRA_EVENT_TITLE).orEmpty().ifBlank { "Your event" }
        postRespectingVault(context, noteId, isLocationArrival = false) { note ->
            val noteTitle = note?.title?.takeIf { it.isNotBlank() }
            "$eventTitle starts in 5 minutes" to (noteTitle?.let { "Your note: $it" } ?: "Tap to open your note.")
        }
    }
}

/**
 * Re-checks attached notes whenever the device calendar changes (an event moved, was renamed or
 * deleted), using a WorkManager content-URI trigger, which re-arms itself after each run.
 */
class EventNotesWatcher(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        EventNotes.refreshAll(applicationContext)
        val stillAttached = MyKeepDatabase.getInstance(applicationContext).dao().getNotesAttachedToEvents().isNotEmpty()
        if (stillAttached) watch(applicationContext, rearm = true)
        return Result.success()
    }

    companion object {
        private const val NAME = "event_notes_watch"

        /** Starts watching; [rearm] is for the worker itself, to queue the next watch after this run. */
        fun watch(context: Context, rearm: Boolean = false) = runCatching {
            val constraints = Constraints.Builder()
                .addContentUriTrigger(CalendarContract.Events.CONTENT_URI, true)
                .setTriggerContentUpdateDelay(10, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                NAME,
                // KEEP: one watch at a time. From inside a run, append so the next one waits for this one.
                if (rearm) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<EventNotesWatcher>().setConstraints(constraints).build(),
            )
        }
    }
}
