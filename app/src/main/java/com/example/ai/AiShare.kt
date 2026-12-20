package com.example.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.widget.Toast
import com.example.ui.sendToWhatsApp

/** Sends what the AI wrote on: email, WhatsApp, clipboard or a calendar event. Same buttons on the web. */
object AiShare {
    /** Opens the email app with the drafted subject and text. */
    fun email(context: Context, subject: String, body: String) {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { toast(context, "No email app found") }
    }

    fun whatsApp(context: Context, text: String) {
        if (!sendToWhatsApp(context, text)) toast(context, "WhatsApp isn't installed")
    }

    fun copy(context: Context, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("MyKeep AI", text))
        toast(context, "Copied")
    }

    /**
     * Opens the calendar app's new-event form (Google Calendar on most phones) filled in with a date
     * the AI found; nothing is added until the user saves it there. The web opens Google Calendar's form.
     */
    fun addToCalendar(context: Context, what: String, startMs: Long, details: String = "", minutes: Int = 60) {
        val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, what)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMs + minutes * 60_000L)
            .apply { if (details.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, details) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            // No calendar app: Google Calendar on the web takes the same event.
            val url = "https://calendar.google.com/calendar/render?action=TEMPLATE&text=${Uri.encode(what)}&dates=${stamp(startMs)}/${stamp(startMs + minutes * 60_000L)}"
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { toast(context, "No calendar app found") }
        }
    }

    private fun stamp(ms: Long) = AiTools.localIso(ms).replace("-", "").replace(":", "") + "00"

    private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
}
