package com.example.capture

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.MainActivity

/** Entry points that open MyKeep straight into a new note: tile, widget and launcher shortcuts. */
object QuickCapture {
    const val ACTION_NEW_NOTE = "com.example.mykeep.action.NEW_NOTE"
    const val ACTION_NEW_CHECKLIST = "com.example.mykeep.action.NEW_CHECKLIST"
    const val ACTION_TEXT_FROM_PHOTO = "com.example.mykeep.action.TEXT_FROM_PHOTO"
    /** Opens today's daily note (launcher shortcut "Today"). */
    const val ACTION_DAILY_NOTE = "com.example.mykeep.action.DAILY_NOTE"

    val ACTIONS = setOf(ACTION_NEW_NOTE, ACTION_NEW_CHECKLIST, ACTION_TEXT_FROM_PHOTO, ACTION_DAILY_NOTE)

    fun intent(context: Context, action: String): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun pendingIntent(context: Context, action: String): PendingIntent =
        PendingIntent.getActivity(
            context,
            action.hashCode(),
            intent(context, action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
