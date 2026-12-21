package com.example.domain

import com.example.data.local.NoteWithDetails

/**
 * Wiki-style note links. Writing `[[Grocery list]]` in a note links to the note titled
 * "Grocery list" (matched case-insensitively, ignoring surrounding spaces). Links are derived
 * from text, so no extra tables are needed and links survive Drive sync and Takeout exports.
 */
object NoteLinks {
    private val LINK_REGEX = Regex("""\[\[([^\[\]\n]+)]]""")

    /** Lowercased, whitespace-collapsed key used to match a link target with a note title. */
    fun normalize(title: String): String = title.trim().replace(Regex("\\s+"), " ").lowercase()

    /** Distinct link targets written in [text], in order of first appearance. */
    fun extractLinkTargets(text: String): List<String> =
        LINK_REGEX.findAll(text)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { normalize(it) }
            .toList()

    /** All searchable text of a note that may contain links: body and checklist items. */
    fun linkableText(details: NoteWithDetails): String = buildString {
        append(details.note.body)
        details.checklistItems.forEach { append('\n').append(it.text) }
    }

    /** True when [text] already contains a `[[...]]` link matching [targetTitle]. */
    fun hasLink(text: String, targetTitle: String): Boolean {
        val key = normalize(targetTitle)
        if (key.isEmpty()) return false
        return extractLinkTargets(text).any { normalize(it) == key }
    }

    /** Normalized set of link targets already written across [body] and [checklistTexts]. */
    fun linkedTitleKeys(body: String, checklistTexts: List<String> = emptyList()): Set<String> =
        extractLinkTargets((listOf(body) + checklistTexts).joinToString("\n")).map(::normalize).toSet()

    /**
     * True when [targetTitle] cannot be added as a new link: blank, matches [currentTitle]
     * (self-link), or is already linked in [body] or [checklistTexts].
     */
    fun alreadyLinked(
        body: String,
        checklistTexts: List<String>,
        targetTitle: String,
        currentTitle: String = "",
    ): Boolean {
        val key = normalize(targetTitle)
        if (key.isEmpty()) return true
        if (currentTitle.isNotBlank() && normalize(currentTitle) == key) return true
        return key in linkedTitleKeys(body, checklistTexts)
    }

    /**
     * Appends `[[targetTitle]]` (with optional [prefix]) to [body], or returns null if the note
     * already links to [targetTitle], [targetTitle] matches [currentTitle], or [targetTitle] is blank.
     */
    fun appendLinkIfMissing(
        body: String,
        checklistTexts: List<String>,
        targetTitle: String,
        currentTitle: String = "",
        prefix: String = "",
    ): String? {
        val trimmed = targetTitle.trim()
        if (alreadyLinked(body, checklistTexts, trimmed, currentTitle)) return null
        val link = "${prefix}[[$trimmed]]"
        return if (body.isBlank()) link else body.trimEnd() + "\n" + link
    }

    /** Notes that links may point to: not trashed and with a title. */
    private fun linkableNotes(allNotes: List<NoteWithDetails>): List<NoteWithDetails> =
        allNotes.filter { !it.note.isTrashed && it.note.title.isNotBlank() }

    /**
     * Finds the note a link points to. When several notes share a title, the most recently
     * edited one wins, which matches what the user most likely meant.
     */
    fun resolve(target: String, allNotes: List<NoteWithDetails>): NoteWithDetails? {
        val key = normalize(target)
        if (key.isEmpty()) return null
        return linkableNotes(allNotes)
            .filter { normalize(it.note.title) == key }
            .maxByOrNull { it.note.updatedAt }
    }

    data class OutgoingLink(val target: String, val note: NoteWithDetails?)

    /** Links written in [details], each resolved to its note or null when no note has that title. */
    fun outgoingLinks(details: NoteWithDetails, allNotes: List<NoteWithDetails>): List<OutgoingLink> {
        val selfKey = normalize(details.note.title)
        return extractLinkTargets(linkableText(details))
            .filter { selfKey.isEmpty() || normalize(it) != selfKey }
            .map { OutgoingLink(it, resolve(it, allNotes)) }
            .filter { it.note?.note?.id != details.note.id }
    }

    /** Notes that link to [noteTitle], most recently edited first. */
    fun backlinks(noteId: String, noteTitle: String, allNotes: List<NoteWithDetails>): List<NoteWithDetails> {
        val key = normalize(noteTitle)
        if (key.isEmpty()) return emptyList()
        return allNotes
            .filter { !it.note.isTrashed && it.note.id != noteId }
            .filter { other -> extractLinkTargets(linkableText(other)).any { normalize(it) == key } }
            .sortedByDescending { it.note.updatedAt }
    }

    /**
     * Rewrites links to [oldTitle] so they point to [newTitle], used when a note is renamed.
     * Returns the same instance when nothing changed.
     */
    fun renameLinks(text: String, oldTitle: String, newTitle: String): String {
        val oldKey = normalize(oldTitle)
        if (oldKey.isEmpty() || newTitle.isBlank() || !text.contains("[[")) return text
        var changed = false
        val result = LINK_REGEX.replace(text) { match ->
            if (normalize(match.groupValues[1]) == oldKey) {
                changed = true
                "[[${newTitle.trim()}]]"
            } else {
                match.value
            }
        }
        return if (changed) result else text
    }

    /** An unfinished `[[query` the cursor sits in, so the editor can suggest notes. */
    data class LinkQuery(val start: Int, val query: String)

    /**
     * Returns the link being typed at [cursor], or null. A link is being typed when `[[` appears
     * before the cursor on the same line and has not been closed with `]]` yet.
     */
    fun activeLinkQuery(text: String, cursor: Int): LinkQuery? {
        if (cursor < 2 || cursor > text.length) return null
        val before = text.substring(0, cursor)
        val open = before.lastIndexOf("[[")
        if (open < 0) return null
        val typed = before.substring(open + 2)
        if (typed.contains('\n') || typed.contains("]]") || typed.contains('[') || typed.length > 80) return null
        return LinkQuery(start = open, query = typed)
    }

    /** Note titles that match [query], best matches first: prefix matches, then substring matches. */
    fun suggestions(
        query: String,
        allNotes: List<NoteWithDetails>,
        excludeNoteId: String?,
        limit: Int = 6,
        /** Normalized titles already linked in the current note, omitted to prevent duplicate links. */
        excludeTitles: Set<String> = emptySet(),
    ): List<NoteWithDetails> {
        val key = normalize(query)
        val candidates = linkableNotes(allNotes)
            .filter { it.note.id != excludeNoteId && normalize(it.note.title) !in excludeTitles }
            .distinctBy { normalize(it.note.title) }
        val ranked = if (key.isEmpty()) {
            candidates.sortedByDescending { it.note.updatedAt }
        } else {
            candidates
                .mapNotNull { note ->
                    val title = normalize(note.note.title)
                    when {
                        title.startsWith(key) -> 0 to note
                        title.split(' ').any { it.startsWith(key) } -> 1 to note
                        title.contains(key) -> 2 to note
                        else -> null
                    }
                }
                .sortedWith(compareBy<Pair<Int, NoteWithDetails>> { it.first }.thenByDescending { it.second.note.updatedAt })
                .map { it.second }
        }
        return ranked.take(limit)
    }

    /** Result of completing a link: the new text and where the cursor goes. */
    data class Completion(val text: String, val cursor: Int)

    /**
     * Replaces the `[[query` at [linkQuery] with `[[title]]`. If the user had already typed the
     * closing brackets after the cursor they are reused rather than doubled.
     */
    fun complete(text: String, cursor: Int, linkQuery: LinkQuery, title: String): Completion {
        val afterCursor = text.substring(cursor)
        val tail = if (afterCursor.startsWith("]]")) afterCursor.substring(2) else afterCursor
        val inserted = "[[${title.trim()}]]"
        val newText = text.substring(0, linkQuery.start) + inserted + tail
        return Completion(newText, linkQuery.start + inserted.length)
    }
}
