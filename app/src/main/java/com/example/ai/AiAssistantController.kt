package com.example.ai

import com.example.data.local.AttachmentEntity
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The AI tools' view of the notes database. Reminders go through [scheduleReminder] so alarms are set too. */
class RepositoryAiPort(
    private val repository: NotesRepository,
    private val scheduleReminder: suspend (noteId: String, at: Long?) -> Unit,
    /** Whether a private note's key is open now; the vault session by default. */
    private val canOpen: (com.example.data.local.NoteEntity) -> Boolean = { n -> com.example.data.vault.VaultSession.state.value.let { s -> s.keyFor(n) != null || (n.sensitiveKey == null && s.unlocked) } },
    /** Mark done; the app passes its runner (with notifications), tests use the plain database rule. */
    private val markDone: (suspend (String) -> Unit)? = null,
    private val loadSearches: suspend () -> List<com.example.domain.SavedSearch> = { emptyList() },
    private val storeSearches: suspend (List<com.example.domain.SavedSearch>) -> Unit = {},
    private val loadSettings: suspend () -> Map<String, String> = { emptyMap() },
    private val storeSetting: suspend (String, String) -> Unit = { _, _ -> },
    private val sync: suspend () -> String = { "Sync needs you to sign in with Google first (Sync screen)" },
    /** After a note's place changes: the app registers or removes its arrival alert. */
    private val placeChanged: suspend (String) -> Unit = {},
    private val stopShare: suspend (String) -> Unit = { id -> repository.rawDao.deleteSharedChecklist(id) },
    private val syncShare: suspend (String?) -> String = { "Shared lists need you to sign in with Google first (Shared lists screen)" },
    private val onExportNotes: suspend (String) -> String = { "Export isn't available here." },
    private val lockScreenSupported: Boolean = false,
    private val onSetLockScreen: suspend (String, Boolean) -> Unit = { id, pinned -> repository.setPinnedToLockScreen(id, pinned) },
    private val onDeleteForever: suspend (List<String>) -> Unit = {},
) : AiNotesPort {
    override suspend fun exportNotes(format: String): String = onExportNotes(format)
    override fun supportsLockScreen(): Boolean = lockScreenSupported
    override suspend fun setLockScreen(noteId: String, pinned: Boolean) = onSetLockScreen(noteId, pinned)
    override suspend fun setPlace(noteId: String, name: String?, address: String?, lat: Double?, lng: Double?, radiusMeters: Float) {
        repository.updateNote(noteId) {
            it.copy(locationName = name, locationAddress = address, locationLat = lat, locationLng = lng, locationRadiusMeters = radiusMeters, isGeofenceActive = false)
        }
        placeChanged(noteId)
    }
    override suspend fun sharedLists() = repository.rawDao.getSharedChecklists().map { Triple(it.noteId, it.sharedWith, it.isOwner) }
    override suspend fun stopSharing(noteId: String) = stopShare(noteId)
    override suspend fun syncShared(noteId: String?) = syncShare(noteId)
    override suspend fun settings() = loadSettings()
    override suspend fun setSetting(name: String, value: String) = storeSetting(name, value)
    override suspend fun syncNow() = sync()
    override suspend fun setWhenDone(noteId: String, choice: com.example.domain.WhenDone.Choice, expiresAt: Long?) =
        repository.rawDao.setWhenDone(noteId, choice.storedValue, expiresAt.takeIf { choice != com.example.domain.WhenDone.Choice.KEEP })
    override suspend fun markDone(noteId: String) {
        markDone?.let { return it(noteId) }
        val note = repository.getNoteOnce(noteId)?.note ?: return
        val now = System.currentTimeMillis()
        when (val d = com.example.domain.WhenDone.decide(note, now)) {
            com.example.domain.WhenDone.Decision.Archive -> repository.rawDao.archiveAsDone(noteId, now)
            is com.example.domain.WhenDone.Decision.StartCountdown -> repository.rawDao.setDone(noteId, now, d.destructAt)
            else -> repository.rawDao.setDone(noteId, now, null)
        }
    }
    override suspend fun setCover(noteId: String, coverKey: String?) { repository.updateNote(noteId, touch = false) { it.copy(coverKey = coverKey) } }
    override suspend fun savedSearches() = loadSearches()
    override suspend fun setSavedSearches(list: List<com.example.domain.SavedSearch>) = storeSearches(list)

    override suspend fun notes(): List<NoteWithDetails> = repository.getAllNotesOnce()
    override suspend fun tags(): List<TagEntity> = repository.getAllTagsOnce()
    override suspend fun ensureTag(path: String): TagEntity? = repository.ensureTagPath(path)

    override suspend fun create(title: String, body: String, items: List<String>, tagIds: List<String>, colorKey: String, pinned: Boolean, reminderAt: Long?): String {
        val id = repository.createNote(
            title = title,
            body = body,
            noteType = if (items.isNotEmpty()) NoteType.CHECKLIST else NoteType.TEXT,
            colorKey = colorKey,
            checklistItems = items.map { ChecklistSnapshotItem(it, false) },
            tagIds = tagIds,
        )
        repository.recordSnapshot(id, "Created by AI")
        if (pinned) repository.updateNoteFlags(listOf(id), isPinned = true)
        if (reminderAt != null) setReminder(id, reminderAt)
        return id
    }

    override suspend fun saveContent(before: NoteWithDetails, title: String, body: String, noteType: String, items: List<ChecklistItemEntity>, colorKey: String, label: String) {
        val current = repository.getNoteOnce(before.note.id)?.note ?: before.note
        repository.saveNoteEdits(
            note = current.copy(title = title, body = body, noteType = noteType, colorKey = colorKey),
            checklistItems = items.map { it.copy(noteId = current.id) },
            recordVersion = true,
            versionLabel = label,
        )
    }

    override suspend fun setTags(noteId: String, tagIds: List<String>) {
        val current = repository.getNoteOnce(noteId)?.tags?.map { it.id }?.toSet() ?: return
        (current - tagIds.toSet()).forEach { repository.toggleTagOnNote(noteId, it, attach = false) }
        (tagIds.toSet() - current).forEach { repository.toggleTagOnNote(noteId, it, attach = true) }
    }

    override suspend fun setReminder(noteId: String, at: Long?) {
        repository.setReminderTime(listOf(noteId), at)
        scheduleReminder(noteId, at)
    }

    override suspend fun setFlags(noteId: String, pinned: Boolean?, archived: Boolean?, trashed: Boolean?) {
        repository.updateNoteFlags(listOf(noteId), isPinned = pinned, isArchived = archived, isTrashed = trashed)
    }

    override suspend fun snapshot(noteId: String, label: String) = repository.recordSnapshot(noteId, label)

    override suspend fun merge(primaryId: String, otherIds: List<String>) { repository.mergeNotes(primaryId, otherIds) }

    override suspend fun restore(before: NoteWithDetails) {
        val current = repository.getNoteOnce(before.note.id) ?: return
        repository.saveNoteEdits(before.note, before.sortedChecklist, recordVersion = true, versionLabel = "Undid AI change")
        setTags(before.note.id, before.tags.map { it.id })
        // Attachments moved to another note come back here.
        before.attachments.filter { a -> current.attachments.none { it.id == a.id } }.forEach { repository.addAttachment(it.copy(noteId = before.note.id)) }
        if (current.note.reminderTimeMillis != before.note.reminderTimeMillis) scheduleReminder(before.note.id, before.note.reminderTimeMillis)
        val b = before.note
        val c = current.note
        if (b.locationLat != c.locationLat || b.locationLng != c.locationLng || b.locationRadiusMeters != c.locationRadiusMeters) {
            repository.updateNote(b.id, touch = false) { it.copy(isGeofenceActive = false) }
            placeChanged(b.id)
        }
    }

    override suspend fun createWith(title: String, body: String, noteType: String, items: List<ChecklistSnapshotItem>, tagIds: List<String>, colorKey: String, label: String, locked: Boolean): String {
        val id = repository.createNote(title = title, body = body, noteType = noteType, colorKey = colorKey, checklistItems = items, tagIds = tagIds, isLocked = locked)
        repository.recordSnapshot(id, label)
        return id
    }

    override suspend fun copyAttachments(attachments: List<AttachmentEntity>, toNoteId: String) {
        val existing = repository.getNoteOnce(toNoteId)?.attachments.orEmpty()
        com.example.domain.NoteContentHash.deduplicateAttachments(existing, attachments)
            .forEach { repository.addAttachment(it.copy(id = java.util.UUID.randomUUID().toString(), noteId = toNoteId)) }
    }

    override suspend fun deleteForever(ids: List<String>) {
        ids.forEach { repository.deleteNotePermanently(it) }
        if (ids.isNotEmpty()) onDeleteForever(ids)
    }
    override suspend fun updateTag(tagId: String, name: String, parentId: String?) {
        val t = repository.getAllTagsOnce().firstOrNull { it.id == tagId } ?: return
        repository.renameOrReparentTag(tagId, name, parentId, t.colorHex)
    }
    override suspend fun deleteTag(tagId: String) = repository.deleteTagSafely(tagId)
    override suspend fun lock(noteId: String): Boolean = repository.updateNoteFlags(listOf(noteId), isLocked = true)

    override suspend fun templates() = repository.templatesFlow.first()
    override suspend fun saveTemplate(t: com.example.data.local.NoteTemplateEntity) = repository.saveCustomTemplate(t)
    override suspend fun deleteTemplate(id: String) = repository.deleteTemplate(id)
    override suspend fun setRepeat(noteId: String, recurrence: com.example.domain.Recurrence?) = repository.setRecurrence(noteId, recurrence)
    override suspend fun togglePinInTag(noteId: String, tagId: String) { repository.togglePinnedInTag(noteId, tagId) }
    override suspend fun createHabit(name: String): String =
        repository.createNote(title = name.trim(), body = "", sourceFingerprint = com.example.domain.Insights.HABIT, colorKey = "GREEN")
    override suspend fun journal(): Pair<String, Boolean> {
        val now = System.currentTimeMillis()
        repository.findByFingerprint(com.example.domain.Insights.journalKey(now))?.takeIf { !it.isTrashed }?.let { return it.id to false }
        val tag = repository.ensureTagPath("Journal")
        val id = repository.createNote(
            title = com.example.domain.Insights.journalTitle(now), body = "${com.example.domain.Insights.journalPrompt(now)}\n\n",
            sourceFingerprint = com.example.domain.Insights.journalKey(now), tagIds = listOfNotNull(tag?.id),
        )
        return id to true
    }
    override suspend fun dailyNote(): Pair<String, Boolean> {
        val now = System.currentTimeMillis()
        val all = repository.getAllNotesOnce()
        com.example.domain.DailyNote.findToday(all, now)?.let { return it.note.id to false }
        val carried = com.example.domain.DailyNote.carryOver(com.example.domain.DailyNote.previous(all, now), "")
        val id = repository.createNote(
            title = com.example.domain.DailyNote.title(now), noteType = NoteType.CHECKLIST,
            checklistItems = carried.map { ChecklistSnapshotItem(it.text, false, it.indentLevel) },
            sourceFingerprint = com.example.domain.DailyNote.key(now),
        )
        return id to true
    }

    override fun isUnlockedNow(d: NoteWithDetails): Boolean = d.note.isPrivate && canOpen(d.note)

    override suspend fun moveAttachments(attachments: List<AttachmentEntity>, toNoteId: String) {
        attachments.forEach { repository.addAttachment(it.copy(noteId = toNoteId)) }
    }
}

/** A merge, split, move or plan waiting for the user's answer. */
class PendingApproval(val approval: AiApproval, internal val answer: CompletableDeferred<Boolean>)

sealed interface ChatEntry {
    val id: Long
    data class User(override val id: Long, val text: String, val images: Int) : ChatEntry
    /** [answeredBy] names the fallback model that answered because [busyModel] was busy. */
    data class Ai(override val id: Long, val text: String, val effects: TurnEffects, val undone: Boolean = false, val answeredBy: String? = null, val busyModel: String? = null, val usedBackupKey: Boolean = false, val retry: String? = null) : ChatEntry
    /** [retry] is the request to send again when the user taps Retry. */
    data class Error(override val id: Long, val text: String, val retry: String? = null) : ChatEntry
}

data class ChatState(
    val entries: List<ChatEntry> = emptyList(),
    /** What the assistant is doing right now, e.g. "Searching your notes…"; null when idle. */
    val busy: String? = null,
    /** Note the chat is about ("this note"), when opened from a note. */
    val context: AiAgent.Context? = null,
    /** Text to put in the prompt box when the screen opens. */
    val draft: String = "",
    /** A change or plan waiting for Apply / Run or Cancel. */
    val pending: PendingApproval? = null,
    /** "Include locked notes": off by default, for this chat only. */
    val includeLocked: Boolean = false,
    /** Notes ticked under replies; the next message acts on them ("summarise these"). */
    val selected: List<String> = emptyList(),
)

/**
 * The assistant chat, kept in the view model so it survives leaving the screen. It lives in
 * memory only and is wiped whenever the key locks.
 */
class AiAssistantController(
    private val keys: AiKeyStore,
    private val port: AiNotesPort,
    private val scope: CoroutineScope,
    /** Puts a note in the Private Vault; false when there's no vault set up. */
    private val lockNote: suspend (String) -> Boolean = { false },
    /** Shows a message, with an Open button when a note id is given. */
    private val onMessage: (String, String?) -> Unit = { _, _ -> },
    /** Shows a screen the assistant asked for (see [AiTools.SCREENS]). */
    private val openScreen: (String) -> Unit = {},
    /** Applies (or clears, with null) the home screen's colour filter. */
    private val applyColorFilter: (String?) -> Unit = {},
    /** Opens a capture flow the assistant asked for (see [AiTools.CAPTURE_ACTIONS]). */
    private val openCapture: (String) -> Unit = {},
    private val openNote: (String) -> Unit,
) {
    private val _state = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = _state.asStateFlow()
    private var history: List<AiMessage> = emptyList()
    private var nextId = 1L
    private var job: Job? = null

    init {
        scope.launch { keys.state.collect { if (!it.unlocked && (_state.value.entries.isNotEmpty() || history.isNotEmpty())) clear() } }
        scope.launch { keys.state.collect { if (it.unlocked) maybeWeeklyDigest() } }
    }

    // ---------------- AI tools ----------------
    /** The port the AI tools read notes from and approve suggestions through. */
    val notesPort: AiNotesPort get() = port

    /** Saves an AI tool's answer as a note; returns its id and whether it went into the vault. */
    suspend fun saveWorkflowNote(w: AiWorkflow, r: WorkflowResult, locked: Boolean): Pair<String, Boolean> {
        val id = port.create(r.title ?: w.label, r.text.orEmpty(), r.items.orEmpty(), emptyList(), "DEFAULT", false, null)
        return id to (locked && lockNote(id))
    }

    private var digestRunning = false
    /** Makes this week's digest note when it's due, the key is unlocked and the user turned it on. */
    fun maybeWeeklyDigest(now: Long = System.currentTimeMillis()) {
        val s = keys.state.value
        if (digestRunning || !AiWorkflows.digestDue(s.weeklyDigest, s.lastDigestAt, now)) return
        val cfg = keys.config() ?: return
        digestRunning = true
        scope.launch {
            try {
                val r = AiWorkflows.run(cfg, AiWorkflow.DIGEST, port.notes(), port.tags(), now = now)
                keys.markDigestMade(now)
                val (id, _) = saveWorkflowNote(AiWorkflow.DIGEST, r, false)
                onMessage("Your weekly digest is ready", id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: NothingToDo) {
                // Nothing written this week still counts as done.
                keys.markDigestMade(now)
            } catch (_: Exception) {
                // A failed call tries again the next time the key is unlocked.
            } finally {
                digestRunning = false
            }
        }
    }


    fun clear() {
        answer(false)
        job?.cancel()
        history = emptyList()
        _state.value = ChatState(context = _state.value.context)
    }

    fun setContext(context: AiAgent.Context?, draft: String = "") = _state.update { it.copy(context = context, draft = draft) }
    fun takeDraft(): String = _state.value.draft.also { d -> if (d.isNotEmpty()) _state.update { it.copy(draft = "") } }

    fun stop() {
        answer(false)
        job?.cancel()
    }

    fun setIncludeLocked(on: Boolean) = _state.update { it.copy(includeLocked = on) }

    /** Ticks or unticks notes under replies, for the next message. */
    fun setSelected(ids: List<String>, on: Boolean) = _state.update { s ->
        s.copy(selected = if (on) s.selected + ids.filterNot { it in s.selected } else s.selected - ids.toSet())
    }
    fun clearSelected() = _state.update { it.copy(selected = emptyList()) }

    /** Answers the approval card, if one is showing. */
    fun answer(ok: Boolean) {
        val p = _state.value.pending ?: return
        _state.update { it.copy(pending = null) }
        p.answer.complete(ok)
    }

    private suspend fun askApproval(approval: AiApproval): Boolean {
        val p = PendingApproval(approval, CompletableDeferred())
        _state.update { it.copy(pending = p) }
        return try { p.answer.await() } finally { _state.update { s -> if (s.pending === p) s.copy(pending = null) else s } }
    }

    fun send(text: String, images: List<AiImage> = emptyList()) {
        val cfg = keys.config() ?: return
        if (_state.value.busy != null) return
        val q = text.trim().ifEmpty { if (images.isNotEmpty()) "Read this image and save what matters as a note." else return }
        val selectedIds = _state.value.selected
        val shown = if (selectedIds.isEmpty()) q else "$q · ${selectedIds.size} selected note${if (selectedIds.size > 1) "s" else ""}"
        _state.update { it.copy(entries = it.entries + ChatEntry.User(nextId++, shown, images.size), busy = "Thinking…", selected = emptyList()) }
        job = scope.launch {
            try {
                val all = if (selectedIds.isEmpty()) emptyList() else port.notes()
                val selected = selectedIds.mapNotNull { id -> all.firstOrNull { it.note.id == id } }
                    .map { AiAgent.Context(it.note.id, if (it.note.isPrivate) "" else it.note.title.trim()) }
                val r = AiAgent.runTurn(cfg, history, q, if (_state.value.includeLocked) IncludeLockedPort(port) else port, images, _state.value.context, confirm = ::askApproval, selected = selected) { step -> _state.update { it.copy(busy = step) } }
                keys.addWishes(r.effects.wishes, q)
                // Keep the conversation short enough to stay cheap: the last 30 messages. A turn that
                // didn't finish is left out, so Retry starts it afresh.
                val kept = (if (r.incomplete != null) history else history + r.messages).takeLast(30).dropWhile { it !is AiMessage.User }
                history = kept
                val reply = r.reply.ifEmpty {
                    when {
                        r.effects.actions.isNotEmpty() -> "Done."
                        r.effects.sources.isNotEmpty() -> "Here they are."
                        else -> "…"
                    }
                }
                _state.update { it.copy(entries = it.entries + ChatEntry.Ai(nextId++, reply, r.effects, answeredBy = r.answeredBy, busyModel = cfg.model.takeIf { r.answeredBy != null }, usedBackupKey = r.usedBackupKey, retry = q.takeIf { r.incomplete != null }), busy = null) }
                r.effects.colorFilter?.let { applyColorFilter(it.ifEmpty { null }) }
                when {
                    r.effects.open != null -> openNote(r.effects.open!!)
                    r.effects.capture != null -> openCapture(r.effects.capture!!)
                    r.effects.screen != null -> openScreen(r.effects.screen!!)
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(entries = it.entries + ChatEntry.Error(nextId++, "Stopped."), busy = null) }
            } catch (e: Exception) {
                _state.update { it.copy(entries = it.entries + ChatEntry.Error(nextId++, e.message ?: "Something went wrong.", retry = q), busy = null) }
            }
        }
    }

    fun undo(entry: ChatEntry.Ai, onDone: () -> Unit = {}) {
        scope.launch {
            AiTools.undo(entry.effects, port)
            _state.update { s -> s.copy(entries = s.entries.map { if (it.id == entry.id) entry.copy(undone = true) else it }) }
            onDone()
        }
    }
}
