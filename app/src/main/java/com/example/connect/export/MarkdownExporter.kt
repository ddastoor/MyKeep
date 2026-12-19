package com.example.connect.export

import com.example.data.local.AttachmentType
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.repository.NotesRepository
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One Markdown file to write, with the attachment files it links to. */
data class MarkdownFile(
    val noteId: String,
    val fileName: String,
    val content: String,
    val contentHash: String,
    val attachments: List<ExportedAttachment>,
)

data class ExportedAttachment(val sourcePath: String, val exportName: String)

/** What a folder sync should do, given what was exported last time. */
data class ExportPlan(
    val files: List<MarkdownFile>,
    /** File names written last time that now belong to no exported note (renamed, trashed or deleted). */
    val staleFileNames: List<String>,
)

/** The record kept in the export folder of which note went to which file. */
data class ExportIndexEntry(val fileName: String, val contentHash: String)

/**
 * Turns notes into Obsidian-friendly Markdown: YAML front matter, `- [ ]` checklists,
 * nested tags as `Work/Projects`, and attachments copied into an `attachments` folder.
 */
object MarkdownExporter {
    const val ATTACHMENTS_DIR = "attachments"
    const val INDEX_FILE = ".mykeep-export.json"
    private const val MAX_NAME_LENGTH = 80

    private fun isoFormat() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)

    fun shouldExport(details: NoteWithDetails, includeArchived: Boolean): Boolean =
        !details.note.isTrashed && !details.note.isPrivate && (includeArchived || !details.note.isArchived)

    fun tagPath(tag: TagEntity, tagMap: Map<String, TagEntity>): String =
        NotesRepository.breadcrumbForTag(tag.id, tagMap)
            .split(" › ")
            .joinToString("/") { it.trim().replace(Regex("\\s+"), "-").replace(Regex("[^\\p{L}\\p{N}_\\-]"), "") }
            .trim('/')

    private fun yamlString(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""

    fun attachmentExportName(attachmentId: String, sourcePath: String): String {
        val ext = sourcePath.substringAfterLast('.', "").lowercase().takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
        return if (ext != null) "$attachmentId.$ext" else attachmentId
    }

    fun render(details: NoteWithDetails, tagMap: Map<String, TagEntity>, timeZone: TimeZone = TimeZone.getDefault()): String {
        val note = details.note
        val iso = isoFormat().apply { this.timeZone = timeZone }
        val sb = StringBuilder()
        sb.appendLine("---")
        if (note.title.isNotBlank()) sb.appendLine("title: ${yamlString(note.title)}")
        sb.appendLine("created: ${iso.format(Date(note.createdAt))}")
        sb.appendLine("updated: ${iso.format(Date(note.updatedAt))}")
        val tags = details.tags.map { tagPath(it, tagMap) }.filter { it.isNotEmpty() }.distinct().sorted()
        if (tags.isNotEmpty()) {
            sb.appendLine("tags:")
            tags.forEach { sb.appendLine("  - $it") }
        }
        if (note.colorKey != "DEFAULT") sb.appendLine("color: ${note.colorKey.lowercase()}")
        if (note.isPinned) sb.appendLine("pinned: true")
        if (note.isArchived) sb.appendLine("archived: true")
        note.reminderTimeMillis?.let { sb.appendLine("reminder: ${iso.format(Date(it))}") }
        if (details.hasLocation) {
            val place = note.locationName ?: note.locationAddress ?: ""
            if (place.isNotBlank()) sb.appendLine("location: ${yamlString(place)}")
            if (note.locationLat != null && note.locationLng != null) {
                sb.appendLine("coordinates: [${note.locationLat}, ${note.locationLng}]")
            }
        }
        sb.appendLine("mykeep_id: ${note.id}")
        sb.appendLine("---")
        sb.appendLine()

        if (note.body.isNotBlank()) {
            sb.appendLine(note.body.trimEnd())
        }
        val items = details.sortedChecklist
        if (note.noteType == NoteType.CHECKLIST || items.isNotEmpty()) {
            if (items.isNotEmpty() && note.body.isNotBlank()) sb.appendLine()
            items.forEach { item ->
                val indent = "  ".repeat(item.indentLevel.coerceIn(0, 6))
                sb.appendLine("$indent- [${if (item.isChecked) "x" else " "}] ${item.text.replace("\n", " ")}")
            }
        }
        val attachments = details.attachments.sortedBy { it.createdAt }
        if (attachments.isNotEmpty()) {
            sb.appendLine()
            attachments.forEach { att ->
                val name = attachmentExportName(att.id, att.localPath)
                val label = att.caption.ifBlank {
                    when (att.type) {
                        AttachmentType.VOICE -> "Voice note"
                        AttachmentType.DRAWING -> "Drawing"
                        AttachmentType.VIDEO -> "Video"
                        else -> "Image"
                    }
                }.replace("[", "(").replace("]", ")")
                when (att.type) {
                    AttachmentType.IMAGE, AttachmentType.DRAWING -> sb.appendLine("![$label]($ATTACHMENTS_DIR/$name)")
                    AttachmentType.LINK_PREVIEW -> sb.appendLine("- [$label](${att.localPath})")
                    else -> sb.appendLine("- [$label]($ATTACHMENTS_DIR/$name)")
                }
            }
        }
        return sb.toString()
    }

    /** A file name safe on Android, Windows and in Obsidian links, without the `.md` extension. */
    fun baseName(details: NoteWithDetails): String {
        val fromTitle = details.note.title
            .replace(Regex("[\\\\/:*?\"<>|#^\\[\\]\\p{Cntrl}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
            .take(MAX_NAME_LENGTH)
            .trim()
        if (fromTitle.isNotEmpty()) return fromTitle
        val firstLine = (details.note.body.lineSequence().firstOrNull { it.isNotBlank() }
            ?: details.sortedChecklist.firstOrNull()?.text).orEmpty()
            .replace(Regex("[\\\\/:*?\"<>|#^\\[\\]\\p{Cntrl}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim().trim('.').take(40).trim()
        val date = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date(details.note.createdAt))
        return if (firstLine.isNotEmpty()) "$firstLine ($date)" else "Untitled $date"
    }

    private fun stemWithoutCounter(fileName: String): String =
        fileName.removeSuffix(".md").replace(Regex(" \\(\\d+\\)$"), "")

    fun hash(content: String): String =
        MessageDigest.getInstance("SHA-256").digest(content.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    /**
     * Picks a stable file for every note: a note keeps its old file while its title is unchanged,
     * and names that clash get " (2)", " (3)" and so on.
     */
    fun plan(
        notes: List<NoteWithDetails>,
        tags: List<TagEntity>,
        previous: Map<String, ExportIndexEntry>,
        includeArchived: Boolean,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): ExportPlan {
        val tagMap = tags.associateBy { it.id }
        val exported = notes.filter { shouldExport(it, includeArchived) }.sortedBy { it.note.createdAt }
        val taken = mutableSetOf<String>()
        val names = mutableMapOf<String, String>()

        // First keep existing names that still fit, so a new note can't steal an old note's file.
        exported.forEach { d ->
            val old = previous[d.note.id]?.fileName ?: return@forEach
            if (stemWithoutCounter(old).equals(baseName(d), ignoreCase = true) && taken.add(old.lowercase())) {
                names[d.note.id] = old
            }
        }
        exported.forEach { d ->
            if (d.note.id in names) return@forEach
            val base = baseName(d)
            var candidate = "$base.md"
            var n = 2
            while (candidate.lowercase() in taken) {
                candidate = "$base ($n).md"
                n++
            }
            taken.add(candidate.lowercase())
            names[d.note.id] = candidate
        }

        val files = exported.map { d ->
            val content = render(d, tagMap, timeZone)
            MarkdownFile(
                noteId = d.note.id,
                fileName = names.getValue(d.note.id),
                content = content,
                contentHash = hash(content),
                attachments = d.attachments
                    .filter { it.type != AttachmentType.LINK_PREVIEW && it.localPath.isNotBlank() }
                    .map { ExportedAttachment(it.localPath, attachmentExportName(it.id, it.localPath)) },
            )
        }
        val keptNames = files.map { it.fileName.lowercase() }.toSet()
        val stale = previous.values.map { it.fileName }.filter { it.lowercase() !in keptNames }.distinct()
        return ExportPlan(files, stale)
    }
}
