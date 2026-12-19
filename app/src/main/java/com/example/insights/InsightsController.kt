package com.example.insights

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.capture.ImageTextRecognizer
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.preferences.InsightPrefs
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.NotesRepository
import com.example.data.vault.SecureExport
import com.example.domain.DeviceName
import com.example.domain.Insights
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * The actions behind the knowledge, insight and privacy features (the web's insightsStore.ts):
 * journal, habits, cross-device clipboard, covers, custom order, documents and encrypted backups.
 * Habits, journal entries and the clipboard are ordinary notes marked by their source fingerprint,
 * so they sync through Drive with no new data.
 */
class InsightsController(
    private val repository: NotesRepository,
    val prefs: InsightPrefs,
    private val appContext: Context,
    private val driveSync: GoogleDriveSyncManager?,
    private val ocr: ImageTextRecognizer?,
) {
    // ---------------- Journal ----------------
    /** Today's journal entry, made with the day's prompt when there isn't one yet. */
    suspend fun openOrCreateJournal(now: Long = System.currentTimeMillis()): String {
        val key = Insights.journalKey(now)
        repository.findByFingerprint(key)?.takeIf { !it.isTrashed }?.let { return it.id }
        val tag = repository.ensureTagPath("Journal")
        return repository.createNote(
            title = Insights.journalTitle(now),
            body = "${Insights.journalPrompt(now)}\n\n",
            sourceFingerprint = key,
            tagIds = listOfNotNull(tag?.id),
        )
    }

    // ---------------- Habits ----------------
    suspend fun createHabit(name: String): String =
        repository.createNote(title = name.trim().ifEmpty { "New habit" }, body = "", sourceFingerprint = Insights.HABIT, colorKey = "GREEN")

    suspend fun toggleHabit(noteId: String, dayKey: String = Insights.dayKey(System.currentTimeMillis())) {
        repository.updateNote(noteId) { it.copy(body = Insights.toggleHabitDay(it.body, dayKey)) }
    }

    // ---------------- Cross-device clipboard ----------------
    suspend fun sendClip(text: String): Boolean {
        if (text.isBlank()) return false
        val existing = repository.findByFingerprint(Insights.CLIPBOARD)?.takeIf { !it.isTrashed }
        if (existing == null) {
            repository.createNote(
                title = "Clipboard",
                body = Insights.addClip("", text, DeviceName.current),
                sourceFingerprint = Insights.CLIPBOARD,
            )
        } else {
            repository.updateNote(existing.id) { it.copy(body = Insights.addClip(it.body, text, DeviceName.current)) }
        }
        return true
    }

    // ---------------- Covers and custom order ----------------
    suspend fun setCover(noteId: String, coverKey: String?) {
        repository.updateNote(noteId, touch = false) { it.copy(coverKey = coverKey) }
    }

    /** Moves [noteId] [delta] places within [ordered] (the list as shown) and saves its new position. */
    suspend fun move(ordered: List<NoteWithDetails>, noteId: String, delta: Int) {
        val i = ordered.indexOfFirst { it.note.id == noteId }
        val j = i + delta
        if (i < 0 || j < 0 || j >= ordered.size) return
        var orders = ordered.associate { it.note.id to it.note.manualOrder }
        // Notes never ordered before share 0: number them as shown first, so moves are stable.
        if (orders.values.toSet().size != ordered.size) {
            orders = ordered.mapIndexed { idx, d -> d.note.id to idx.toDouble() }.toMap()
            ordered.forEachIndexed { idx, d -> repository.updateNote(d.note.id, touch = false) { it.copy(manualOrder = idx.toDouble()) } }
        }
        val list = ordered.map { it.note.id }.toMutableList()
        list.removeAt(i)
        list.add(j, noteId)
        val value = Insights.orderBetween(list.getOrNull(j - 1)?.let { orders[it] }, list.getOrNull(j + 1)?.let { orders[it] })
        repository.updateNote(noteId, touch = false) { it.copy(manualOrder = value) }
    }

    // ---------------- Documents ----------------
    data class AddedDocument(val attachmentId: String, val name: String, val chars: Int)

    /** Copies a picked document into the note and keeps its text for search and Ask MyKeep. */
    suspend fun addDocument(noteId: String, uri: Uri): AddedDocument? = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: "Document.${DocumentText.extension(mime)}"
        val id = UUID.randomUUID().toString()
        val dir = File(appContext.filesDir, "attachments").apply { mkdirs() }
        val file = File(dir, "doc_${id.take(8)}.${DocumentText.extension(mime, name)}")
        val copied = runCatching { resolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } }.getOrNull()
        if (copied == null || !file.exists()) return@withContext null
        val text = DocumentText.extract(file, mime, ocr)
        repository.addAttachment(
            AttachmentEntity(id = id, noteId = noteId, type = AttachmentType.DOCUMENT, localPath = file.absolutePath, caption = name, mimeType = mime, transcript = text),
        )
        AddedDocument(id, name, text.length)
    }

    /** A new note holding the document, titled after its file name. */
    suspend fun noteFromDocument(uri: Uri): String? {
        val noteId = repository.createNote(title = "", body = "", noteType = NoteType.TEXT)
        val doc = addDocument(noteId, uri)
        if (doc == null) {
            repository.deleteNotePermanently(noteId)
            return null
        }
        repository.updateNote(noteId) { it.copy(title = doc.name.substringBeforeLast('.')) }
        return noteId
    }

    // ---------------- Encrypted backups ----------------
    suspend fun encryptedBackup(password: String): String {
        val sync = driveSync ?: error("Backups aren't available")
        val bundle = sync.exportLocalBundleJson()
        return withContext(Dispatchers.Default) { SecureExport.encrypt(bundle, password) }
    }

    /** Merges an encrypted backup into this device's notes; null when the password is wrong or the file damaged. */
    suspend fun restoreEncryptedBackup(text: String, password: String): Int? {
        val sync = driveSync ?: return null
        val plain = withContext(Dispatchers.Default) { SecureExport.decrypt(text, password) } ?: return null
        return runCatching { sync.mergeRemoteBundleJson(plain) }.getOrNull()
    }
}
