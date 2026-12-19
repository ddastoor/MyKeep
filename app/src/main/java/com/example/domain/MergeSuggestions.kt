package com.example.domain

import com.example.data.local.NoteWithDetails
import java.util.Locale

/**
 * Suggests groups of notes that belong together and could become one note: notes that share an
 * identifier (an Aadhaar or PAN number, an account number, an email address), a distinctive word
 * in their titles (for example "Aadhaar" or "Passport"), or a small tag.
 *
 * Unlike [DuplicateFinder], the notes don't need to say the same thing. Locked, sensitive,
 * archived and trashed notes are never suggested.
 */
object MergeSuggestions {

    enum class Kind { IDENTIFIER, TITLE_WORD, TAG }

    data class Suggestion(
        val kind: Kind,
        /** What they share, shown to the user, e.g. "Aadhaar" or "PAN ABCDE1234F". */
        val label: String,
        /** Why they are grouped, e.g. "All have “aadhaar” in the title". */
        val reason: String,
        /** Oldest first, the order their content is merged in. */
        val notes: List<NoteWithDetails>,
        /** Pre-filled title for the merged note. */
        val defaultTitle: String,
    ) {
        val noteIds: Set<String> get() = notes.map { it.note.id }.toSet()
    }

    /** Groups bigger than this are too broad to be one note. */
    const val MAX_GROUP_SIZE = 8

    private val aadhaar = Regex("""(?<!\d)(\d{4})[ -]?(\d{4})[ -]?(\d{4})(?!\d)""")
    private val pan = Regex("""(?<![A-Za-z0-9])([A-Za-z]{5}\d{4}[A-Za-z])(?![A-Za-z0-9])""")
    private val longNumber = Regex("""(?<![\d-])\d[\d -]{7,22}\d(?![\d-])""")
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

    private val stopWords = setOf(
        "the", "and", "for", "with", "from", "that", "this", "your", "note", "notes", "list", "todo", "to-do",
        "things", "stuff", "about", "into", "copy", "new", "old", "my", "our", "items", "untitled", "info",
        "details", "misc", "random", "ideas", "idea", "draft", "meeting", "call", "week", "today", "tomorrow",
    )

    /** Identifiers in [text]: label (shown) to key (compared). */
    fun identifiers(text: String): Map<String, String> {
        val found = linkedMapOf<String, String>()
        aadhaar.findAll(text).forEach { m ->
            val digits = m.groupValues.drop(1).joinToString("")
            found["Aadhaar ${m.groupValues[1]} ${m.groupValues[2]} ${m.groupValues[3]}"] = "num:$digits"
        }
        pan.findAll(text).forEach { m ->
            val value = m.groupValues[1].uppercase(Locale.ROOT)
            // A PAN is 5 letters, 4 digits, 1 letter; skip plain words that happen to fit, like "hello1234x".
            if (m.groupValues[1].substring(0, 5).all { it.isUpperCase() }) found["PAN $value"] = "pan:$value"
        }
        longNumber.findAll(text).forEach { m ->
            val digits = m.value.filter { it.isDigit() }
            if (digits.length in 9..20 && "num:$digits" !in found.values && digits.toSet().size > 2) {
                found["Number ${m.value.trim()}"] = "num:$digits"
            }
        }
        email.findAll(text).forEach { m -> found[m.value.lowercase(Locale.ROOT)] = "mail:${m.value.lowercase(Locale.ROOT)}" }
        return found
    }

    private fun fullText(d: NoteWithDetails): String = buildString {
        append(d.note.title).append('\n').append(d.note.body)
        d.checklistItems.forEach { append('\n').append(it.text) }
    }

    private fun titleWords(title: String): List<String> =
        DuplicateFinder.normalize(title).split(' ').filter { w ->
            w.length >= 4 && w !in stopWords && !w.all { it.isDigit() }
        }.distinct()

    fun suggest(notes: List<NoteWithDetails>): List<Suggestion> {
        val pool = notes.filter { !it.note.isTrashed && !it.note.isArchived && !it.note.isPrivate }
        if (pool.size < 2) return emptyList()
        val suggestions = mutableListOf<Suggestion>()

        // 1. Shared identifiers: the strongest sign that notes are about the same thing.
        val byIdentifier = linkedMapOf<String, Pair<String, MutableSet<NoteWithDetails>>>()
        pool.forEach { d ->
            identifiers(fullText(d)).forEach { (label, key) ->
                byIdentifier.getOrPut(key) { label to linkedSetOf() }.second += d
            }
        }
        byIdentifier.values.forEach { (label, group) ->
            if (group.size in 2..MAX_GROUP_SIZE) {
                val ordered = group.sortedBy { it.note.createdAt }
                suggestions += Suggestion(
                    kind = Kind.IDENTIFIER,
                    label = label,
                    reason = "All mention $label",
                    notes = ordered,
                    defaultTitle = ordered.firstOrNull { it.note.title.isNotBlank() }?.note?.title ?: label,
                )
            }
        }

        // 2. A distinctive word in several titles. Words in a quarter of all notes are too common.
        val tooCommon = maxOf(MAX_GROUP_SIZE, pool.size / 4)
        val byTitleWord = linkedMapOf<String, MutableList<NoteWithDetails>>()
        pool.forEach { d -> titleWords(d.note.title).forEach { byTitleWord.getOrPut(it) { mutableListOf() } += d } }
        byTitleWord.forEach { (word, group) ->
            if (group.size in 2..minOf(MAX_GROUP_SIZE, tooCommon)) {
                val ordered = group.sortedBy { it.note.createdAt }
                val shown = displayWord(word, ordered.map { it.note.title })
                suggestions += Suggestion(
                    kind = Kind.TITLE_WORD,
                    label = shown,
                    reason = "All have “$shown” in the title",
                    notes = ordered,
                    defaultTitle = shown,
                )
            }
        }

        // 3. A small tag: its notes may read better as one.
        val byTag = linkedMapOf<String, Pair<String, MutableList<NoteWithDetails>>>()
        pool.forEach { d -> d.tags.forEach { t -> byTag.getOrPut(t.id) { t.name to mutableListOf() }.second += d } }
        byTag.values.forEach { (name, group) ->
            if (group.size in 2..minOf(5, MAX_GROUP_SIZE)) {
                val ordered = group.sortedBy { it.note.createdAt }
                suggestions += Suggestion(
                    kind = Kind.TAG,
                    label = "#${name.substringAfterLast('/')}",
                    reason = "All tagged #$name",
                    notes = ordered,
                    defaultTitle = name.substringAfterLast('/').replaceFirstChar { it.titlecase(Locale.getDefault()) },
                )
            }
        }

        // The same set of notes is suggested once, for its strongest reason.
        return suggestions
            .sortedWith(compareBy<Suggestion> { it.kind.ordinal }.thenByDescending { it.notes.size })
            .distinctBy { it.noteIds }
    }

    data class Combined(
        val noteType: String,
        val body: String,
        /** Text, isChecked, indentLevel for each checklist item, in order. */
        val checklist: List<Triple<String, Boolean, Int>>,
        val tagIds: Set<String>,
    )

    /**
     * Puts [notes] together, oldest first, without dropping anything. Checklists merge into one
     * checklist (an item that appears twice is kept once); otherwise each note becomes a section of
     * the text, headed by its title, with its checklist items as Markdown tasks.
     */
    fun combine(notes: List<NoteWithDetails>, mergedTitle: String): Combined {
        val ordered = notes.sortedBy { it.note.createdAt }
        val tagIds = ordered.flatMap { d -> d.tags.map { it.id } }.toSet()
        val allChecklists = ordered.all { it.note.noteType == com.example.data.local.NoteType.CHECKLIST }
        if (allChecklists) {
            val seen = mutableSetOf<String>()
            val items = ordered.flatMap { d -> d.sortedChecklist }
                .filter { seen.add(DuplicateFinder.normalize(it.text)) }
                .map { Triple(it.text, it.isChecked, it.indentLevel) }
            val body = ordered.map { it.note.body.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
            return Combined(com.example.data.local.NoteType.CHECKLIST, body, items, tagIds)
        }
        val sections = ordered.mapNotNull { d ->
            val lines = mutableListOf<String>()
            val title = d.note.title.trim()
            if (title.isNotEmpty() && !title.equals(mergedTitle.trim(), ignoreCase = true)) lines += "**$title**"
            d.note.body.trim('\n').takeIf { it.isNotBlank() }?.let { lines += it }
            d.sortedChecklist.forEach { item ->
                lines += "  ".repeat(item.indentLevel) + "- [" + (if (item.isChecked) "x" else " ") + "] " + item.text
            }
            lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }
        return Combined(com.example.data.local.NoteType.TEXT, sections.joinToString("\n\n"), emptyList(), tagIds)
    }

    /** The word as it is written in the titles, e.g. "Aadhaar" rather than "aadhaar". */
    private fun displayWord(word: String, titles: List<String>): String {
        titles.forEach { title ->
            Regex("""[\p{L}\p{N}]+""").findAll(title).firstOrNull { it.value.lowercase(Locale.ROOT) == word }
                ?.let { return it.value.replaceFirstChar { c -> c.titlecase(Locale.getDefault()) } }
        }
        return word.replaceFirstChar { it.titlecase(Locale.getDefault()) }
    }
}
