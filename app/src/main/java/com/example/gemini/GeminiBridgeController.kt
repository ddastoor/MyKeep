package com.example.gemini

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.data.vault.VaultSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Where the user is in the round trip; kept in the view model so it survives a trip to Gemini. */
data class GeminiBridgeState(
    /** Notes picked for this round trip; null means every note in Notes (not Archive or Trash). */
    val noteIds: Set<String>? = null,
    val task: GeminiTask = GeminiTask.SUMMARIZE,
    val input: String = "",
    val includePrivate: Boolean = false,
    /** The message(s) ready to share, once built. */
    val parts: List<GeminiPart> = emptyList(),
    val sentParts: Set<Int> = emptySet(),
    /** How many private notes went into [parts]. */
    val privateSent: Int = 0,
    /** Set when the parts were shared, so a copied reply is noticed when the user comes back. */
    val awaitingReplySince: Long? = null,
    val plan: GeminiPlan? = null,
    val parseError: String? = null,
)

/** Which notes a round trip would send, split into the ones that can go and the private ones. */
data class GeminiSelection(
    val shareable: List<NoteWithDetails>,
    val private: List<NoteWithDetails>,
) {
    val sensitive: List<NoteWithDetails> get() = private.filter { it.note.isSensitive }
    val vaultLocked: List<NoteWithDetails> get() = private.filter { !it.note.isSensitive }
}

/** What applying a plan changed, so it can be undone in one go. */
data class GeminiUndo(
    val label: String,
    val editedBefore: List<NoteWithDetails>,
    val addedTags: List<Pair<String, String>>,
    val createdIds: List<String>,
    /** Archived note id to whether it was pinned before. */
    val archived: List<Pair<String, Boolean>>,
) {
    val count: Int get() = editedBefore.size + createdIds.size + archived.size +
        addedTags.map { it.first }.filter { id -> editedBefore.none { it.note.id == id } }.distinct().size
}

class GeminiBridgeController(
    private val repository: NotesRepository,
    private val vault: StateFlow<VaultSession.State> = VaultSession.state,
    private val closeNote: (String) -> Unit = VaultSession::closeNote,
) {
    private val _state = MutableStateFlow(GeminiBridgeState())
    val state: StateFlow<GeminiBridgeState> = _state.asStateFlow()

    /** Sensitive notes this bridge opened with their password; closed again when it is done with them. */
    private val openedHere = mutableSetOf<String>()

    /** Starts a new round trip with [noteIds], or every note when null. */
    fun start(noteIds: Collection<String>?) {
        closeOpenedNotes()
        _state.value = GeminiBridgeState(noteIds = noteIds?.toSet())
    }

    fun setTask(task: GeminiTask) = _state.update { it.copy(task = task, parts = emptyList(), sentParts = emptySet()) }
    fun setInput(input: String) = _state.update { it.copy(input = input, parts = emptyList(), sentParts = emptySet()) }
    fun setIncludePrivate(include: Boolean) =
        _state.update { it.copy(includePrivate = include, parts = emptyList(), sentParts = emptySet()) }

    suspend fun selection(): GeminiSelection {
        val ids = _state.value.noteIds
        val notes = repository.getAllNotesOnce().filter { d ->
            !d.note.isTrashed && if (ids == null) !d.note.isArchived else d.note.id in ids
        }.sortedWith(compareByDescending<NoteWithDetails> { it.note.isPinned }.thenByDescending { it.note.updatedAt })
        return GeminiSelection(
            shareable = notes.filterNot { it.note.isPrivate },
            private = notes.filter { it.note.isPrivate },
        )
    }

    /** True when the note's text can be read right now (not private, or its key is open). */
    fun isReadable(note: NoteEntity): Boolean = !note.isPrivate || vault.value.keyFor(note) != null

    /** Remembers that the bridge opened [noteId] with its password, so it is closed again afterwards. */
    fun markOpened(noteId: String) {
        openedHere += noteId
    }

    /**
     * Builds the message(s) for Gemini. Private notes are added only when the user chose to
     * include them, and only those that are open now (the UI asks for each one's password first);
     * sensitive notes opened for this are closed again once their text is in the message.
     */
    suspend fun prepare(): List<GeminiPart> {
        val s = _state.value
        val selection = selection()
        val privateNotes = if (s.includePrivate) {
            selection.private.filter { isReadable(it.note) }.mapNotNull { repository.getNoteOnce(it.note.id) }
        } else emptyList()
        closeOpenedNotes()
        val notes = (selection.shareable + privateNotes)
        if (notes.isEmpty()) return emptyList()
        val tags = if (s.task == GeminiTask.ORGANIZE) repository.getAllTagsOnce().map { it.name }.distinct().sorted() else emptyList()
        val parts = GeminiPrompt.build(notes, s.task, s.input, tags)
        _state.update { it.copy(parts = parts, sentParts = emptySet(), privateSent = privateNotes.size) }
        return parts
    }

    fun markSent(partNumber: Int, now: Long = System.currentTimeMillis()) =
        _state.update { it.copy(sentParts = it.sentParts + partNumber, awaitingReplySince = now) }

    /** True while a reply is expected (shared within the last 6 hours). */
    fun isAwaitingReply(now: Long = System.currentTimeMillis()): Boolean {
        val since = _state.value.awaitingReplySince ?: return false
        return now - since < 6 * 60 * 60 * 1000L
    }

    /** Reads Gemini's reply and matches it to the notes. Returns the plan, or null with [GeminiBridgeState.parseError] set. */
    suspend fun importReply(text: String): GeminiPlan? {
        return when (val result = GeminiReplyParser.parse(text)) {
            is GeminiParseResult.Failure -> {
                _state.update { it.copy(plan = null, parseError = result.reason) }
                null
            }
            is GeminiParseResult.Success -> {
                val plan = GeminiPlan.resolve(result.reply, repository.getAllNotesOnce())
                _state.update { it.copy(plan = plan, parseError = null, awaitingReplySince = null) }
                plan
            }
        }
    }

    /** Matches the reply to the notes again, e.g. after a private note was unlocked for review. */
    suspend fun refreshPlan() {
        val plan = _state.value.plan ?: return
        val notes = repository.getAllNotesOnce()
        val byId = notes.associateBy { it.note.id }
        val refreshed = plan.changes.mapNotNull { change ->
            when (change) {
                is GeminiChange.Edit -> byId[change.target.note.id]?.let { change.copy(target = it) }
                is GeminiChange.Archive -> byId[change.target.note.id]?.let { change.copy(target = it) }
                is GeminiChange.Create -> change
            }
        }
        _state.update { it.copy(plan = plan.copy(changes = refreshed)) }
    }

    fun clearReply() {
        closeOpenedNotes()
        _state.update { it.copy(plan = null, parseError = null) }
    }

    /**
     * Applies the chosen changes. Every edited note gets a "Before Gemini" entry in its history
     * first, so each note can also be rolled back on its own later. Changes to private notes that
     * aren't open are skipped.
     */
    suspend fun apply(changes: List<GeminiChange>): GeminiUndo {
        val label = "Gemini: ${_state.value.task.label}"
        val editedBefore = mutableListOf<NoteWithDetails>()
        val addedTags = mutableListOf<Pair<String, String>>()
        val created = mutableListOf<String>()
        val archived = mutableListOf<Pair<String, Boolean>>()

        suspend fun tagIds(paths: List<String>): List<String> =
            paths.mapNotNull { repository.ensureTagPath(it)?.id }.distinct()

        changes.forEach { change ->
            when (change) {
                is GeminiChange.Edit -> {
                    val current = repository.getNoteOnce(change.target.note.id) ?: return@forEach
                    if (current.note.isTrashed || !isReadable(current.note)) return@forEach
                    if (change.changesContent) {
                        repository.recordSnapshot(current.note.id, "Before Gemini")
                        val newItems = change.newItems
                        val noteType = when {
                            newItems == null -> current.note.noteType
                            newItems.isEmpty() -> NoteType.TEXT
                            else -> NoteType.CHECKLIST
                        }
                        val items = newItems?.mapIndexed { index, item ->
                            ChecklistItemEntity(noteId = current.note.id, text = item.text, isChecked = item.done, sortOrder = index)
                        } ?: current.sortedChecklist
                        repository.saveNoteEdits(
                            note = current.note.copy(
                                title = change.newTitle ?: current.note.title,
                                body = change.newBody ?: current.note.body,
                                noteType = noteType,
                            ),
                            checklistItems = items,
                            recordVersion = true,
                            versionLabel = label,
                        )
                        editedBefore += current
                    }
                    val existing = current.tags.map { it.id }.toSet()
                    tagIds(change.addTags).filter { it !in existing }.forEach { tagId ->
                        repository.toggleTagOnNote(current.note.id, tagId, attach = true)
                        addedTags += current.note.id to tagId
                    }
                }
                is GeminiChange.Create -> {
                    val c = change.note
                    val id = repository.createNote(
                        title = c.title,
                        body = c.body,
                        noteType = if (c.items.isNotEmpty()) NoteType.CHECKLIST else NoteType.TEXT,
                        checklistItems = c.items.map { ChecklistSnapshotItem(it.text, it.done) },
                        tagIds = tagIds(c.tags),
                    )
                    // Same exact-duplicate guard as every other way a note is made.
                    if (repository.rejectIfExactDuplicate(id) != null) return@forEach
                    repository.recordSnapshot(id, label)
                    created += id
                }
                is GeminiChange.Archive -> {
                    val current = repository.getNoteOnce(change.target.note.id)?.note ?: return@forEach
                    if (current.isArchived || current.isTrashed) return@forEach
                    repository.updateNoteFlags(listOf(current.id), isArchived = true, isPinned = false)
                    archived += current.id to current.isPinned
                }
            }
        }
        closeOpenedNotes()
        _state.update { it.copy(plan = null, parseError = null) }
        return GeminiUndo(label, editedBefore, addedTags, created, archived)
    }

    /** Puts everything [undo] changed back: edits restored, tags removed, new notes to Trash, archived notes back. */
    suspend fun undo(undo: GeminiUndo) {
        undo.editedBefore.forEach { before ->
            repository.saveNoteEdits(
                note = before.note,
                checklistItems = before.sortedChecklist,
                recordVersion = true,
                versionLabel = "Undid ${undo.label}",
            )
        }
        undo.addedTags.forEach { (noteId, tagId) -> repository.toggleTagOnNote(noteId, tagId, attach = false) }
        if (undo.createdIds.isNotEmpty()) repository.updateNoteFlags(undo.createdIds, isTrashed = true)
        undo.archived.forEach { (id, wasPinned) ->
            repository.updateNoteFlags(listOf(id), isArchived = false, isPinned = wasPinned)
        }
    }

    /** Closes the sensitive notes this bridge opened, so none stays open after the round trip. */
    fun closeOpenedNotes() {
        openedHere.forEach(closeNote)
        openedHere.clear()
    }
}
