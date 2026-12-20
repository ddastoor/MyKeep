package com.example.connect.export

import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * One-tap "plain export for life": every note as a Markdown file with its images, drawings,
 * recordings and videos in an `attachments` folder, written as one .zip. Same layout as the web
 * app's Download Markdown .zip. Locked and password notes are left out (their text is encrypted).
 */
object MarkdownZipExport {
    data class Result(val notes: Int, val attachments: Int, val skippedPrivate: Int)

    fun write(notes: List<NoteWithDetails>, tags: List<TagEntity>, out: OutputStream): Result {
        val plan = MarkdownExporter.plan(notes, tags, previous = emptyMap(), includeArchived = true)
        var attachments = 0
        val written = mutableSetOf<String>()
        ZipOutputStream(out.buffered()).use { zip ->
            plan.files.forEach { f ->
                zip.putNextEntry(ZipEntry(f.fileName))
                zip.write(f.content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                f.attachments.forEach { a ->
                    val src = File(a.sourcePath)
                    val name = "${MarkdownExporter.ATTACHMENTS_DIR}/${a.exportName}"
                    if (src.isFile && written.add(name)) {
                        zip.putNextEntry(ZipEntry(name))
                        src.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                        attachments++
                    }
                }
            }
        }
        val skipped = notes.count { !it.note.isTrashed && it.note.isPrivate }
        return Result(plan.files.size, attachments, skipped)
    }
}
