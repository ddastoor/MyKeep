package com.example.domain

import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.ui.theme.NoteColorTint
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

@JsonClass(generateAdapter = true)
data class KeepTakeoutNoteJson(
    val title: String? = null,
    val textContent: String? = null,
    val listContent: List<KeepTakeoutListItem>? = null,
    val labels: List<KeepTakeoutLabel>? = null,
    val annotations: List<KeepTakeoutAnnotation>? = null,
    val attachments: List<KeepTakeoutAttachment>? = null,
    val color: String? = null,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isTrashed: Boolean = false,
    val createdTimestampUsec: Long? = null,
    val userEditedTimestampUsec: Long? = null,
)

@JsonClass(generateAdapter = true)
data class KeepTakeoutListItem(
    val text: String? = null,
    val isChecked: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class KeepTakeoutLabel(
    val name: String? = null,
)

@JsonClass(generateAdapter = true)
data class KeepTakeoutAnnotation(
    val description: String? = null,
    val source: String? = null,
    val title: String? = null,
    val url: String? = null,
)

@JsonClass(generateAdapter = true)
data class KeepTakeoutAttachment(
    val filePath: String? = null,
    val mimetype: String? = null,
)

data class TakeoutImportSummary(
    val importedNotes: Int = 0,
    val skippedDuplicates: Int = 0,
    val tagsCreated: Int = 0,
    val attachmentsExtracted: Int = 0,
    val errors: List<String> = emptyList(),
)

/**
 * Parses Google Keep Takeout ZIP archives (Takeout/Keep JSON notes + sibling media)
 * and standalone Google Keep JSON exports into MyKeep's Room database with
 * automatic hierarchical tag parsing and duplicate detection.
 */
class TakeoutImportEngine(
    private val repository: NotesRepository,
    private val attachmentsDir: File,
) {
    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()
    private val noteAdapter = moshi.adapter(KeepTakeoutNoteJson::class.java)

    suspend fun importZipStream(inputStream: InputStream): TakeoutImportSummary = withContext(Dispatchers.IO) {
        val jsonEntries = mutableMapOf<String, String>()
        val binaryEntries = mutableMapOf<String, ByteArray>()
        val errors = mutableListOf<String>()

        runCatching {
            ZipInputStream(inputStream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name
                        val bytes = readEntryBytes(zis)
                        if (name.endsWith(".json", ignoreCase = true) && !name.contains("__MACOSX")) {
                            jsonEntries[name] = bytes.toString(Charsets.UTF_8)
                        } else if (!name.endsWith(".html", ignoreCase = true) && !name.contains("__MACOSX")) {
                            val fileName = name.substringAfterLast('/')
                            if (fileName.isNotBlank()) {
                                binaryEntries[fileName] = bytes
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }.onFailure { err ->
            errors.add("Could not read ZIP archive: ${err.message}")
        }

        if (jsonEntries.isEmpty() && errors.isEmpty()) {
            errors.add("No Google Keep .json notes were found inside this archive.")
        }

        importParsedEntries(jsonEntries, binaryEntries, errors)
    }

    suspend fun importSingleJson(jsonText: String, fileName: String = "note.json"): TakeoutImportSummary =
        withContext(Dispatchers.IO) {
            importParsedEntries(mapOf(fileName to jsonText), emptyMap(), mutableListOf())
        }

    private suspend fun importParsedEntries(
        jsonEntries: Map<String, String>,
        binaryEntries: Map<String, ByteArray>,
        errors: MutableList<String>,
    ): TakeoutImportSummary {
        var imported = 0
        var skipped = 0
        var attachmentsSaved = 0
        val tagsBefore = repository.getAllTagsOnce().map { it.id }.toSet()

        if (!attachmentsDir.exists()) {
            attachmentsDir.mkdirs()
        }

        for ((entryName, jsonText) in jsonEntries) {
            val parsed = runCatching { noteAdapter.fromJson(jsonText) }.getOrElse { err ->
                errors.add("Skipped $entryName: ${err.message}")
                null
            } ?: continue

            // Ignore non-Keep JSON files (e.g. archive_browser metadata)
            val looksLikeKeep = parsed.title != null ||
                parsed.textContent != null ||
                !parsed.listContent.isNullOrEmpty() ||
                parsed.createdTimestampUsec != null ||
                parsed.userEditedTimestampUsec != null
            if (!looksLikeKeep) continue

            val fingerprint = computeFingerprint(parsed)
            if (repository.findByFingerprint(fingerprint) != null) {
                skipped++
                continue
            }

            val createdMs = (parsed.createdTimestampUsec ?: parsed.userEditedTimestampUsec)
                ?.div(1000L)
                ?: System.currentTimeMillis()
            val updatedMs = (parsed.userEditedTimestampUsec ?: parsed.createdTimestampUsec)
                ?.div(1000L)
                ?: createdMs

            val isChecklist = !parsed.listContent.isNullOrEmpty()
            val checklistItems = parsed.listContent.orEmpty()
                .map { ChecklistSnapshotItem(text = it.text.orEmpty(), isChecked = it.isChecked) }

            val noteId = UUID.randomUUID().toString()
            val noteEntity = NoteEntity(
                id = noteId,
                title = parsed.title.orEmpty().trim(),
                body = parsed.textContent.orEmpty(),
                noteType = if (isChecklist) NoteType.CHECKLIST else NoteType.TEXT,
                colorKey = NoteColorTint.fromKey(parsed.color).key,
                isPinned = parsed.isPinned,
                isArchived = parsed.isArchived,
                isTrashed = parsed.isTrashed,
                sourceFingerprint = fingerprint,
                createdAt = createdMs,
                updatedAt = updatedMs,
                isDirty = true,
            )

            repository.saveNoteEdits(
                note = noteEntity,
                checklistItems = checklistItems.mapIndexed { index, item ->
                    ChecklistItemEntity(
                        noteId = noteId,
                        text = item.text,
                        isChecked = item.isChecked,
                        sortOrder = index,
                    )
                },
                recordVersion = true,
                versionLabel = "Imported from Google Takeout",
            )

            // Automatically preserve labels — slash/chevron delimiters become hierarchical tags!
            parsed.labels.orEmpty().forEach { label ->
                val rawName = label.name?.trim().orEmpty()
                if (rawName.isNotEmpty()) {
                    val tag = repository.ensureTagPath(rawName)
                    if (tag != null) {
                        repository.toggleTagOnNote(noteId, tag.id, attach = true)
                    }
                }
            }

            // Preserve link annotations
            parsed.annotations.orEmpty().forEach { ann ->
                val url = ann.url?.trim().orEmpty()
                if (url.isNotEmpty()) {
                    repository.addAttachment(
                        AttachmentEntity(
                            noteId = noteId,
                            type = AttachmentType.LINK_PREVIEW,
                            localPath = url,
                            caption = ann.title?.ifBlank { ann.description } ?: url,
                            mimeType = "text/uri-list",
                        )
                    )
                }
            }

            // Extract sibling media attachments bundled in Takeout ZIP
            parsed.attachments.orEmpty().forEach { att ->
                val fileName = att.filePath?.substringAfterLast('/')?.trim().orEmpty()
                val rawBytes = binaryEntries[fileName]
                if (fileName.isNotBlank() && rawBytes != null) {
                    val safeName = "takeout_${noteId.take(8)}_${fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
                    val destFile = File(attachmentsDir, safeName)
                    destFile.writeBytes(rawBytes)
                    val mime = att.mimetype.orEmpty()
                    val attType = when {
                        mime.startsWith("audio/") || fileName.endsWith(".3gp") || fileName.endsWith(".m4a") -> AttachmentType.VOICE
                        else -> AttachmentType.IMAGE
                    }
                    repository.addAttachment(
                        AttachmentEntity(
                            noteId = noteId,
                            type = attType,
                            localPath = destFile.absolutePath,
                            caption = fileName,
                            mimeType = mime,
                        )
                    )
                    attachmentsSaved++
                }
            }

            // Identical content to a note you already have (SHA-256 match): reject the copy.
            if (repository.rejectIfExactDuplicate(noteId) != null) {
                skipped++
                continue
            }
            imported++
        }

        val tagsAfter = repository.getAllTagsOnce().map { it.id }.toSet()
        return TakeoutImportSummary(
            importedNotes = imported,
            skippedDuplicates = skipped,
            tagsCreated = (tagsAfter - tagsBefore).size,
            attachmentsExtracted = attachmentsSaved,
            errors = errors,
        )
    }

    private fun readEntryBytes(zis: ZipInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = zis.read(buffer)
            if (read <= 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun computeFingerprint(parsed: KeepTakeoutNoteJson): String {
        val raw = buildString {
            append(parsed.title.orEmpty())
            append("|")
            append(parsed.textContent.orEmpty())
            append("|")
            parsed.listContent.orEmpty().forEach {
                append(it.text.orEmpty())
                append(":")
                append(it.isChecked)
                append(";")
            }
            append("|")
            append(parsed.createdTimestampUsec ?: 0L)
        }
        return UserPreferencesRepository.sha256(raw)
    }
}
