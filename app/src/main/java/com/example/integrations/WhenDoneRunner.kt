package com.example.integrations

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.local.MyKeepDao
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteEntity
import com.example.domain.WhenDone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit

/**
 * Carries out "when done" actions (see [WhenDone]): archives finished notes, starts and finishes
 * self-destruct countdowns, and posts the notifications that let the user keep a note.
 * Works on the database directly, so it runs the same from the app, a notification or a worker.
 */
class WhenDoneRunner(
    private val context: Context,
    private val dao: MyKeepDao = MyKeepDatabase.getInstance(context.applicationContext).dao(),
) {
    sealed interface Event {
        val note: NoteEntity
        data class Archived(override val note: NoteEntity) : Event
        data class CountdownStarted(override val note: NoteEntity, val destructAt: Long) : Event
        data class AskedFirst(override val note: NoteEntity) : Event
        data class Trashed(override val note: NoteEntity) : Event
    }

    /** Handles every note that became done by itself and every countdown that ran out. */
    suspend fun sweep(nowMillis: Long = System.currentTimeMillis()): List<Event> {
        val events = mutableListOf<Event>()
        dao.getWhenDoneCandidates().forEach { details ->
            val note = details.note
            val destructAt = note.destructAt
            when {
                destructAt != null && destructAt <= nowMillis -> {
                    dao.trashAsDone(note.id, nowMillis)
                    cancelNotification(note.id)
                    events += Event.Trashed(note)
                }
                WhenDone.isDue(details, nowMillis) -> apply(note, nowMillis)?.let { events += it }
            }
        }
        return events
    }

    /** The reminder's Done action: the note is done now, whatever its checklist says. */
    suspend fun markDone(noteId: String, nowMillis: Long = System.currentTimeMillis()): Event? {
        val note = dao.getNoteByIdOnce(noteId)?.note ?: return null
        if (note.isTrashed || note.doneAt != null) return null
        return apply(note, nowMillis)
    }

    /** Cancels a countdown, or answers "keep" when asked; the when-done action is then turned off. */
    suspend fun keep(noteId: String) {
        dao.keepNote(noteId)
        cancelNotification(noteId)
    }

    /** The user said yes to moving a pinned, locked or sensitive note to Trash. */
    suspend fun confirmTrash(noteId: String, nowMillis: Long = System.currentTimeMillis()) {
        dao.trashAsDone(noteId, nowMillis)
        cancelNotification(noteId)
    }

    private suspend fun apply(note: NoteEntity, nowMillis: Long): Event? =
        when (val decision = WhenDone.decide(note, nowMillis)) {
            WhenDone.Decision.Archive -> {
                dao.archiveAsDone(note.id, nowMillis)
                Event.Archived(note)
            }
            is WhenDone.Decision.StartCountdown -> {
                dao.setDone(note.id, nowMillis, decision.destructAt)
                postCountdown(note)
                Event.CountdownStarted(note, decision.destructAt)
            }
            WhenDone.Decision.AskFirst -> {
                dao.setDone(note.id, nowMillis, null)
                postAskFirst(note)
                Event.AskedFirst(note)
            }
            WhenDone.Decision.Nothing -> {
                dao.setDone(note.id, nowMillis, null)
                null
            }
        }

    private fun displayTitle(note: NoteEntity): String =
        if (note.isPrivate) "A protected note" else "“${note.title.ifBlank { "Untitled note" }}”"

    private fun postCountdown(note: NoteEntity) = post(
        note = note,
        title = "${displayTitle(note)} self-destructs in 24 h",
        text = "It's done, so it moves to Trash tomorrow. Tap Keep to hold on to it.",
        actions = listOf("Keep" to ACTION_KEEP),
    )

    private fun postAskFirst(note: NoteEntity) = post(
        note = note,
        title = "${displayTitle(note)} is done",
        text = "Move it to Trash? You can restore it from Trash later.",
        actions = listOf("Move to Trash" to ACTION_TRASH, "Keep" to ACTION_KEEP),
    )

    @SuppressLint("MissingPermission")
    private fun post(note: NoteEntity, title: String, text: String, actions: List<Pair<String, String>>) {
        NotificationChannels.ensureCreated(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            context,
            note.id.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(NotificationChannels.EXTRA_NOTE_ID, note.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, NotificationChannels.REMINDERS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
        actions.forEach { (label, action) -> builder.addAction(0, label, actionIntent(context, action, note.id)) }
        NotificationManagerCompat.from(context).notify(notificationId(note.id), builder.build())
    }

    private fun cancelNotification(noteId: String) {
        NotificationManagerCompat.from(context).cancel(notificationId(noteId))
    }

    companion object {
        const val ACTION_DONE = "com.mykeep.whendone.DONE"
        const val ACTION_KEEP = "com.mykeep.whendone.KEEP"
        const val ACTION_TRASH = "com.mykeep.whendone.TRASH"

        fun notificationId(noteId: String): Int = "when-done:$noteId".hashCode()

        fun actionIntent(context: Context, action: String, noteId: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            (action + noteId).hashCode(),
            Intent(context, WhenDoneReceiver::class.java).setAction(action).putExtra(NotificationChannels.EXTRA_NOTE_ID, noteId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /** Checks for finished notes and expired countdowns every 15 minutes, also when the app is closed. */
        fun schedule(context: Context) = runCatching {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "when_done_sweep",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<WhenDoneWorker>(15, TimeUnit.MINUTES).build(),
            )
        }
    }
}

class WhenDoneWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        WhenDoneRunner(applicationContext).sweep()
        return Result.success()
    }
}

/** Done, Keep and Move to Trash buttons on reminder and countdown notifications. */
class WhenDoneReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val noteId = intent.getStringExtra(NotificationChannels.EXTRA_NOTE_ID) ?: return
        val action = intent.action ?: return
        val appContext = context.applicationContext
        suspend fun handle() {
            val runner = WhenDoneRunner(appContext)
            when (action) {
                WhenDoneRunner.ACTION_DONE -> {
                    // The reminder itself is finished: take it off the shade before any follow-up.
                    NotificationManagerCompat.from(appContext).cancel(noteId.hashCode())
                    runner.markDone(noteId)
                }
                WhenDoneRunner.ACTION_KEEP -> runner.keep(noteId)
                WhenDoneRunner.ACTION_TRASH -> runner.confirmTrash(noteId)
            }
        }
        val pending: PendingResult? = goAsync()
        if (pending == null) {
            runBlocking { handle() }
            return
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handle()
            } finally {
                pending.finish()
            }
        }
    }
}
