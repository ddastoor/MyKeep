package com.example.integrations

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.example.data.local.MyKeepDatabase
import com.example.domain.Snooze
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** "1 hour", "This evening" and "Tomorrow" on a reminder notification: moves the reminder later. */
class SnoozeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val noteId = intent.getStringExtra(NotificationChannels.EXTRA_NOTE_ID) ?: return
        val option = Snooze.Option.of(intent.getStringExtra(EXTRA_OPTION)) ?: Snooze.Option.HOUR
        val appContext = context.applicationContext
        val pending: PendingResult? = goAsync()
        if (pending == null) {
            runBlocking { snooze(appContext, noteId, option) }
            return
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { snooze(appContext, noteId, option) } finally { pending.finish() }
        }
    }

    companion object {
        const val ACTION_SNOOZE = "com.mykeep.reminder.SNOOZE"
        const val EXTRA_OPTION = "extra_snooze_option"

        /** Moves the note's reminder to the snooze time and schedules it. Returns the new time. */
        suspend fun snooze(context: Context, noteId: String, option: Snooze.Option, now: Long = System.currentTimeMillis()): Long? {
            NotificationManagerCompat.from(context).cancel(noteId.hashCode())
            val dao = MyKeepDatabase.getInstance(context).dao()
            val note = dao.getNoteByIdOnce(noteId)?.note ?: return null
            if (note.isTrashed) return null
            val at = Snooze.time(option, now)
            dao.upsertNote(note.copy(reminderTimeMillis = at, updatedAt = maxOf(now, note.updatedAt + 1), isDirty = true))
            LocationReminderManager(context).scheduleTimeReminder(noteId, note.title, note.body.take(120), at)
            return at
        }

        fun actionIntent(context: Context, noteId: String, option: Snooze.Option): PendingIntent = PendingIntent.getBroadcast(
            context,
            ("snooze:" + option.id + noteId).hashCode(),
            Intent(context, SnoozeReceiver::class.java)
                .setAction(ACTION_SNOOZE)
                .putExtra(NotificationChannels.EXTRA_NOTE_ID, noteId)
                .putExtra(EXTRA_OPTION, option.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /** Notification buttons: Done first when the note has one, then the snooze times (3 at most). */
        fun buttonLabels(withDone: Boolean, now: Long = System.currentTimeMillis()): List<Snooze.Option> {
            val options = Snooze.options(now).map { it.first }
            return if (withDone) options.filter { it != Snooze.Option.EVENING } else options
        }

        fun shortLabel(o: Snooze.Option) = when (o) {
            Snooze.Option.HOUR -> "1 hour"
            Snooze.Option.EVENING -> "This evening"
            Snooze.Option.TOMORROW -> "Tomorrow"
        }
    }
}
