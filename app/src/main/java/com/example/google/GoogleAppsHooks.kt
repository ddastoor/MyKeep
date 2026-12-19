package com.example.google

import android.content.Context
import android.content.Intent
import com.example.connect.ConnectGraph
import com.example.data.local.MyKeepDatabase
import com.example.google.calendar.EventNotes
import com.example.google.gmail.GmailCapture
import com.example.google.tasks.TasksSyncWorker
import kotlinx.coroutines.launch

/** The few places where the Google app integrations hook into the app's lifecycle. */
object GoogleAppsHooks {

    /** App came to the foreground: follow moved calendar events and sync Google Tasks. */
    fun onAppResumed(context: Context) {
        val app = context.applicationContext
        ConnectGraph.appScope.launch {
            runCatching { EventNotes.refreshAll(app) }
            if (GoogleAppsSettings(app).current().tasksSyncEnabled) {
                TasksSyncWorker.schedule(app)
                TasksSyncWorker.syncSoon(app)
            }
        }
    }

    /** App left the foreground: send this session's checklist edits to Google Tasks. */
    fun onAppStopped(context: Context) {
        val app = context.applicationContext
        ConnectGraph.appScope.launch {
            if (GoogleAppsSettings(app).current().tasksSyncEnabled) TasksSyncWorker.syncSoon(app)
        }
    }

    /** The note id in a `mykeep://note/<id>` link (e.g. tapped in a Google Doc), or null. */
    fun noteIdFromDeepLink(intent: Intent?): String? =
        if (intent?.action == Intent.ACTION_VIEW) NoteDeepLink.noteIdFrom(intent.data) else null

    /** After a share from Gmail made [noteId], remember a link back to the email. */
    fun captureEmailSource(context: Context, noteId: String, subject: String?, text: String?) {
        val app = context.applicationContext
        ConnectGraph.appScope.launch {
            val lookup = GoogleAppsSettings(app).current().gmailThreadLookup
            val source = runCatching { GmailCapture.resolve(app, subject, text, lookup) }.getOrNull() ?: return@launch
            MyKeepDatabase.getInstance(app).dao().setNoteSource(noteId, source.url, source.label)
        }
    }
}
