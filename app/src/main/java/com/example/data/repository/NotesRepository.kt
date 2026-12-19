package com.example.data.repository

import com.example.data.local.AttachmentEntity
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.CrossAppSyncLogEntity
import com.example.data.local.MyKeepDao
import com.example.data.local.NoteEntity
import com.example.data.local.NoteTagCrossRef
import com.example.data.local.NoteTemplateEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteVersionEntity
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.AutoArchive
import com.example.domain.NoteLinks
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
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

class NotesRepository(
    private val dao: MyKeepDao,
) {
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
    ) {
        val existing = dao.getNoteByIdOnce(note.id)
        val updated = note.copy(updatedAt = System.currentTimeMillis(), isDirty = true)
        dao.upsertNote(updated)
        val ordered = checklistItems.mapIndexed { index, item ->
            item.copy(noteId = note.id, sortOrder = index)
        }
        dao.replaceChecklistItems(note.id, ordered)

        if (recordVersion) {
            val contentChanged = existing == null ||
                existing.note.title != updated.title ||
                existing.note.body != updated.body ||
                existing.sortedChecklist.map { Triple(it.text, it.isChecked, it.indentLevel) } !=
                ordered.map { Triple(it.text, it.isChecked, it.indentLevel) }

            if (contentChanged) {
                val lastSavedAt = existing?.versions?.maxOfOrNull { it.savedAt } ?: 0L
                val versionTs = maxOf(System.currentTimeMillis(), lastSavedAt + 1L)
                dao.insertVersion(
                    NoteVersionEntity(
                        noteId = note.id,
                        titleSnapshot = updated.title,
                        bodySnapshot = updated.body,
                        checklistJsonSnapshot = encodeChecklist(
                            ordered.map { ChecklistSnapshotItem(it.text, it.isChecked, it.indentLevel) }
                        ),
                        changeLabel = versionLabel,
                        savedAt = versionTs,
                    )
                )
                dao.pruneVersions(note.id, MAX_VERSIONS_PER_NOTE)
            }
        }

        val oldTitle = existing?.note?.title.orEmpty()
        if (oldTitle.isNotBlank() && updated.title.isNotBlank() &&
            NoteLinks.normalize(oldTitle) != NoteLinks.normalize(updated.title)
        ) {
            updateLinksAfterRename(note.id, oldTitle, updated.title)
        }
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

    suspend fun restoreVersion(noteId: String, version: NoteVersionEntity) {
        val current = dao.getNoteByIdOnce(noteId) ?: return
        val lastSavedAt = current.versions.maxOfOrNull { it.savedAt } ?: 0L
        val backupTs = maxOf(System.currentTimeMillis(), lastSavedAt + 1L)
        // Snapshot current state before restoring so the user never loses work
        dao.insertVersion(
            NoteVersionEntity(
                noteId = noteId,
                titleSnapshot = current.note.title,
                bodySnapshot = current.note.body,
                checklistJsonSnapshot = encodeChecklist(
                    current.sortedChecklist.map { ChecklistSnapshotItem(it.text, it.isChecked, it.indentLevel) }
                ),
                changeLabel = "Backup before restore",
                savedAt = backupTs,
            )
        )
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
    suspend fun toggleChecklistItem(noteId: String, itemId: String) {
        val current = dao.getNoteByIdOnce(noteId) ?: return
        val updated = current.sortedChecklist.map {
            if (it.id == itemId) it.copy(isChecked = !it.isChecked) else it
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

    // Note actions
    suspend fun updateNoteFlags(
        noteIds: Collection<String>,
        isPinned: Boolean? = null,
        isArchived: Boolean? = null,
        isTrashed: Boolean? = null,
        colorKey: String? = null,
        isLocked: Boolean? = null,
    ) {
        val now = System.currentTimeMillis()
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
        }
    }

    suspend fun duplicateNote(noteId: String): String? {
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
    suspend fun emptyTrash() = dao.emptyTrash()

    // Attachments
    suspend fun addAttachment(attachment: AttachmentEntity) {
        dao.upsertAttachment(attachment)
        dao.getNoteByIdOnce(attachment.noteId)?.note?.let {
            dao.upsertNote(it.copy(updatedAt = System.currentTimeMillis(), isDirty = true))
        }
    }

    suspend fun removeAttachment(attachmentId: String) = dao.deleteAttachment(attachmentId)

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
