package com.example.integrations

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import java.io.File
import java.util.Calendar
import java.util.TimeZone

data class DetectedEntity(
    val type: EntityType,
    val label: String,
    val value: String,
)

enum class EntityType {
    PHONE, EMAIL, URL, COORDINATES
}

data class CrossAppPushResult(
    val success: Boolean,
    val calendarEventId: Long? = null,
    val message: String,
    val fallbackIntent: Intent? = null,
)

/**
 * Cross-App Synchronization Module & Google Suite / Android Default App Bridge.
 * Connects MyKeep notes, reminders, locations, and checklists directly to:
 * - Google Calendar (automatic ContentProvider sync + zero-permission Intent fallback)
 * - Default Device Task Managers / Google Tasks
 * - Android Clock Alarms
 * - Google Maps & Google Street View
 * - Gmail, Google Docs HTML export, Dialer, SMS, and Android Share Sheet
 */
object CrossAppSyncModule {

    fun formatNotePlainText(details: NoteWithDetails): String = buildString {
        if (details.note.title.isNotBlank()) {
            appendLine(details.note.title)
            appendLine()
        }
        if (details.note.body.isNotBlank()) {
            appendLine(details.note.body)
        }
        if (details.sortedChecklist.isNotEmpty()) {
            if (details.note.body.isNotBlank()) appendLine()
            details.sortedChecklist.forEach { item ->
                val indent = "  ".repeat(item.indentLevel)
                val mark = if (item.isChecked) "[x]" else "[ ]"
                appendLine("$indent$mark ${item.text}")
            }
        }
        if (details.hasLocation) {
            appendLine()
            append("Location: ")
            append(details.note.locationName ?: details.note.locationAddress ?: "${details.note.locationLat}, ${details.note.locationLng}")
        }
    }.trim()

    fun hasCalendarPermissions(context: Context): Boolean {
        val read = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        val write = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
        return read && write
    }

    /**
     * Automatically pushes or updates a note reminder directly in the device's primary
     * Google Calendar via CalendarContract when calendar permissions are granted;
     * otherwise returns a ready-to-launch zero-permission ACTION_INSERT Intent fallback.
     */
    fun syncNoteReminderToCalendar(context: Context, details: NoteWithDetails): CrossAppPushResult {
        val startMillis = details.note.reminderTimeMillis ?: (System.currentTimeMillis() + 3_600_000L)
        val endMillis = startMillis + 1_800_000L
        val title = details.note.title.ifBlank { "MyKeep Reminder" }
        val description = formatNotePlainText(details)
        val location = details.note.locationAddress ?: details.note.locationName ?: ""

        if (!hasCalendarPermissions(context)) {
            return CrossAppPushResult(
                success = false,
                message = "Opened Google Calendar composer (grant Calendar permission for automatic background sync).",
                fallbackIntent = buildCalendarInsertIntent(details),
            )
        }

        return runCatching {
            val calendarId = findPrimaryCalendarId(context)
                ?: return CrossAppPushResult(
                    success = false,
                    message = "No writable local calendar found; opening Calendar app.",
                    fallbackIntent = buildCalendarInsertIntent(details),
                )

            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DESCRIPTION, description)
                put(CalendarContract.Events.EVENT_LOCATION, location)
                put(CalendarContract.Events.DTSTART, startMillis)
                put(CalendarContract.Events.DTEND, endMillis)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            }

            val existingId = details.note.calendarEventId
            val eventId: Long = if (existingId != null && existingId > 0L) {
                val updateUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, existingId)
                val rows = context.contentResolver.update(updateUri, values, null, null)
                if (rows > 0) existingId else insertCalendarEvent(context, values)
            } else {
                insertCalendarEvent(context, values)
            }

            CrossAppPushResult(
                success = eventId > 0L,
                calendarEventId = eventId.takeIf { it > 0L },
                message = if (eventId > 0L) "Automatically synced to Google Calendar (Event #$eventId)." else "Failed to write calendar event.",
            )
        }.getOrElse { exc ->
            CrossAppPushResult(
                success = false,
                message = "Calendar sync fallback: ${exc.localizedMessage}",
                fallbackIntent = buildCalendarInsertIntent(details),
            )
        }
    }

    private fun insertCalendarEvent(context: Context, values: ContentValues): Long {
        val insertedUri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
        val eventId = insertedUri?.lastPathSegment?.toLongOrNull() ?: -1L
        if (eventId > 0L) {
            val reminderValues = ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, eventId)
                put(CalendarContract.Reminders.MINUTES, 10)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            }
            runCatching {
                context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues)
            }
        }
        return eventId
    }

    private fun findPrimaryCalendarId(context: Context): Long? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.IS_PRIMARY,
        )
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
        val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${CalendarContract.Calendars.IS_PRIMARY} DESC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getLong(0)
            }
        }
        return null
    }

    fun buildCalendarInsertIntent(details: NoteWithDetails): Intent {
        val startMillis = details.note.reminderTimeMillis ?: (System.currentTimeMillis() + 3_600_000L)
        val endMillis = startMillis + 1_800_000L
        return Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, details.note.title.ifBlank { "MyKeep Note" })
            putExtra(CalendarContract.Events.DESCRIPTION, formatNotePlainText(details))
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
            val loc = details.note.locationAddress ?: details.note.locationName
            if (!loc.isNullOrBlank()) {
                putExtra(CalendarContract.Events.EVENT_LOCATION, loc)
            }
        }
    }

    /**
     * Pushes actionable checklists or note reminders to default device Task Managers
     * (e.g., Google Tasks, Todoist, Microsoft To Do) via structured Android task share/insert Intent.
     */
    fun buildTaskManagerPushIntent(details: NoteWithDetails): Intent {
        val uncheckedItems = details.sortedChecklist.filterNot { it.isChecked }
        val payload = if (details.note.noteType == NoteType.CHECKLIST && uncheckedItems.isNotEmpty()) {
            buildString {
                appendLine(details.note.title.ifBlank { "MyKeep Tasks" })
                uncheckedItems.forEach { appendLine("• ${it.text}") }
            }.trim()
        } else {
            formatNotePlainText(details)
        }

        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, details.note.title.ifBlank { "MyKeep Action Item" })
            putExtra(Intent.EXTRA_TEXT, payload)
        }
    }

    fun buildClockAlarmIntent(details: NoteWithDetails): Intent {
        val cal = Calendar.getInstance().apply {
            timeInMillis = details.note.reminderTimeMillis ?: (System.currentTimeMillis() + 1_800_000L)
        }
        return Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, cal.get(Calendar.HOUR_OF_DAY))
            putExtra(AlarmClock.EXTRA_MINUTES, cal.get(Calendar.MINUTE))
            putExtra(AlarmClock.EXTRA_MESSAGE, details.note.title.ifBlank { "MyKeep Reminder" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
    }

    fun buildGoogleMapsIntent(
        locationName: String?,
        locationAddress: String?,
        lat: Double?,
        lng: Double?,
    ): Intent {
        val label = Uri.encode(locationName?.ifBlank { locationAddress } ?: "Saved Location")
        val uri = if (lat != null && lng != null) {
            Uri.parse("geo:$lat,$lng?q=$lat,$lng($label)")
        } else {
            val query = Uri.encode(locationAddress?.ifBlank { locationName } ?: "")
            Uri.parse("geo:0,0?q=$query")
        }
        return Intent(Intent.ACTION_VIEW, uri)
    }

    fun buildGoogleStreetViewIntent(
        locationAddress: String?,
        lat: Double?,
        lng: Double?,
    ): Intent {
        val uri = if (lat != null && lng != null) {
            Uri.parse("google.streetview:cbll=$lat,$lng")
        } else {
            val query = Uri.encode(locationAddress.orEmpty())
            Uri.parse("https://www.google.com/maps/search/?api=1&query=$query")
        }
        return Intent(Intent.ACTION_VIEW, uri)
    }

    fun buildGmailIntent(details: NoteWithDetails): Intent {
        val subject = Uri.encode(details.note.title.ifBlank { "Shared from MyKeep" })
        val body = Uri.encode(formatNotePlainText(details))
        return Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:?subject=$subject&body=$body")
        }
    }

    fun buildGoogleDocsExportIntent(context: Context, details: NoteWithDetails): Intent {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safeTitle = details.note.title.ifBlank { "mykeep_note" }
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .take(32)
        val htmlFile = File(exportDir, "${safeTitle}_${System.currentTimeMillis()}.html")
        val htmlBody = buildString {
            append("<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><title>")
            append(escapeHtml(details.note.title.ifBlank { "MyKeep Note" }))
            append("</title></head><body style=\"font-family:Georgia,serif;max-width:680px;margin:32px auto;\">")
            append("<h1>${escapeHtml(details.note.title.ifBlank { "Untitled Note" })}</h1>")
            if (details.note.body.isNotBlank()) {
                append("<p>${escapeHtml(details.note.body).replace("\n", "<br/>")}</p>")
            }
            if (details.sortedChecklist.isNotEmpty()) {
                append("<ul>")
                details.sortedChecklist.forEach { item ->
                    val prefix = if (item.isChecked) "&#9745;" else "&#9744;"
                    append("<li>$prefix ${escapeHtml(item.text)}</li>")
                }
                append("</ul>")
            }
            append("</body></html>")
        }
        htmlFile.writeText(htmlBody)

        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            htmlFile
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/html"
            putExtra(Intent.EXTRA_SUBJECT, details.note.title.ifBlank { "MyKeep Document" })
            putExtra(Intent.EXTRA_TEXT, formatNotePlainText(details))
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun buildShareSheetIntent(details: NoteWithDetails): Intent {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, details.note.title)
            putExtra(Intent.EXTRA_TEXT, formatNotePlainText(details))
        }
        return Intent.createChooser(sendIntent, "Share note via")
    }

    fun buildDialIntent(phone: String): Intent =
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}"))

    fun buildSmsIntent(phone: String): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(phone)}"))

    fun buildEmailToIntent(email: String): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(email)}"))

    fun buildOpenUrlIntent(url: String): Intent {
        val normalized = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        return Intent(Intent.ACTION_VIEW, Uri.parse(normalized))
    }

    fun buildGoogleTakeoutKeepIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("https://takeout.google.com/settings/takeout/custom/keep"))

    fun extractSmartEntities(text: String): List<DetectedEntity> {
        if (text.isBlank()) return emptyList()
        val found = linkedMapOf<String, DetectedEntity>()

        val urlRegex = Regex("""https?://[^\s)\]>]+""")
        urlRegex.findAll(text).forEach { m ->
            val clean = m.value.trimEnd('.', ',', ';')
            found["url:$clean"] = DetectedEntity(EntityType.URL, clean.removePrefix("https://").removePrefix("http://").take(32), clean)
        }

        val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
        emailRegex.findAll(text).forEach { m ->
            found["email:${m.value}"] = DetectedEntity(EntityType.EMAIL, m.value, m.value)
        }

        val phoneRegex = Regex("""(?<!\d)(\+?\d{1,3}[-.\s]?)?(\(?\d{3}\)?[-.\s]?\d{3}[-.\s]?\d{4})(?!\d)""")
        phoneRegex.findAll(text).forEach { m ->
            val phone = m.value.trim()
            found["phone:$phone"] = DetectedEntity(EntityType.PHONE, phone, phone)
        }

        val coordRegex = Regex("""(-?\d{1,2}\.\d{3,6})\s*,\s*(-?\d{1,3}\.\d{3,6})""")
        coordRegex.findAll(text).forEach { m ->
            val coords = "${m.groupValues[1]},${m.groupValues[2]}"
            found["coord:$coords"] = DetectedEntity(EntityType.COORDINATES, coords, coords)
        }

        return found.values.toList()
    }

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
