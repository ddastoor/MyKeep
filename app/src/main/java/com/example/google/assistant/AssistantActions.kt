package com.example.google.assistant

import com.example.connect.automation.AutomationCommand
import com.example.connect.automation.AutomationExecutor
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import java.util.Locale

/**
 * "Hey Google" voice commands (Android App Actions, declared in res/xml/shortcuts.xml):
 * - "Hey Google, add milk and eggs to my grocery list in MyKeep" (actions.intent.UPDATE_ITEM_LIST)
 * - "Hey Google, create a packing list in MyKeep" (actions.intent.CREATE_ITEM_LIST)
 * - "Hey Google, open my trip plan in MyKeep" (actions.intent.GET_THING)
 */
object AssistantActions {
    const val ACTION_ADD_TO_LIST = "com.example.mykeep.action.ASSISTANT_ADD_TO_LIST"
    const val ACTION_CREATE_LIST = "com.example.mykeep.action.ASSISTANT_CREATE_LIST"
    const val ACTION_OPEN_NOTE = "com.example.mykeep.action.ASSISTANT_OPEN_NOTE"

    /** Parameter keys from shortcuts.xml. */
    const val KEY_LIST_NAME = "itemListName"
    const val KEY_ITEM_NAME = "itemListElementName"
    const val KEY_THING_NAME = "name"

    data class Outcome(val noteId: String?, val message: String)

    private val fillerWords = setOf("my", "the", "a", "an", "list", "note", "notes", "checklist", "in", "mykeep", "keep")

    /** Lowercase words without filler, plurals reduced: "My Grocery List" and "groceries" both give "grocery". */
    fun normalize(name: String): String =
        name.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && it !in fillerWords }
            .joinToString(" ") { singular(it) }

    private fun singular(word: String): String = when {
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    /**
     * The note the user most likely meant by [spokenName]: an exact title match first, then a
     * title containing the words (or contained in them). Checklists win ties when [preferChecklist].
     * Trashed and vault-locked notes are never matched.
     */
    fun findNote(notes: List<NoteEntity>, spokenName: String, preferChecklist: Boolean): NoteEntity? {
        val wanted = normalize(spokenName)
        if (wanted.isBlank()) return null
        val candidates = notes.filter { !it.isTrashed && !it.isPrivate && it.title.isNotBlank() }
        fun score(note: NoteEntity): Int {
            val title = normalize(note.title)
            val base = when {
                title == wanted -> 100
                title.isEmpty() -> 0
                title.contains(wanted) || wanted.contains(title) -> 60
                wanted.split(" ").all { w -> title.split(" ").any { it.startsWith(w) } } -> 40
                else -> 0
            }
            if (base == 0) return 0
            val typeBonus = if (preferChecklist && note.noteType == NoteType.CHECKLIST) 5 else 0
            val archivedPenalty = if (note.isArchived) 3 else 0
            return base + typeBonus - archivedPenalty
        }
        return candidates
            .map { it to score(it) }
            .filter { it.second > 0 }
            .maxWithOrNull(compareBy<Pair<NoteEntity, Int>> { it.second }.thenBy { it.first.updatedAt })
            ?.first
    }

    /** "milk, eggs and bread" -> [milk, eggs, bread]. */
    fun splitItems(spoken: String): List<String> =
        spoken.split(Regex(",|\\band\\b|\\bplus\\b|&", RegexOption.IGNORE_CASE))
            .map { it.trim().trim('.') }
            .filter { it.isNotEmpty() }
            .map { it.replaceFirstChar { c -> c.uppercase() } }

    /** A tidy title for a list created by voice: "grocery" -> "Grocery list". */
    fun titleFor(spokenName: String): String {
        val name = spokenName.trim().ifBlank { "List" }
        val titled = name.replaceFirstChar { it.uppercase() }
        return if (titled.contains("list", ignoreCase = true)) titled else "$titled list"
    }

    suspend fun addToList(repository: NotesRepository, listName: String?, itemText: String?): Outcome {
        val items = splitItems(itemText.orEmpty())
        val notes = repository.getAllNotesOnce().map { it.note }
        val name = listName?.takeIf { it.isNotBlank() }
        val target = name?.let { findNote(notes, it, preferChecklist = true) }
        if (items.isEmpty()) {
            return Outcome(target?.id, if (target != null) "Opened ${target.title}" else "Say what to add, e.g. \"add milk to my grocery list\".")
        }
        val executor = AutomationExecutor(repository)
        val command = if (target != null) {
            AutomationCommand.AppendToNote(noteId = target.id, noteTitle = null, text = "", items = items, createIfMissing = false)
        } else {
            AutomationCommand.CreateNote(
                title = titleFor(name ?: "Shopping"),
                text = "",
                items = items,
                asChecklist = true,
                tagPaths = emptyList(),
                colorKey = "DEFAULT",
                pinned = false,
            )
        }
        val result = executor.execute(command).getOrNull() ?: return Outcome(null, "Couldn't add to that list.")
        val what = if (items.size == 1) items.single() else "${items.size} items"
        return Outcome(result.noteId, "Added $what to ${result.noteTitle.ifBlank { "your list" }}")
    }

    suspend fun createList(repository: NotesRepository, listName: String?, itemText: String?): Outcome {
        val items = splitItems(itemText.orEmpty())
        val title = titleFor(listName ?: "New")
        val id = repository.createNote(
            title = title,
            noteType = NoteType.CHECKLIST,
            checklistItems = items.map { ChecklistSnapshotItem(it, false) },
        )
        repository.rejectIfExactDuplicate(id)?.let { return Outcome(it.note.id, "You already have this list: ${it.note.title}") }
        return Outcome(id, "Created $title")
    }

    suspend fun openNote(repository: NotesRepository, name: String?): Outcome {
        val notes = repository.getAllNotesOnce().map { it.note }
        val found = name?.let { findNote(notes, it, preferChecklist = false) }
        return if (found != null) Outcome(found.id, "Opened ${found.title}")
        else Outcome(null, "No note called \"${name.orEmpty()}\"")
    }
}
