package com.example.domain

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

/**
 * Shared everyday productivity tools, mirrored 1:1 in web/src/domain/productivity.ts:
 *  1. OpenTasks   — cross-note interactive inbox of all unticked checklist & Markdown tasks.
 *  2. QuickMath   — safe offline inline calculator, percentages & unit conversions.
 *  3. RichCopy    — clean HTML + plain-text export for pasting formatted notes into Gmail/Docs/Slack.
 *  4. FocusTimer  — countdown formatting and focus session logging.
 *  5. TextCleanup — deterministic line sort, deduplicate, blank-line cleanup, list style & case tools.
 */
object ProductivityTools {

    // =========================================================================
    // 1. All Open Tasks Inbox
    // =========================================================================

    enum class TaskKind { CHECKLIST, MARKDOWN }

    data class OpenTask(
        val key: String,
        val noteId: String,
        val noteTitle: String,
        val noteColorKey: String,
        val tagIds: List<String>,
        val kind: TaskKind,
        val itemId: String? = null,
        val lineIndex: Int? = null,
        val text: String,
        val updatedAt: Long,
        val isPinned: Boolean,
        val dueMillis: Long? = null,
    )

    data class TaskNoteGroup(
        val noteId: String,
        val noteTitle: String,
        val noteColorKey: String,
        val isPinned: Boolean,
        val dueMillis: Long?,
        val tasks: List<OpenTask>,
    )

    private val UNCHECKED_MD_TASK = Regex("""^(\s*[-*+]\s+)\[ \]\s+(.+)$""")
    private val UNCHECKED_MD_PREFIX = Regex("""^(\s*[-*+]\s+)\[ \]""")

    /**
     * Collects every unticked checklist item and Markdown `- [ ]` task across active,
     * non-trashed, non-archived, non-private notes. Locked and password-protected notes
     * are always excluded.
     */
    fun extractOpenTasks(notes: List<NoteWithDetails>): List<OpenTask> {
        val eligible = notes.filter { d ->
            val n = d.note
            !n.isTrashed && !n.isArchived && !n.isPrivate
        }.sortedWith(
            compareByDescending<NoteWithDetails> { it.note.isPinned }
                .thenBy { it.note.reminderTimeMillis ?: Long.MAX_VALUE }
                .thenByDescending { it.note.updatedAt }
                .thenBy { it.note.id },
        )
        val out = mutableListOf<OpenTask>()
        for (d in eligible) {
            val n = d.note
            val title = n.title.trim().ifEmpty { "Untitled" }
            val tagIds = d.tags.map { it.id }
            if (n.noteType == NoteType.CHECKLIST || d.checklistItems.isNotEmpty()) {
                for (item in d.sortedChecklist) {
                    val t = item.text.trim()
                    if (!item.isChecked && t.isNotEmpty()) {
                        out += OpenTask(
                            key = "cl:${n.id}:${item.id}",
                            noteId = n.id,
                            noteTitle = title,
                            noteColorKey = n.colorKey,
                            tagIds = tagIds,
                            kind = TaskKind.CHECKLIST,
                            itemId = item.id,
                            text = t,
                            updatedAt = n.updatedAt,
                            isPinned = n.isPinned,
                            dueMillis = n.reminderTimeMillis,
                        )
                    }
                }
            }
            if (n.body.isNotBlank()) {
                n.body.split('\n').forEachIndexed { idx, line ->
                    val m = UNCHECKED_MD_TASK.matchEntire(line)
                    if (m != null) {
                        val t = m.groupValues[2].trim()
                        if (t.isNotEmpty()) {
                            out += OpenTask(
                                key = "md:${n.id}:$idx",
                                noteId = n.id,
                                noteTitle = title,
                                noteColorKey = n.colorKey,
                                tagIds = tagIds,
                                kind = TaskKind.MARKDOWN,
                                lineIndex = idx,
                                text = t,
                                updatedAt = n.updatedAt,
                                isPinned = n.isPinned,
                                dueMillis = n.reminderTimeMillis,
                            )
                        }
                    }
                }
            }
        }
        return out
    }

    fun filterOpenTasks(tasks: List<OpenTask>, query: String, tagIdsScope: Set<String>? = null): List<OpenTask> {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return tasks.filter { task ->
            val tagOk = tagIdsScope == null || task.tagIds.any { it in tagIdsScope }
            if (!tagOk) return@filter false
            if (words.isEmpty()) return@filter true
            val hay = "${task.text} ${task.noteTitle}".lowercase()
            words.all { hay.contains(it) }
        }
    }

    fun groupTasksByNote(tasks: List<OpenTask>): List<TaskNoteGroup> {
        val grouped = LinkedHashMap<String, MutableList<OpenTask>>()
        for (t in tasks) grouped.getOrPut(t.noteId) { mutableListOf() }.add(t)
        return grouped.values.map { list ->
            val first = list.first()
            TaskNoteGroup(
                noteId = first.noteId,
                noteTitle = first.noteTitle,
                noteColorKey = first.noteColorKey,
                isPinned = first.isPinned,
                dueMillis = first.dueMillis,
                tasks = list,
            )
        }
    }

    /** Marks the unticked Markdown task at [lineIndex] as ticked (`[x]`), preserving indentation and bullet. */
    fun tickMarkdownTaskLine(body: String, lineIndex: Int): String {
        val lines = body.split('\n').toMutableList()
        if (lineIndex !in lines.indices) return body
        val line = lines[lineIndex]
        if (!UNCHECKED_MD_TASK.matches(line)) return body
        lines[lineIndex] = UNCHECKED_MD_PREFIX.replaceFirst(line, "$1[x]")
        return lines.joinToString("\n")
    }

    // =========================================================================
    // 2. Inline Quick Calculator & Unit Converter
    // =========================================================================

    data class MathResult(
        val lineIndex: Int,
        val expression: String,
        val formattedValue: String,
        val numericValue: Double,
        val unit: String? = null,
    )

    private val LEADING_BULLET_OR_LABEL = Regex("""^(?:\s*(?:[-*+]\s+(?:\[[ xX]]\s+)?|\d+[.)]\s+))?(?:[^:=+\-*/×÷^()%]{1,40}:\s+)?(.+)$""")
    private val ALREADY_SOLVED = Regex("""=\s*[$€£₹]?\s*-?\d[\d,]*(?:\.\d+)?(?:\s*[°a-zA-Z]+(?:\s+oz)?)?\s*$""")
    private val DATE_OR_PHONE = Regex("""^(?:\d{4}-\d{1,2}-\d{1,2}|\d{1,2}[/-]\d{1,2}[/-]\d{2,4}|\+?\d{1,3}[- ]\d{3}[- ]\d{3,4}(?:[- ]\d{4})?|\d{3}-\d{4})$""")
    private val PCT_OF = Regex("""^([+-]?\d[\d,]*(?:\.\d+)?)\s*%\s+of\s+([$€£₹])?\s*([+-]?\d[\d,]*(?:\.\d+)?)$""", RegexOption.IGNORE_CASE)
    private val ADD_SUB_PCT = Regex("""^([$€£₹])?\s*([+-]?\d[\d,]*(?:\.\d+)?)\s*([+-])\s*(\d[\d,]*(?:\.\d+)?)\s*%$""")
    private val UNIT_CONV = Regex("""^([+-]?\d[\d,]*(?:\.\d+)?)\s*(fl\s+oz|[°a-zA-Z]+)\s+(?:to|in|->)\s+(fl\s+oz|[°a-zA-Z]+)$""", RegexOption.IGNORE_CASE)
    private val HAS_OP = Regex("""[+\-*/×÷^]""")

    private enum class Dim { LENGTH, MASS, VOLUME, TIME, DATA }
    private data class UnitDef(val dim: Dim, val toBase: Double, val label: String)

    private val UNITS: Map<String, UnitDef> = mapOf(
        // Length (base: meter)
        "mm" to UnitDef(Dim.LENGTH, 0.001, "mm"),
        "cm" to UnitDef(Dim.LENGTH, 0.01, "cm"),
        "m" to UnitDef(Dim.LENGTH, 1.0, "m"),
        "meter" to UnitDef(Dim.LENGTH, 1.0, "m"),
        "meters" to UnitDef(Dim.LENGTH, 1.0, "m"),
        "metre" to UnitDef(Dim.LENGTH, 1.0, "m"),
        "metres" to UnitDef(Dim.LENGTH, 1.0, "m"),
        "km" to UnitDef(Dim.LENGTH, 1000.0, "km"),
        "in" to UnitDef(Dim.LENGTH, 0.0254, "in"),
        "inch" to UnitDef(Dim.LENGTH, 0.0254, "in"),
        "inches" to UnitDef(Dim.LENGTH, 0.0254, "in"),
        "ft" to UnitDef(Dim.LENGTH, 0.3048, "ft"),
        "foot" to UnitDef(Dim.LENGTH, 0.3048, "ft"),
        "feet" to UnitDef(Dim.LENGTH, 0.3048, "ft"),
        "yd" to UnitDef(Dim.LENGTH, 0.9144, "yd"),
        "yard" to UnitDef(Dim.LENGTH, 0.9144, "yd"),
        "yards" to UnitDef(Dim.LENGTH, 0.9144, "yd"),
        "mi" to UnitDef(Dim.LENGTH, 1609.344, "mi"),
        "mile" to UnitDef(Dim.LENGTH, 1609.344, "mi"),
        "miles" to UnitDef(Dim.LENGTH, 1609.344, "mi"),
        // Mass (base: gram)
        "mg" to UnitDef(Dim.MASS, 0.001, "mg"),
        "g" to UnitDef(Dim.MASS, 1.0, "g"),
        "gm" to UnitDef(Dim.MASS, 1.0, "g"),
        "gram" to UnitDef(Dim.MASS, 1.0, "g"),
        "grams" to UnitDef(Dim.MASS, 1.0, "g"),
        "kg" to UnitDef(Dim.MASS, 1000.0, "kg"),
        "kilogram" to UnitDef(Dim.MASS, 1000.0, "kg"),
        "kilograms" to UnitDef(Dim.MASS, 1000.0, "kg"),
        "oz" to UnitDef(Dim.MASS, 28.349523125, "oz"),
        "ounce" to UnitDef(Dim.MASS, 28.349523125, "oz"),
        "ounces" to UnitDef(Dim.MASS, 28.349523125, "oz"),
        "lb" to UnitDef(Dim.MASS, 453.59237, "lb"),
        "lbs" to UnitDef(Dim.MASS, 453.59237, "lb"),
        "pound" to UnitDef(Dim.MASS, 453.59237, "lb"),
        "pounds" to UnitDef(Dim.MASS, 453.59237, "lb"),
        // Volume (base: ml)
        "ml" to UnitDef(Dim.VOLUME, 1.0, "ml"),
        "l" to UnitDef(Dim.VOLUME, 1000.0, "L"),
        "liter" to UnitDef(Dim.VOLUME, 1000.0, "L"),
        "liters" to UnitDef(Dim.VOLUME, 1000.0, "L"),
        "litre" to UnitDef(Dim.VOLUME, 1000.0, "L"),
        "litres" to UnitDef(Dim.VOLUME, 1000.0, "L"),
        "tsp" to UnitDef(Dim.VOLUME, 4.92892159375, "tsp"),
        "tbsp" to UnitDef(Dim.VOLUME, 14.78676478125, "tbsp"),
        "fl oz" to UnitDef(Dim.VOLUME, 29.5735295625, "fl oz"),
        "cup" to UnitDef(Dim.VOLUME, 236.5882365, "cups"),
        "cups" to UnitDef(Dim.VOLUME, 236.5882365, "cups"),
        "pt" to UnitDef(Dim.VOLUME, 473.176473, "pt"),
        "pint" to UnitDef(Dim.VOLUME, 473.176473, "pt"),
        "pints" to UnitDef(Dim.VOLUME, 473.176473, "pt"),
        "gal" to UnitDef(Dim.VOLUME, 3785.411784, "gal"),
        "gallon" to UnitDef(Dim.VOLUME, 3785.411784, "gal"),
        "gallons" to UnitDef(Dim.VOLUME, 3785.411784, "gal"),
        // Time (base: second)
        "s" to UnitDef(Dim.TIME, 1.0, "s"),
        "sec" to UnitDef(Dim.TIME, 1.0, "s"),
        "secs" to UnitDef(Dim.TIME, 1.0, "s"),
        "second" to UnitDef(Dim.TIME, 1.0, "s"),
        "seconds" to UnitDef(Dim.TIME, 1.0, "s"),
        "min" to UnitDef(Dim.TIME, 60.0, "min"),
        "mins" to UnitDef(Dim.TIME, 60.0, "min"),
        "minute" to UnitDef(Dim.TIME, 60.0, "min"),
        "minutes" to UnitDef(Dim.TIME, 60.0, "min"),
        "h" to UnitDef(Dim.TIME, 3600.0, "hr"),
        "hr" to UnitDef(Dim.TIME, 3600.0, "hr"),
        "hrs" to UnitDef(Dim.TIME, 3600.0, "hr"),
        "hour" to UnitDef(Dim.TIME, 3600.0, "hr"),
        "hours" to UnitDef(Dim.TIME, 3600.0, "hr"),
        "d" to UnitDef(Dim.TIME, 86400.0, "days"),
        "day" to UnitDef(Dim.TIME, 86400.0, "days"),
        "days" to UnitDef(Dim.TIME, 86400.0, "days"),
        "wk" to UnitDef(Dim.TIME, 604800.0, "wk"),
        "week" to UnitDef(Dim.TIME, 604800.0, "wk"),
        "weeks" to UnitDef(Dim.TIME, 604800.0, "wk"),
        // Data (base: byte, 1024-based)
        "b" to UnitDef(Dim.DATA, 1.0, "B"),
        "byte" to UnitDef(Dim.DATA, 1.0, "B"),
        "bytes" to UnitDef(Dim.DATA, 1.0, "B"),
        "kb" to UnitDef(Dim.DATA, 1024.0, "KB"),
        "mb" to UnitDef(Dim.DATA, 1024.0 * 1024.0, "MB"),
        "gb" to UnitDef(Dim.DATA, 1024.0 * 1024.0 * 1024.0, "GB"),
        "tb" to UnitDef(Dim.DATA, 1024.0 * 1024.0 * 1024.0 * 1024.0, "TB"),
    )

    private fun tempUnit(raw: String): String? = when (raw.lowercase().replace("°", "")) {
        "c", "celsius" -> "°C"
        "f", "fahrenheit" -> "°F"
        "k", "kelvin" -> "K"
        else -> null
    }

    private fun convertTemp(v: Double, from: String, to: String): Double {
        val c = when (from) {
            "°C" -> v
            "°F" -> (v - 32.0) * 5.0 / 9.0
            else -> v - 273.15
        }
        return when (to) {
            "°C" -> c
            "°F" -> c * 9.0 / 5.0 + 32.0
            else -> c + 273.15
        }
    }

    private fun parseNum(s: String): Double? = s.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() }

    /** Formats a number cleanly up to 4 decimals, stripping trailing zeros and `-0`. */
    fun formatNumber(value: Double): String {
        if (!value.isFinite()) return ""
        val rounded = round(value * 10_000.0) / 10_000.0
        val clean = if (abs(rounded) < 1e-9) 0.0 else rounded
        val df = DecimalFormat("0.####", DecimalFormatSymbols(Locale.US))
        return df.format(clean)
    }

    /** Evaluates one line of note text if it contains an unsolved calculation or unit conversion. */
    fun evaluateLine(rawLine: String, lineIndex: Int = 0): MathResult? {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() || ALREADY_SOLVED.containsMatchIn(trimmed)) return null
        val extracted = LEADING_BULLET_OR_LABEL.matchEntire(trimmed)?.groupValues?.get(1)?.trim() ?: trimmed
        val expr = extracted.removeSuffix("=").trim()
        if (expr.isEmpty() || DATE_OR_PHONE.matches(expr)) return null

        // 1. "18% of 2400"
        PCT_OF.matchEntire(expr)?.let { m ->
            val p = parseNum(m.groupValues[1]) ?: return null
            val cur = m.groupValues[2]
            val base = parseNum(m.groupValues[3]) ?: return null
            val v = (p / 100.0) * base
            if (!v.isFinite()) return null
            return MathResult(lineIndex, expr, "$cur${formatNumber(v)}", v)
        }

        // 2. "450 + 12%" or "$200 - 15%"
        ADD_SUB_PCT.matchEntire(expr)?.let { m ->
            val cur = m.groupValues[1]
            val base = parseNum(m.groupValues[2]) ?: return null
            val sign = if (m.groupValues[3] == "-") -1.0 else 1.0
            val p = parseNum(m.groupValues[4]) ?: return null
            val v = base + sign * base * (p / 100.0)
            if (!v.isFinite()) return null
            return MathResult(lineIndex, expr, "$cur${formatNumber(v)}", v)
        }

        // 3. Unit conversions: "12 km to miles", "72 F to C", "250 g in oz"
        UNIT_CONV.matchEntire(expr)?.let { m ->
            val n = parseNum(m.groupValues[1]) ?: return null
            val fromRaw = m.groupValues[2].trim().lowercase().replace(Regex("\\s+"), " ")
            val toRaw = m.groupValues[3].trim().lowercase().replace(Regex("\\s+"), " ")
            val fromT = tempUnit(fromRaw)
            val toT = tempUnit(toRaw)
            if (fromT != null && toT != null) {
                val v = convertTemp(n, fromT, toT)
                return MathResult(lineIndex, expr, "${formatNumber(v)} $toT", v, toT)
            }
            val uFrom = UNITS[fromRaw]
            val uTo = UNITS[toRaw]
            if (uFrom != null && uTo != null && uFrom.dim == uTo.dim) {
                val v = n * uFrom.toBase / uTo.toBase
                if (!v.isFinite()) return null
                return MathResult(lineIndex, expr, "${formatNumber(v)} ${uTo.label}", v, uTo.label)
            }
            return null
        }

        // 4. General arithmetic: require at least one binary operator so plain numbers don't trigger.
        val currencies = Regex("""[$€£₹]""").findAll(expr).map { it.value }.toSet()
        val cur = if (currencies.size == 1) currencies.first() else ""
        val cleaned = expr.replace(Regex("""[$€£₹]"""), "").replace(",", "")
        if (!HAS_OP.containsMatchIn(cleaned)) return null
        // Reject a single signed number like "-42" or "+10" with no other operator.
        if (Regex("""^[+-]?\s*\d+(?:\.\d+)?$""").matches(cleaned.trim())) return null
        val value = ExprParser(cleaned).parse() ?: return null
        if (!value.isFinite()) return null
        return MathResult(lineIndex, expr, "$cur${formatNumber(value)}", value)
    }

    /** Returns every unsolved calculation/conversion detected in [text], in line order. */
    fun detectInText(text: String): List<MathResult> =
        text.split('\n').mapIndexedNotNull { idx, line -> evaluateLine(line, idx) }

    /** Inserts `= <result>` onto the matching line in [text]. */
    fun applyMathResult(text: String, result: MathResult): String {
        val lines = text.split('\n').toMutableList()
        if (result.lineIndex !in lines.indices) return text
        val cur = lines[result.lineIndex].trimEnd()
        lines[result.lineIndex] = if (cur.endsWith("=")) "$cur ${result.formattedValue}" else "$cur = ${result.formattedValue}"
        return lines.joinToString("\n")
    }

    /** Safe recursive-descent arithmetic parser (no eval, bounded depth). */
    private class ExprParser(private val s: String) {
        private var pos = 0
        private var depth = 0

        fun parse(): Double? {
            val v = parseExpr() ?: return null
            skipWs()
            return if (pos == s.length) v else null
        }

        private fun skipWs() { while (pos < s.length && s[pos].isWhitespace()) pos++ }

        private fun parseExpr(): Double? {
            var left = parseTerm() ?: return null
            while (true) {
                skipWs()
                if (pos >= s.length) break
                val op = s[pos]
                if (op != '+' && op != '-') break
                pos++
                val right = parseTerm() ?: return null
                left = if (op == '+') left + right else left - right
            }
            return left
        }

        private fun parseTerm(): Double? {
            var left = parsePower() ?: return null
            while (true) {
                skipWs()
                if (pos >= s.length) break
                val op = s[pos]
                if (op != '*' && op != '/' && op != '×' && op != '÷') break
                pos++
                val right = parsePower() ?: return null
                left = when (op) {
                    '*', '×' -> left * right
                    else -> if (abs(right) < 1e-15) return null else left / right
                }
            }
            return left
        }

        private fun parsePower(): Double? {
            val base = parseUnary() ?: return null
            skipWs()
            if (pos < s.length && s[pos] == '^') {
                pos++
                val exp = parseUnary() ?: return null
                if (abs(exp) > 100) return null
                return base.pow(exp)
            }
            return base
        }

        private fun parseUnary(): Double? {
            skipWs()
            if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) {
                val neg = s[pos] == '-'
                pos++
                val inner = parseUnary() ?: return null
                return if (neg) -inner else inner
            }
            return parseAtom()
        }

        private fun parseAtom(): Double? {
            skipWs()
            if (pos >= s.length) return null
            if (s[pos] == '(') {
                if (++depth > 32) return null
                pos++
                val v = parseExpr() ?: return null
                skipWs()
                if (pos >= s.length || s[pos] != ')') return null
                pos++
                depth--
                return v
            }
            val start = pos
            var sawDot = false
            while (pos < s.length && (s[pos].isDigit() || (s[pos] == '.' && !sawDot))) {
                if (s[pos] == '.') sawDot = true
                pos++
            }
            if (pos == start) return null
            var v = s.substring(start, pos).toDoubleOrNull() ?: return null
            skipWs()
            if (pos < s.length && s[pos] == '%') {
                pos++
                v /= 100.0
            }
            return v
        }
    }

    // =========================================================================
    // 3. Copy Formatted (Rich HTML + Plain Text)
    // =========================================================================

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun isSafeUrl(url: String): Boolean {
        val u = url.trim().lowercase()
        return u.startsWith("http://") || u.startsWith("https://") || u.startsWith("mailto:")
    }

    private fun inlineMarkdownToHtml(raw: String): String {
        val escaped = escapeHtml(raw)
        var out = escaped
        // Inline code first (protect content inside backticks with placeholders).
        val codeSpans = mutableListOf<String>()
        out = Regex("""`([^`]+)`""").replace(out) { m ->
            codeSpans += "<code>${m.groupValues[1]}</code>"
            "\u0000CODE${codeSpans.lastIndex}\u0000"
        }
        // Links [label](url) — allow only safe http/https/mailto schemes.
        out = Regex("""\[([^\]]+)]\(([^)]+)\)""").replace(out) { m ->
            val label = m.groupValues[1]
            val url = m.groupValues[2].replace("&amp;", "&")
            if (isSafeUrl(url)) """<a href="${escapeHtml(url)}">$label</a>""" else label
        }
        out = Regex("""\*\*(.+?)\*\*""").replace(out, "<strong>$1</strong>")
        out = Regex("""~~(.+?)~~""").replace(out, "<s>$1</s>")
        out = Regex("""(?<!\*)\*([^*]+)\*(?!\*)""").replace(out, "<em>$1</em>")
        codeSpans.forEachIndexed { i, html -> out = out.replace("\u0000CODE$i\u0000", html) }
        return out
    }

    /** Renders a note as clean semantic HTML suitable for pasting into Gmail, Google Docs, Word or Slack. */
    fun noteToRichHtml(
        title: String,
        body: String,
        noteType: String = NoteType.TEXT,
        checklist: List<ChecklistItemEntity> = emptyList(),
    ): String {
        val parts = mutableListOf<String>()
        if (title.trim().isNotEmpty()) parts += "<h1>${escapeHtml(title.trim())}</h1>"

        if (body.isNotBlank()) {
            val lines = body.split('\n')
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                val trim = line.trim()
                when {
                    trim.isEmpty() -> i++
                    trim.startsWith("```") -> {
                        val code = mutableListOf<String>()
                        i++
                        while (i < lines.size && !lines[i].trim().startsWith("```")) {
                            code += escapeHtml(lines[i])
                            i++
                        }
                        if (i < lines.size) i++
                        parts += "<pre><code>${code.joinToString("\n")}</code></pre>"
                    }
                    Regex("""^(#{1,6})\s+(.+)$""").matches(trim) -> {
                        val m = Regex("""^(#{1,6})\s+(.+)$""").matchEntire(trim)!!
                        val level = m.groupValues[1].length.coerceIn(1, 6)
                        parts += "<h$level>${inlineMarkdownToHtml(m.groupValues[2])}</h$level>"
                        i++
                    }
                    Regex("""^[-*_]{3,}$""").matches(trim) -> {
                        parts += "<hr>"
                        i++
                    }
                    trim.startsWith("> ") || trim == ">" -> {
                        val q = mutableListOf<String>()
                        while (i < lines.size && (lines[i].trim().startsWith("> ") || lines[i].trim() == ">")) {
                            q += inlineMarkdownToHtml(lines[i].trim().removePrefix(">").trimStart())
                            i++
                        }
                        parts += "<blockquote>${q.joinToString("<br>")}</blockquote>"
                    }
                    trim.startsWith("|") && i + 1 < lines.size && Regex("""^\|[\s:|\-]+\|$""").matches(lines[i + 1].trim()) -> {
                        fun cells(row: String) = row.trim().removePrefix("|").removeSuffix("|").split('|').map { inlineMarkdownToHtml(it.trim()) }
                        val header = cells(lines[i])
                        i += 2
                        val rows = mutableListOf<List<String>>()
                        while (i < lines.size && lines[i].trim().startsWith("|")) {
                            rows += cells(lines[i])
                            i++
                        }
                        val ths = header.joinToString("") { "<th>$it</th>" }
                        val trs = rows.joinToString("") { r -> "<tr>${r.joinToString("") { "<td>$it</td>" }}</tr>" }
                        parts += "<table><thead><tr>$ths</tr></thead><tbody>$trs</tbody></table>"
                    }
                    Regex("""^\s*[-*+]\s+\[([ xX])]\s+(.+)$""").matches(line) -> {
                        val lis = mutableListOf<String>()
                        while (i < lines.size && Regex("""^\s*[-*+]\s+\[([ xX])]\s+(.+)$""").matches(lines[i])) {
                            val m = Regex("""^\s*[-*+]\s+\[([ xX])]\s+(.+)$""").matchEntire(lines[i])!!
                            val checked = m.groupValues[1].equals("x", true)
                            val content = inlineMarkdownToHtml(m.groupValues[2])
                            lis += if (checked) "<li>☑ <s>$content</s></li>" else "<li>☐ $content</li>"
                            i++
                        }
                        parts += "<ul>${lis.joinToString("")}</ul>"
                    }
                    Regex("""^\s*[-*+]\s+(.+)$""").matches(line) -> {
                        val lis = mutableListOf<String>()
                        while (i < lines.size && Regex("""^\s*[-*+]\s+(.+)$""").matches(lines[i])) {
                            val m = Regex("""^\s*[-*+]\s+(.+)$""").matchEntire(lines[i])!!
                            lis += "<li>${inlineMarkdownToHtml(m.groupValues[1])}</li>"
                            i++
                        }
                        parts += "<ul>${lis.joinToString("")}</ul>"
                    }
                    Regex("""^\s*\d+\.\s+(.+)$""").matches(line) -> {
                        val lis = mutableListOf<String>()
                        while (i < lines.size && Regex("""^\s*\d+\.\s+(.+)$""").matches(lines[i])) {
                            val m = Regex("""^\s*\d+\.\s+(.+)$""").matchEntire(lines[i])!!
                            lis += "<li>${inlineMarkdownToHtml(m.groupValues[1])}</li>"
                            i++
                        }
                        parts += "<ol>${lis.joinToString("")}</ol>"
                    }
                    else -> {
                        val para = mutableListOf<String>()
                        while (i < lines.size && lines[i].trim().isNotEmpty() &&
                            !lines[i].trim().startsWith("#") &&
                            !lines[i].trim().startsWith("```") &&
                            !lines[i].trim().startsWith(">") &&
                            !Regex("""^\s*[-*+]\s+""").containsMatchIn(lines[i]) &&
                            !Regex("""^\s*\d+\.\s+""").containsMatchIn(lines[i])
                        ) {
                            para += inlineMarkdownToHtml(lines[i])
                            i++
                        }
                        parts += "<p>${para.joinToString("<br>")}</p>"
                    }
                }
            }
        }

        if (checklist.isNotEmpty() || noteType == NoteType.CHECKLIST) {
            val sorted = checklist.sortedBy { it.sortOrder }.filter { it.text.isNotBlank() }
            if (sorted.isNotEmpty()) {
                val lis = sorted.joinToString("") { item ->
                    val content = inlineMarkdownToHtml(item.text)
                    val pad = if (item.indentLevel > 0) " style=\"margin-left:${item.indentLevel * 20}px\"" else ""
                    if (item.isChecked) "<li$pad>☑ <s>$content</s></li>" else "<li$pad>☐ $content</li>"
                }
                parts += "<ul>$lis</ul>"
            }
        }
        return parts.joinToString("\n")
    }

    /** Plain-text companion for clipboard copy alongside [noteToRichHtml]. */
    fun noteToPlainText(title: String, body: String, checklist: List<ChecklistItemEntity> = emptyList()): String {
        val parts = mutableListOf<String>()
        if (title.trim().isNotEmpty()) parts += title.trim()
        if (body.trim().isNotEmpty()) parts += body.trim()
        val sorted = checklist.sortedBy { it.sortOrder }.filter { it.text.isNotBlank() }
        if (sorted.isNotEmpty()) {
            parts += sorted.joinToString("\n") { "${"  ".repeat(it.indentLevel)}${if (it.isChecked) "☑" else "☐"} ${it.text}" }
        }
        return parts.joinToString("\n\n")
    }

    // =========================================================================
    // 4. Focus / Pomodoro Timer
    // =========================================================================

    val FOCUS_PRESETS = listOf(5, 15, 25, 45)

    fun formatCountdown(totalSeconds: Int): String {
        val s = totalSeconds.coerceAtLeast(0)
        val hours = s / 3600
        val mins = (s % 3600) / 60
        val secs = s % 60
        return if (hours > 0) String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        else String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    fun formatFocusLogEntry(minutes: Int, nowMillis: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(nowMillis))
        val m = minutes.coerceAtLeast(1)
        return "- Focus session: $m min · $stamp"
    }

    fun appendFocusLog(body: String, minutes: Int, nowMillis: Long = System.currentTimeMillis()): String {
        val entry = formatFocusLogEntry(minutes, nowMillis)
        val trimmed = body.trimEnd()
        if (trimmed.isEmpty()) return "## Focus log\n$entry"
        if (Regex("""(?m)^## Focus log\s*$""").containsMatchIn(trimmed)) return "$trimmed\n$entry"
        return "$trimmed\n\n## Focus log\n$entry"
    }

    // =========================================================================
    // 5. One-Tap Text Cleanup Utilities
    // =========================================================================

    enum class ListStyle { BULLETS, NUMBERED, TASKS, PLAIN }
    enum class TextCase { SENTENCE, TITLE }

    private val LIST_PREFIX = Regex("""^(\s*)(?:[-*+]\s+(?:\[[ xX]]\s+)?|\d+[.)]\s+|[☐☑✓✔]\s+)""")

    /** Sorts non-empty lines case-insensitively (A–Z or Z–A). */
    fun sortLines(text: String, descending: Boolean = false): String {
        val lines = text.split('\n').map { it.trimEnd() }.filter { it.isNotBlank() }
        if (lines.size <= 1) return text
        val comparator = compareBy<String> { it.trim().lowercase() }.thenBy { it.trim() }
        val sorted = if (descending) lines.sortedWith(comparator.reversed()) else lines.sortedWith(comparator)
        return sorted.joinToString("\n")
    }

    /** Removes duplicate non-blank lines (case-insensitive trimmed match), keeping first occurrence. */
    fun deduplicateLines(text: String): String {
        val seen = HashSet<String>()
        val out = mutableListOf<String>()
        for (raw in text.split('\n')) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                if (out.isNotEmpty() && out.last().isNotEmpty()) out += ""
            } else if (seen.add(trimmed.lowercase())) {
                out += raw.trimEnd()
            }
        }
        while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.lastIndex)
        return out.joinToString("\n")
    }

    /** Trims trailing whitespace and collapses runs of 2+ blank lines into a single blank line. */
    fun cleanBlankLines(text: String): String {
        val out = mutableListOf<String>()
        var blankRun = 0
        for (raw in text.split('\n')) {
            val line = raw.trimEnd()
            if (line.isBlank()) {
                blankRun++
                if (out.isNotEmpty() && blankRun == 1) out += ""
            } else {
                blankRun = 0
                out += line
            }
        }
        while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.lastIndex)
        return out.joinToString("\n")
    }

    /** Converts non-blank lines between bullets, numbered lists, Markdown tasks, and plain text. */
    fun convertListStyle(text: String, style: ListStyle): String {
        var num = 1
        return text.split('\n').joinToString("\n") { raw ->
            if (raw.isBlank()) {
                num = 1
                ""
            } else {
                val indent = raw.takeWhile { it == ' ' || it == '\t' }
                val stripped = LIST_PREFIX.replaceFirst(raw, "").trim()
                when (style) {
                    ListStyle.BULLETS -> "$indent- $stripped"
                    ListStyle.NUMBERED -> "$indent${num++}. $stripped"
                    ListStyle.TASKS -> "$indent- [ ] $stripped"
                    ListStyle.PLAIN -> "$indent$stripped"
                }
            }
        }
    }

    /** Applies sentence case or title case to [text]. */
    fun changeCase(text: String, style: TextCase): String {
        if (text.isBlank()) return text
        return when (style) {
            TextCase.TITLE -> Regex("""\b[\p{L}\p{N}]+""").replace(text.lowercase()) { m ->
                m.value.replaceFirstChar { it.titlecase(Locale.US) }
            }
            TextCase.SENTENCE -> {
                val lower = text.lowercase()
                val sb = StringBuilder(lower.length)
                var capNext = true
                for (ch in lower) {
                    if (capNext && ch.isLetter()) {
                        sb.append(ch.titlecaseChar())
                        capNext = false
                    } else {
                        sb.append(ch)
                        if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') capNext = true
                    }
                }
                sb.toString()
            }
        }
    }
}
