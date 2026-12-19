package com.example.google.docs

import com.example.data.local.NoteWithDetails

/**
 * Turns a note into HTML that Google Docs imports with its formatting: Markdown headings, lists,
 * task boxes, quotes, bold/italic/code and links, then the checklist. A link back to the note is
 * put at the top so the Doc can reopen it in MyKeep.
 */
object NoteHtml {

    fun render(details: NoteWithDetails, backLink: String?): String = buildString {
        val title = details.note.title.ifBlank { "MyKeep note" }
        append("<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><title>")
        append(escape(title))
        append("</title></head><body>")
        append("<h1>").append(escape(title)).append("</h1>")
        if (backLink != null) {
            append("<p><a href=\"").append(escapeAttr(backLink)).append("\">Open this note in MyKeep</a></p>")
        }
        append(markdownToHtml(details.note.body))
        val items = details.sortedChecklist
        if (items.isNotEmpty()) {
            append("<ul>")
            items.forEach { item ->
                val box = if (item.isChecked) "&#9745;" else "&#9744;"
                val text = inline(item.text)
                val styled = if (item.isChecked) "<s>$text</s>" else text
                val indent = if (item.indentLevel > 0) " style=\"margin-left:${item.indentLevel * 24}px\"" else ""
                append("<li$indent>").append(box).append(' ').append(styled).append("</li>")
            }
            append("</ul>")
        }
        append("</body></html>")
    }

    /** Block-level Markdown: headings, bullet/numbered/task lists, quotes, code fences, rules, paragraphs. */
    fun markdownToHtml(markdown: String): String {
        if (markdown.isBlank()) return ""
        val out = StringBuilder()
        var list: String? = null // "ul" or "ol"
        var inCode = false
        val paragraph = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                out.append("<p>").append(paragraph.joinToString("<br/>") { inline(it) }).append("</p>")
                paragraph.clear()
            }
        }
        fun closeList() {
            if (list != null) {
                out.append("</").append(list).append(">")
                list = null
            }
        }
        fun openList(kind: String) {
            if (list != kind) {
                closeList()
                out.append("<").append(kind).append(">")
                list = kind
            }
        }

        for (raw in markdown.lines()) {
            val line = raw.trimEnd()
            if (line.trimStart().startsWith("```")) {
                flushParagraph(); closeList()
                out.append(if (inCode) "</pre>" else "<pre>")
                inCode = !inCode
                continue
            }
            if (inCode) {
                out.append(escape(raw)).append('\n')
                continue
            }
            val trimmed = line.trimStart()
            val heading = Regex("^(#{1,6})\\s+(.*)$").find(trimmed)
            val task = Regex("^[-*+]\\s+\\[( |x|X)]\\s+(.*)$").find(trimmed)
            val bullet = Regex("^[-*+]\\s+(.*)$").find(trimmed)
            val numbered = Regex("^\\d+[.)]\\s+(.*)$").find(trimmed)
            when {
                trimmed.isEmpty() -> { flushParagraph(); closeList() }
                heading != null -> {
                    flushParagraph(); closeList()
                    val level = (heading.groupValues[1].length + 1).coerceAtMost(6) // the note title is <h1>
                    out.append("<h$level>").append(inline(heading.groupValues[2])).append("</h$level>")
                }
                Regex("^(-{3,}|\\*{3,}|_{3,})$").matches(trimmed) -> { flushParagraph(); closeList(); out.append("<hr/>") }
                task != null -> {
                    flushParagraph(); openList("ul")
                    val done = task.groupValues[1].isNotBlank()
                    val text = inline(task.groupValues[2])
                    out.append("<li>").append(if (done) "&#9745; <s>$text</s>" else "&#9744; $text").append("</li>")
                }
                bullet != null -> { flushParagraph(); openList("ul"); out.append("<li>").append(inline(bullet.groupValues[1])).append("</li>") }
                numbered != null -> { flushParagraph(); openList("ol"); out.append("<li>").append(inline(numbered.groupValues[1])).append("</li>") }
                trimmed.startsWith(">") -> {
                    flushParagraph(); closeList()
                    out.append("<blockquote>").append(inline(trimmed.removePrefix(">").trim())).append("</blockquote>")
                }
                else -> { closeList(); paragraph += line }
            }
        }
        if (inCode) out.append("</pre>")
        flushParagraph()
        closeList()
        return out.toString()
    }

    /** Inline Markdown on escaped text: `code`, **bold**, *italic*, ~~strike~~, [text](url), [[note links]]. */
    fun inline(text: String): String {
        var s = escape(text)
        val codes = mutableListOf<String>()
        s = Regex("`([^`]+)`").replace(s) { m -> codes += m.groupValues[1]; "\u0000${codes.size - 1}\u0000" }
        s = Regex("\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)").replace(s) { m ->
            "<a href=\"${m.groupValues[2]}\">${m.groupValues[1]}</a>"
        }
        s = Regex("\\[\\[([^\\]]+)]]").replace(s) { m -> m.groupValues[1] }
        s = Regex("\\*\\*(.+?)\\*\\*").replace(s) { m -> "<b>${m.groupValues[1]}</b>" }
        s = Regex("__(.+?)__").replace(s) { m -> "<b>${m.groupValues[1]}</b>" }
        s = Regex("(?<![*\\w])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![*\\w])").replace(s) { m -> "<i>${m.groupValues[1]}</i>" }
        s = Regex("~~(.+?)~~").replace(s) { m -> "<s>${m.groupValues[1]}</s>" }
        s = Regex("\u0000(\\d+)\u0000").replace(s) { m -> "<code>${codes[m.groupValues[1].toInt()]}</code>" }
        return s
    }

    fun escape(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun escapeAttr(raw: String): String = escape(raw)
}
