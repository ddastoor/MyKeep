package com.example.connect.wear

import android.content.Context
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.repository.NotesRepository
import com.example.wearprotocol.WearChecklist
import com.example.wearprotocol.WearCodec
import com.example.wearprotocol.WearCommand
import com.example.wearprotocol.WearItem
import com.example.wearprotocol.WearPaths
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/** Phone side of the Wear OS companion: sends checklists to the watch and applies the watch's changes. */
object WearBridge {
    private const val MAX_LISTS = 30
    private const val MAX_ITEMS = 100

    @Volatile
    private var lastPublished: String? = null

    /** Checklists the watch shows: active, not in the vault, pinned first, then most recently changed. */
    fun checklistsForWatch(notes: List<NoteWithDetails>): List<WearChecklist> =
        notes.asSequence()
            .filter { !it.note.isTrashed && !it.note.isArchived && !it.note.isPrivate }
            .filter { it.note.noteType == NoteType.CHECKLIST && it.checklistItems.isNotEmpty() }
            .sortedWith(compareByDescending<NoteWithDetails> { it.note.isPinned }.thenByDescending { it.note.updatedAt })
            .take(MAX_LISTS)
            .map { d ->
                WearChecklist(
                    id = d.note.id,
                    title = d.note.title.ifBlank { d.sortedChecklist.first().text },
                    colorKey = d.note.colorKey,
                    pinned = d.note.isPinned,
                    items = d.sortedChecklist.take(MAX_ITEMS).map { WearItem(it.id, it.text, it.isChecked, it.indentLevel) },
                )
            }
            .toList()

    /** Sends the current checklists to any connected watch. Quietly does nothing without Play services or a watch. */
    suspend fun publish(context: Context, notes: List<NoteWithDetails>, force: Boolean = false) = withContext(Dispatchers.IO) {
        val lists = checklistsForWatch(notes)
        val payload = WearCodec.encodeChecklists(lists, generatedAt = 0L)
        if (!force && payload == lastPublished) return@withContext
        runCatching {
            val request = PutDataMapRequest.create(WearPaths.CHECKLISTS_PATH).apply {
                dataMap.putString(WearPaths.KEY_PAYLOAD, payload)
                // A changing timestamp makes a forced publish reach the watch even when nothing changed.
                dataMap.putLong("at", System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(request).await()
            lastPublished = payload
        }
    }

    /** Applies one command from the watch. Returns true when notes changed. */
    suspend fun apply(repository: NotesRepository, command: WearCommand): Boolean = when (command) {
        is WearCommand.Toggle -> {
            val d = repository.getNoteOnce(command.noteId)
            val item = d?.checklistItems?.firstOrNull { it.id == command.itemId }
            if (d == null || item == null || d.note.isPrivate || item.isChecked == command.checked) {
                false
            } else {
                repository.toggleChecklistItem(command.noteId, command.itemId)
                true
            }
        }
        is WearCommand.AddItem -> {
            val d = repository.getNoteOnce(command.noteId)
            val text = command.text.trim()
            if (d == null || d.note.isPrivate || d.note.isTrashed || text.isEmpty()) {
                false
            } else {
                val items = d.sortedChecklist
                repository.saveNoteEdits(
                    d.note,
                    items + ChecklistItemEntity(noteId = d.note.id, text = text, sortOrder = items.size),
                    recordVersion = true,
                    versionLabel = "Added from watch",
                )
                true
            }
        }
        is WearCommand.NewNote -> {
            val text = command.text.trim()
            if (text.isEmpty()) {
                false
            } else {
                val id = repository.createNote(title = "", body = text, noteType = NoteType.TEXT)
                // Same text dictated twice: keep only the original (SHA-256 duplicate guard).
                repository.rejectIfExactDuplicate(id)
                true
            }
        }
        WearCommand.RequestSync -> false
    }
}
