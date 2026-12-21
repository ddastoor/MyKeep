package com.example.capture

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.NoteType
import com.example.data.repository.NotesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

/** Options read from user preferences for one capture. */
data class CaptureOptions(
    val fetchLinkPreviews: Boolean = true,
    val grabImageText: Boolean = true,
)

/**
 * Turns shared content, clipboard text and photos into notes. Everything runs on the device; the
 * only network request is to a shared link's own page, and only when link previews are on.
 */
class QuickCaptureController(
    private val repository: NotesRepository,
    private val appContext: Context,
    private val linkPreviewFetcher: LinkPreviewFetcher,
    private val textRecognizer: ImageTextRecognizer,
    private val attachmentsDir: File = File(appContext.filesDir, "attachments"),
) {

    /**
     * Creates a note from content shared by another app.
     *
     * Links get the page's title as the note title, its description in the body and its preview
     * image as an attachment. Images are copied in and, with [CaptureOptions.grabImageText], their
     * text is added to the body so it can be searched.
     */
    suspend fun captureShared(
        sharedTitle: String?,
        sharedText: String?,
        sharedImageUris: List<Uri>,
        options: CaptureOptions,
    ): String {
        val text = sharedText?.trim().orEmpty()
        val subject = sharedTitle?.trim().orEmpty()
        val url = LinkPreviewParser.extractFirstUrl(text)

        val preview = if (url != null && options.fetchLinkPreviews) {
            withTimeoutOrNull(LINK_TIMEOUT_MS) { linkPreviewFetcher.fetch(url) }
        } else {
            null
        }

        val previewTitle = preview?.title
        val title = when {
            subject.isNotEmpty() && !LinkPreviewParser.isBareUrl(subject) -> subject
            !previewTitle.isNullOrBlank() -> previewTitle
            url != null -> LinkPreviewParser.hostOf(url) ?: "Shared link"
            sharedImageUris.isNotEmpty() && text.isEmpty() -> "Shared image"
            else -> "Shared Clip"
        }
        var body = buildLinkBody(text, preview)

        val noteId = repository.createNote(title = title, body = body, noteType = NoteType.TEXT)

        if (url != null) {
            repository.addAttachment(
                AttachmentEntity(
                    noteId = noteId,
                    type = AttachmentType.LINK_PREVIEW,
                    localPath = url,
                    caption = preview?.title?.takeIf { it.isNotBlank() } ?: url,
                    mimeType = "text/uri-list",
                )
            )
            val imageUrl = preview?.imageUrl
            if (imageUrl != null) {
                val dest = newAttachmentFile("link", "jpg")
                if (withTimeoutOrNull(LINK_TIMEOUT_MS) { linkPreviewFetcher.downloadImage(imageUrl, dest) } == true) {
                    repository.addAttachment(
                        AttachmentEntity(
                            noteId = noteId,
                            type = AttachmentType.IMAGE,
                            localPath = dest.absolutePath,
                            caption = preview.title ?: "Link preview",
                            mimeType = "image/*",
                        )
                    )
                } else {
                    dest.delete()
                }
            }
        }

        var grabbedText = false
        sharedImageUris.forEach { uri ->
            val att = copyUriToAttachment(noteId, uri, AttachmentType.IMAGE) ?: return@forEach
            if (options.grabImageText) {
                val found = textRecognizer.recognize(File(att.localPath))
                if (found != null) {
                    body = ImageTextFormatter.appendTo(body, found)
                    grabbedText = true
                }
            }
        }
        if (grabbedText) setBody(noteId, body)
        return noteId
    }

    /** Saves copied clipboard text as a new note. Links go through the same path as shared links. */
    suspend fun captureClipboardText(text: String, options: CaptureOptions): String =
        captureShared(
            sharedTitle = if (LinkPreviewParser.extractFirstUrl(text) != null) null else "Copied text",
            sharedText = text,
            sharedImageUris = emptyList(),
            options = options,
        )

    /**
     * Creates a note from a photo: the photo is attached and its text becomes the body.
     * Returns the note id and whether any text was found.
     */
    suspend fun captureTextFromPhoto(uri: Uri): Pair<String, Boolean> {
        val noteId = repository.createNote(title = "Text from photo", body = "", noteType = NoteType.TEXT)
        val att = copyUriToAttachment(noteId, uri, AttachmentType.IMAGE)
        val found = att?.let { textRecognizer.recognize(File(it.localPath)) }
        if (found != null) {
            val title = firstLineTitle(found) ?: "Text from photo"
            val note = repository.getNoteOnce(noteId)?.note
            if (note != null) {
                repository.saveNoteEdits(
                    note = note.copy(title = title, body = found),
                    checklistItems = emptyList(),
                    recordVersion = false,
                )
            }
        }
        return noteId to (found != null)
    }

    /** Runs OCR on an image attachment of an existing note. */
    suspend fun recognizeAttachment(attachment: AttachmentEntity): String? =
        textRecognizer.recognize(File(attachment.localPath))

    /** Appends recognized text to a saved note's body (used when the note is not being edited). */
    suspend fun appendImageTextToNote(noteId: String, text: String) {
        val details = repository.getNoteOnce(noteId) ?: return
        setBody(noteId, ImageTextFormatter.appendTo(details.note.body, text))
    }

    suspend fun copyUriToAttachment(noteId: String, uri: Uri, type: String): AttachmentEntity? =
        withContext(Dispatchers.IO) {
            runCatching {
                val mime = appContext.contentResolver.getType(uri) ?: "image/jpeg"
                val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "jpg"
                val file = newAttachmentFile(type.lowercase(), ext)
                val copied = appContext.contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
                if (copied == null) {
                    file.delete()
                    return@runCatching null
                }
                val att = AttachmentEntity(
                    noteId = noteId,
                    type = type,
                    localPath = file.absolutePath,
                    caption = uri.lastPathSegment ?: "Attachment",
                    mimeType = mime,
                )
                repository.addAttachment(att)
                att
            }.getOrNull()
        }

    private suspend fun setBody(noteId: String, body: String) {
        val details = repository.getNoteOnce(noteId) ?: return
        repository.saveNoteEdits(
            note = details.note.copy(body = body),
            checklistItems = details.sortedChecklist,
            recordVersion = false,
        )
    }

    private fun newAttachmentFile(prefix: String, ext: String): File {
        attachmentsDir.mkdirs()
        return File(attachmentsDir, "${prefix}_${UUID.randomUUID().toString().take(8)}.$ext")
    }

    companion object {
        private const val LINK_TIMEOUT_MS = 7_000L

        /** The note body for shared text: the text itself, plus the page description for links. */
        fun buildLinkBody(text: String, preview: LinkPreview?): String {
            val description = preview?.description?.trim().orEmpty()
            return when {
                description.isEmpty() || text.contains(description) -> text
                text.isEmpty() -> description
                else -> "$text\n\n$description"
            }
        }

        /** A short title from the first line of [text], or null when the text is a single short line. */
        fun firstLineTitle(text: String): String? {
            val first = text.trim().lineSequence().firstOrNull()?.trim().orEmpty()
            if (first.isEmpty()) return null
            return if (first.length <= 60) first else first.take(59).trimEnd() + "…"
        }
    }
}
