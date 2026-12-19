package com.example.domain

import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import java.util.Locale

/**
 * Finds notes that say (nearly) the same thing, and works out what a merged note looks like.
 *
 * Similarity is the Jaccard overlap of the notes' normalized word sets (title, body and checklist
 * text together), so reordered lines, changed case and punctuation don't hide a duplicate. Locked
 * and trashed notes are never considered, and neither are notes with no text.
 */
object DuplicateFinder {

    const val DEFAULT_THRESHOLD = 0.8

    data class DuplicateGroup(
        /** The note to keep: pinned first, then the most recently edited. */
        val primary: NoteWithDetails,
        val duplicates: List<NoteWithDetails>,
        /** Lowest pairwise similarity that linked this group, 0..1. */
        val similarity: Double,
    ) {
        val all: List<NoteWithDetails> get() = listOf(primary) + duplicates
    }

    data class MergedContent(
        val title: String,
        val body: String,
        /** Text, isChecked, indentLevel for each checklist item, in order. */
        val checklist: List<Triple<String, Boolean, Int>>,
        val tagIds: Set<String>,
    )

    fun normalize(text: String): String = text.lowercase(Locale.ROOT)
        .replace(Regex("""\[[ xX]]"""), " ")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()

    fun wordSet(details: NoteWithDetails): Set<String> {
        val text = buildString {
            append(details.note.title).append(' ')
            append(details.note.body).append(' ')
            details.checklistItems.forEach { append(it.text).append(' ') }
        }
        return normalize(text).split(' ').filter { it.isNotBlank() }.toSet()
    }

    fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val intersection = a.count { it in b }
        val union = a.size + b.size - intersection
        return intersection.toDouble() / union.toDouble()
    }

    fun findDuplicates(
        notes: List<NoteWithDetails>,
        threshold: Double = DEFAULT_THRESHOLD,
    ): List<DuplicateGroup> {
        val candidates = notes
            .filter { !it.note.isTrashed && !it.note.isPrivate }
            .map { it to wordSet(it) }
            .filter { it.second.isNotEmpty() }
        val n = candidates.size
        val parent = IntArray(n) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        val linkScore = DoubleArray(n) { 1.0 }
        for (i in 0 until n) {
            val a = candidates[i].second
            for (j in i + 1 until n) {
                val b = candidates[j].second
                // Jaccard can't reach the threshold if the sizes differ too much.
                val small = minOf(a.size, b.size).toDouble()
                val large = maxOf(a.size, b.size).toDouble()
                if (small / large < threshold) continue
                val score = similarity(a, b)
                if (score >= threshold) {
                    val ri = find(i)
                    val rj = find(j)
                    val combined = minOf(linkScore[ri], linkScore[rj], score)
                    if (ri != rj) parent[rj] = ri
                    linkScore[find(i)] = combined
                }
            }
        }
        return (0 until n).groupBy { find(it) }
            .filterValues { it.size > 1 }
            .map { (root, members) ->
                val sorted = members.map { candidates[it].first }
                    .sortedWith(compareByDescending<NoteWithDetails> { it.note.isPinned }.thenByDescending { it.note.updatedAt })
                DuplicateGroup(
                    primary = sorted.first(),
                    duplicates = sorted.drop(1),
                    similarity = linkScore[root],
                )
            }
            .sortedByDescending { it.similarity }
    }

    /**
     * Combines [primary] with [others] without losing anything: the primary's title and text are
     * kept, lines and checklist items only found in the others are added, and tags are joined.
     * Content goes where the primary note shows it: into checklist items for a checklist note,
     * and into the text (as Markdown tasks for checklist items) for a text note.
     */
    fun merge(primary: NoteWithDetails, others: List<NoteWithDetails>): MergedContent {
        val title = primary.note.title.ifBlank { others.firstOrNull { it.note.title.isNotBlank() }?.note?.title.orEmpty() }
        val primaryIsChecklist = primary.note.noteType == NoteType.CHECKLIST

        val bodyLines = primary.note.body.lines().toMutableList()
        val checklist = primary.sortedChecklist.map { Triple(it.text, it.isChecked, it.indentLevel) }.toMutableList()
        // One shared "seen" set, so the same text isn't added both as a line and as an item.
        val seen = (bodyLines.map { normalize(it) } + checklist.map { normalize(it.first) })
            .filter { it.isNotEmpty() }.toMutableSet()

        others.forEach { other ->
            val extraLines = mutableListOf<String>()
            other.note.body.lines().forEach { line ->
                if (seen.add(normalize(line).ifEmpty { return@forEach })) {
                    if (primaryIsChecklist) {
                        val task = markdownTask.matchEntire(line)
                        if (task != null) {
                            checklist.add(Triple(task.groupValues[2], task.groupValues[1].isNotBlank(), 0))
                        } else {
                            checklist.add(Triple(line.trim().removePrefix("- ").removePrefix("* ").trim(), false, 0))
                        }
                    } else {
                        extraLines += line
                    }
                }
            }
            other.sortedChecklist.forEach { item ->
                if (seen.add(normalize(item.text).ifEmpty { return@forEach })) {
                    if (primaryIsChecklist) {
                        checklist.add(Triple(item.text, item.isChecked, item.indentLevel))
                    } else {
                        extraLines += "  ".repeat(item.indentLevel) + "- [" + (if (item.isChecked) "x" else " ") + "] " + item.text
                    }
                }
            }
            if (extraLines.isNotEmpty()) {
                if (bodyLines.any { it.isNotBlank() }) bodyLines.add("")
                bodyLines.addAll(extraLines)
            }
        }
        val body = bodyLines.joinToString("\n").trim('\n')

        val tagIds = (listOf(primary) + others).flatMap { d -> d.tags.map { it.id } }.toSet()
        return MergedContent(title = title, body = body, checklist = checklist, tagIds = tagIds)
    }

    /** `- [ ] text` / `- [x] text`: group 1 is the mark, group 2 the text. */
    private val markdownTask = Regex("""^\s*[-*+]\s+\[([ xX])]\s*(.*)$""")
}
