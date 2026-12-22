package com.example.domain

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity

/**
 * Pure 1:1 mirrored helpers for choosing an existing note to append to and building neat append
 * updates across every capture bar entity (Text, Checklist, Sketch, Voice, Camera, Images, Web
 * images, Document scan, OCR text). Same logic on the web (captureAppend.ts).
 */
object CaptureAppend {
    private val BULLET_PREFIX = Regex("^(?:[-*•]\\s*(?:\\[[ xX]\\]\\s*)?|\\d+[.)]\\s*)")

    private fun tokensOf(query: String): List<String> =
        query.lowercase().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /**
     * Returns existing notes eligible for appending from the bottom capture bar:
     * - Always excludes trashed, locked (Vault), and sensitive (per-note password) notes.
     * - Excludes archived notes unless [includeArchived] is true.
     * - Matches every whitespace-separated token in [query] across title, body, checklist items, and tags.
     * - Ranks title matches first, then most recently edited (`updatedAt` descending).
     */
    fun filterAppendableNotes(
        notes: List<NoteWithDetails>,
        tags: List<TagEntity>,
        query: String,
        includeArchived: Boolean = false,
    ): List<NoteWithDetails> {
        val tagNames = tags.associate { it.id to it.name.lowercase() }
        val tokens = tokensOf(query)
        val eligible = notes.filter { d ->
            !d.note.isTrashed && !d.note.isPrivate && (includeArchived || !d.note.isArchived)
        }
        if (tokens.isEmpty()) {
            return eligible.sortedByDescending { it.note.updatedAt }
        }
        val matched = eligible.mapNotNull { d ->
            val titleLower = d.note.title.lowercase()
            val bodyLower = d.note.body.lowercase()
            val listLower = d.checklistItems.joinToString(" ") { it.text.lowercase() }
            val tagsLower = d.tags.joinToString(" ") { tagNames[it.id] ?: it.name.lowercase() }
            val hay = "$titleLower $bodyLower $listLower $tagsLower"
            if (!tokens.all { it in hay }) return@mapNotNull null
            val titleRank = when {
                tokens.all { it in titleLower } -> if (titleLower.startsWith(tokens[0])) 3 else 2
                tokens.any { it in titleLower } -> 1
                else -> 0
            }
            d to titleRank
        }
        return matched
            .sortedWith(compareByDescending<Pair<NoteWithDetails, Int>> { it.second }.thenByDescending { it.first.note.updatedAt })
            .map { it.first }
    }

    /** Neatly appends [addition] to [existingBody] separated by a blank line. */
    fun buildAppendedText(existingBody: String, addition: String): String {
        val cleanAdd = addition.trim()
        if (cleanAdd.isEmpty()) return existingBody
        val cleanBase = existingBody.trimEnd()
        return if (cleanBase.isNotEmpty()) "$cleanBase\n\n$cleanAdd" else cleanAdd
    }

    /** Parses raw user lines into clean checklist item texts, stripping leading bullet/task markers. */
    fun parseAppendLines(text: String): List<String> =
        text.split(Regex("\\r?\\n"))
            .map { it.trim().replace(BULLET_PREFIX, "").trim() }
            .filter { it.isNotEmpty() }

    data class AppendResult(
        val body: String,
        val checklist: List<ChecklistItemEntity>,
        val changed: Boolean,
    )

    /**
     * Computes updated body/checklist for appending freeform text neatly to [details].
     * - TEXT note: appends after `\n\n`.
     * - CHECKLIST note: appends each non-empty line as a visible unchecked checklist item at the end.
     */
    fun appendText(details: NoteWithDetails, text: String): AppendResult {
        val clean = text.trim()
        if (clean.isEmpty()) return AppendResult(details.note.body, details.sortedChecklist, changed = false)
        if (details.note.noteType == NoteType.CHECKLIST) {
            val lines = parseAppendLines(clean)
            return appendChecklistItems(details, lines)
        }
        return AppendResult(
            body = buildAppendedText(details.note.body, clean),
            checklist = details.sortedChecklist,
            changed = true,
        )
    }

    /**
     * Computes updated body/checklist for appending checklist items neatly to [details].
     * - CHECKLIST note: appends unchecked [ChecklistItemEntity] items continuing sortOrder.
     * - TEXT note: appends `- [ ] item` Markdown task lines at the bottom (preserving rich text).
     */
    fun appendChecklistItems(details: NoteWithDetails, rawItems: List<String>): AppendResult {
        val clean = rawItems.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return AppendResult(details.note.body, details.sortedChecklist, changed = false)
        if (details.note.noteType == NoteType.CHECKLIST) {
            val existing = details.sortedChecklist
            val nextOrder = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1
            val added = clean.mapIndexed { i, item ->
                ChecklistItemEntity(noteId = details.note.id, text = item, sortOrder = nextOrder + i)
            }
            return AppendResult(details.note.body, existing + added, changed = true)
        }
        val mdTasks = clean.joinToString("\n") { "- [ ] $it" }
        return AppendResult(
            body = buildAppendedText(details.note.body, mdTasks),
            checklist = details.sortedChecklist,
            changed = true,
        )
    }

    /** Formats a concise, readable target label for the bottom capture bar's pinned pill. */
    fun targetLabel(details: NoteWithDetails): String {
        val t = Insights.noteTitle(INote.from(details)).trim()
        return if (t.length > 36) t.take(35) + "…" else t
    }

    /** Validates that a pasted or fetched remote image URL uses http(s) with a host. */
    fun isAllowedImageUrl(url: String): Boolean {
        val s = url.trim()
        if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(s)) return false
        return runCatching {
            val uri = java.net.URI(s)
            (uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true)) &&
                !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    /** Produces a concise searchable attachment caption for a downloaded web image. */
    fun sanitizeImageCaption(title: String, source: String = ""): String {
        val cleanTitle = title.replace(Regex("\\s+"), " ").trim().take(90)
        val cleanSource = source.replace(Regex("\\s+"), " ").trim().take(36)
        return when {
            cleanTitle.isNotEmpty() && cleanSource.isNotEmpty() && !cleanTitle.contains(cleanSource, ignoreCase = true) ->
                "$cleanTitle · $cleanSource"
            cleanTitle.isNotEmpty() -> cleanTitle
            cleanSource.isNotEmpty() -> cleanSource
            else -> "Web image"
        }
    }
}
