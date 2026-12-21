package com.example.data.repository

import com.example.google.contacts.ContactMentions
import com.example.data.local.AttachmentEntity
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.CrossAppSyncLogEntity
import com.example.data.local.MyKeepDao
import com.example.data.local.NoteContactEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteTagCrossRef
import com.example.data.local.NoteTemplateEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteVersionEntity
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.NoteContentHash
import com.example.domain.AutoArchive
import com.example.domain.NoteLinks
import com.example.domain.DuplicateFinder
import com.example.domain.GroceryAisles
import com.example.domain.Recurrence
import com.example.integrations.MeetingNoteDraft
import com.example.data.sharing.SharedChecklistSync
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import com.example.data.vault.VaultCrypto
import com.example.data.vault.VaultSealingDao
import com.example.data.vault.VaultSession
import com.example.data.vault.SensitiveNotes
import com.example.data.vault.canOpenAll
import com.example.data.vault.hasPlainLockedText
import com.example.data.vault.hasSealedText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

@JsonClass(generateAdapter = true)
data class ChecklistSnapshotItem(
    val text: String,
    val isChecked: Boolean,
    val indentLevel: Int = 0,
)

data class TagTreeNode(
    val tag: TagEntity,
    val depth: Int,
    val directNoteCount: Int,
    val totalNoteCount: Int,
    val breadcrumb: String,
    val children: List<TagTreeNode>,
)

/** What [NotesRepository.mergeNotes] changed, so the merge can be undone. */
data class MergeUndo(
    val primaryNote: NoteEntity,
    val primaryItems: List<ChecklistItemEntity>,
    val addedTagIds: Set<String>,
    val copiedAttachmentIds: List<String>,
    val trashedNoteIds: List<String>,
)

/** What [NotesRepository.mergeIntoNewNote] did, so it can be undone. */
data class SmartMergeUndo(
    val mergedNoteId: String,
    val trashedNoteIds: List<String>,
)

class NotesRepository(
    /** The database without vault sealing; for targeted updates that never rewrite note content. */
    val rawDao: MyKeepDao,
    private val vaultSession: StateFlow<VaultSession.State> = VaultSession.state,
) {
    /** Locked notes are stored encrypted; this view opens them while the vault is unlocked. */
    private val dao: MyKeepDao = VaultSealingDao(rawDao, vaultSession)

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val checklistListType = Types.newParameterizedType(List::class.java, ChecklistSnapshotItem::class.java)
    private val checklistAdapter = moshi.adapter<List<ChecklistSnapshotItem>>(checklistListType)

    val allNotesFlow: Flow<List<NoteWithDetails>> = dao.observeAllNotesWithDetails()
    val allTagsFlow: Flow<List<TagEntity>> = dao.observeAllTags()
    val templatesFlow: Flow<List<NoteTemplateEntity>> = dao.observeTemplates()
    val syncLogsFlow: Flow<List<CrossAppSyncLogEntity>> = dao.observeSyncLogs()

    fun observeNote(noteId: String): Flow<NoteWithDetails?> = dao.observeNoteById(noteId)

    suspend fun getNoteOnce(noteId: String): NoteWithDetails? = dao.getNoteByIdOnce(noteId)

    suspend fun getAllNotesOnce(): List<NoteWithDetails> = dao.getAllNotesWithDetailsOnce()

    /** Notes exactly as stored, locked ones still encrypted. Only for copies that leave the device (Drive). */
    suspend fun getAllNotesStoredOnce(): List<NoteWithDetails> = rawDao.getAllNotesWithDetailsOnce()

    // Vault encryption
    /**
     * Encrypts the text of locked notes that is still stored in the clear (notes locked while the
     * vault was closed, and everything locked before encryption existed), and decrypts notes that
     * were unlocked elsewhere. Needs the vault key; returns how many notes changed.
     */
    suspend fun sealLockedNotes(): Int {
        val key = vaultSession.value.key ?: return 0
        var changed = 0
        rawDao.getAllNotesWithDetailsOnce().filterNot { it.note.isSensitive }.forEach { stored ->
            val needsSealing = stored.hasPlainLockedText()
            val needsOpening = !stored.note.isLocked && stored.hasSealedText() && stored.canOpenAll(key)
            if (needsSealing || needsOpening) {
                rewriteNoteContent(stored.note.id, rewriteNote = true)
                changed++
            }
        }
        return changed
    }

    /** True when some note is encrypted with a key this device doesn't have open right now. */
    suspend fun hasUnreadableNotes(): Boolean {
        val key = vaultSession.value.key
        return rawDao.getAllNotesWithDetailsOnce().any { !it.note.isSensitive && it.hasSealedText() && !it.canOpenAll(key) }
    }

    /**
     * Stores every encrypted note in the clear again (they stay locked), for when the vault PIN is
     * removed. Does nothing and returns false unless the open vault key can read every one of them.
     */
    suspend fun unsealAllNotes(): Boolean {
        val key = vaultSession.value.key
        val sealed = rawDao.getAllNotesWithDetailsOnce().filter { !it.note.isSensitive && it.hasSealedText() }
        if (sealed.isEmpty()) return true
        if (key == null || sealed.any { !it.canOpenAll(key) }) return false
        sealed.forEach { stored ->
            val open = VaultSealingDao.openDetails(stored, key)
            rawDao.upsertNote(open.note)
            rawDao.replaceChecklistItems(open.note.id, open.sortedChecklist)
            open.versions.forEach { rawDao.insertVersion(it) }
            open.attachments.forEach { rawDao.upsertAttachment(it) }
        }
        return true
    }

    // Sensitive notes (own password)
    /**
     * Gives a note its own password (see [SensitiveNotes.protect]): its text is encrypted with a new
     * key that only that password opens. False when the note can't be read right now (vault locked)
     * or already has a password.
     */
    suspend fun setSensitivePassword(noteId: String, protection: SensitiveNotes.Protection): Boolean {
        val stored = rawDao.getNoteByIdOnce(noteId) ?: return false
        val current = vaultSession.value.keyFor(stored.note)
        if (stored.note.isSensitive || !stored.canOpenAll(current)) return false
        writeTextUnderneath(VaultSealingDao.openDetails(stored, current), protection.stored) {
            VaultCrypto.seal(it, protection.key)
        }
        return true
    }

    /** The key of a sensitive note if [password] is its password, otherwise null. */
    suspend fun openSensitiveNote(noteId: String, password: String): javax.crypto.SecretKey? {
        val protection = rawDao.getNoteByIdOnce(noteId)?.note?.sensitiveKey ?: return null
        val key = SensitiveNotes.open(protection, password) ?: return null
        if (SensitiveNotes.needsRewrap(protection)) {
            // Protected before Argon2id: wrap the same key again; the note's text stays as it is.
            // The edit date is kept, so this copy only spreads to other devices with the next real edit.
            runCatching { rawDao.replaceSensitiveKeyKeepingEditDate(noteId, protection, SensitiveNotes.rewrap(key, password)) }
        }
        return key
    }

    /**
     * Turns a sensitive note back into an ordinary one (still in the vault if it was locked there).
     * The note must be open, i.e. its password entered. Returns false otherwise.
     */
    suspend fun removeSensitivePassword(noteId: String): Boolean {
        val stored = rawDao.getNoteByIdOnce(noteId) ?: return false
        if (!stored.note.isSensitive) return true
        val key = vaultSession.value.keyFor(stored.note) ?: return false
        if (!stored.canOpenAll(key)) return false
        writeTextUnderneath(VaultSealingDao.openDetails(stored, key), sensitiveKey = null) { it }
        // Re-encrypt with the vault key if the note is locked in the vault (and the vault is open).
        rewriteNoteContent(noteId, rewriteNote = true)
        return true
    }

    /** Stores [open]'s text transformed by [text], bypassing the vault layer. */
    private suspend fun writeTextUnderneath(open: NoteWithDetails, sensitiveKey: String?, text: (String) -> String) {
        val id = open.note.id
        rawDao.upsertNote(
            open.note.copy(
                title = text(open.note.title),
                body = text(open.note.body),
                sensitiveKey = sensitiveKey,
                updatedAt = System.currentTimeMillis(),
                isDirty = true,
            )
        )
        rawDao.replaceChecklistItems(id, open.sortedChecklist.map { it.copy(text = text(it.text)) })
        open.versions.forEach {
            rawDao.insertVersion(
                it.copy(
                    titleSnapshot = text(it.titleSnapshot),
                    bodySnapshot = text(it.bodySnapshot),
                    checklistJsonSnapshot = text(it.checklistJsonSnapshot),
                )
            )
        }
        open.attachments.forEach {
            rawDao.upsertAttachment(it.copy(caption = text(it.caption), transcript = text(it.transcript)))
        }
    }

    /** Writes a note's text back through the vault layer, so it is sealed or opened to match its lock. */
    private suspend fun rewriteNoteContent(noteId: String, rewriteNote: Boolean) {
        val details = dao.getNoteByIdOnce(noteId) ?: return
        if (rewriteNote) dao.upsertNote(details.note)
        dao.replaceChecklistItems(noteId, details.sortedChecklist)
        details.versions.forEach { dao.insertVersion(it) }
        details.attachments.forEach { dao.upsertAttachment(it) }
    }

    suspend fun getAllTagsOnce(): List<TagEntity> = dao.getAllTagsOnce()

    suspend fun ensureBuiltInTemplatesSeeded() {
        if (dao.countTemplates() > 0) return
        val starterTemplates = listOf(
            NoteTemplateEntity(
                id = "tpl_meeting",
                name = "Editorial Meeting Notes",
                description = "Structured agenda, attendees, decisions & follow-up actions.",
                category = "Work",
                defaultTitle = "Meeting — ",
                defaultBody = "## Agenda\n- Topic 1\n- Topic 2\n\n## Key Decisions\n> Capture clear decisions here.\n\n## Action Items\n- [ ] Owner: Next step",
                defaultNoteType = NoteType.TEXT,
                defaultColorKey = "BLUE",
                isBuiltIn = true,
            ),
            NoteTemplateEntity(
                id = "tpl_groceries",
                name = "Reusable Weekly Groceries",
                description = "Resettable checklist — use Uncheck All every weekend.",
                category = "Home",
                defaultTitle = "Weekly Groceries",
                defaultBody = "",
                defaultNoteType = NoteType.CHECKLIST,
                defaultChecklistJson = encodeChecklist(
                    listOf(
                        ChecklistSnapshotItem("Fresh produce & greens", false),
                        ChecklistSnapshotItem("Coffee beans & oat milk", false),
                        ChecklistSnapshotItem("Sourdough bread", false),
                        ChecklistSnapshotItem("Olive oil & pantry staples", false),
                    )
                ),
                defaultColorKey = "GREEN",
                isBuiltIn = true,
            ),
            NoteTemplateEntity(
                id = "tpl_packing",
                name = "Trip Packing Checklist",
                description = "Essentials grouped so nothing gets left behind.",
                category = "Travel",
                defaultTitle = "Packing List — ",
                defaultBody = "",
                defaultNoteType = NoteType.CHECKLIST,
                defaultChecklistJson = encodeChecklist(
                    listOf(
                        ChecklistSnapshotItem("Passport & boarding passes", false),
                        ChecklistSnapshotItem("Chargers & universal adapter", false),
                        ChecklistSnapshotItem("Medications & toiletries", false),
                        ChecklistSnapshotItem("Light rain jacket", false),
                    )
                ),
                defaultColorKey = "ORANGE",
                isBuiltIn = true,
            ),
            NoteTemplateEntity(
                id = "tpl_standup",
                name = "Daily Standup Log",
                description = "Quick Yesterday / Today / Blockers Markdown template.",
                category = "Work",
                defaultTitle = "Daily Standup",
                defaultBody = "### Yesterday\n- Completed core deliverable\n\n### Today\n- Focus milestone\n\n### Blockers\n- None",
                defaultNoteType = NoteType.TEXT,
                defaultColorKey = "YELLOW",
                isBuiltIn = true,
            ),
            NoteTemplateEntity(
                id = "tpl_snippet",
                name = "Quick-Copy Reference Card",
                description = "Store Wi-Fi, addresses, or code snippets with 1-tap copy.",
                category = "Reference",
                defaultTitle = "Quick Reference",
                defaultBody = "Useful commands or info:\n\n```\n# Paste snippet here for 1-tap copy in READ mode\n```",
                defaultNoteType = NoteType.TEXT,
                defaultColorKey = "PURPLE",
                isBuiltIn = true,
            )
        )
        dao.upsertTemplates(starterTemplates)
    }

    suspend fun createNote(
        title: String = "",
        body: String = "",
        noteType: String = NoteType.TEXT,
        colorKey: String = "DEFAULT",
        checklistItems: List<ChecklistSnapshotItem> = emptyList(),
        tagIds: List<String> = emptyList(),
        isLocked: Boolean = false,
        sourceFingerprint: String? = null,
    ): String {
        val now = System.currentTimeMillis()
        val noteId = UUID.randomUUID().toString()
        val note = NoteEntity(
            id = noteId,
            title = title,
            body = body,
            noteType = noteType,
            colorKey = colorKey,
            isLocked = isLocked,
            sourceFingerprint = sourceFingerprint,
            createdAt = now,
            updatedAt = now,
            isDirty = true,
        )
        dao.upsertNote(note)
        if (checklistItems.isNotEmpty()) {
            dao.upsertChecklistItems(
                checklistItems.mapIndexed { idx, item ->
                    ChecklistItemEntity(
                        noteId = noteId,
                        text = item.text,
                        isChecked = item.isChecked,
                        sortOrder = idx,
                        indentLevel = item.indentLevel,
                    )
                }
            )
        }
        tagIds.forEach { tagId ->
            dao.attachTagToNote(NoteTagCrossRef(noteId = noteId, tagId = tagId))
        }
        return noteId
    }

    suspend fun createNoteFromTemplate(template: NoteTemplateEntity): String {
        val items = decodeChecklist(template.defaultChecklistJson)
        return createNote(
            title = template.defaultTitle,
            body = template.defaultBody,
            noteType = template.defaultNoteType,
            colorKey = template.defaultColorKey,
            checklistItems = items,
        )
    }

    suspend fun saveCustomTemplate(template: NoteTemplateEntity) {
        dao.upsertTemplate(template)
    }

    suspend fun deleteTemplate(templateId: String) {
        dao.deleteTemplate(templateId)
    }

    suspend fun saveNoteEdits(
        note: NoteEntity,
        checklistItems: List<ChecklistItemEntity>,
        recordVersion: Boolean,
        versionLabel: String = "Edited in EDIT mode",
        forceVersion: Boolean = false,
        rewriteLinks: Boolean = true,
        previousTitleForLinks: String? = null,
    ) {
        val existing = dao.getNoteByIdOnce(note.id)
        val now = maxOf(System.currentTimeMillis(), (existing?.note?.updatedAt ?: 0L) + 1L)
        val updated = note.copy(updatedAt = now, isDirty = true)
        dao.upsertNote(updated)
        val ordered = checklistItems.mapIndexed { index, item ->
            item.copy(noteId = note.id, sortOrder = index)
        }
        dao.replaceChecklistItems(note.id, ordered)

        if (recordVersion) {
            val checklistSnapshot = ordered.map { ChecklistSnapshotItem(it.text, it.isChecked, it.indentLevel) }
            val checklistJson = encodeChecklist(checklistSnapshot)
            val differsFromDb = existing == null ||
                existing.note.title != updated.title ||
                existing.note.body != updated.body ||
                existing.sortedChecklist.map { Triple(it.text, it.isChecked, it.indentLevel) } !=
                ordered.map { Triple(it.text, it.isChecked, it.indentLevel) }
            val latestVersion = existing?.versions?.maxByOrNull { it.savedAt }
            val differsFromLatestVersion = latestVersion == null ||
                latestVersion.titleSnapshot != updated.title ||
                latestVersion.bodySnapshot != updated.body ||
                latestVersion.checklistJsonSnapshot != checklistJson
            val contentChanged = differsFromDb || (forceVersion && differsFromLatestVersion)

            if (contentChanged) {
                val lastSavedAt = latestVersion?.savedAt ?: 0L
                val versionTs = maxOf(System.currentTimeMillis(), lastSavedAt + 1L)
                dao.insertVersion(
                    NoteVersionEntity(
                        noteId = note.id,
                        titleSnapshot = updated.title,
                        bodySnapshot = updated.body,
                        checklistJsonSnapshot = checklistJson,
                        changeLabel = versionLabel,
                        savedAt = versionTs,
                    )
                )
                dao.pruneVersions(note.id, MAX_VERSIONS_PER_NOTE)
            }
        }

        linkKnownMentions(note.id, updated.body)

        if (rewriteLinks) {
            val oldTitle = previousTitleForLinks ?: existing?.note?.title.orEmpty()
            if (oldTitle.isNotBlank() && updated.title.isNotBlank() &&
                !VaultCrypto.isSealed(oldTitle) && !VaultCrypto.isSealed(updated.title) &&
                NoteLinks.normalize(oldTitle) != NoteLinks.normalize(updated.title)
            ) {
                updateLinksAfterRename(note.id, oldTitle, updated.title)
            }
        }
    }

    // --- Google apps (see com.example.google) ---
    fun observeContactsForNote(noteId: String): Flow<List<NoteContactEntity>> = dao.observeContactsForNote(noteId)
    fun observeAllNoteContacts(): Flow<List<NoteContactEntity>> = dao.observeAllNoteContacts()
    fun observeGoogleTaskLinkCount(): Flow<Int> = dao.observeGoogleTaskLinkCount()
    suspend fun linkContact(contact: NoteContactEntity) = dao.upsertNoteContact(contact)

    /** Links people already known from other notes whose "@Name" is typed in [body]. */
    private suspend fun linkKnownMentions(noteId: String, body: String) {
        if (!body.contains('@')) return
        val known = dao.getAllNoteContactsOnce()
        if (known.isEmpty()) return
        val linked = known.filter { it.noteId == noteId }.map { it.contactKey }.toSet()
        ContactMentions.findKnownMentions(body, known)
            .filter { it.contactKey !in linked }
            .forEach { dao.upsertNoteContact(it.copy(noteId = noteId, createdAt = System.currentTimeMillis())) }
    }

    /**
     * When a note is renamed, rewrites `[[Old title]]` links in other notes so they keep pointing
     * at it. Skipped when another note still has the old title, since those links point there.
     */
    suspend fun updateLinksAfterRename(noteId: String, oldTitle: String, newTitle: String): Int {
        val all = dao.getAllNotesWithDetailsOnce()
        val oldKey = NoteLinks.normalize(oldTitle)
        val stillTaken = all.any {
            it.note.id != noteId && !it.note.isTrashed && NoteLinks.normalize(it.note.title) == oldKey
        }
        if (stillTaken) return 0
        var rewritten = 0
        all.filter { it.note.id != noteId && !it.note.isTrashed }.forEach { other ->
            val newBody = NoteLinks.renameLinks(other.note.body, oldTitle, newTitle)
            val items = other.sortedChecklist
            val newItems = items.map { it.copy(text = NoteLinks.renameLinks(it.text, oldTitle, newTitle)) }
            val itemsChanged = newItems.zip(items).any { (a, b) -> a.text !== b.text }
            if (newBody !== other.note.body || itemsChanged) {
                // Keep updatedAt: a link fix-up is not an edit the user made to that note.
                dao.upsertNote(other.note.copy(body = newBody, isDirty = true))
                if (itemsChanged) dao.replaceChecklistItems(other.note.id, newItems)
                rewritten++
            }
        }
        return rewritten
    }

    /** Records that a note was opened, without counting it as an edit. */
    suspend fun markNoteOpened(noteId: String, openedAt: Long = System.currentTimeMillis()) {
        dao.markNoteOpened(noteId, openedAt)
    }

    /** Archives notes nobody has opened for [afterMonths] months and returns their ids. */
    suspend fun autoArchiveStaleNotes(afterMonths: Int, nowMillis: Long = System.currentTimeMillis()): List<String> {
        val stale = AutoArchive.staleNotes(dao.getAllNotesWithDetailsOnce(), afterMonths, nowMillis)
        val ids = stale.map { it.note.id }
        if (ids.isNotEmpty()) dao.setArchivedKeepingEditDate(ids, archived = true)
        return ids
    }

    suspend fun undoAutoArchive(noteIds: List<String>) {
        if (noteIds.isNotEmpty()) dao.setArchivedKeepingEditDate(noteIds, archived = false)
    }

    /** Saves the note's current title, text and checklist in its history, labelled [label]. */
    suspend fun recordSnapshot(noteId: String, label: String) {
        val current = dao.getNoteByIdOnce(noteId) ?: return
        recordSnapshot(current, label)
    }

    private suspend fun recordSnapshot(current: NoteWithDetails, label: String) {
        val lastSavedAt = current.versions.maxOfOrNull { it.savedAt } ?: 0L
        val ts = maxOf(System.currentTimeMillis(), lastSavedAt + 1L)
        dao.insertVersion(
            NoteVersionEntity(
                noteId = current.note.id,
                titleSnapshot = current.note.title,
                bodySnapshot = current.note.body,
                checklistJsonSnapshot = encodeChecklist(
                    current.sortedChecklist.map { ChecklistSnapshotItem(it.text, it.isChecked, it.indentLevel) }
                ),
                changeLabel = label,
                savedAt = ts,
            )
        )
    }

    suspend fun restoreVersion(noteId: String, version: NoteVersionEntity) {
        val current = dao.getNoteByIdOnce(noteId) ?: return
        // Snapshot current state before restoring so the user never loses work
        recordSnapshot(current, "Backup before restore")
        val restoredItems = decodeChecklist(version.checklistJsonSnapshot).mapIndexed { index, item ->
            ChecklistItemEntity(
                noteId = noteId,
                text = item.text,
                isChecked = item.isChecked,
                sortOrder = index,
                indentLevel = item.indentLevel,
            )
        }
        val restoredNote = current.note.copy(
            title = version.titleSnapshot,
            body = version.bodySnapshot,
            noteType = if (restoredItems.isNotEmpty() && version.bodySnapshot.isBlank()) NoteType.CHECKLIST else current.note.noteType,
            updatedAt = System.currentTimeMillis(),
            isDirty = true,
        )
        dao.upsertNote(restoredNote)
        dao.replaceChecklistItems(noteId, restoredItems)
    }

    // Checklist superpowers
    /**
     * Ticks or unticks one item. With [moveCheckedToBottom], a newly ticked item moves to the top
     * of the ticked group at the bottom, and an unticked item goes back to the end of the open items.
     */
    suspend fun toggleChecklistItem(noteId: String, itemId: String, moveCheckedToBottom: Boolean = false) {
        val current = dao.getNoteByIdOnce(noteId) ?: return
        // Sub-checklists: ticking a parent ticks its children, and the last child ticks the parent.
        val toggled = com.example.domain.SubChecklists.toggleItems(current.sortedChecklist, itemId)
        // Moving one item to the bottom would tear it out of its group, so nested lists stay in place.
        val nested = toggled.any { it.indentLevel > 0 }
        val updated = if (moveCheckedToBottom && !nested) {
            moveItemAfterToggle(toggled, itemId).mapIndexed { idx, item -> item.copy(sortOrder = idx) }
        } else {
            toggled
        }
        dao.replaceChecklistItems(noteId, updated)
        dao.upsertNote(current.note.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
    }

    suspend fun uncheckAllChecklistItems(noteId: String): List<ChecklistItemEntity> {
        val current = dao.getNoteByIdOnce(noteId) ?: return emptyList()
        val previous = current.sortedChecklist
        val reset = previous.map { it.copy(isChecked = false) }
        dao.replaceChecklistItems(noteId, reset)
        dao.upsertNote(current.note.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
        return previous
    }

    suspend fun sortCheckedToBottom(noteId: String) {
        val current = dao.getNoteByIdOnce(noteId) ?: return
        val sorted = current.sortedChecklist
            .sortedWith(compareBy<ChecklistItemEntity> { it.isChecked }.thenBy { it.sortOrder })
            .mapIndexed { idx, item -> item.copy(sortOrder = idx) }
        dao.replaceChecklistItems(noteId, sorted)
        dao.upsertNote(current.note.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
    }

    /** Orders a shopping list by store aisle (open items first), see [GroceryAisles]. */
    suspend fun sortByAisle(noteId: String): List<ChecklistItemEntity> {
        val current = dao.getNoteByIdOnce(noteId) ?: return emptyList()
        val previous = current.sortedChecklist
        val sorted = GroceryAisles.sortByAisle(previous, { it.text }, { it.isChecked })
            .mapIndexed { idx, item -> item.copy(sortOrder = idx) }
        dao.replaceChecklistItems(noteId, sorted)
        dao.upsertNote(current.note.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
        return previous
    }

    // Recurring notes
    /** Makes a note reset on [recurrence]'s schedule, or stops it repeating when null. */
    suspend fun setRecurrence(noteId: String, recurrence: Recurrence?, now: Long = System.currentTimeMillis()) {
        val current = dao.getNoteByIdOnce(noteId)?.note ?: return
        dao.upsertNote(
            current.copy(
                recurrenceRule = recurrence?.encode(),
                nextResetAt = recurrence?.nextResetAfter(now),
                updatedAt = now,
                isDirty = true,
            )
        )
    }

    /**
     * Resets every recurring note whose reset time has passed: checklist items are unticked and
     * Markdown tasks in text notes are unchecked. The state before the reset is kept in version
     * history. Missed periods (e.g. the app wasn't opened for weeks) cause a single reset.
     * Returns the ids of the notes that were reset.
     */
    suspend fun processDueRecurringResets(now: Long = System.currentTimeMillis()): List<String> {
        val due = dao.getNotesDueForReset(now)
        return due.mapNotNull { details ->
            val recurrence = Recurrence.parse(details.note.recurrenceRule) ?: return@mapNotNull null
            resetRecurringNote(details, recurrence, now)
            details.note.id
        }
    }

    /** Resets a recurring note right away (the "Reset now" action) and keeps its schedule. */
    suspend fun resetRecurringNoteNow(noteId: String, now: Long = System.currentTimeMillis()) {
        val details = dao.getNoteByIdOnce(noteId) ?: return
        resetRecurringNote(details, Recurrence.parse(details.note.recurrenceRule), now)
    }

    private suspend fun resetRecurringNote(details: NoteWithDetails, recurrence: Recurrence?, now: Long) {
        val items = details.sortedChecklist
        val newBody = Recurrence.uncheckMarkdownTasks(details.note.body)
        val hasTicks = items.any { it.isChecked } || newBody != details.note.body
        if (hasTicks) {
            val lastSavedAt = details.versions.maxOfOrNull { it.savedAt } ?: 0L
            dao.insertVersion(
                NoteVersionEntity(
                    noteId = details.note.id,
                    titleSnapshot = details.note.title,
                    bodySnapshot = details.note.body,
                    checklistJsonSnapshot = encodeChecklist(
                        items.map { ChecklistSnapshotItem(it.text, it.isChecked, it.indentLevel) }
                    ),
                    changeLabel = "Before scheduled reset",
                    savedAt = maxOf(now, lastSavedAt + 1L),
                )
            )
            dao.replaceChecklistItems(details.note.id, items.map { it.copy(isChecked = false) })
        }
        dao.upsertNote(
            details.note.copy(
                body = newBody,
                lastResetAt = now,
                nextResetAt = recurrence?.nextResetAfter(now),
                updatedAt = if (hasTicks) now else details.note.updatedAt,
                isDirty = details.note.isDirty || hasTicks,
            )
        )
    }

    // Duplicate finder
    suspend fun findDuplicateNotes(threshold: Double = DuplicateFinder.DEFAULT_THRESHOLD): List<DuplicateFinder.DuplicateGroup> =
        DuplicateFinder.findDuplicates(dao.getAllNotesWithDetailsOnce(), threshold)

    /**
     * Merges [duplicateIds] into [primaryId]: text, checklist items, tags and attachments are
     * combined into the primary note (a version is saved first) and the duplicates move to Trash,
     * so the merge can be undone with [undoMerge].
     */
    suspend fun mergeNotes(primaryId: String, duplicateIds: List<String>): MergeUndo? {
        val primary = dao.getNoteByIdOnce(primaryId) ?: return null
        val others = duplicateIds.filter { it != primaryId }.mapNotNull { dao.getNoteByIdOnce(it) }
        if (others.isEmpty()) return null
        val merged = DuplicateFinder.merge(primary, others)
        val now = System.currentTimeMillis()
        val previousItems = primary.sortedChecklist
        val previousTagIds = primary.tags.map { it.id }.toSet()
        val lastSavedAt = primary.versions.maxOfOrNull { it.savedAt } ?: 0L
        dao.insertVersion(
            NoteVersionEntity(
                noteId = primaryId,
                titleSnapshot = primary.note.title,
                bodySnapshot = primary.note.body,
                checklistJsonSnapshot = encodeChecklist(
                    previousItems.map { ChecklistSnapshotItem(it.text, it.isChecked, it.indentLevel) }
                ),
                changeLabel = "Before merging ${others.size} duplicate${if (others.size == 1) "" else "s"}",
                savedAt = maxOf(now, lastSavedAt + 1L),
            )
        )
        dao.upsertNote(
            primary.note.copy(
                title = merged.title,
                body = merged.body,
                updatedAt = now,
                isDirty = true,
            )
        )
        dao.replaceChecklistItems(
            primaryId,
            merged.checklist.mapIndexed { idx, (text, checked, indent) ->
                ChecklistItemEntity(noteId = primaryId, text = text, isChecked = checked, sortOrder = idx, indentLevel = indent)
            }
        )
        (merged.tagIds - previousTagIds).forEach { dao.attachTagToNote(NoteTagCrossRef(primaryId, it)) }
        val uniqueAttachments = com.example.domain.NoteContentHash.deduplicateAttachments(
            existing = primary.attachments,
            candidates = others.flatMap { it.attachments },
        )
        val copiedAttachmentIds = uniqueAttachments.map { att ->
            val copy = att.copy(id = UUID.randomUUID().toString(), noteId = primaryId)
            dao.upsertAttachment(copy)
            copy.id
        }
        updateNoteFlags(others.map { it.note.id }, isTrashed = true)
        return MergeUndo(
            primaryNote = primary.note,
            primaryItems = previousItems,
            addedTagIds = merged.tagIds - previousTagIds,
            copiedAttachmentIds = copiedAttachmentIds,
            trashedNoteIds = others.map { it.note.id },
        )
    }

    /**
     * Smart merge: makes one new note titled [title] from [noteIds], with their text, checklist
     * items, attachments and tags in date order (oldest first). The originals are moved to Trash
     * unless [keepOriginals]. Undo with [undoSmartMerge].
     */
    suspend fun mergeIntoNewNote(noteIds: List<String>, title: String, keepOriginals: Boolean): SmartMergeUndo? {
        val notes = noteIds.distinct().mapNotNull { dao.getNoteByIdOnce(it) }
            .filter { !it.note.isTrashed }
            .sortedBy { it.note.createdAt }
        // Locked and password-protected notes would lose their protection in a plain merged note.
        if (notes.size < 2 || notes.any { it.note.isPrivate }) return null
        val combined = com.example.domain.MergeSuggestions.combine(notes, title)
        val newId = createNote(
            title = title.trim(),
            body = combined.body,
            noteType = combined.noteType,
            colorKey = notes.first().note.colorKey,
            checklistItems = combined.checklist.map { (text, checked, indent) -> ChecklistSnapshotItem(text, checked, indent) },
            tagIds = combined.tagIds.toList(),
        )
        com.example.domain.NoteContentHash.deduplicateAttachments(
            existing = emptyList(),
            candidates = notes.flatMap { it.attachments }.sortedBy { it.createdAt },
        ).forEach { att ->
            dao.upsertAttachment(att.copy(id = UUID.randomUUID().toString(), noteId = newId))
        }
        val trashed = if (keepOriginals) emptyList() else notes.map { it.note.id }
        if (trashed.isNotEmpty()) updateNoteFlags(trashed, isTrashed = true)
        return SmartMergeUndo(mergedNoteId = newId, trashedNoteIds = trashed)
    }

    /** Deletes the merged note (the originals still hold every attachment file) and restores the originals. */
    suspend fun undoSmartMerge(undo: SmartMergeUndo) {
        dao.deleteNotePermanently(undo.mergedNoteId)
        if (undo.trashedNoteIds.isNotEmpty()) updateNoteFlags(undo.trashedNoteIds, isTrashed = false)
    }

    suspend fun suggestMerges(): List<com.example.domain.MergeSuggestions.Suggestion> =
        com.example.domain.MergeSuggestions.suggest(dao.getAllNotesWithDetailsOnce())

    suspend fun undoMerge(undo: MergeUndo) {
        dao.upsertNote(undo.primaryNote.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
        dao.replaceChecklistItems(undo.primaryNote.id, undo.primaryItems)
        undo.addedTagIds.forEach { dao.detachTagFromNote(undo.primaryNote.id, it) }
        undo.copiedAttachmentIds.forEach { dao.deleteAttachment(it) }
        updateNoteFlags(undo.trashedNoteIds, isTrashed = false)
    }

    // Meeting notes from the calendar
    suspend fun createMeetingNote(draft: MeetingNoteDraft): String {
        val id = createNote(title = draft.title, body = draft.body, colorKey = "BLUE")
        dao.getNoteByIdOnce(id)?.note?.let { dao.upsertNote(it.copy(calendarEventId = draft.calendarEventId)) }
        return id
    }

    suspend fun clearCheckedItems(noteId: String): List<ChecklistItemEntity> {
        val current = dao.getNoteByIdOnce(noteId) ?: return emptyList()
        val previous = current.sortedChecklist
        val remaining = previous.filterNot { it.isChecked }
            .mapIndexed { idx, item -> item.copy(sortOrder = idx) }
        dao.replaceChecklistItems(noteId, remaining)
        dao.upsertNote(current.note.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
        return previous
    }

    suspend fun restoreChecklistSnapshot(noteId: String, items: List<ChecklistItemEntity>) {
        val current = dao.getNoteByIdOnce(noteId) ?: return
        dao.replaceChecklistItems(noteId, items)
        dao.upsertNote(current.note.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
    }

    /**
     * Sets (or clears, with null) the reminder time on notes without touching their text, so it
     * works for locked notes too. Returns the notes that changed.
     */
    suspend fun setReminderTime(noteIds: Collection<String>, triggerAtMillis: Long?): List<NoteEntity> {
        val now = System.currentTimeMillis()
        return noteIds.mapNotNull { id ->
            val current = rawDao.getNoteByIdOnce(id)?.note ?: return@mapNotNull null
            current.copy(reminderTimeMillis = triggerAtMillis, updatedAt = maxOf(now, current.updatedAt + 1), isDirty = true)
                .also { rawDao.upsertNote(it) }
        }
    }

    // Note actions
    suspend fun updateNoteFlags(
        noteIds: Collection<String>,
        isPinned: Boolean? = null,
        isArchived: Boolean? = null,
        isTrashed: Boolean? = null,
        colorKey: String? = null,
        isLocked: Boolean? = null,
    ): Boolean {
        val now = System.currentTimeMillis()
        var allApplied = true
        noteIds.forEach { id ->
            val current = dao.getNoteByIdOnce(id)?.note ?: return@forEach
            dao.upsertNote(
                current.copy(
                    isPinned = isPinned ?: current.isPinned,
                    isArchived = isArchived ?: current.isArchived,
                    isTrashed = isTrashed ?: current.isTrashed,
                    colorKey = colorKey ?: current.colorKey,
                    isLocked = isLocked ?: current.isLocked,
                    updatedAt = now,
                    isDirty = true,
                )
            )
            if (isLocked != null && isLocked != current.isLocked) {
                // Seal (or open) the checklist, history and attachment text to match the new lock.
                rewriteNoteContent(id, rewriteNote = false)
                if (rawDao.getNoteByIdOnce(id)?.note?.isLocked != isLocked) allApplied = false
            }
        }
        return allApplied
    }

    suspend fun duplicateNote(noteId: String): String? {
        val stored = rawDao.getNoteByIdOnce(noteId) ?: return null
        // A copy would not have the original's password; without the key it would come out blank.
        if (stored.note.isSensitive || !stored.canOpenAll(vaultSession.value.key)) return null
        val original = dao.getNoteByIdOnce(noteId) ?: return null
        val newId = createNote(
            title = if (original.note.title.isBlank()) "Copy" else "${original.note.title} (Copy)",
            body = original.note.body,
            noteType = original.note.noteType,
            colorKey = original.note.colorKey,
            checklistItems = original.sortedChecklist.map { ChecklistSnapshotItem(it.text, it.isChecked, it.indentLevel) },
            tagIds = original.tags.map { it.id },
            isLocked = original.note.isLocked,
        )
        original.attachments.forEach { att ->
            dao.upsertAttachment(att.copy(id = UUID.randomUUID().toString(), noteId = newId))
        }
        return newId
    }

    suspend fun deleteNotePermanently(noteId: String) = dao.deleteNotePermanently(noteId)

    // Exact-duplicate guard (SHA-256 of note content)
    /** An existing note (not in Trash) whose content is identical to [noteId]'s, if any. */
    suspend fun findExactDuplicateOf(noteId: String): NoteWithDetails? {
        val candidate = dao.getNoteByIdOnce(noteId) ?: return null
        val hash = NoteContentHash.of(candidate) ?: return null
        return dao.getAllNotesWithDetailsOnce()
            .filter { it.note.id != noteId && !it.note.isTrashed }
            .sortedBy { it.note.createdAt }
            .firstOrNull { NoteContentHash.of(it) == hash }
    }

    /**
     * Rejects a newly created note that exactly duplicates an existing one: the new note is deleted
     * and the existing note is returned so the caller can warn the user and show it instead.
     */
    suspend fun rejectIfExactDuplicate(newNoteId: String): NoteWithDetails? {
        val existing = findExactDuplicateOf(newNoteId) ?: return null
        val rejectedFiles = dao.getNoteByIdOnce(newNoteId)?.attachments.orEmpty().map { it.localPath }
        dao.deleteNotePermanently(newNoteId)
        // The rejected copy's media files are no longer referenced; the original keeps its own.
        val stillUsed = existing.attachments.map { it.localPath }.toSet()
        rejectedFiles.filter { it !in stillUsed }.forEach { path ->
            runCatching { java.io.File(path).takeIf { it.isFile }?.delete() }
        }
        return existing
    }
    suspend fun emptyTrash() = dao.emptyTrash()

    /** Changes one note's fields (cover, order, body of a habit…) and marks it for sync. Returns false if it's gone. */
    suspend fun updateNote(noteId: String, touch: Boolean = true, change: (NoteEntity) -> NoteEntity): Boolean {
        val existing = dao.getNoteByIdOnce(noteId)?.note ?: return false
        val changed = change(existing)
        if (changed == existing) return true
        dao.upsertNote(changed.copy(updatedAt = if (touch) System.currentTimeMillis() else existing.updatedAt, isDirty = true))
        return true
    }

    // Attachments
    suspend fun addAttachment(attachment: AttachmentEntity) {
        dao.upsertAttachment(attachment)
        dao.getNoteByIdOnce(attachment.noteId)?.note?.let {
            dao.upsertNote(it.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
        }
    }

    suspend fun removeAttachment(attachmentId: String) {
        val noteId = rawDao.getAttachmentNoteId(attachmentId)
        dao.deleteAttachment(attachmentId)
        if (noteId != null) rawDao.touchNote(noteId)
    }

    fun createSharedChecklistSync(): SharedChecklistSync = SharedChecklistSync(dao)

    suspend fun setAttachmentTranscript(attachmentId: String, transcript: String) {
        val noteId = rawDao.getAttachmentNoteId(attachmentId)
        dao.setAttachmentTranscript(attachmentId, transcript)
        if (noteId != null) rawDao.touchNote(noteId)
    }

    // Lock screen
    suspend fun setPinnedToLockScreen(noteId: String, pinned: Boolean) = dao.setPinnedToLockScreen(noteId, pinned)

    // Hierarchical Tags
    suspend fun createTag(name: String, parentId: String? = null, colorHex: Long = 0xFF3E6B5C): TagEntity {
        val trimmed = name.trim()
        val existing = dao.getAllTagsOnce().find {
            it.name.equals(trimmed, ignoreCase = true) && it.parentId == parentId
        }
        if (existing != null) return existing
        val tag = TagEntity(name = trimmed, parentId = parentId, colorHex = colorHex)
        dao.upsertTag(tag)
        return tag
    }

    /**
     * Ensures a slash/chevron-delimited path like "Work/Projects/Q4" exists as nested TagEntities,
     * returning the leaf TagEntity.
     */
    suspend fun ensureTagPath(path: String, colorHex: Long = 0xFF3E6B5C): TagEntity? {
        val segments = path.split("/", "::", ">", "›")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null
        var parentId: String? = null
        var leaf: TagEntity? = null
        for (segment in segments) {
            val tag = createTag(segment, parentId, colorHex)
            parentId = tag.id
            leaf = tag
        }
        return leaf
    }

    suspend fun renameOrReparentTag(tagId: String, newName: String, newParentId: String?, newColorHex: Long) {
        val all = dao.getAllTagsOnce()
        val target = all.find { it.id == tagId } ?: return
        // Prevent cycles when reparenting
        val descendants = collectDescendantTagIds(tagId, all)
        val safeParentId = if (newParentId == tagId || newParentId in descendants) target.parentId else newParentId
        dao.upsertTag(
            target.copy(
                name = newName.trim().ifEmpty { target.name },
                parentId = safeParentId,
                colorHex = newColorHex,
            )
        )
    }

    suspend fun deleteTagSafely(tagId: String) {
        val target = dao.getAllTagsOnce().find { it.id == tagId } ?: return
        // Promote child tags to target's parent so no child tags are orphaned
        dao.reparentChildTags(oldParentId = tagId, newParentId = target.parentId)
        dao.deleteTag(tagId)
    }

    suspend fun toggleTagOnNote(noteId: String, tagId: String, attach: Boolean) {
        if (attach) {
            dao.attachTagToNote(NoteTagCrossRef(noteId, tagId))
        } else {
            dao.detachTagFromNote(noteId, tagId)
        }
        dao.getNoteByIdOnce(noteId)?.note?.let {
            dao.upsertNote(it.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
        }
    }

    suspend fun attachTagToNotes(noteIds: Collection<String>, tagId: String) {
        noteIds.forEach { toggleTagOnNote(it, tagId, true) }
    }

    suspend fun findByFingerprint(fingerprint: String): NoteEntity? = dao.findNoteByFingerprint(fingerprint)

    // --- Google Drive sync: writes data exactly as it arrived (already encrypted where locked) ---

    /** Inserts or updates a tag from another device, keeping its id. */
    suspend fun upsertSyncedTag(tag: TagEntity) = rawDao.upsertTag(tag)

    /**
     * Stores a note from another device as is: no new updatedAt, no version, no sealing. Its tags
     * become [tagIds]; its attachments become [attachments] unless that is null (the other device
     * didn't say), and the files of attachments it dropped are deleted.
     */
    suspend fun applySyncedNote(
        note: NoteEntity,
        checklistItems: List<ChecklistItemEntity>,
        tagIds: Collection<String>,
        attachments: List<AttachmentEntity>?,
    ) {
        val existing = rawDao.getNoteByIdOnce(note.id)
        rawDao.upsertNote(note)
        rawDao.replaceChecklistItems(note.id, checklistItems.map { it.copy(noteId = note.id) })
        val wanted = tagIds.toSet()
        existing?.tags.orEmpty().filter { it.id !in wanted }.forEach { rawDao.detachTagFromNote(note.id, it.id) }
        val had = existing?.tags.orEmpty().map { it.id }.toSet()
        wanted.filter { it !in had }.forEach { rawDao.attachTagToNote(NoteTagCrossRef(note.id, it)) }
        if (attachments != null) {
            val keep = attachments.map { it.id }.toSet()
            existing?.attachments.orEmpty().filter { it.id !in keep }.forEach { old ->
                rawDao.deleteAttachment(old.id)
                deleteAttachmentFile(old)
            }
            attachments.forEach { rawDao.upsertAttachment(it.copy(noteId = note.id)) }
        }
    }

    /** Deletes notes that were deleted for good on another device, with their media files. */
    suspend fun deleteSyncedNotes(noteIds: Collection<String>) {
        noteIds.forEach { id ->
            val files = rawDao.getNoteByIdOnce(id)?.attachments.orEmpty()
            rawDao.deleteNotePermanently(id)
            files.forEach { deleteAttachmentFile(it) }
        }
    }

    /** Points an attachment at its file once that file has been downloaded. */
    suspend fun setSyncedAttachmentPath(attachment: AttachmentEntity, localPath: String) =
        rawDao.upsertAttachment(attachment.copy(localPath = localPath))

    private fun deleteAttachmentFile(attachment: AttachmentEntity) {
        if (attachment.type == com.example.data.local.AttachmentType.LINK_PREVIEW) return
        runCatching { java.io.File(attachment.localPath).takeIf { it.isFile }?.delete() }
    }

    suspend fun stampEditedBy(device: String) = rawDao.stampEditedBy(device)

    /** Pins or unpins a note inside one tag's view. Returns true when it is now pinned there. */
    suspend fun togglePinnedInTag(noteId: String, tagId: String): Boolean {
        val note = rawDao.getNoteByIdOnce(noteId)?.note ?: return false
        val next = com.example.domain.EditingTools.togglePinInTag(note.pinnedInTags, tagId)
        rawDao.setPinnedInTags(noteId, next, System.currentTimeMillis())
        return tagId in com.example.domain.EditingTools.pinnedTagIds(next)
    }

    suspend fun setSyncConflict(noteId: String, json: String?, updatedAt: Long) = rawDao.setSyncConflict(noteId, json, updatedAt)

    suspend fun markNotesClean(noteIds: List<String>) {
        if (noteIds.isNotEmpty()) dao.markNotesClean(noteIds)
    }

    suspend fun logCrossAppSync(
        noteId: String,
        noteTitle: String,
        targetApp: String,
        status: String,
        details: String,
    ) {
        dao.insertSyncLog(
            CrossAppSyncLogEntity(
                noteId = noteId,
                noteTitle = noteTitle.ifBlank { "Untitled Note" },
                targetApp = targetApp,
                status = status,
                details = details,
            )
        )
    }

    suspend fun clearSyncLogs() = dao.clearSyncLogs()

    fun encodeChecklist(items: List<ChecklistSnapshotItem>): String =
        checklistAdapter.toJson(items)

    fun decodeChecklist(json: String): List<ChecklistSnapshotItem> =
        runCatching { checklistAdapter.fromJson(json).orEmpty() }.getOrDefault(emptyList())

    companion object {
        /** Older versions beyond this are dropped so history doesn't grow without bound. */
        const val MAX_VERSIONS_PER_NOTE = 50

        /**
         * After toggling [itemId], moves it so ticked items sit together at the bottom: a newly
         * ticked item goes to the top of the ticked group, an unticked item to the end of the open ones.
         */
        fun moveItemAfterToggle(items: List<ChecklistItemEntity>, itemId: String): List<ChecklistItemEntity> {
            val item = items.find { it.id == itemId } ?: return items
            val rest = items.filterNot { it.id == itemId }
            val open = rest.filterNot { it.isChecked }
            val done = rest.filter { it.isChecked }
            return open + item + done
        }

        fun collectDescendantTagIds(rootTagId: String, allTags: List<TagEntity>): Set<String> {
            val byParent = allTags.groupBy { it.parentId }
            val result = mutableSetOf<String>()
            val queue = ArrayDeque<String>()
            queue.add(rootTagId)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (result.add(current)) {
                    byParent[current].orEmpty().forEach { child -> queue.add(child.id) }
                }
            }
            return result
        }

        fun breadcrumbForTag(tagId: String, tagMap: Map<String, TagEntity>): String {
            val parts = mutableListOf<String>()
            val visited = mutableSetOf<String>()
            var cursor = tagMap[tagId]
            while (cursor != null && visited.add(cursor.id)) {
                parts.add(0, cursor.name)
                cursor = cursor.parentId?.let { tagMap[it] }
            }
            return parts.joinToString(" › ")
        }

        fun buildTagTree(tags: List<TagEntity>, activeNotes: List<NoteWithDetails>): List<TagTreeNode> {
            val tagMap = tags.associateBy { it.id }
            val byParent = tags.groupBy { it.parentId }

            fun buildNode(tag: TagEntity, depth: Int, visited: Set<String>): TagTreeNode {
                val direct = activeNotes.count { note -> note.tags.any { it.id == tag.id } }
                val descendants = collectDescendantTagIds(tag.id, tags)
                val total = activeNotes.count { note -> note.tags.any { it.id in descendants } }
                val children = byParent[tag.id].orEmpty()
                    .filterNot { it.id in visited }
                    .sortedBy { it.name.lowercase() }
                    .map { child -> buildNode(child, depth + 1, visited + tag.id) }
                return TagTreeNode(
                    tag = tag,
                    depth = depth,
                    directNoteCount = direct,
                    totalNoteCount = total,
                    breadcrumb = breadcrumbForTag(tag.id, tagMap),
                    children = children,
                )
            }

            val roots = tags.filter { it.parentId == null || it.parentId !in tagMap }
                .sortedBy { it.name.lowercase() }
            return roots.map { buildNode(it, 0, emptySet()) }
        }

        fun flattenTagTree(roots: List<TagTreeNode>): List<TagTreeNode> {
            val out = mutableListOf<TagTreeNode>()
            fun visit(node: TagTreeNode) {
                out.add(node)
                node.children.forEach { visit(it) }
            }
            roots.forEach { visit(it) }
            return out
        }
    }
}
