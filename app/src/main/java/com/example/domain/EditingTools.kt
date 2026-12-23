package com.example.domain

/**
 * Writing and navigation helpers, kept in step with the web app's domain/editing.ts: find and
 * replace, Markdown tables, code blocks, the note outline, recent notes, pins inside a tag and
 * sentence capitals.
 */
object EditingTools {

    // ---------------- Find and replace ----------------
    data class FindOptions(val caseSensitive: Boolean = false, val wholeWord: Boolean = false)

    fun findRegex(query: String, opts: FindOptions = FindOptions()): Regex? {
        if (query.isEmpty()) return null
        val core = Regex.escape(query)
        val pattern = if (opts.wholeWord) "(?<![\\p{L}\\p{N}_])$core(?![\\p{L}\\p{N}_])" else core
        val options = if (opts.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        return Regex(pattern, options)
    }

    fun findMatches(text: String, query: String, opts: FindOptions = FindOptions()): List<IntRange> =
        findRegex(query, opts)?.findAll(text)?.map { it.range }?.toList().orEmpty()

    /** Replaces every match with [replacement], taken literally. Returns the text and the count. */
    fun replaceAll(text: String, query: String, replacement: String, opts: FindOptions = FindOptions()): Pair<String, Int> {
        val re = findRegex(query, opts) ?: return text to 0
        var count = 0
        val out = re.replace(text) { count++; replacement }
        return out to count
    }

    fun countIn(texts: List<String>, query: String, opts: FindOptions = FindOptions()): Int =
        texts.sumOf { findMatches(it, query, opts).size }

    /** A single match inside an open note, ordered Title -> Body -> Checklist items. */
    data class NoteFieldMatch(
        val section: String, // "title", "body", "checklist"
        val itemId: String?,
        val range: IntRange,
        val globalIndex: Int,
    )

    /** Locates all matches in [title], [body], and [checklist] (id to text) in deterministic visual order. */
    fun findInNoteFields(
        title: String,
        body: String,
        checklist: List<Pair<String, String>>,
        query: String,
        opts: FindOptions = FindOptions(),
    ): List<NoteFieldMatch> {
        if (query.isEmpty()) return emptyList()
        val out = mutableListOf<NoteFieldMatch>()
        var idx = 0
        for (r in findMatches(title, query, opts)) {
            out += NoteFieldMatch("title", null, r, idx++)
        }
        for (r in findMatches(body, query, opts)) {
            out += NoteFieldMatch("body", null, r, idx++)
        }
        for ((id, text) in checklist) {
            for (r in findMatches(text, query, opts)) {
                out += NoteFieldMatch("checklist", id, r, idx++)
            }
        }
        return out
    }

    /** Replaces only the [matchIndex]-th match (0-based) in [text], returning the updated string and whether a match was replaced. */
    fun replaceAt(text: String, query: String, replacement: String, opts: FindOptions = FindOptions(), matchIndex: Int = 0): Pair<String, Boolean> {
        val matches = findMatches(text, query, opts)
        val target = matches.getOrNull(matchIndex) ?: return text to false
        return text.replaceRange(target, replacement) to true
    }

    /** Rendered plain-text fragments for a Markdown body in exact visual order (for READ & Rich Text find counts). */
    fun renderedMarkdownTexts(body: String): List<String> {
        if (body.isBlank()) return emptyList()
        val blocks = RichMarkdown.fromMarkdown(body).filterNot {
            it.type == RichMarkdown.BlockType.PARAGRAPH && it.plainText.isBlank()
        }
        val out = mutableListOf<String>()
        for (b in blocks) {
            when (b.type) {
                RichMarkdown.BlockType.DIVIDER -> Unit
                RichMarkdown.BlockType.TABLE -> b.rows.forEach { row -> row.forEach { cell -> out += RichMarkdown.parseInlineSpans(cell).joinToString("") { it.text } } }
                else -> out += b.plainText
            }
        }
        return out
    }

    // ---------------- Tables ----------------
    data class TableBlock(val startLine: Int, val endLine: Int, val rows: List<List<String>>)

    private val ROW = Regex("""^\s*\|.*\|\s*$""")
    private val DIVIDER = Regex("""^\s*\|(\s*:?-{3,}:?\s*\|)+\s*$""")

    fun isTableRow(line: String) = ROW.matches(line)
    fun isTableDivider(line: String) = DIVIDER.matches(line)

    fun splitRow(line: String): List<String> {
        val inner = line.trim().removePrefix("|").removeSuffix("|")
        val cells = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < inner.length) {
            val ch = inner[i]
            when {
                ch == '\\' && i + 1 < inner.length && inner[i + 1] == '|' -> { cur.append('|'); i++ }
                ch == '|' -> { cells += cur.toString().trim(); cur.clear() }
                else -> cur.append(ch)
            }
            i++
        }
        cells += cur.toString().trim()
        return cells
    }

    fun findTables(body: String): List<TableBlock> {
        val lines = body.split('\n')
        val out = mutableListOf<TableBlock>()
        var inCode = false
        var i = 0
        while (i < lines.size) {
            if (lines[i].trim().startsWith("```")) { inCode = !inCode; i++; continue }
            if (inCode || !isTableRow(lines[i]) || i + 1 >= lines.size || !isTableDivider(lines[i + 1])) { i++; continue }
            val rows = mutableListOf(splitRow(lines[i]))
            var j = i + 2
            while (j < lines.size && isTableRow(lines[j]) && !isTableDivider(lines[j])) rows += splitRow(lines[j++])
            val width = rows.maxOf { it.size }
            out += TableBlock(i, j - 1, rows.map { it + List(width - it.size) { "" } })
            i = j
        }
        return out
    }

    private fun cell(s: String) = s.replace("|", "\\|").replace('\n', ' ').trim()

    fun tableToMarkdown(rows: List<List<String>>): String {
        if (rows.isEmpty()) return ""
        val width = maxOf(1, rows.maxOf { it.size })
        val norm = rows.map { r -> List(width) { cell(r.getOrElse(it) { "" }) } }
        val widths = List(width) { c -> maxOf(3, norm.maxOf { it[c].length }) }
        fun line(r: List<String>) = "| " + r.mapIndexed { i, c -> c.padEnd(widths[i]) }.joinToString(" | ") + " |"
        return (listOf(line(norm[0]), "| " + widths.joinToString(" | ") { "-".repeat(it) } + " |") + norm.drop(1).map(::line))
            .joinToString("\n")
    }

    fun blankTable(rowCount: Int, colCount: Int): List<List<String>> {
        val cols = colCount.coerceIn(1, 8)
        return listOf(List(cols) { "Column ${it + 1}" }) + List(rowCount.coerceIn(1, 30)) { List(cols) { "" } }
    }

    fun replaceTable(body: String, table: TableBlock, rows: List<List<String>>): String {
        val lines = body.split('\n').toMutableList()
        val md = if (rows.isEmpty()) emptyList() else tableToMarkdown(rows).split('\n')
        repeat(table.endLine - table.startLine + 1) { lines.removeAt(table.startLine) }
        lines.addAll(table.startLine, md)
        return lines.joinToString("\n")
    }

    /** Appends a table on lines of its own (Android's editor adds blocks at the end). */
    fun appendBlock(body: String, block: String): String {
        val sep = when {
            body.isEmpty() -> ""
            body.endsWith("\n\n") -> ""
            body.endsWith("\n") -> "\n"
            else -> "\n\n"
        }
        return body + sep + block + "\n"
    }

    fun codeBlock(code: String = "code", lang: String = ""): String = "```$lang\n$code\n```"

    // ---------------- Outline ----------------
    data class OutlineEntry(val level: Int, val text: String, val line: Int)

    private val HEADING = Regex("""^(#{1,6})\s+(.+?)\s*#*\s*$""")

    fun outline(body: String): List<OutlineEntry> {
        val out = mutableListOf<OutlineEntry>()
        var inCode = false
        body.split('\n').forEachIndexed { i, l ->
            val t = l.trim()
            if (t.startsWith("```")) inCode = !inCode
            else if (!inCode) HEADING.matchEntire(t)?.let { m ->
                out += OutlineEntry(m.groupValues[1].length, m.groupValues[2].replace(Regex("[*_`]"), ""), i)
            }
        }
        return out
    }

    // ---------------- Pins inside a tag ----------------
    fun pinnedTagIds(raw: String): Set<String> = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun togglePinInTag(raw: String, tagId: String): String {
        val cur = pinnedTagIds(raw)
        return (if (tagId in cur) cur - tagId else cur + tagId).joinToString(",")
    }

    // ---------------- Recent notes ----------------
    fun <T> recent(items: List<T>, limit: Int = 10, isTrashed: (T) -> Boolean, lastTouched: (T) -> Long): List<T> =
        items.filter { !isTrashed(it) && lastTouched(it) > 0 }.sortedByDescending(lastTouched).take(limit)
}
