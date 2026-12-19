package com.example.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.local.AttachmentType
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.domain.CaptureTools
import com.example.google.NoteDeepLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.zip.ZipInputStream

/*
 * Messaging and capture actions on Android (the web app has the same in ui/capture.tsx), kept
 * as extensions so MyKeepViewModel itself stays small: tick from a WhatsApp reply, expiry dates
 * and their automatic reminders, Google Maps places, WhatsApp chat import, new notes from
 * Google Photos, and home-screen shortcuts to one note.
 */

private const val PREFS = "capture_tools"
private const val KEY_EXPIRY_HANDLED = "expiry_handled"
const val KEY_ON_THIS_DAY_HIDDEN = "on_this_day_hidden"

fun captureToolsPrefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

/** Ticks the checklist items a WhatsApp reply named, with a version to undo it. */
fun MyKeepViewModel.tickItems(noteId: String, itemIds: Set<String>) {
    if (itemIds.isEmpty()) return
    viewModelScope.launch {
        val d = repository.getNoteOnce(noteId) ?: return@launch
        var list = d.sortedChecklist.map { if (it.id in itemIds) it.copy(isChecked = true) else it }
        if (homeUiState.value.preferences.moveCheckedToBottom) list = list.filter { !it.isChecked } + list.filter { it.isChecked }
        repository.saveNoteEdits(d.note, list, recordVersion = true, versionLabel = "Ticked from a WhatsApp reply")
        emitMessage(if (itemIds.size == 1) "Ticked 1 item" else "Ticked ${itemIds.size} items")
    }
}

/** Writes the note's "Expires:" line and, if [remind], a reminder 30 days before. */
fun MyKeepViewModel.setExpiry(context: Context, noteId: String, expiry: Long?, remind: Boolean) {
    viewModelScope.launch {
        val d = repository.getNoteOnce(noteId) ?: return@launch
        val at = if (expiry != null && remind) CaptureTools.expiryReminderTime(expiry, System.currentTimeMillis()) else null
        val note = d.note.copy(body = CaptureTools.withExpiryLine(d.note.body, expiry), reminderTimeMillis = at ?: d.note.reminderTimeMillis)
        repository.saveNoteEdits(note, d.sortedChecklist, recordVersion = true, versionLabel = if (expiry != null) "Set expiry date" else "Removed expiry date")
        if (at != null) locationManager.scheduleTimeReminder(noteId, note.title, note.body.take(120), at)
        if (expiry != null) markExpiryHandled(context, "$noteId@$expiry")
        emitMessage(
            when {
                expiry == null -> "Expiry date removed"
                at != null -> "Expiry set. Reminder on ${CaptureTools.formatDay(at)}"
                else -> "Expiry date set"
            },
        )
    }
}

private fun markExpiryHandled(context: Context, key: String) {
    val prefs = captureToolsPrefs(context)
    val id = key.substringBefore('@')
    val set = prefs.getStringSet(KEY_EXPIRY_HANDLED, emptySet()).orEmpty().filterNot { it.startsWith("$id@") }.toMutableSet()
    set += key
    prefs.edit().putStringSet(KEY_EXPIRY_HANDLED, set).apply()
}

/**
 * Gives every note with a future "Expires:" date and no reminder a reminder 30 days before, once
 * per date (clearing that reminder afterwards is respected). Runs whenever notes change.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
fun MyKeepViewModel.startExpiryWatcher(context: Context) {
    val app = context.applicationContext
    viewModelScope.launch {
        repository.allNotesFlow.debounce(1500).collect { notes ->
            val prefs = captureToolsPrefs(app)
            val handled = prefs.getStringSet(KEY_EXPIRY_HANDLED, emptySet()).orEmpty().toMutableSet()
            val plan = CaptureTools.expiryRemindersToSet(notes, handled, System.currentTimeMillis())
            if (plan.isEmpty()) return@collect
            val changed = plan.groupBy { it.at }.flatMap { (at, group) -> repository.setReminderTime(group.map { it.noteId }, at) }
            changed.forEach { n -> n.reminderTimeMillis?.let { locationManager.scheduleTimeReminder(n.id, n.title, n.body.take(120), it) } }
            handled += plan.map { it.key }
            prefs.edit().putStringSet(KEY_EXPIRY_HANDLED, handled).apply()
            emitMessage(if (plan.size == 1) "Reminder set 30 days before an expiry date" else "Reminders set for ${plan.size} expiry dates")
        }
    }
}

/** A place shared from Google Maps: name, address, map link and coordinates. */
suspend fun MyKeepViewModel.capturePlace(place: CaptureTools.MapsPlace): String {
    val id = createNewNote(title = place.name, body = listOf(place.address, place.url).filter { it.isNotBlank() }.joinToString("\n"))
    val d = repository.getNoteOnce(id) ?: return id
    repository.saveNoteEdits(
        d.note.copy(locationName = place.name, locationAddress = place.address.ifBlank { null }, locationLat = place.lat, locationLng = place.lng),
        d.sortedChecklist, recordVersion = false,
    )
    repository.rawDao.setNoteSource(id, place.url, "Google Maps")
    emitMessage("Place saved")
    return id
}

/** A WhatsApp chat export as a checklist (one item per line) or as one note. */
suspend fun MyKeepViewModel.importWhatsAppChat(name: String, messages: List<CaptureTools.ChatMessage>, asChecklist: Boolean): String {
    val title = "$name (WhatsApp)"
    val id = if (asChecklist) {
        createNewNote(
            title = title, noteType = NoteType.CHECKLIST,
            checklistItems = CaptureTools.chatToChecklistItems(messages).map { ChecklistSnapshotItem(it.text, it.isChecked) },
        )
    } else {
        createNewNote(title = title, body = CaptureTools.chatToNoteBody(messages))
    }
    emitMessage("WhatsApp chat imported")
    return id
}

/** Reads a WhatsApp chat export (.txt, or the .zip WhatsApp shares). Returns the chat name and text. */
suspend fun readWhatsAppExport(context: Context, uri: Uri): Pair<String, String>? = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()
        val isZip = name.endsWith(".zip", true) || resolver.getType(uri)?.contains("zip") == true
        val text = resolver.openInputStream(uri)?.use { input ->
            if (!isZip) input.readBytes().toString(Charsets.UTF_8)
            else ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                var found: String? = null
                while (entry != null && found == null) {
                    if (entry.name.endsWith(".txt", true)) found = zip.readBytes().toString(Charsets.UTF_8)
                    entry = zip.nextEntry
                }
                found
            }
        } ?: return@runCatching null
        CaptureTools.chatNameFromFile(name) to text
    }.getOrNull()
}

/** True when a shared file looks like a WhatsApp chat export. */
fun looksLikeWhatsAppExport(context: Context, uri: Uri?, mime: String?): Boolean {
    if (uri == null) return false
    val name = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()
    return name.startsWith("WhatsApp Chat", true) && (name.endsWith(".txt", true) || name.endsWith(".zip", true) || mime == "text/plain" || mime?.contains("zip") == true)
}

/** New note holding the images (from Google Photos or another picker). */
suspend fun MyKeepViewModel.newNoteFromImages(uris: List<Uri>): String? {
    if (uris.isEmpty()) return null
    val id = createNewNote(title = "")
    uris.forEach { copyUriToAttachment(id, it, AttachmentType.IMAGE, caption = "Photo") }
    emitMessage(if (uris.size == 1) "Added 1 photo" else "Added ${uris.size} photos")
    return id
}

/** Intent that opens the Google Photos picker; null when Google Photos isn't installed. */
fun googlePhotosPickIntent(context: Context): Intent? {
    val intent = Intent(Intent.ACTION_PICK).apply {
        type = "image/*"
        setPackage(GOOGLE_PHOTOS_PACKAGE)
        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
    }
    val installed = runCatching { context.packageManager.getPackageInfo(GOOGLE_PHOTOS_PACKAGE, 0) }.isSuccess
    return if (installed) intent else null
}

const val GOOGLE_PHOTOS_PACKAGE = "com.google.android.apps.photos"

/** Pins a shortcut to [noteId] on the home screen. Returns false when the launcher can't. */
fun pinNoteShortcut(context: Context, noteId: String, title: String): Boolean {
    if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
    val label = title.trim().ifEmpty { "Note" }.take(24)
    val info = ShortcutInfoCompat.Builder(context, "note-$noteId")
        .setShortLabel(label)
        .setLongLabel(title.trim().ifEmpty { "MyKeep note" }.take(48))
        .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
        .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(NoteDeepLink.uriFor(noteId))).setPackage(context.packageName))
        .build()
    return ShortcutManagerCompat.requestPinShortcut(context, info, null)
}

/** Starts [intent], or [fallback] when no app handles it. */
fun startOr(context: Context, intent: Intent, fallback: Intent? = null): Boolean = try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
} catch (_: ActivityNotFoundException) {
    if (fallback != null) runCatching { context.startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess else false
} catch (_: SecurityException) { false }

/** Shares [text] straight into WhatsApp, or to wa.me when the app isn't installed. */
fun sendToWhatsApp(context: Context, text: String): Boolean {
    val direct = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).setPackage("com.whatsapp")
    return startOr(context, direct, Intent(Intent.ACTION_VIEW, Uri.parse(CaptureTools.whatsAppSendUrl(text))))
}

/** Deletes a note that was left absolutely empty (on every device), without a version or trash entry. */
fun MyKeepViewModel.discardEmptyNote(noteId: String) {
    viewModelScope.launch {
        locationManager.cancelTimeReminder(noteId)
        repository.deleteNotePermanently(noteId)
        preferencesRepository.addSyncTombstones(listOf(noteId))
        emitMessage("Empty note discarded")
    }
}
