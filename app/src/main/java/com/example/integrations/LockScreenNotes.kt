package com.example.integrations

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * "Pin to lock screen": a note is shown as a silent, ongoing notification with public
 * visibility, so it can be read (and a checklist ticked off) without unlocking the phone.
 */
object LockScreenNotes {
    const val CHANNEL_ID = "mykeep_lock_screen_notes"
    const val ACTION_CHECK_NEXT = "com.example.mykeep.LOCK_SCREEN_CHECK_NEXT"
    const val ACTION_UNPIN = "com.example.mykeep.LOCK_SCREEN_UNPIN"
    private const val NOTIFICATION_ID_OFFSET = 0x10C0_0000
    private const val MAX_LINES = 12

    fun notificationId(noteId: String): Int = NOTIFICATION_ID_OFFSET xor noteId.hashCode()

    fun canPostNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.channel_lock_screen_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.channel_lock_screen_desc)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                setShowBadge(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    /** The text shown on the lock screen. Unchecked items come first so the list stays useful. */
    fun renderLines(details: NoteWithDetails): List<String> {
        val isChecklist = details.note.noteType == NoteType.CHECKLIST || details.checklistItems.isNotEmpty()
        if (!isChecklist) {
            return details.note.body.lines().map { it.trimEnd() }.filter { it.isNotBlank() }.take(MAX_LINES)
        }
        val items = details.sortedChecklist
        val open = items.filterNot { it.isChecked }.map { "☐ " + "  ".repeat(it.indentLevel) + it.text }
        val done = items.filter { it.isChecked }.map { "☑ " + it.text }
        return (open + done).take(MAX_LINES)
    }

    fun summary(details: NoteWithDetails): String {
        val (done, total) = details.checklistProgress
        return if (total > 0) "$done of $total done" else details.note.body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
    }

    @SuppressLint("MissingPermission")
    fun show(context: Context, details: NoteWithDetails) {
        // A vault-locked note must never be readable without unlocking.
        if (details.note.isPrivate || details.note.isTrashed) {
            cancel(context, details.note.id)
            return
        }
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        val noteId = details.note.id
        val title = details.note.title.ifBlank { "Pinned note" }
        val lines = renderLines(details)

        val openIntent = PendingIntent.getActivity(
            context,
            notificationId(noteId),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(NotificationChannels.EXTRA_NOTE_ID, noteId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val style = NotificationCompat.InboxStyle().setBigContentTitle(title)
        lines.forEach { style.addLine(it) }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(summary(details).ifBlank { lines.firstOrNull().orEmpty() })
            .setStyle(style)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(openIntent)

        if (details.checklistItems.any { !it.isChecked }) {
            builder.addAction(0, "Check next", actionIntent(context, ACTION_CHECK_NEXT, noteId))
        }
        builder.addAction(0, "Unpin", actionIntent(context, ACTION_UNPIN, noteId))

        NotificationManagerCompat.from(context).notify(notificationId(noteId), builder.build())
    }

    fun cancel(context: Context, noteId: String) {
        NotificationManagerCompat.from(context).cancel(notificationId(noteId))
    }

    /** Re-posts every pinned note, for example after a reboot or an app update. */
    suspend fun refreshAll(context: Context) {
        val dao = MyKeepDatabase.getInstance(context).dao()
        dao.getLockScreenNotes().forEach { show(context, it) }
    }

    private fun actionIntent(context: Context, action: String, noteId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            (action + noteId).hashCode(),
            Intent(context, LockScreenNoteReceiver::class.java).apply {
                this.action = action
                putExtra(NotificationChannels.EXTRA_NOTE_ID, noteId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}

/** Handles the notification's buttons. Not exported, so only this app's notifications reach it. */
class LockScreenNoteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val dao = MyKeepDatabase.getInstance(appContext).dao()
                val noteId = intent.getStringExtra(NotificationChannels.EXTRA_NOTE_ID)
                when (intent.action) {
                    LockScreenNotes.ACTION_CHECK_NEXT -> if (noteId != null) {
                        val details = dao.getNoteByIdOnce(noteId)
                        val next = details?.sortedChecklist?.firstOrNull { !it.isChecked }
                        if (details != null && next != null) {
                            dao.replaceChecklistItems(
                                noteId,
                                details.sortedChecklist.map { if (it.id == next.id) it.copy(isChecked = true) else it },
                            )
                            dao.upsertNote(details.note.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
                        }
                        dao.getNoteByIdOnce(noteId)?.let { LockScreenNotes.show(appContext, it) }
                    }
                    LockScreenNotes.ACTION_UNPIN -> if (noteId != null) {
                        dao.setPinnedToLockScreen(noteId, false)
                        LockScreenNotes.cancel(appContext, noteId)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Restores pinned notes after a reboot or an app update (notifications don't survive either). */
class LockScreenBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                LockScreenNotes.refreshAll(appContext)
            } finally {
                pending.finish()
            }
        }
    }
}
