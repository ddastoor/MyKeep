package com.example.data.vault

import com.example.data.local.AttachmentEntity
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.MyKeepDao
import com.example.data.local.NoteEntity
import com.example.data.local.NoteVersionEntity
import com.example.data.local.NoteWithDetails
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import javax.crypto.SecretKey

/**
 * A [MyKeepDao] that keeps locked notes encrypted in the database while the rest of the app works
 * with plain text.
 *
 * Reads: sealed text is opened with the vault key. Without the key (vault locked, or a note sealed
 * with another vault's key) it reads as an empty string, so nothing locked can leak into search,
 * widgets or connected apps.
 *
 * Writes, for a locked note: plain text is sealed when the key is available. Without the key, an
 * empty value never replaces sealed text, because that empty value is what a masked read returned;
 * this makes "read, change a flag, write back" safe while the vault is locked. Non-empty plain text
 * is stored as is and sealed at the next unlock (see `NotesRepository.sealLockedNotes`).
 * For a note that isn't locked, sealed text is opened when the key is there. If it can't be opened
 * the note stays locked rather than lose its content.
 *
 * A sensitive note (one with its own password, see [SensitiveNotes]) follows the same rules with
 * its own key in place of the vault key; that key is open only while the note is being viewed.
 */
class VaultSealingDao(
    private val raw: MyKeepDao,
    private val session: StateFlow<VaultSession.State>,
) : MyKeepDao by raw {

    private fun keyFor(note: NoteEntity): SecretKey? = session.value.keyFor(note)

    // ---- reads ----

    override fun observeAllNotesWithDetails(): Flow<List<NoteWithDetails>> =
        combine(raw.observeAllNotesWithDetails(), session) { list, s -> list.map { openDetails(it, s.keyFor(it.note)) } }

    override suspend fun getAllNotesWithDetailsOnce(): List<NoteWithDetails> =
        raw.getAllNotesWithDetailsOnce().map { openDetails(it, keyFor(it.note)) }

    override fun observeNoteById(noteId: String): Flow<NoteWithDetails?> =
        combine(raw.observeNoteById(noteId), session) { d, s -> d?.let { openDetails(it, s.keyFor(it.note)) } }

    override suspend fun getNoteByIdOnce(noteId: String): NoteWithDetails? =
        raw.getNoteByIdOnce(noteId)?.let { openDetails(it, keyFor(it.note)) }

    override suspend fun getNotesDueForReset(now: Long): List<NoteWithDetails> =
        raw.getNotesDueForReset(now).map { openDetails(it, keyFor(it.note)) }

    override suspend fun getLockScreenNotes(): List<NoteWithDetails> =
        raw.getLockScreenNotes().map { openDetails(it, keyFor(it.note)) }

    override suspend fun getTitledNotesOnce(): List<NoteEntity> =
        raw.getTitledNotesOnce().map { openNote(it, keyFor(it)) }.filter { it.title.isNotBlank() }

    override suspend fun findNoteByFingerprint(fingerprint: String): NoteEntity? =
        raw.findNoteByFingerprint(fingerprint)?.let { openNote(it, keyFor(it)) }

    override fun observeVersionsForNote(noteId: String): Flow<List<NoteVersionEntity>> =
        combine(raw.observeVersionsForNote(noteId), session) { list, s ->
            val k = raw.getNoteByIdOnce(noteId)?.note?.let { s.keyFor(it) }
            list.map { openVersion(it, k) }
        }

    // ---- writes ----

    override suspend fun upsertNote(note: NoteEntity) = raw.upsertNote(sealNote(note))

    override suspend fun updateNote(note: NoteEntity) = raw.updateNote(sealNote(note))

    override suspend fun upsertChecklistItems(items: List<ChecklistItemEntity>) =
        raw.upsertChecklistItems(sealItems(items))

    override suspend fun replaceChecklistItems(noteId: String, items: List<ChecklistItemEntity>) =
        raw.replaceChecklistItems(noteId, sealItems(items.map { it.copy(noteId = noteId) }))

    override suspend fun insertVersion(version: NoteVersionEntity) {
        val stored = raw.getNoteByIdOnce(version.noteId)
        val k = stored?.note?.let { keyFor(it) }
        val locked = stored?.note?.isPrivate == true
        if (locked && stored != null && !stored.canOpenAll(k)) {
            // Built from a masked read: an empty snapshot is worthless, and the real one can't be made.
            return
        }
        raw.insertVersion(
            version.copy(
                titleSnapshot = writeField(version.titleSnapshot, null, locked, k),
                bodySnapshot = writeField(version.bodySnapshot, null, locked, k),
                checklistJsonSnapshot = writeField(version.checklistJsonSnapshot, null, locked, k),
            )
        )
    }

    override suspend fun upsertAttachment(attachment: AttachmentEntity) {
        val stored = raw.getNoteByIdOnce(attachment.noteId)
        val previous = stored?.attachments?.firstOrNull { it.id == attachment.id }
        val locked = stored?.note?.isPrivate == true
        val k = stored?.note?.let { keyFor(it) }
        raw.upsertAttachment(
            attachment.copy(
                caption = writeField(attachment.caption, previous?.caption, locked, k),
                transcript = writeField(attachment.transcript, previous?.transcript, locked, k),
            )
        )
    }

    override suspend fun setAttachmentTranscript(attachmentId: String, transcript: String) {
        val owner = raw.getAllNotesWithDetailsOnce().firstOrNull { d -> d.attachments.any { it.id == attachmentId } }
        val previous = owner?.attachments?.firstOrNull { it.id == attachmentId }
        val locked = owner?.note?.isPrivate == true
        raw.setAttachmentTranscript(attachmentId, writeField(transcript, previous?.transcript, locked, owner?.note?.let { keyFor(it) }))
    }

    private suspend fun sealNote(incoming: NoteEntity): NoteEntity {
        val stored = raw.getNoteByIdOnce(incoming.id)?.note
        // A note's own password is removed by NotesRepository.removeSensitivePassword, underneath this
        // layer. A write that drops it but carries no readable text (a blank, masked read, or
        // ciphertext) keeps it; one that carries plain text is a removal synced from another device.
        fun blankOrSealed(v: String) = v.isEmpty() || VaultCrypto.isSealed(v)
        val note = if (incoming.sensitiveKey == null && stored?.sensitiveKey != null &&
            blankOrSealed(incoming.title) && blankOrSealed(incoming.body)
        ) {
            incoming.copy(sensitiveKey = stored.sensitiveKey)
        } else {
            incoming
        }
        val k = keyFor(note)
        val title = writeField(note.title, stored?.title, note.isPrivate, k)
        val body = writeField(note.body, stored?.body, note.isPrivate, k)
        // A note whose text is still sealed can't be shown unlocked, so it keeps its lock.
        val stillSealed = !note.isSensitive && (VaultCrypto.isSealed(title) || VaultCrypto.isSealed(body))
        return note.copy(title = title, body = body, isLocked = note.isLocked || stillSealed)
    }

    private suspend fun sealItems(items: List<ChecklistItemEntity>): List<ChecklistItemEntity> {
        if (items.isEmpty()) return items
        return items.groupBy { it.noteId }.flatMap { (noteId, group) ->
            val stored = raw.getNoteByIdOnce(noteId)
            val locked = stored?.note?.isPrivate == true
            val k = stored?.note?.let { keyFor(it) }
            val previous = stored?.checklistItems.orEmpty().associateBy { it.id }
            group.map { it.copy(text = writeField(it.text, previous[it.id]?.text, locked, k)) }
        }.let { sealed ->
            // Keep the caller's order.
            val byId = sealed.associateBy { it.id }
            items.map { byId.getValue(it.id) }
        }
    }

    companion object {
        /** What to store for one text field. See the class comment for the rules. */
        fun writeField(incoming: String, stored: String?, locked: Boolean, key: SecretKey?): String {
            if (VaultCrypto.isSealed(incoming)) {
                if (locked || key == null) return incoming
                return VaultCrypto.open(incoming, key) ?: incoming
            }
            // An empty value is what a masked read returns: never let it wipe text we can't read.
            if (incoming.isEmpty() && stored != null && VaultCrypto.isSealed(stored) &&
                VaultCrypto.open(stored, key) == null
            ) return stored
            if (locked && key != null) return VaultCrypto.seal(incoming, key)
            return incoming
        }

        fun openText(value: String, key: SecretKey?): String = VaultCrypto.open(value, key) ?: ""

        fun openNote(note: NoteEntity, key: SecretKey?): NoteEntity {
            if (!VaultCrypto.isSealed(note.title) && !VaultCrypto.isSealed(note.body)) return note
            return note.copy(title = openText(note.title, key), body = openText(note.body, key))
        }

        fun openVersion(v: NoteVersionEntity, key: SecretKey?): NoteVersionEntity {
            if (!VaultCrypto.isSealed(v.titleSnapshot) && !VaultCrypto.isSealed(v.bodySnapshot) &&
                !VaultCrypto.isSealed(v.checklistJsonSnapshot)
            ) return v
            return v.copy(
                titleSnapshot = openText(v.titleSnapshot, key),
                bodySnapshot = openText(v.bodySnapshot, key),
                checklistJsonSnapshot = VaultCrypto.open(v.checklistJsonSnapshot, key) ?: "[]",
            )
        }

        fun openDetails(d: NoteWithDetails, key: SecretKey?): NoteWithDetails {
            if (!d.hasSealedText()) return d
            return d.copy(
                note = openNote(d.note, key),
                checklistItems = d.checklistItems.map { it.copy(text = openText(it.text, key)) },
                attachments = d.attachments.map {
                    it.copy(caption = openText(it.caption, key), transcript = openText(it.transcript, key))
                },
                versions = d.versions.map { openVersion(it, key) },
            )
        }
    }
}

/** True when any text of this note is stored sealed. */
fun NoteWithDetails.hasSealedText(): Boolean =
    VaultCrypto.isSealed(note.title) || VaultCrypto.isSealed(note.body) ||
        checklistItems.any { VaultCrypto.isSealed(it.text) } ||
        attachments.any { VaultCrypto.isSealed(it.caption) || VaultCrypto.isSealed(it.transcript) } ||
        versions.any {
            VaultCrypto.isSealed(it.titleSnapshot) || VaultCrypto.isSealed(it.bodySnapshot) ||
                VaultCrypto.isSealed(it.checklistJsonSnapshot)
        }

/** True when [key] opens every sealed text of this note (trivially true when nothing is sealed). */
fun NoteWithDetails.canOpenAll(key: SecretKey?): Boolean {
    fun ok(s: String) = VaultCrypto.open(s, key) != null
    return ok(note.title) && ok(note.body) && checklistItems.all { ok(it.text) } &&
        attachments.all { ok(it.caption) && ok(it.transcript) }
}

/** True when this locked note still has text stored in the clear. */
fun NoteWithDetails.hasPlainLockedText(): Boolean {
    if (!note.isPrivate) return false
    fun plain(s: String) = s.isNotEmpty() && !VaultCrypto.isSealed(s)
    return plain(note.title) || plain(note.body) ||
        checklistItems.any { plain(it.text) } ||
        attachments.any { plain(it.caption) || plain(it.transcript) } ||
        versions.any { plain(it.titleSnapshot) || plain(it.bodySnapshot) || (plain(it.checklistJsonSnapshot) && it.checklistJsonSnapshot != "[]") }
}
