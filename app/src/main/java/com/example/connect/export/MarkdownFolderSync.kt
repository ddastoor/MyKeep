package com.example.connect.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.connect.ConnectSettings
import com.example.data.repository.NotesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class ExportResult(val written: Int, val unchanged: Int, val removed: Int, val attachments: Int) {
    val summary: String
        get() = buildString {
            append("$written updated, $unchanged unchanged")
            if (removed > 0) append(", $removed removed")
            if (attachments > 0) append(", $attachments attachment(s) copied")
        }
}

/**
 * Keeps a folder the user picked (for example their Obsidian vault) in step with MyKeep:
 * one Markdown file per note. Only files MyKeep wrote are ever changed or removed; they are
 * tracked in a hidden `.mykeep-export.json` index in that folder.
 */
class MarkdownFolderSync(
    private val context: Context,
    private val repository: NotesRepository,
    private val settings: ConnectSettings,
) {
    companion object {
        private val mutex = Mutex()
        private const val MIME = "application/octet-stream"

        fun persistFolderPermission(context: Context, uri: Uri) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }

        fun releaseFolderPermission(context: Context, uri: Uri) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }

        fun folderLabel(context: Context, uri: String): String =
            runCatching { DocumentFile.fromTreeUri(context, Uri.parse(uri))?.name }.getOrNull()
                ?: Uri.parse(uri).lastPathSegment?.substringAfterLast(':')?.ifBlank { null }
                ?: "Chosen folder"

        fun parseIndex(json: String): Map<String, ExportIndexEntry> = runCatching {
            val root = JSONObject(json).getJSONObject("notes")
            root.keys().asSequence().associateWith { id ->
                val o = root.getJSONObject(id)
                ExportIndexEntry(o.getString("file"), o.optString("hash"))
            }
        }.getOrDefault(emptyMap())

        fun encodeIndex(entries: Map<String, ExportIndexEntry>): String {
            val notes = JSONObject()
            entries.forEach { (id, e) -> notes.put(id, JSONObject().put("file", e.fileName).put("hash", e.contentHash)) }
            return JSONObject().put("version", 1).put("notes", notes).toString(2)
        }
    }

    suspend fun exportNow(): Result<ExportResult> = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val state = settings.current()
                val uri = state.exportFolderUri ?: error("Choose a folder first.")
                val root = DocumentFile.fromTreeUri(context, Uri.parse(uri))
                    ?.takeIf { it.canWrite() } ?: error("MyKeep can no longer write to that folder. Choose it again.")

                val existing = root.listFiles().filter { it.isFile }.associateBy { it.name.orEmpty().lowercase() }
                val indexDoc = existing[MarkdownExporter.INDEX_FILE]
                val previous = indexDoc?.let { doc ->
                    context.contentResolver.openInputStream(doc.uri)?.use { parseIndex(it.bufferedReader().readText()) }
                }.orEmpty()

                val plan = MarkdownExporter.plan(
                    notes = repository.getAllNotesOnce(),
                    tags = repository.getAllTagsOnce(),
                    previous = previous,
                    includeArchived = state.exportIncludeArchived,
                )

                var written = 0
                var unchanged = 0
                plan.files.forEach { file ->
                    val doc = existing[file.fileName.lowercase()]
                    val old = previous[file.noteId]
                    if (doc != null && old != null && old.fileName.equals(file.fileName, true) && old.contentHash == file.contentHash) {
                        unchanged++
                    } else {
                        writeText(root, doc, file.fileName, file.content)
                        written++
                    }
                }

                var removed = 0
                plan.staleFileNames.forEach { name ->
                    if (existing[name.lowercase()]?.delete() == true) removed++
                }

                val copied = copyAttachments(root, plan.files.flatMap { it.attachments })

                val index = plan.files.associate { it.noteId to ExportIndexEntry(it.fileName, it.contentHash) }
                writeText(root, indexDoc, MarkdownExporter.INDEX_FILE, encodeIndex(index))

                ExportResult(written, unchanged, removed, copied).also {
                    settings.recordExport(System.currentTimeMillis(), it.summary)
                }
            }
        }
    }

    private fun writeText(root: DocumentFile, existing: DocumentFile?, name: String, content: String) {
        val doc = existing ?: root.createFile(MIME, name) ?: error("Couldn't create $name")
        context.contentResolver.openOutputStream(doc.uri, "wt")?.use { it.write(content.toByteArray()) }
            ?: error("Couldn't write $name")
    }

    private fun copyAttachments(root: DocumentFile, attachments: List<ExportedAttachment>): Int {
        if (attachments.isEmpty()) return 0
        val dir = root.findFile(MarkdownExporter.ATTACHMENTS_DIR)?.takeIf { it.isDirectory }
            ?: root.createDirectory(MarkdownExporter.ATTACHMENTS_DIR) ?: return 0
        val present = dir.listFiles().mapNotNull { it.name?.lowercase() }.toSet()
        var copied = 0
        attachments.distinctBy { it.exportName }.forEach { att ->
            if (att.exportName.lowercase() in present) return@forEach
            val source = File(att.sourcePath)
            if (!source.isFile) return@forEach
            val target = dir.createFile(MIME, att.exportName) ?: return@forEach
            context.contentResolver.openOutputStream(target.uri, "w")?.use { out ->
                source.inputStream().use { it.copyTo(out) }
                copied++
            }
        }
        return copied
    }
}
