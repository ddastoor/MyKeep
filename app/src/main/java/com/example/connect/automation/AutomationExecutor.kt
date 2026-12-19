package com.example.connect.automation

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository

class NoteNotFoundException(message: String) : Exception(message)

data class AutomationOutcome(val noteId: String, val noteTitle: String, val summary: String)

/** Applies automation commands to the notes database. */
class AutomationExecutor(private val repository: NotesRepository) {

    suspend fun execute(command: AutomationCommand): Result<AutomationOutcome> = runCatching {
        when (command) {
            is AutomationCommand.CreateNote -> create(command)
            is AutomationCommand.AppendToNote -> append(command)
        }
    }

    private suspend fun create(cmd: AutomationCommand.CreateNote): AutomationOutcome {
        val tagIds = cmd.tagPaths.mapNotNull { repository.ensureTagPath(it)?.id }
        val checklist = cmd.asChecklist && cmd.items.isNotEmpty()
        val body = if (checklist) {
            cmd.text
        } else {
            listOf(cmd.text, cmd.items.joinToString("\n") { "- $it" }).filter { it.isNotBlank() }.joinToString("\n\n")
        }
        val id = repository.createNote(
            title = cmd.title,
            body = body,
            noteType = if (checklist) NoteType.CHECKLIST else NoteType.TEXT,
            colorKey = cmd.colorKey,
            checklistItems = if (checklist) cmd.items.map { ChecklistSnapshotItem(it, false) } else emptyList(),
            tagIds = tagIds,
        )
        repository.rejectIfExactDuplicate(id)?.let {
            return AutomationOutcome(it.note.id, it.note.title, "Rejected: identical to an existing note")
        }
        if (cmd.pinned) repository.updateNoteFlags(listOf(id), isPinned = true)
        return AutomationOutcome(id, cmd.title, "Created note")
    }

    private suspend fun append(cmd: AutomationCommand.AppendToNote): AutomationOutcome {
        val target = when {
            cmd.noteId != null -> repository.getNoteOnce(cmd.noteId)?.takeIf { !it.note.isTrashed && !it.note.isPrivate }
            else -> repository.getAllNotesOnce()
                .filter { !it.note.isTrashed && !it.note.isPrivate && it.note.title.trim().equals(cmd.noteTitle, ignoreCase = true) }
                .maxByOrNull { it.note.updatedAt }
        }
        if (target == null) {
            if (cmd.noteId != null || !cmd.createIfMissing) {
                throw NoteNotFoundException("No note found to add to.")
            }
            val created = create(
                AutomationCommand.CreateNote(
                    title = cmd.noteTitle.orEmpty(),
                    text = cmd.text,
                    items = cmd.items,
                    asChecklist = cmd.items.isNotEmpty(),
                    tagPaths = emptyList(),
                    colorKey = "DEFAULT",
                    pinned = false,
                )
            )
            return created.copy(summary = "Created note (no note had that title)")
        }

        val note = target.note
        val existing = target.sortedChecklist
        return if (note.noteType == NoteType.CHECKLIST) {
            val newTexts = cmd.items.ifEmpty { listOf(cmd.text) }
            val added = newTexts.mapIndexed { i, text ->
                ChecklistItemEntity(noteId = note.id, text = text, sortOrder = existing.size + i)
            }
            val body = if (cmd.items.isNotEmpty() && cmd.text.isNotBlank()) appendText(note.body, cmd.text) else note.body
            repository.saveNoteEdits(note.copy(body = body), existing + added, recordVersion = true, versionLabel = "Added by automation")
            AutomationOutcome(note.id, note.title, "Added ${added.size} item(s)")
        } else {
            val addition = listOf(cmd.text, cmd.items.joinToString("\n") { "- $it" }).filter { it.isNotBlank() }.joinToString("\n")
            repository.saveNoteEdits(
                note.copy(body = appendText(note.body, addition)),
                existing,
                recordVersion = true,
                versionLabel = "Added by automation",
            )
            AutomationOutcome(note.id, note.title, "Added text")
        }
    }

    private fun appendText(body: String, addition: String): String =
        if (body.isBlank()) addition else body.trimEnd() + "\n" + addition
}
