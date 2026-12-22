package com.example.domain

import java.util.UUID

/**
 * Pure bidirectional Rich-Text <-> Markdown document engine, mirrored 1:1 in
 * web/src/domain/richMarkdown.ts.
 *
 * Canonical note storage stays plain Markdown in NoteEntity.body so Room DB, Drive sync,
 * Wear OS, search, AI tools, Quick Math, Spending, and Markdown export remain 100% compatible.
 */
object RichMarkdown {

    enum class BlockType {
        PARAGRAPH,
        H1, H2, H3, H4, H5, H6,
        BULLET,
        NUMBERED,
        TASK_OPEN,
        TASK_DONE,
        QUOTE,
        CODE,
        DIVIDER,
        TABLE;

        val isHeading: Boolean get() = this == H1 || this == H2 || this == H3 || this == H4 || this == H5 || this == H6
        val headingLevel: Int get() = when (this) {
            H1 -> 1; H2 -> 2; H3 -> 3; H4 -> 4; H5 -> 5; H6 -> 6; else -> 0
        }
        val isListLike: Boolean get() = this == BULLET || this == NUMBERED || this == TASK_OPEN || this == TASK_DONE
        val isTask: Boolean get() = this == TASK_OPEN || this == TASK_DONE
        val isEditableText: Boolean get() = this != DIVIDER && this != TABLE
    }

    enum class InlineMark {
        BOLD,
        ITALIC,
        UNDERLINE,
        STRIKE,
        HIGHLIGHT,
        CODE,
    }

    data class RichSpan(
        val text: String,
        val marks: Set<InlineMark> = emptySet(),
        val linkUrl: String? = null,
        val noteLink: String? = null,
    )

    data class RichBlock(
        val id: String = newBlockId(),
        val type: BlockType = BlockType.PARAGRAPH,
        val spans: List<RichSpan> = emptyList(),
        val indent: Int = 0,
        val language: String = "",
        val rows: List<List<String>> = emptyList(),
    ) {
        val plainText: String get() = spans.joinToString("") { it.text }
    }

    fun newBlockId(): String = "blk_${UUID.randomUUID().toString().take(8)}"

    const val MAX_INDENT = 3

    // ------------------------------------------------------------------ Inline parser & serializer

    private val HEADING_RE = Regex("""^(#{1,6})\s+(.*?)\s*#*\s*$""")
    private val DIVIDER_RE = Regex("""^\s*(?:-{3,}|\*{3,}|_{3,})\s*$""")
    private val TASK_RE = Regex("""^(\s*)[-*+]\s+\[([ xX])]\s?(.*)$""")
    private val BULLET_RE = Regex("""^(\s*)[-*+]\s+(.*)$""")
    private val NUMBERED_RE = Regex("""^(\s*)\d+[.)]\s+(.*)$""")
    private val QUOTE_RE = Regex("""^\s*>\s?(.*)$""")

    /** Coalesces adjacent spans with identical formatting and drops empty spans. */
    fun normalizeSpans(spans: List<RichSpan>): List<RichSpan> {
        val out = mutableListOf<RichSpan>()
        for (s in spans) {
            if (s.text.isEmpty()) continue
            val prev = out.lastOrNull()
            if (prev != null &&
                prev.marks == s.marks &&
                prev.linkUrl == s.linkUrl &&
                prev.noteLink == s.noteLink &&
                prev.noteLink == null
            ) {
                out[out.lastIndex] = prev.copy(text = prev.text + s.text)
            } else {
                out += s
            }
        }
        return out
    }

    /** Parses inline Markdown (nested bold/italic/underline/strike/highlight/code/links/note links). */
    fun parseInlineSpans(
        raw: String,
        inheritedMarks: Set<InlineMark> = emptySet(),
        inheritedLinkUrl: String? = null,
    ): List<RichSpan> {
        if (raw.isEmpty()) return emptyList()
        val out = mutableListOf<RichSpan>()
        val buf = StringBuilder()

        fun flush() {
            if (buf.isNotEmpty()) {
                out += RichSpan(buf.toString(), inheritedMarks, inheritedLinkUrl)
                buf.setLength(0)
            }
        }

        var i = 0
        val n = raw.length
        while (i < n) {
            // 1. Escaped punctuation (\*, \_, \~, \`, \=, \[, \\)
            if (raw[i] == '\\' && i + 1 < n && raw[i + 1] in "*_~`=<>[]\\") {
                buf.append(raw[i + 1])
                i += 2
                continue
            }

            // 2. Inline code (`...` or ``...``) — literal, no nested inline parsing
            if (raw[i] == '`') {
                val ticks = if (i + 1 < n && raw[i + 1] == '`') 2 else 1
                val delim = if (ticks == 2) "``" else "`"
                val close = raw.indexOf(delim, i + ticks)
                if (close > i + ticks) {
                    val inner = raw.substring(i + ticks, close).let {
                        if (ticks == 2 && it.startsWith(" ") && it.endsWith(" ") && it.length >= 2) it.substring(1, it.length - 1) else it
                    }
                    if (inner.isNotEmpty()) {
                        flush()
                        out += RichSpan(inner, inheritedMarks + InlineMark.CODE, inheritedLinkUrl)
                        i = close + ticks
                        continue
                    }
                }
            }

            // 3. Note link: [[Target]]
            if (raw.startsWith("[[", i)) {
                val close = raw.indexOf("]]", i + 2)
                if (close > i + 2) {
                    val inner = raw.substring(i + 2, close)
                    if ('[' !in inner && '\n' !in inner && inner.trim().isNotEmpty()) {
                        flush()
                        val target = inner.trim()
                        out += RichSpan(target, inheritedMarks, linkUrl = null, noteLink = target)
                        i = close + 2
                        continue
                    }
                }
            }

            // 4. Markdown hyperlink: [label](url)
            if (raw[i] == '[' && inheritedLinkUrl == null) {
                val closeBracket = findClosingBracket(raw, i)
                if (closeBracket > i + 1 && closeBracket + 1 < n && raw[closeBracket + 1] == '(') {
                    val closeParen = raw.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val url = raw.substring(closeBracket + 2, closeParen).trim()
                        if (isSafeLinkUrl(url)) {
                            flush()
                            val labelRaw = raw.substring(i + 1, closeBracket)
                            out += parseInlineSpans(labelRaw, inheritedMarks, url)
                            i = closeParen + 1
                            continue
                        }
                    }
                }
            }

            // 5. Underline tag: <u>...</u>
            if (raw.regionMatches(i, "<u>", 0, 3, ignoreCase = true)) {
                val close = indexOfIgnoreCase(raw, "</u>", i + 3)
                if (close > i + 3) {
                    flush()
                    out += parseInlineSpans(raw.substring(i + 3, close), inheritedMarks + InlineMark.UNDERLINE, inheritedLinkUrl)
                    i = close + 4
                    continue
                }
            }

            // 6. Bold + Italic: ***...***
            if (raw.startsWith("***", i) && i + 3 < n && !raw[i + 3].isWhitespace()) {
                val close = findClosingDelim(raw, "***", i + 3)
                if (close > i + 3) {
                    flush()
                    out += parseInlineSpans(
                        raw.substring(i + 3, close),
                        inheritedMarks + InlineMark.BOLD + InlineMark.ITALIC,
                        inheritedLinkUrl,
                    )
                    i = close + 3
                    continue
                }
            }

            // 7. Bold: **...** or __...__
            if ((raw.startsWith("**", i) || raw.startsWith("__", i)) && i + 2 < n && !raw[i + 2].isWhitespace()) {
                val delim = raw.substring(i, i + 2)
                val boundaryOk = delim == "**" || i == 0 || !raw[i - 1].isLetterOrDigit()
                if (boundaryOk) {
                    val close = findClosingDelim(raw, delim, i + 2, wordBoundaryAfter = delim == "__")
                    if (close > i + 2) {
                        flush()
                        out += parseInlineSpans(raw.substring(i + 2, close), inheritedMarks + InlineMark.BOLD, inheritedLinkUrl)
                        i = close + 2
                        continue
                    }
                }
            }

            // 8. Strikethrough: ~~...~~
            if (raw.startsWith("~~", i) && i + 2 < n && !raw[i + 2].isWhitespace()) {
                val close = findClosingDelim(raw, "~~", i + 2)
                if (close > i + 2) {
                    flush()
                    out += parseInlineSpans(raw.substring(i + 2, close), inheritedMarks + InlineMark.STRIKE, inheritedLinkUrl)
                    i = close + 2
                    continue
                }
            }

            // 9. Highlight: ==...==
            if (raw.startsWith("==", i) && i + 2 < n && !raw[i + 2].isWhitespace()) {
                val close = findClosingDelim(raw, "==", i + 2)
                if (close > i + 2) {
                    flush()
                    out += parseInlineSpans(raw.substring(i + 2, close), inheritedMarks + InlineMark.HIGHLIGHT, inheritedLinkUrl)
                    i = close + 2
                    continue
                }
            }

            // 10. Italic: *...* or _..._
            if ((raw[i] == '*' || raw[i] == '_') && i + 1 < n && !raw[i + 1].isWhitespace() && raw[i + 1] != raw[i]) {
                val ch = raw[i]
                val boundaryOk = ch == '*' || i == 0 || !raw[i - 1].isLetterOrDigit()
                if (boundaryOk) {
                    val close = findSingleClosingDelim(raw, ch, i + 1, wordBoundaryAfter = ch == '_')
                    if (close > i + 1) {
                        flush()
                        out += parseInlineSpans(raw.substring(i + 1, close), inheritedMarks + InlineMark.ITALIC, inheritedLinkUrl)
                        i = close + 1
                        continue
                    }
                }
            }

            buf.append(raw[i])
            i++
        }
        flush()
        return normalizeSpans(out)
    }

    private fun findClosingBracket(raw: String, openIdx: Int): Int {
        var depth = 0
        var i = openIdx
        while (i < raw.length) {
            when (raw[i]) {
                '\\' -> i += 2
                '[' -> { depth++; i++ }
                ']' -> {
                    depth--
                    if (depth == 0) return i
                    i++
                }
                '\n' -> return -1
                else -> i++
            }
        }
        return -1
    }

    private fun indexOfIgnoreCase(haystack: String, needle: String, start: Int): Int {
        val limit = haystack.length - needle.length
        for (i in start..limit) {
            if (haystack.regionMatches(i, needle, 0, needle.length, ignoreCase = true)) return i
        }
        return -1
    }

    private fun findClosingDelim(raw: String, delim: String, from: Int, wordBoundaryAfter: Boolean = false): Int {
        var idx = raw.indexOf(delim, from)
        while (idx >= 0) {
            val beforeOk = idx > from && !raw[idx - 1].isWhitespace()
            val afterIdx = idx + delim.length
            val afterOk = !wordBoundaryAfter || afterIdx >= raw.length || !raw[afterIdx].isLetterOrDigit()
            if (beforeOk && afterOk) return idx
            idx = raw.indexOf(delim, idx + 1)
        }
        return -1
    }

    private fun findSingleClosingDelim(raw: String, ch: Char, from: Int, wordBoundaryAfter: Boolean): Int {
        var i = from
        while (i < raw.length) {
            if (raw[i] == '\\') {
                i += 2
                continue
            }
            if (raw[i] == ch) {
                val doubled = (i + 1 < raw.length && raw[i + 1] == ch)
                if (doubled) {
                    // Skip over ** or __ inside *...*
                    i += 2
                    continue
                }
                val beforeOk = i > from && !raw[i - 1].isWhitespace()
                val afterOk = !wordBoundaryAfter || i + 1 >= raw.length || !raw[i + 1].isLetterOrDigit()
                if (beforeOk && afterOk) return i
            }
            i++
        }
        return -1
    }

    fun isSafeLinkUrl(url: String): Boolean {
        val u = url.trim().lowercase()
        return (u.startsWith("https://") || u.startsWith("http://") || u.startsWith("mailto:")) && !u.any { it.isWhitespace() }
    }

    /** Serializes inline spans back to canonical Markdown. */
    fun serializeInlineSpans(spans: List<RichSpan>): String {
        val norm = normalizeSpans(spans)
        if (norm.isEmpty()) return ""
        return buildString {
            for (span in norm) {
                if (span.noteLink != null) {
                    val target = span.text.trim().ifEmpty { span.noteLink }
                    append("[[").append(target).append("]]")
                    continue
                }
                val hasFormatting = span.marks.isNotEmpty() || !span.linkUrl.isNullOrBlank()
                if (!hasFormatting) {
                    append(span.text)
                    continue
                }
                // Keep leading/trailing whitespace outside inline markers for valid CommonMark.
                val leadLen = span.text.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) span.text.length else it }
                if (leadLen == span.text.length) {
                    append(span.text)
                    continue
                }
                val trailStart = span.text.indexOfLast { !it.isWhitespace() } + 1
                val lead = span.text.substring(0, leadLen)
                var core = span.text.substring(leadLen, trailStart)
                val trail = span.text.substring(trailStart)

                if (InlineMark.CODE in span.marks) {
                    core = if ('`' in core) "`` $core ``" else "`$core`"
                }
                if (InlineMark.BOLD in span.marks) core = "**$core**"
                if (InlineMark.ITALIC in span.marks) core = "*$core*"
                if (InlineMark.STRIKE in span.marks) core = "~~$core~~"
                if (InlineMark.HIGHLIGHT in span.marks) core = "==$core=="
                if (InlineMark.UNDERLINE in span.marks) core = "<u>$core</u>"
                if (!span.linkUrl.isNullOrBlank() && isSafeLinkUrl(span.linkUrl)) {
                    core = "[$core](${span.linkUrl.trim()})"
                }
                append(lead).append(core).append(trail)
            }
        }
    }

    // ------------------------------------------------------------------ Block parser & serializer

    /** Parses a Markdown string into a list of editable [RichBlock]s (always at least 1 block). */
    fun fromMarkdown(markdown: String): List<RichBlock> {
        if (markdown.isEmpty()) return listOf(RichBlock(type = BlockType.PARAGRAPH))
        val lines = markdown.replace("\r\n", "\n").split("\n")
        val out = mutableListOf<RichBlock>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // 1. Fenced code block
            if (trimmed.startsWith("```")) {
                val lang = trimmed.removePrefix("```").trim()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines += lines[i]
                    i++
                }
                if (i < lines.size && lines[i].trim().startsWith("```")) i++
                val code = codeLines.joinToString("\n")
                out += RichBlock(
                    type = BlockType.CODE,
                    spans = if (code.isEmpty()) emptyList() else listOf(RichSpan(code)),
                    language = lang,
                )
                continue
            }

            // 2. Markdown table
            if (EditingTools.isTableRow(line) && i + 1 < lines.size && EditingTools.isTableDivider(lines[i + 1])) {
                val rows = mutableListOf(EditingTools.splitRow(line))
                i += 2
                while (i < lines.size && EditingTools.isTableRow(lines[i]) && !EditingTools.isTableDivider(lines[i])) {
                    rows += EditingTools.splitRow(lines[i])
                    i++
                }
                val width = rows.maxOfOrNull { it.size } ?: 1
                val normalized = rows.map { r -> r + List((width - r.size).coerceAtLeast(0)) { "" } }
                out += RichBlock(type = BlockType.TABLE, rows = normalized)
                continue
            }

            // 3. Heading
            HEADING_RE.matchEntire(trimmed)?.let { m ->
                val level = m.groupValues[1].length
                val type = when (level) {
                    1 -> BlockType.H1
                    2 -> BlockType.H2
                    3 -> BlockType.H3
                    4 -> BlockType.H4
                    5 -> BlockType.H5
                    else -> BlockType.H6
                }
                out += RichBlock(type = type, spans = parseInlineSpans(m.groupValues[2]))
                i++
                continue
            }

            // 4. Horizontal divider
            if (DIVIDER_RE.matches(trimmed)) {
                out += RichBlock(type = BlockType.DIVIDER)
                i++
                continue
            }

            // 5. Task item
            TASK_RE.matchEntire(line)?.let { m ->
                val indent = (m.groupValues[1].length / 2).coerceIn(0, MAX_INDENT)
                val done = m.groupValues[2].equals("x", ignoreCase = true)
                out += RichBlock(
                    type = if (done) BlockType.TASK_DONE else BlockType.TASK_OPEN,
                    spans = parseInlineSpans(m.groupValues[3]),
                    indent = indent,
                )
                i++
                continue
            }

            // 6. Bulleted list item
            BULLET_RE.matchEntire(line)?.let { m ->
                val indent = (m.groupValues[1].length / 2).coerceIn(0, MAX_INDENT)
                out += RichBlock(
                    type = BlockType.BULLET,
                    spans = parseInlineSpans(m.groupValues[2]),
                    indent = indent,
                )
                i++
                continue
            }

            // 7. Numbered list item
            NUMBERED_RE.matchEntire(line)?.let { m ->
                val indent = (m.groupValues[1].length / 2).coerceIn(0, MAX_INDENT)
                out += RichBlock(
                    type = BlockType.NUMBERED,
                    spans = parseInlineSpans(m.groupValues[2]),
                    indent = indent,
                )
                i++
                continue
            }

            // 8. Blockquote
            QUOTE_RE.matchEntire(line)?.let { m ->
                out += RichBlock(type = BlockType.QUOTE, spans = parseInlineSpans(m.groupValues[1]))
                i++
                continue
            }

            // 9. Paragraph (preserves blank lines 1:1)
            out += RichBlock(type = BlockType.PARAGRAPH, spans = parseInlineSpans(line))
            i++
        }
        return if (out.isEmpty()) listOf(RichBlock(type = BlockType.PARAGRAPH)) else out
    }

    /** Serializes a list of [RichBlock]s back into clean canonical Markdown. */
    fun toMarkdown(blocks: List<RichBlock>): String {
        if (blocks.isEmpty()) return ""
        if (blocks.size == 1 && blocks[0].type == BlockType.PARAGRAPH && blocks[0].spans.isEmpty()) return ""
        val counters = IntArray(MAX_INDENT + 1)
        val lines = mutableListOf<String>()
        for (b in blocks) {
            if (b.type == BlockType.NUMBERED) {
                val lvl = b.indent.coerceIn(0, MAX_INDENT)
                counters[lvl] += 1
                for (k in (lvl + 1)..MAX_INDENT) counters[k] = 0
                lines += "${"  ".repeat(lvl)}${counters[lvl]}. ${serializeInlineSpans(b.spans)}"
                continue
            }
            counters.fill(0)
            lines += when (b.type) {
                BlockType.PARAGRAPH -> serializeInlineSpans(b.spans)
                BlockType.H1 -> "# ${serializeInlineSpans(b.spans)}"
                BlockType.H2 -> "## ${serializeInlineSpans(b.spans)}"
                BlockType.H3 -> "### ${serializeInlineSpans(b.spans)}"
                BlockType.H4 -> "#### ${serializeInlineSpans(b.spans)}"
                BlockType.H5 -> "##### ${serializeInlineSpans(b.spans)}"
                BlockType.H6 -> "###### ${serializeInlineSpans(b.spans)}"
                BlockType.BULLET -> "${"  ".repeat(b.indent.coerceIn(0, MAX_INDENT))}- ${serializeInlineSpans(b.spans)}"
                BlockType.TASK_OPEN -> "${"  ".repeat(b.indent.coerceIn(0, MAX_INDENT))}- [ ] ${serializeInlineSpans(b.spans)}"
                BlockType.TASK_DONE -> "${"  ".repeat(b.indent.coerceIn(0, MAX_INDENT))}- [x] ${serializeInlineSpans(b.spans)}"
                BlockType.QUOTE -> "> ${serializeInlineSpans(b.spans)}"
                BlockType.CODE -> {
                    val lang = b.language.trim()
                    val code = b.plainText
                    if (code.isEmpty()) "```$lang\n```" else "```$lang\n$code\n```"
                }
                BlockType.DIVIDER -> "---"
                BlockType.TABLE -> EditingTools.tableToMarkdown(b.rows.ifEmpty { EditingTools.blankTable(2, 2) })
                BlockType.NUMBERED -> "" // handled above
            }
        }
        return lines.joinToString("\n")
    }

    /** Returns the 1-based visual display number for a [BlockType.NUMBERED] block at [index]. */
    fun displayNumberAt(blocks: List<RichBlock>, index: Int): Int {
        val target = blocks.getOrNull(index) ?: return 1
        if (target.type != BlockType.NUMBERED) return 1
        var count = 0
        for (i in index downTo 0) {
            val b = blocks[i]
            if (b.type != BlockType.NUMBERED) break
            if (b.indent < target.indent) break
            if (b.indent == target.indent) count++
        }
        return count.coerceAtLeast(1)
    }

    // ------------------------------------------------------------------ Character-level span editing

    /**
     * Splices [spans] to reflect a plain-text edit from [oldPlain] to [newPlain] while preserving
     * all existing inline formatting outside the changed region and applying [activeMarks] to
     * newly inserted characters.
     */
    fun applyPlainTextDiff(
        spans: List<RichSpan>,
        oldPlain: String,
        newPlain: String,
        activeMarks: Set<InlineMark>? = null,
    ): List<RichSpan> {
        if (oldPlain == newPlain) return spans
        if (newPlain.isEmpty()) return emptyList()

        // Find minimal common prefix and suffix.
        val minLen = minOf(oldPlain.length, newPlain.length)
        var prefix = 0
        while (prefix < minLen && oldPlain[prefix] == newPlain[prefix]) prefix++
        var suffix = 0
        while (suffix < minLen - prefix &&
            oldPlain[oldPlain.length - 1 - suffix] == newPlain[newPlain.length - 1 - suffix]
        ) {
            suffix++
        }

        val removeStart = prefix
        val removeEnd = oldPlain.length - suffix
        val inserted = newPlain.substring(prefix, newPlain.length - suffix)

        val before = sliceSpans(spans, 0, removeStart)
        val after = sliceSpans(spans, removeEnd, oldPlain.length)

        val inheritedSpan = spanAtCursor(spans, removeStart)
        val insertMarks = activeMarks ?: inheritedSpan?.marks ?: emptySet()
        val insertLink = if (activeMarks != null) inheritedSpan?.linkUrl else inheritedSpan?.linkUrl
        val mid = if (inserted.isEmpty()) {
            emptyList()
        } else if (inheritedSpan?.noteLink != null && removeStart > 0 && removeStart < oldPlain.length) {
            // Typing inside a note-link updates its target text.
            listOf(RichSpan(inserted, insertMarks, linkUrl = null, noteLink = inheritedSpan.noteLink))
        } else {
            listOf(RichSpan(inserted, insertMarks, linkUrl = insertLink))
        }

        // Sync noteLink targets if an existing noteLink span was edited.
        val combined = (before + mid + after).map { s ->
            if (s.noteLink != null) s.copy(noteLink = s.text.trim().ifEmpty { null }) else s
        }
        return normalizeSpans(combined)
    }

    /** Extracts the sub-list of [spans] covering plain-text range `[start, end)`. */
    fun sliceSpans(spans: List<RichSpan>, start: Int, end: Int): List<RichSpan> {
        if (start >= end || spans.isEmpty()) return emptyList()
        val out = mutableListOf<RichSpan>()
        var pos = 0
        for (s in spans) {
            val sEnd = pos + s.text.length
            val lo = maxOf(start, pos)
            val hi = minOf(end, sEnd)
            if (lo < hi) {
                out += s.copy(text = s.text.substring(lo - pos, hi - pos))
            }
            pos = sEnd
            if (pos >= end) break
        }
        return normalizeSpans(out)
    }

    /** Returns the span whose formatting governs a cursor at [offset]. */
    fun spanAtCursor(spans: List<RichSpan>, offset: Int): RichSpan? {
        if (spans.isEmpty()) return null
        var pos = 0
        var lastBefore: RichSpan? = null
        for (s in spans) {
            val sEnd = pos + s.text.length
            if (offset in (pos + 1)..sEnd) return s
            if (offset == pos) return lastBefore ?: s
            lastBefore = s
            pos = sEnd
        }
        return spans.lastOrNull()
    }

    /** Returns the marks active across `[start, end)` (all chars in selection, or cursor span if collapsed). */
    fun marksAt(spans: List<RichSpan>, start: Int, end: Int): Set<InlineMark> {
        val lo = minOf(start, end)
        val hi = maxOf(start, end)
        if (lo == hi) return spanAtCursor(spans, lo)?.marks ?: emptySet()
        val selected = sliceSpans(spans, lo, hi)
        if (selected.isEmpty()) return emptySet()
        return selected.map { it.marks }.reduce { acc, m -> acc intersect m }
    }

    /** Returns the hyperlink URL at `[start, end)` if present. */
    fun linkUrlAt(spans: List<RichSpan>, start: Int, end: Int): String? {
        val lo = minOf(start, end)
        val hi = maxOf(start, end)
        if (lo == hi) return spanAtCursor(spans, lo)?.linkUrl
        return sliceSpans(spans, lo, hi).firstNotNullOfOrNull { it.linkUrl }
    }

    /** Toggles [mark] over `[start, end)` (removes if fully applied, adds otherwise). */
    fun toggleMark(spans: List<RichSpan>, start: Int, end: Int, mark: InlineMark): List<RichSpan> {
        val lo = minOf(start, end)
        val hi = maxOf(start, end)
        if (lo == hi) return spans
        val totalLen = spans.sumOf { it.text.length }
        val cLo = lo.coerceIn(0, totalLen)
        val cHi = hi.coerceIn(cLo, totalLen)
        if (cLo == cHi) return spans
        val selected = sliceSpans(spans, cLo, cHi)
        val alreadyOn = selected.isNotEmpty() && selected.all { mark in it.marks }
        val updated = selected.map { s ->
            s.copy(marks = if (alreadyOn) s.marks - mark else s.marks + mark)
        }
        return normalizeSpans(sliceSpans(spans, 0, cLo) + updated + sliceSpans(spans, cHi, totalLen))
    }

    /** Applies or removes a hyperlink [url] across `[start, end)` (or inserts [label] if collapsed). */
    fun applyLink(
        spans: List<RichSpan>,
        start: Int,
        end: Int,
        url: String?,
        label: String? = null,
    ): Pair<List<RichSpan>, Int> {
        val totalLen = spans.sumOf { it.text.length }
        val lo = minOf(start, end).coerceIn(0, totalLen)
        val hi = maxOf(start, end).coerceIn(lo, totalLen)
        val cleanUrl = url?.trim()?.takeIf { isSafeLinkUrl(it) }
        val before = sliceSpans(spans, 0, lo)
        val after = sliceSpans(spans, hi, totalLen)
        if (lo == hi) {
            if (cleanUrl == null) return spans to lo
            val text = label?.trim()?.ifEmpty { cleanUrl } ?: cleanUrl
            val next = normalizeSpans(before + RichSpan(text, linkUrl = cleanUrl) + after)
            return next to (lo + text.length)
        }
        val mid = if (!label.isNullOrBlank()) {
            val baseMarks = marksAt(spans, lo, hi)
            listOf(RichSpan(label.trim(), baseMarks, linkUrl = cleanUrl))
        } else {
            sliceSpans(spans, lo, hi).map { it.copy(linkUrl = cleanUrl, noteLink = null) }
        }
        val insertedLen = mid.sumOf { it.text.length }
        return normalizeSpans(before + mid + after) to (lo + insertedLen)
    }

    /** Replaces `[start, end)` with a styled `[[Note Link]]` span. */
    fun insertNoteLink(spans: List<RichSpan>, start: Int, end: Int, title: String): Pair<List<RichSpan>, Int> {
        val clean = title.trim()
        if (clean.isEmpty()) return spans to start
        val totalLen = spans.sumOf { it.text.length }
        val lo = minOf(start, end).coerceIn(0, totalLen)
        val hi = maxOf(start, end).coerceIn(lo, totalLen)
        val before = sliceSpans(spans, 0, lo)
        val after = sliceSpans(spans, hi, totalLen)
        val linkSpan = RichSpan(clean, noteLink = clean)
        val next = normalizeSpans(before + linkSpan + after)
        return next to (lo + clean.length)
    }

    /** Clears inline marks & links from `[start, end)` (or the entire block if collapsed). */
    fun clearFormatting(spans: List<RichSpan>, start: Int, end: Int): List<RichSpan> {
        val totalLen = spans.sumOf { it.text.length }
        val lo = minOf(start, end).coerceIn(0, totalLen)
        val hi = maxOf(start, end).coerceIn(lo, totalLen)
        if (lo == hi) return normalizeSpans(spans.map { RichSpan(it.text) })
        val before = sliceSpans(spans, 0, lo)
        val mid = sliceSpans(spans, lo, hi).map { RichSpan(it.text) }
        val after = sliceSpans(spans, hi, totalLen)
        return normalizeSpans(before + mid + after)
    }

    // ------------------------------------------------------------------ Block editing helpers

    /**
     * Detects live Markdown typing shortcuts at the start of a paragraph (e.g. `# `, `## `, `- `,
     * `1. `, `[] `, `> `, `---`). Returns `(newBlockType, remainingText)` or null.
     */
    fun detectBlockShortcut(plainText: String): Pair<BlockType, String>? {
        return when {
            plainText.startsWith("###### ") -> BlockType.H6 to plainText.drop(7)
            plainText.startsWith("##### ") -> BlockType.H5 to plainText.drop(6)
            plainText.startsWith("#### ") -> BlockType.H4 to plainText.drop(5)
            plainText.startsWith("### ") -> BlockType.H3 to plainText.drop(4)
            plainText.startsWith("## ") -> BlockType.H2 to plainText.drop(3)
            plainText.startsWith("# ") -> BlockType.H1 to plainText.drop(2)
            plainText.startsWith("[] ") -> BlockType.TASK_OPEN to plainText.drop(3)
            plainText.startsWith("[ ] ") -> BlockType.TASK_OPEN to plainText.drop(4)
            plainText.startsWith("[x] ") || plainText.startsWith("[X] ") -> BlockType.TASK_DONE to plainText.drop(4)
            plainText.startsWith("- [ ] ") || plainText.startsWith("* [ ] ") -> BlockType.TASK_OPEN to plainText.drop(6)
            plainText.startsWith("- [x] ") || plainText.startsWith("- [X] ") -> BlockType.TASK_DONE to plainText.drop(6)
            plainText.startsWith("- ") || plainText.startsWith("* ") -> BlockType.BULLET to plainText.drop(2)
            plainText.startsWith("1. ") -> BlockType.NUMBERED to plainText.drop(3)
            plainText.startsWith("> ") -> BlockType.QUOTE to plainText.drop(2)
            plainText == "---" -> BlockType.DIVIDER to ""
            else -> null
        }
    }

    /**
     * Handles pressing Enter at [cursor] inside [block]:
     * - Empty list/task/quote item converts back to a normal paragraph.
     * - Non-empty list/task continues the same list type (tasks always spawn unchecked).
     * - Heading spawns a normal paragraph below.
     */
    fun splitBlock(block: RichBlock, cursor: Int): List<RichBlock> {
        val plainLen = block.plainText.length
        val at = cursor.coerceIn(0, plainLen)
        if (plainLen == 0 && (block.type.isListLike || block.type == BlockType.QUOTE || block.type.isHeading)) {
            return listOf(block.copy(type = BlockType.PARAGRAPH, indent = 0))
        }
        val firstSpans = sliceSpans(block.spans, 0, at)
        val secondSpans = sliceSpans(block.spans, at, plainLen)
        val nextType = when {
            block.type == BlockType.BULLET -> BlockType.BULLET
            block.type == BlockType.NUMBERED -> BlockType.NUMBERED
            block.type.isTask -> BlockType.TASK_OPEN
            else -> BlockType.PARAGRAPH
        }
        val nextIndent = if (nextType.isListLike) block.indent else 0
        return listOf(
            block.copy(spans = firstSpans),
            RichBlock(type = nextType, spans = secondSpans, indent = nextIndent),
        )
    }

    /** Merges [next] onto the end of [prev], returning `(mergedBlock, caretOffset)`. */
    fun mergeBlocks(prev: RichBlock, next: RichBlock): Pair<RichBlock, Int> {
        val caret = prev.plainText.length
        val mergedSpans = normalizeSpans(prev.spans + next.spans)
        return prev.copy(spans = mergedSpans) to caret
    }

    /** Toggles [block]'s type to [target] (clicking the active non-paragraph type resets to PARAGRAPH). */
    fun toggleBlockType(block: RichBlock, target: BlockType): RichBlock {
        if (target == BlockType.DIVIDER) return block.copy(type = BlockType.DIVIDER, spans = emptyList(), indent = 0)
        if (block.type == target) return block.copy(type = BlockType.PARAGRAPH, indent = 0)
        val indent = if (target.isListLike) block.indent.coerceIn(0, MAX_INDENT) else 0
        return block.copy(type = target, indent = indent)
    }

    // ------------------------------------------------------------------ Unified Multi-Block Document Engine

    data class BlockPlainRange(val blockIndex: Int, val start: Int, val end: Int)

    data class UnifiedEditResult(
        val blocks: List<RichBlock>,
        val cursorOffset: Int,
        val consumedPendingMarks: Boolean,
    )

    data class TaskPrefixHit(val blockIndex: Int, val transStart: Int, val transEnd: Int)

    data class UnifiedVisualMap(
        val prefixes: List<String>,
        val origToTrans: IntArray,
        val transToOrig: IntArray,
        val taskPrefixHits: List<TaskPrefixHit>,
        val transformedLength: Int,
    )

    /** Joins contiguous non-table blocks into one clean plain-text string (no raw Markdown). */
    fun unifiedPlainText(blocks: List<RichBlock>): String =
        blocks.joinToString("\n") { if (it.type == BlockType.DIVIDER) "" else it.plainText }

    /** Computes exact `[start, end]` plain-text offsets for each block in [unifiedPlainText]. */
    fun unifiedBlockRanges(blocks: List<RichBlock>): List<BlockPlainRange> {
        val out = ArrayList<BlockPlainRange>(blocks.size)
        var pos = 0
        blocks.forEachIndexed { idx, b ->
            val len = if (b.type == BlockType.DIVIDER) 0 else b.plainText.length
            out += BlockPlainRange(idx, pos, pos + len)
            pos += len + 1
        }
        return out
    }

    /** Maps a unified plain-text offset into `(blockIndex, localOffsetWithinBlock)`. */
    fun resolveUnifiedOffset(ranges: List<BlockPlainRange>, offset: Int): Pair<Int, Int> {
        if (ranges.isEmpty()) return 0 to 0
        val clamped = offset.coerceIn(0, ranges.last().end)
        for (r in ranges) {
            if (clamped <= r.end) return r.blockIndex to (clamped - r.start).coerceAtLeast(0)
        }
        val last = ranges.last()
        return last.blockIndex to (last.end - last.start)
    }

    /** Visual prefix rendered before each block inside the unified rich text field. */
    fun visualPrefixFor(blocks: List<RichBlock>, index: Int): String {
        val b = blocks[index]
        val pad = if (b.type.isListLike && b.indent > 0) "  ".repeat(b.indent) else ""
        return when (b.type) {
            BlockType.BULLET -> "$pad• "
            BlockType.NUMBERED -> "$pad${displayNumberAt(blocks, index)}. "
            BlockType.TASK_OPEN -> "$pad☐ "
            BlockType.TASK_DONE -> "$pad☑ "
            BlockType.QUOTE -> "┃ "
            BlockType.DIVIDER -> "──────────────"
            else -> ""
        }
    }

    /** Builds strictly monotonic, bounds-safe `OffsetMapping` tables for a unified rich segment. */
    fun buildUnifiedVisualMap(blocks: List<RichBlock>): UnifiedVisualMap {
        val plain = unifiedPlainText(blocks)
        val prefixes = blocks.indices.map { visualPrefixFor(blocks, it) }
        val origToTrans = IntArray(plain.length + 1)
        val transToOrigList = ArrayList<Int>(plain.length + 64)
        val taskHits = mutableListOf<TaskPrefixHit>()

        var oPos = 0
        var tPos = 0
        blocks.forEachIndexed { idx, b ->
            val prefix = prefixes[idx]
            val pStart = tPos
            repeat(prefix.length) {
                transToOrigList.add(oPos)
                tPos++
            }
            if (b.type.isTask && prefix.isNotEmpty()) {
                taskHits += TaskPrefixHit(idx, pStart, tPos)
            }
            val textLen = if (b.type == BlockType.DIVIDER) 0 else b.plainText.length
            for (k in 0 until textLen) {
                origToTrans[oPos] = tPos
                transToOrigList.add(oPos)
                oPos++
                tPos++
            }
            // End-of-block caret sits right after block's last character (or after divider/prefix if empty).
            origToTrans[oPos] = tPos
            if (idx < blocks.lastIndex) {
                // Separator '\n' at oPos -> tPos
                transToOrigList.add(oPos)
                oPos++
                tPos++
            }
        }
        transToOrigList.add(plain.length)

        return UnifiedVisualMap(
            prefixes = prefixes,
            origToTrans = origToTrans,
            transToOrig = transToOrigList.toIntArray(),
            taskPrefixHits = taskHits,
            transformedLength = tPos,
        )
    }

    /**
     * Applies any single-block or multi-block text edit (including Select All + Delete, partial
     * cross-block selection delete/replace, Enter list continuation, Backspace block merge,
     * live Markdown shortcuts, and multi-line paste) onto [blocks].
     */
    fun applyUnifiedEdit(
        blocks: List<RichBlock>,
        newPlain: String,
        newCursor: Int,
        pendingMarks: Set<InlineMark>? = null,
    ): UnifiedEditResult {
        val safeBlocks = if (blocks.isEmpty()) listOf(RichBlock()) else blocks
        val oldPlain = unifiedPlainText(safeBlocks)
        val clampedCursor = newCursor.coerceIn(0, newPlain.length)
        if (oldPlain == newPlain) {
            return UnifiedEditResult(safeBlocks, clampedCursor, consumedPendingMarks = false)
        }
        // Select All + Delete / Backspace clears the entire segment cleanly!
        if (newPlain.isEmpty()) {
            return UnifiedEditResult(listOf(RichBlock(type = BlockType.PARAGRAPH)), 0, consumedPendingMarks = true)
        }

        // Compute minimal diff anchored around cursor so identical trailing substrings don't steal the edit site.
        val minLen = minOf(oldPlain.length, newPlain.length)
        var prefix = 0
        while (prefix < minLen && prefix < clampedCursor && oldPlain[prefix] == newPlain[prefix]) prefix++
        var suffix = 0
        val maxSuffix = minOf(minLen - prefix, (newPlain.length - clampedCursor).coerceAtLeast(0))
        while (suffix < maxSuffix && oldPlain[oldPlain.length - 1 - suffix] == newPlain[newPlain.length - 1 - suffix]) {
            suffix++
        }
        val delStart = prefix
        val delEnd = oldPlain.length - suffix
        val inserted = newPlain.substring(prefix, newPlain.length - suffix)

        val ranges = unifiedBlockRanges(safeBlocks)
        val (firstIdx, localStart) = resolveUnifiedOffset(ranges, delStart)
        val (lastIdx, localEnd) = resolveUnifiedOffset(ranges, delEnd)

        // Case 1: Single-block edit without newline
        if (firstIdx == lastIdx && '\n' !in inserted) {
            val block = safeBlocks[firstIdx]
            val oldBlockPlain = if (block.type == BlockType.DIVIDER) "" else block.plainText
            val newBlockPlain = oldBlockPlain.substring(0, localStart) + inserted + oldBlockPlain.substring(localEnd)

            // Live Markdown typing shortcut at the start of a paragraph (e.g. "## ", "- ", "1. ", "[] ", "> ", "---").
            if (block.type == BlockType.PARAGRAPH && inserted.isNotEmpty()) {
                val shortcut = detectBlockShortcut(newBlockPlain)
                if (shortcut != null) {
                    val next = safeBlocks.toMutableList()
                    if (shortcut.first == BlockType.DIVIDER) {
                        val para = RichBlock(type = BlockType.PARAGRAPH)
                        next[firstIdx] = block.copy(type = BlockType.DIVIDER, spans = emptyList(), indent = 0)
                        next.add(firstIdx + 1, para)
                        val newRanges = unifiedBlockRanges(next)
                        return UnifiedEditResult(next, newRanges[firstIdx + 1].start, consumedPendingMarks = true)
                    } else {
                        val restSpans = parseInlineSpans(shortcut.second)
                        val updated = block.copy(type = shortcut.first, spans = restSpans, indent = 0)
                        next[firstIdx] = updated
                        val newRanges = unifiedBlockRanges(next)
                        val pos = newRanges[firstIdx].start + updated.plainText.length
                        return UnifiedEditResult(next, pos, consumedPendingMarks = true)
                    }
                }
            }

            val updatedSpans = if (block.type == BlockType.CODE) {
                if (newBlockPlain.isEmpty()) emptyList() else listOf(RichSpan(newBlockPlain))
            } else {
                applyPlainTextDiff(block.spans, oldBlockPlain, newBlockPlain, pendingMarks)
            }
            val next = safeBlocks.toMutableList()
            next[firstIdx] = if (block.type == BlockType.DIVIDER && newBlockPlain.isNotEmpty()) {
                block.copy(type = BlockType.PARAGRAPH, spans = updatedSpans)
            } else {
                block.copy(spans = updatedSpans)
            }
            return UnifiedEditResult(next, (delStart + inserted.length).coerceIn(0, newPlain.length), consumedPendingMarks = pendingMarks != null)
        }

        // Case 2: Pressing Enter inside a single block (no other characters inserted)
        if (firstIdx == lastIdx && inserted == "\n") {
            val block = safeBlocks[firstIdx]
            val next = safeBlocks.toMutableList()
            if (block.type == BlockType.CODE) {
                val oldBlockPlain = block.plainText
                val updated = oldBlockPlain.substring(0, localStart) + "\n" + oldBlockPlain.substring(localEnd)
                next[firstIdx] = block.copy(spans = listOf(RichSpan(updated)))
                return UnifiedEditResult(next, delStart + 1, consumedPendingMarks = false)
            }
            val trimmedBlock = if (localStart != localEnd) {
                val before = sliceSpans(block.spans, 0, localStart)
                val after = sliceSpans(block.spans, localEnd, block.plainText.length)
                block.copy(spans = normalizeSpans(before + after))
            } else {
                block
            }
            val split = splitBlock(trimmedBlock, localStart)
            next.removeAt(firstIdx)
            next.addAll(firstIdx, split)
            val newRanges = unifiedBlockRanges(next)
            val targetIdx = (firstIdx + split.lastIndex).coerceAtMost(newRanges.lastIndex)
            return UnifiedEditResult(next, newRanges[targetIdx].start, consumedPendingMarks = true)
        }

        // Case 3: Cross-block delete/replace (e.g. multi-select across headings/bullets + Delete, or Backspace merge)
        val firstBlock = safeBlocks[firstIdx]
        val lastBlock = safeBlocks[lastIdx]
        val beforeSpans = if (firstBlock.type == BlockType.DIVIDER) emptyList() else sliceSpans(firstBlock.spans, 0, localStart)
        val afterSpans = if (lastBlock.type == BlockType.DIVIDER) emptyList() else sliceSpans(lastBlock.spans, localEnd, lastBlock.plainText.length)
        val next = safeBlocks.toMutableList()

        // Remove blocks firstIdx..lastIdx
        for (i in lastIdx downTo firstIdx) next.removeAt(i)

        if ('\n' !in inserted) {
            val insertedSpans = if (inserted.isEmpty()) emptyList() else listOf(RichSpan(inserted, marks = pendingMarks ?: emptySet()))
            val mergedSpans = normalizeSpans(beforeSpans + insertedSpans + afterSpans)
            val keptType = when {
                firstBlock.type == BlockType.DIVIDER && mergedSpans.isEmpty() -> BlockType.PARAGRAPH
                firstBlock.type == BlockType.DIVIDER -> lastBlock.type.takeIf { it != BlockType.DIVIDER } ?: BlockType.PARAGRAPH
                localStart == 0 && beforeSpans.isEmpty() && inserted.isEmpty() && afterSpans.isEmpty() -> BlockType.PARAGRAPH
                else -> firstBlock.type
            }
            val keptIndent = if (keptType.isListLike) firstBlock.indent else 0
            val mergedBlock = firstBlock.copy(type = keptType, spans = mergedSpans, indent = keptIndent)
            next.add(firstIdx, mergedBlock)
            val newRanges = unifiedBlockRanges(next)
            val caret = (newRanges[firstIdx].start + localStart + inserted.length).coerceIn(0, unifiedPlainText(next).length)
            return UnifiedEditResult(next, caret, consumedPendingMarks = pendingMarks != null)
        }

        // Case 4: Multi-line paste / insertion (possibly replacing a multi-block selection)
        val parsed = fromMarkdown(inserted)
        val spliced = mutableListOf<RichBlock>()
        val firstParsed = parsed.first()
        if (beforeSpans.isNotEmpty() && firstParsed.type == BlockType.PARAGRAPH && firstBlock.type != BlockType.DIVIDER) {
            spliced += firstBlock.copy(spans = normalizeSpans(beforeSpans + firstParsed.spans))
            spliced.addAll(parsed.drop(1))
        } else {
            if (beforeSpans.isNotEmpty() && firstBlock.type != BlockType.DIVIDER) {
                spliced += firstBlock.copy(spans = beforeSpans)
            }
            spliced.addAll(parsed)
        }
        val caretBlockIdxOffset = spliced.lastIndex
        val caretLocalInLast = spliced.last().plainText.length
        if (afterSpans.isNotEmpty()) {
            val tail = spliced.last()
            if (tail.type == BlockType.PARAGRAPH || tail.type.isEditableText) {
                spliced[spliced.lastIndex] = tail.copy(spans = normalizeSpans(tail.spans + afterSpans))
            } else {
                spliced += RichBlock(type = BlockType.PARAGRAPH, spans = afterSpans)
            }
        }
        next.addAll(firstIdx, spliced)
        val newRanges = unifiedBlockRanges(next)
        val targetBlock = (firstIdx + caretBlockIdxOffset).coerceIn(0, newRanges.lastIndex)
        val caret = (newRanges[targetBlock].start + caretLocalInLast).coerceIn(0, unifiedPlainText(next).length)
        return UnifiedEditResult(next, caret, consumedPendingMarks = true)
    }

    /** Toggles an inline [mark] across a single- or multi-block selection `[selStart, selEnd)`. */
    fun toggleMarkAcrossSelection(
        blocks: List<RichBlock>,
        selStart: Int,
        selEnd: Int,
        mark: InlineMark,
    ): List<RichBlock> {
        val lo = minOf(selStart, selEnd)
        val hi = maxOf(selStart, selEnd)
        if (lo >= hi || blocks.isEmpty()) return blocks
        val ranges = unifiedBlockRanges(blocks)
        val (firstIdx, _) = resolveUnifiedOffset(ranges, lo)
        val (lastIdx, _) = resolveUnifiedOffset(ranges, hi)

        // Check whether every non-empty selected editable subrange already carries `mark`.
        var anyNonEmpty = false
        var allHaveMark = true
        for (i in firstIdx..lastIdx) {
            val b = blocks[i]
            if (!b.type.isEditableText || b.type == BlockType.CODE) continue
            val r = ranges[i]
            val bLo = (lo - r.start).coerceIn(0, b.plainText.length)
            val bHi = (hi - r.start).coerceIn(0, b.plainText.length)
            if (bHi > bLo) {
                anyNonEmpty = true
                if (mark !in marksAt(b.spans, bLo, bHi)) allHaveMark = false
            }
        }
        if (!anyNonEmpty) return blocks

        return blocks.mapIndexed { i, b ->
            if (i !in firstIdx..lastIdx || !b.type.isEditableText || b.type == BlockType.CODE) return@mapIndexed b
            val r = ranges[i]
            val bLo = (lo - r.start).coerceIn(0, b.plainText.length)
            val bHi = (hi - r.start).coerceIn(0, b.plainText.length)
            if (bHi <= bLo) return@mapIndexed b
            val before = sliceSpans(b.spans, 0, bLo)
            val middle = sliceSpans(b.spans, bLo, bHi).map { s ->
                s.copy(marks = if (allHaveMark) s.marks - mark else s.marks + mark)
            }
            val after = sliceSpans(b.spans, bHi, b.plainText.length)
            b.copy(spans = normalizeSpans(before + middle + after))
        }
    }

    /** Toggles block type across every block in a selection `[selStart, selEnd]`. */
    fun toggleBlockTypeAcrossSelection(
        blocks: List<RichBlock>,
        selStart: Int,
        selEnd: Int,
        target: BlockType,
    ): List<RichBlock> {
        if (blocks.isEmpty()) return blocks
        val ranges = unifiedBlockRanges(blocks)
        val (firstIdx, _) = resolveUnifiedOffset(ranges, minOf(selStart, selEnd))
        val (lastIdx, _) = resolveUnifiedOffset(ranges, maxOf(selStart, selEnd))
        val allAlreadyTarget = (firstIdx..lastIdx).all { blocks[it].type == target }
        return blocks.mapIndexed { i, b ->
            if (i !in firstIdx..lastIdx || !b.type.isEditableText) return@mapIndexed b
            if (allAlreadyTarget) b.copy(type = BlockType.PARAGRAPH, indent = 0)
            else b.copy(type = target, indent = if (target.isListLike) b.indent.coerceIn(0, MAX_INDENT) else 0)
        }
    }

    /** Indents or outdents every block in a selection `[selStart, selEnd]`. */
    fun indentAcrossSelection(
        blocks: List<RichBlock>,
        selStart: Int,
        selEnd: Int,
        delta: Int,
    ): List<RichBlock> {
        if (blocks.isEmpty()) return blocks
        val ranges = unifiedBlockRanges(blocks)
        val (firstIdx, _) = resolveUnifiedOffset(ranges, minOf(selStart, selEnd))
        val (lastIdx, _) = resolveUnifiedOffset(ranges, maxOf(selStart, selEnd))
        return blocks.mapIndexed { i, b ->
            if (i !in firstIdx..lastIdx || !b.type.isEditableText || b.type == BlockType.CODE) return@mapIndexed b
            val nextType = if (b.type.isListLike) b.type else if (delta > 0) BlockType.BULLET else b.type
            val nextIndent = (b.indent + delta).coerceIn(0, MAX_INDENT)
            b.copy(type = nextType, indent = nextIndent)
        }
    }

    /** Clears inline formatting (and block formatting on full/collapsed blocks) across `[selStart, selEnd]`. */
    fun clearFormattingAcrossSelection(
        blocks: List<RichBlock>,
        selStart: Int,
        selEnd: Int,
    ): List<RichBlock> {
        if (blocks.isEmpty()) return blocks
        val lo = minOf(selStart, selEnd)
        val hi = maxOf(selStart, selEnd)
        val ranges = unifiedBlockRanges(blocks)
        val (firstIdx, _) = resolveUnifiedOffset(ranges, lo)
        val (lastIdx, _) = resolveUnifiedOffset(ranges, hi)
        return blocks.mapIndexed { i, b ->
            if (i !in firstIdx..lastIdx || !b.type.isEditableText) return@mapIndexed b
            val r = ranges[i]
            val bLo = (lo - r.start).coerceIn(0, b.plainText.length)
            val bHi = (hi - r.start).coerceIn(0, b.plainText.length)
            val clearedSpans = clearFormatting(b.spans, bLo, bHi)
            val resetBlock = lo == hi || (bLo == 0 && bHi == b.plainText.length)
            if (resetBlock) b.copy(type = BlockType.PARAGRAPH, indent = 0, spans = clearedSpans)
            else b.copy(spans = clearedSpans)
        }
    }
}
