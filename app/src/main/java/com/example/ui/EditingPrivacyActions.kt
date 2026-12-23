package com.example.ui

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.repository.ChecklistSnapshotItem
import com.example.domain.AgendaNote
import com.example.domain.DeviceName
import com.example.domain.EditingTools
import com.example.domain.MorningBriefing
import com.example.domain.SheetExport
import com.example.domain.SyncConflict
import com.example.google.calendar.EventNotes
import com.example.google.drive.DriveExtras
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Editing, privacy and reliability actions (backlog items 33–50) that the note editor and the
 * Tools screen share. Kept beside the view model so it doesn't grow further.
 */

/** Launcher shortcuts and "Hey Google" actions for the morning briefing and the agenda note. */
object TodayActions {
    const val ACTION_MORNING_BRIEFING = "com.example.mykeep.action.MORNING_BRIEFING"
    const val ACTION_TODAYS_AGENDA = "com.example.mykeep.action.TODAYS_AGENDA"
    const val ACTION_OPEN_FEATURE = "com.example.mykeep.action.OPEN_FEATURE"

    /** The action for a feature Google Assistant names; ACTION_MAIN when it isn't one of ours. */
    fun actionForFeature(feature: String?): String {
        val f = feature.orEmpty().lowercase()
        return when {
            "agenda" in f -> ACTION_TODAYS_AGENDA
            "morning" in f || "briefing" in f || "my day" in f -> ACTION_MORNING_BRIEFING
            else -> android.content.Intent.ACTION_MAIN
        }
    }
}

/** How a sync conflict is settled. */
enum class ConflictChoice { MINE, THEIRS, BOTH, MERGE }

fun NoteWithDetails.conflictItems(): List<SyncConflict.Item> =
    sortedChecklist.map { SyncConflict.Item(it.text, it.isChecked, it.indentLevel) }

/** This device's copy of the note, in the same shape as the other side of a conflict. */
fun NoteWithDetails.conflictSnapshot(): SyncConflict.Snapshot = SyncConflict.Snapshot(
    title = note.title,
    body = note.body,
    noteType = note.noteType,
    checklist = conflictItems(),
    updatedAt = note.updatedAt,
    device = if (note.isDirty) DeviceName.current else note.lastEditedBy ?: DeviceName.current,
)

/** Which device made the last change to this note. */
fun NoteWithDetails.lastEditedOn(): String? =
    if (note.isDirty) DeviceName.current else note.lastEditedBy

/** Replaces text in every note that isn't trashed or private. Offers Undo. Returns the number of replacements. */
suspend fun MyKeepViewModel.replaceAcrossNotes(
    query: String,
    replacement: String,
    opts: EditingTools.FindOptions,
): Int {
    if (query.isEmpty()) return 0
    val notes = repository.getAllNotesOnce().filter { !it.note.isTrashed && !it.note.isPrivate }
    val before = mutableListOf<NoteWithDetails>()
    var total = 0
    for (n in notes) {
        val (title, c1) = EditingTools.replaceAll(n.note.title, query, replacement, opts)
        val (body, c2) = EditingTools.replaceAll(n.note.body, query, replacement, opts)
        var c3 = 0
        val items = n.sortedChecklist.map { item ->
            val (t, c) = EditingTools.replaceAll(item.text, query, replacement, opts)
            c3 += c
            item.copy(text = t)
        }
        val count = c1 + c2 + c3
        if (count == 0) continue
        before += n
        total += count
        repository.saveNoteEdits(n.note.copy(title = title, body = body), items, recordVersion = true, versionLabel = "Find & replace")
    }
    if (total > 0) {
        emitMessage(
            message = "Replaced $total in ${before.size} note${if (before.size == 1) "" else "s"}",
            actionLabel = "Undo",
            onAction = {
                viewModelScope.launch {
                    before.forEach { repository.saveNoteEdits(it.note, it.sortedChecklist, recordVersion = true, versionLabel = "Undo find & replace") }
                }
            },
        )
    }
    return total
}

/** Settles a sync conflict and clears it on every device. */
fun MyKeepViewModel.resolveConflict(noteId: String, choice: ConflictChoice) {
    viewModelScope.launch {
        val details = repository.getNoteOnce(noteId) ?: return@launch
        val other = SyncConflict.parse(details.note.conflictJson)
        val note = details.note.copy(conflictJson = null)
        fun items(list: List<SyncConflict.Item>) = list.mapIndexed { i, it ->
            ChecklistItemEntity(noteId = noteId, text = it.text, isChecked = it.isChecked, indentLevel = it.indentLevel, sortOrder = i)
        }
        when {
            other == null || choice == ConflictChoice.MINE ->
                repository.saveNoteEdits(note, details.sortedChecklist, recordVersion = false)
            choice == ConflictChoice.THEIRS ->
                repository.saveNoteEdits(
                    note.copy(title = other.title, body = other.body, noteType = other.noteType),
                    items(other.checklist), recordVersion = true, versionLabel = "Used the version from ${other.device}",
                )
            choice == ConflictChoice.MERGE ->
                repository.saveNoteEdits(
                    note.copy(
                        title = details.note.title.ifBlank { other.title },
                        body = SyncConflict.mergeText(details.note.body, other.body),
                    ),
                    items(SyncConflict.mergeItems(details.conflictItems(), other.checklist)),
                    recordVersion = true, versionLabel = "Merged both versions",
                )
            else -> {
                repository.saveNoteEdits(note, details.sortedChecklist, recordVersion = false)
                repository.createNote(
                    title = "${other.title.ifBlank { "Untitled" }} (from ${other.device})",
                    body = other.body,
                    noteType = other.noteType,
                    checklistItems = other.checklist.map { ChecklistSnapshotItem(it.text, it.isChecked, it.indentLevel) },
                )
            }
        }
        emitMessage(
            when (choice) {
                ConflictChoice.MINE -> "Kept this version"
                ConflictChoice.THEIRS -> "Used the other version"
                ConflictChoice.BOTH -> "Kept both as separate notes"
                ConflictChoice.MERGE -> "Merged both versions"
            }
        )
    }
}

fun MyKeepViewModel.togglePinInTag(noteId: String, tagId: String, tagName: String) {
    viewModelScope.launch {
        val pinned = repository.togglePinnedInTag(noteId, tagId)
        emitMessage(if (pinned) "Pinned in “$tagName”" else "Unpinned from “$tagName”")
    }
}

fun MyKeepViewModel.updateEditorPrefs(
    spellCheck: Boolean? = null,
    autoCapitalize: Boolean? = null,
    hidePreviews: Boolean? = null,
    autoLockMinutes: Int? = null,
    noteFontScale: Float? = null,
    noteFontWeight: Int? = null,
) {
    viewModelScope.launch {
        spellCheck?.let { preferencesRepository.setSpellCheck(it) }
        autoCapitalize?.let { preferencesRepository.setAutoCapitalize(it) }
        hidePreviews?.let { preferencesRepository.setHidePreviews(it) }
        autoLockMinutes?.let { preferencesRepository.setAutoLockMinutes(it) }
        noteFontScale?.let { preferencesRepository.setNoteFontScale(it) }
        noteFontWeight?.let { preferencesRepository.setNoteFontWeight(it) }
    }
}

fun MyKeepViewModel.setWeeklyBackup(context: Context, on: Boolean, folder: String? = null) {
    viewModelScope.launch {
        preferencesRepository.setBackupWeekly(on)
        folder?.takeIf { it.isNotBlank() }?.let { preferencesRepository.setBackupFolder(it.trim()) }
        DriveExtras.scheduleWeeklyBackup(context.applicationContext, on)
    }
}

/** The CSV table of a list or text note (item, quantity, unit, price, line total, done). */
fun NoteWithDetails.sheetCsv(): String = SheetExport.toCsv(
    SheetExport.table(
        SheetExport.rows(
            isChecklist = note.noteType == NoteType.CHECKLIST,
            body = note.body,
            items = sortedChecklist.map { it.text to it.isChecked },
        )
    )
)

/** A share sheet with the note's table as a .csv file. */
fun NoteWithDetails.csvShareIntent(context: Context): Intent {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val safe = note.title.ifBlank { "MyKeep list" }.replace(Regex("[^\\p{L}\\p{N} _-]"), "").take(60).ifBlank { "list" }
    val file = File(dir, "$safe.csv").apply { writeText(sheetCsv()) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    return Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, note.title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        "Share as CSV",
    )
}

/** What "Good morning" reads: today's reminders and today's open daily-checklist items. */
suspend fun MyKeepViewModel.morningBriefingText(now: Long = System.currentTimeMillis()): String {
    val all = repository.getAllNotesOnce().filter { !it.note.isTrashed && !it.note.isPrivate }
    val reminders = all.mapNotNull { n -> n.note.reminderTimeMillis?.let { MorningBriefing.Reminder(n.note.title, it) } }
    val daily = com.example.domain.DailyNote.findToday(all, now)
    return MorningBriefing.text(reminders, daily?.sortedChecklist?.filter { !it.isChecked }?.map { it.text }, now)
}

/**
 * Opens (or makes) today's agenda note from the phone's calendars, adding events that aren't in it
 * yet. Returns the note id, or null without calendar access.
 */
suspend fun MyKeepViewModel.openOrCreateAgendaNote(context: Context, now: Long = System.currentTimeMillis()): String? {
    if (!hasCalendarReadPermission()) return null
    val dayStart = java.util.Calendar.getInstance().apply {
        timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    val events = withContext(Dispatchers.IO) { EventNotes.eventsBetween(context, dayStart, dayStart + 86_400_000L) }
        .map { AgendaNote.Event(it.eventId.toString() + ":" + it.startMillis, it.title, it.startMillis, it.endMillis, it.isAllDay, it.location) }
    val key = AgendaNote.key(now)
    val existing = repository.getAllNotesOnce().firstOrNull { it.note.sourceFingerprint == key && !it.note.isTrashed }
    if (existing != null) {
        val (body, added) = AgendaNote.refresh(existing.note.body, events)
        if (added > 0) {
            repository.saveNoteEdits(existing.note.copy(body = body), existing.sortedChecklist, recordVersion = true, versionLabel = "Added $added calendar events")
            emitMessage("Added $added new event${if (added == 1) "" else "s"} to today's agenda")
        }
        return existing.note.id
    }
    return repository.createNote(title = AgendaNote.title(now), body = AgendaNote.body(events), sourceFingerprint = key)
}
