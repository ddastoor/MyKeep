package com.example.domain

import com.example.data.local.NoteWithDetails
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * SHA-256 fingerprint of what a note *contains*: title, text or checklist, and attachments (by
 * file content, not file name). Colour, tags, pins and timestamps don't count, so two notes with
 * the same hash are exact duplicates. Used to reject a new note that duplicates an existing one.
 */
object NoteContentHash {

    /** Cache of attachment file hashes, keyed by path + size + modified time. */
    private val fileHashes = ConcurrentHashMap<String, String>()

    /** Returns null for an empty note (nothing to compare). */
    fun of(details: NoteWithDetails): String? {
        val note = details.note
        val title = normalize(note.title)
        val body = normalize(note.body)
        val items = details.checklistItems.sortedBy { it.sortOrder }
            .map { "${if (it.isChecked) "x" else " "}|${it.indentLevel}|${it.text.trim()}" }
            .filter { it.substringAfterLast('|').isNotEmpty() }
        val attachments = details.attachments.map { attachmentFingerprint(it.type, it.localPath) }.sorted()
        if (title.isEmpty() && body.isEmpty() && items.isEmpty() && attachments.isEmpty()) return null

        val canonical = buildString {
            append("mykeep-note-v1\n")
            append("title:").append(title).append('\n')
            append("body:").append(body).append('\n')
            items.forEach { append("item:").append(it).append('\n') }
            attachments.forEach { append("att:").append(it).append('\n') }
        }
        return sha256(canonical.toByteArray(Charsets.UTF_8))
    }

    /** Same line endings and no trailing spaces, so invisible differences don't hide a duplicate. */
    fun normalize(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n').lines().joinToString("\n") { it.trimEnd() }.trim()

    /** Content-based key for an attachment (SHA-256 of its file bytes, or reference key when no file exists). */
    fun attachmentKey(attachment: com.example.data.local.AttachmentEntity): String =
        attachmentFingerprint(attachment.type, attachment.localPath)

    /**
     * Returns only [candidates] whose content is not already present in [existing] or an earlier
     * candidate, preventing duplicate media files when notes are merged.
     */
    fun deduplicateAttachments(
        existing: List<com.example.data.local.AttachmentEntity>,
        candidates: List<com.example.data.local.AttachmentEntity>,
    ): List<com.example.data.local.AttachmentEntity> {
        val seen = existing.mapTo(mutableSetOf()) { attachmentKey(it) }
        return candidates.filter { seen.add(attachmentKey(it)) }
    }

    private fun attachmentFingerprint(type: String, localPath: String): String {
        val file = File(localPath)
        if (!file.isFile) return "$type:ref:$localPath"
        val key = "${file.absolutePath}|${file.length()}|${file.lastModified()}"
        val hash = fileHashes.getOrPut(key) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().toHex()
        }
        return "$type:file:$hash"
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
