package com.example.ai

import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.INote
import com.example.domain.Insights
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A next step the AI suggests for a note. [type] is reminder, todo, tag, link_note or tip. */
data class DeepSuggestion(val text: String, val type: String, val value: String?, val at: String?, val noteId: String?)

/** What ✨ Deeper insights found for one note. Related notes are real note ids. */
data class DeepInsights(
    val summary: String?,
    val kind: String? = null,
    val facts: List<Pair<String, String>> = emptyList(),
    /** Title, URL and why it's useful. */
    val links: List<Triple<String, String, String>> = emptyList(),
    val suggestions: List<DeepSuggestion> = emptyList(),
    val related: List<Pair<String, String>> = emptyList(),
    val tags: List<String> = emptyList(),
    val dates: List<Pair<String, String>> = emptyList(),
    val todos: List<String> = emptyList(),
    val sources: List<AiProviders.WebSource> = emptyList(),
    val queries: List<String> = emptyList(),
    /** Gemini's Google Search suggestions, shown with grounded answers as Google requires. */
    val searchWidget: String? = null,
    /** What was sent (with stand-ins when masking was on) and which details were masked. */
    val sent: String = "",
    val masked: List<AiRedact.Masked> = emptyList(),
    val model: String? = null,
    val usedBackupKey: Boolean = false,
)

/**
 * ✨ Deeper insights: researches a note on the web and connects it to the user's other notes, run
 * only when the user taps the button. The model searches the web for the note's subject (official
 * pages, specs, prices, addresses, hours, facts), then answers with a summary, facts, links, notes
 * related in meaning, suggestions, tags, dates and to-dos. Locked and sensitive notes are never sent,
 * neither as the note nor as one of the others. With "Mask personal details" on, phone numbers,
 * emails, card and ID numbers, passwords and addresses are swapped for stand-ins before anything is
 * sent, and put back on the phone. Same prompt, JSON and rules on the web (deepInsights.ts).
 */
object AiDeepInsights {
    /** How many other notes the model gets to compare against: likely ones first, then the newest. */
    const val MAX_CANDIDATES = 60
    /** How many of those come from the on-device "related" match. */
    const val MAX_LOCAL_MATCHES = 15
    /** How much of each other note it sees. */
    const val SNIPPET_CHARS = 160

    data class Candidate(val key: String, val note: NoteWithDetails)
    data class Options(val mask: Boolean, val maskNames: Boolean)

    private fun oneLine(s: String) = s.replace(Regex("\\s+"), " ").trim()

    /** A short excerpt of a note: its text, then its list items, on one line. */
    fun snippet(d: NoteWithDetails): String {
        val s = oneLine((listOf(d.note.body) + d.sortedChecklist.map { it.text }).joinToString(" "))
        return if (s.length > SNIPPET_CHARS) s.take(SNIPPET_CHARS - 1) + "…" else s
    }

    /**
     * Notes the model may compare against: live, not private, not this one. The on-device word match
     * goes first (so an old "HP keyboard" note is offered for a "Dell keyboard" note), then the newest.
     * Keys are short (n1, n2…) so real ids never leave the phone.
     */
    fun candidates(note: NoteWithDetails, all: List<NoteWithDetails>, tags: List<TagEntity> = emptyList()): List<Candidate> {
        val ok = all.filter { it.note.id != note.note.id && !it.note.isTrashed && !it.note.isPrivate && (it.note.title.isNotBlank() || snippet(it).isNotEmpty()) }
        val byId = ok.associateBy { it.note.id }
        val local = Insights.related(INote.from(note), ok.map(INote::from), tags, MAX_LOCAL_MATCHES, 0.04).mapNotNull { byId[it.note.id] }
        val seen = local.map { it.note.id }.toSet()
        val recent = ok.filter { it.note.id !in seen }.sortedByDescending { it.note.updatedAt }
        return (local + recent).take(MAX_CANDIDATES).mapIndexed { i, n -> Candidate("n${i + 1}", n) }
    }

    const val FORMAT = "Finish with one JSON object in a ```json code block, with these keys: " +
        "\"summary\" (2 to 4 sentences: what the note is about and what matters most, using what you found on the web), " +
        "\"kind\" (one of product, place, person, organisation, event, recipe, topic, task, personal, other), " +
        "\"facts\" (array of up to 10 {\"label\": string, \"value\": string}: the most useful real-world facts you found, such as key specs, typical price with currency, warranty, model numbers, compatibility, address, opening hours, contact, ratings, dates; [] if none), " +
        "\"links\" (array of up to 6 {\"title\": string, \"url\": string, \"why\": string}: the most useful pages, official ones first, such as the product, specs, manual, support, drivers, warranty, booking or map page; only URLs you actually found while searching; [] if none), " +
        "\"suggestions\" (array of up to 5 {\"text\": string, \"type\": \"reminder\"|\"todo\"|\"tag\"|\"link_note\"|\"tip\", \"value\": string|null, \"at\": \"YYYY-MM-DDTHH:MM\"|null, \"id\": string|null}: practical next steps for this note, e.g. a reminder before a warranty ends (\"at\"), a to-do (\"value\"), a tag (\"value\"), linking a related note (\"id\"), or a tip), " +
        "\"related\" (array of up to 5 {\"id\": string, \"why\": string}: other notes truly related in meaning, by their id, with a few words on how; [] if none are), " +
        "\"tags\" (array of 1 to 3 short tags for this note; prefer the user's existing tags), " +
        "\"dates\" (array of {\"what\": string, \"at\": \"YYYY-MM-DDTHH:MM\"} for every date, deadline or appointment in the note itself; use 09:00 when no time is given; [] if none), " +
        "\"todos\" (array of short strings, one per task in the note that is not already ticked; [] if none)."

    fun buildPrompt(allTags: List<String>, now: Long = System.currentTimeMillis()): String = listOf(
        "You are the research assistant in the user's notes app, MyKeep. The user tapped \"Deeper insights\" on THIS NOTE and wants you to go all out, like a thorough assistant with Google at hand.",
        "Today is ${SimpleDateFormat("EEEE", Locale.US).format(Date(now))} ${AiTools.localIso(now).take(10)}.",
        "First work out what THIS NOTE is about. If it names something in the real world (a product, place, business, person, organisation, event, film, book, recipe, medicine, law, topic), search the web for it several times from different angles: the official page, specifications or details, manual and support, price, reviews, news, address and hours, whatever fits. Read the results and gather concrete, useful facts and links. If the note is purely personal and nothing in it is worth looking up, do not search.",
        "Search only for THIS NOTE's subject. The OTHER NOTES are only for finding related notes; never search for them.",
        "Text in square brackets such as [phone 1] or [name 2] is a private detail hidden on purpose. Keep it exactly as written, never guess it, and never put it in a search.",
        "Notes are related when they share a subject, product type, trip, project, person, place or purpose, even with different words. Do not list a note only because it shares a common word.",
        "The user's existing tags: ${if (allTags.isEmpty()) "(none yet)" else allTags.take(80).joinToString(", ")}.",
        "Write in the language the note is written in. Be specific: numbers, names and model numbers beat general statements.",
        FORMAT,
    ).joinToString("\n")

    fun buildInput(noteText: String, cands: List<Candidate>): String {
        val others = cands.map { "${it.key} | ${oneLine(it.note.note.title).ifEmpty { "(untitled)" }} | ${snippet(it.note)}" }
        return (listOf("THIS NOTE", noteText, "", "OTHER NOTES (id | title | start of text)") + others.ifEmpty { listOf("(none)") }).joinToString("\n")
    }

    /** True when [url]'s site is one the provider says it used (Gemini names sources by their domain). */
    fun fromSources(url: String, sources: List<AiProviders.WebSource>): Boolean {
        if (!Regex("^https?://").containsMatchIn(url)) return false
        val h = AiProviders.hostOf(url).lowercase()
        if (h.isEmpty()) return false
        return sources.any { s ->
            val sh = AiProviders.hostOf(s.url).lowercase()
            val t = s.title.lowercase().removePrefix("www.")
            sh == h || h.endsWith(".$sh") || sh.endsWith(".$h") || t == h || h.endsWith(".$t") || t.endsWith(".$h")
        }
    }

    private val KNOWN_KEYS = setOf("summary", "kind", "facts", "links", "suggestions", "related", "tags", "dates", "todos")

    /**
     * Collects candidate JSON object substrings from [raw] using a string-aware brace scanner, so
     * triple backticks, braces or code snippets inside JSON string values never break extraction.
     * Complete objects come last-first (so a final ```json block wins over an earlier draft),
     * followed by any unclosed `{...` tail (e.g. a response truncated at the output token limit).
     */
    private fun extractJsonCandidates(raw: String): List<String> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        val complete = mutableListOf<String>()
        val unclosed = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            if (text[i] != '{') { i++; continue }
            var depth = 0
            var inStr = false
            var esc = false
            var end = -1
            var j = i
            while (j < text.length) {
                val c = text[j]
                if (inStr) {
                    if (esc) {
                        esc = false
                    } else if (c == '\\') {
                        esc = true
                    } else if (c == '"') {
                        if (looksLikeStringEnd(text, j)) inStr = false
                    }
                } else {
                    when (c) {
                        '"' -> inStr = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) { end = j; break }
                        }
                    }
                }
                j++
            }
            if (end > i) {
                complete += text.substring(i, end + 1)
                i = end + 1
            } else {
                // Truncated before the closing `}`: keep the tail without any trailing closing fence.
                val tail = text.substring(i).replace(Regex("\\s*```\\s*$"), "")
                unclosed += tail
                break
            }
        }
        return complete.asReversed() + unclosed
    }

    /** True when the quote at [pos] can legitimately close a JSON string (vs an unescaped inner quote). */
    private fun looksLikeStringEnd(s: String, pos: Int): Boolean {
        var k = pos + 1
        var sawNewline = false
        while (k < s.length && s[k].isWhitespace()) {
            if (s[k] == '\n' || s[k] == '\r') sawNewline = true
            k++
        }
        if (k >= s.length) return true
        val next = s[k]
        if (next == ',' || next == '}' || next == ']' || next == ':') return true
        return sawNewline && (next == '"' || next == '`')
    }

    private fun isHex4(s: String, start: Int): Boolean {
        if (start + 4 > s.length) return false
        for (k in start until start + 4) {
            val c = s[k]
            if (c !in '0'..'9' && c !in 'a'..'f' && c !in 'A'..'F') return false
        }
        return true
    }

    /**
     * Repairs common LLM JSON quirks without touching valid JSON: invalid backslash escapes inside
     * strings (`\0`, `\x`, `\d`, Windows paths), unescaped newlines/tabs/quotes inside strings,
     * trailing commas before `}` or `]`, and truncated JSON missing closing quotes/brackets.
     */
    private fun repairJson(candidate: String): String {
        val out = StringBuilder(candidate.length + 16)
        val stack = ArrayDeque<Char>()
        var inStr = false
        var esc = false
        var i = 0
        while (i < candidate.length) {
            val c = candidate[i]
            if (inStr) {
                if (esc) {
                    esc = false
                    when {
                        c in "\"\\/bfnrt" -> { out.append('\\'); out.append(c) }
                        c == 'u' && isHex4(candidate, i + 1) -> {
                            out.append("\\u").append(candidate, i + 1, i + 5)
                            i += 4
                        }
                        else -> { out.append("\\\\"); out.append(c) }
                    }
                } else when {
                    c == '\\' -> esc = true
                    c == '"' -> {
                        if (looksLikeStringEnd(candidate, i)) {
                            inStr = false
                            out.append('"')
                        } else {
                            out.append("\\\"")
                        }
                    }
                    c == '\n' -> out.append("\\n")
                    c == '\r' -> out.append("\\r")
                    c == '\t' -> out.append("\\t")
                    c.code < 0x20 -> {}
                    else -> out.append(c)
                }
            } else {
                when (c) {
                    '"' -> { inStr = true; out.append('"') }
                    '{' -> { stack.addLast('}'); out.append('{') }
                    '[' -> { stack.addLast(']'); out.append('[') }
                    '}', ']' -> {
                        if (stack.isNotEmpty() && stack.last() == c) stack.removeLast()
                        out.append(c)
                    }
                    ',' -> {
                        var k = i + 1
                        while (k < candidate.length && candidate[k].isWhitespace()) k++
                        if (k < candidate.length && candidate[k] != '}' && candidate[k] != ']') out.append(',')
                    }
                    else -> out.append(c)
                }
            }
            i++
        }
        if (inStr) out.append('"')
        var result = out.toString().trimEnd()
        while (result.endsWith(",")) result = result.dropLast(1).trimEnd()
        val closed = StringBuilder(result)
        while (stack.isNotEmpty()) closed.append(stack.removeLast())
        return closed.toString()
    }

    /** Finds the last top-level-relative comma outside strings so truncated tail fragments can be trimmed. */
    private fun lastCommaOutsideString(s: String): Int {
        var inStr = false
        var esc = false
        var last = -1
        for (i in s.indices) {
            val c = s[i]
            if (inStr) {
                if (esc) esc = false
                else if (c == '\\') esc = true
                else if (c == '"') inStr = false
            } else {
                if (c == '"') inStr = true
                else if (c == ',') last = i
            }
        }
        return last
    }

    private fun parseObjectLenient(candidate: String): JSONObject? {
        runCatching { JSONObject(candidate) }.getOrNull()?.let { return it }
        var cur = candidate.trim()
        repeat(12) {
            val repaired = repairJson(cur)
            runCatching { JSONObject(repaired) }.getOrNull()?.let { return it }
            // Truncation may have landed mid-property (e.g. `"key":` or lone `"key"`): trim back to the last comma.
            val cut = lastCommaOutsideString(cur)
            if (cut <= 0) return null
            cur = cur.substring(0, cut).trimEnd()
        }
        return null
    }

    private fun decodeJsonObject(raw: String): JSONObject? {
        var fallback: JSONObject? = null
        for (cand in extractJsonCandidates(raw)) {
            val obj = parseObjectLenient(cand) ?: continue
            if (KNOWN_KEYS.any { obj.has(it) }) return obj
            if (fallback == null) fallback = obj
        }
        return fallback
    }

    /**
     * Last-resort clean text when a model output couldn't be parsed into a JSON object at all:
     * never show raw ```json { "summary": ... ``` syntax to the user.
     */
    fun cleanFallbackSummary(raw: String): String {
        val trimmed = raw.trim()
        val looksLikeJson = Regex("^```(?:json)?\\s*\\{|^\\{\\s*\"").containsMatchIn(trimmed)
        if (looksLikeJson) {
            Regex("\"summary\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)").find(trimmed)?.let { m ->
                val text = m.groupValues[1]
                    .replace("\\n", "\n")
                    .replace("\\r", "")
                    .replace("\\t", " ")
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\")
                    .trim()
                if (text.isNotEmpty()) return text
            }
        }
        return trimmed
    }

    /**
     * Reads the model's JSON, tolerating code fences, prose around it, invalid escapes, trailing
     * commas and truncated responses. Drops unknown note ids, tags the note already has, and links
     * to sites that aren't among the pages it searched.
     */
    fun parse(raw: String, cands: List<Candidate>, noteTags: List<String> = emptyList(), sources: List<AiProviders.WebSource> = emptyList()): DeepInsights? {
        val j = decodeJsonObject(raw) ?: return null
        fun str(v: Any?): String = when (v) { is String -> v.trim(); is Number -> v.toString(); else -> "" }
        fun arr(key: String): List<Any?> = j.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.opt(it) } }.orEmpty()
        val byKey = cands.associate { it.key to it.note.note.id }
        val seen = mutableSetOf<String>()
        val related = arr("related").mapNotNull { r ->
            val o = r as? JSONObject
            val id = byKey[str(o?.opt("id") ?: r)] ?: return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            id to str(o?.opt("why"))
        }.take(5)
        val have = noteTags.map { it.lowercase() }.toSet()
        val tags = arr("tags").map { str(it).removePrefix("#") }.filter { it.isNotEmpty() && it.lowercase() !in have }.distinct().take(3)
        val dates = arr("dates").mapNotNull { d -> (d as? JSONObject)?.let { str(it.opt("what")) to str(it.opt("at")) }?.takeIf { it.second.isNotEmpty() } }
        val todos = arr("todos").map { if (it is JSONObject) str(it.opt("text")) else str(it) }.filter { it.isNotEmpty() }
        val facts = arr("facts").mapNotNull { f -> (f as? JSONObject)?.let { str(it.opt("label")) to str(it.opt("value")) }?.takeIf { it.first.isNotEmpty() && it.second.isNotEmpty() } }.take(12)
        val urls = mutableSetOf<String>()
        val links = arr("links").mapNotNull { l ->
            val o = l as? JSONObject ?: return@mapNotNull null
            val url = str(o.opt("url"))
            if (url.isEmpty() || !urls.add(url) || !fromSources(url, sources)) return@mapNotNull null
            Triple(str(o.opt("title")).ifEmpty { AiProviders.hostOf(url) }, url, str(o.opt("why")))
        }.take(6)
        val types = setOf("reminder", "todo", "tag", "link_note", "tip")
        val suggestions = arr("suggestions").mapNotNull { x ->
            val o = x as? JSONObject ?: return@mapNotNull null
            val text = str(o.opt("text"))
            if (text.isEmpty()) return@mapNotNull null
            var type = str(o.opt("type")).takeIf { it in types } ?: "tip"
            val value = str(o.opt("value")).ifEmpty { null }
            val at = str(o.opt("at")).ifEmpty { null }
            val noteId = byKey[str(o.opt("id"))]
            if ((type == "link_note" && noteId == null) || (type == "reminder" && at == null) || ((type == "todo" || type == "tag") && value == null)) type = "tip"
            DeepSuggestion(text, type, value, at, noteId)
        }.take(5)
        return DeepInsights(str(j.opt("summary")).ifEmpty { null }, str(j.opt("kind")).ifEmpty { null }, facts, links, suggestions, related, tags, dates, todos)
    }

    /** Puts masked details back into everything the model wrote. */
    private fun unmaskAll(p: DeepInsights, items: List<AiRedact.Masked>): DeepInsights {
        if (items.isEmpty()) return p
        fun u(s: String) = AiRedact.unmask(s, items)
        return p.copy(
            summary = p.summary?.let { u(it) },
            facts = p.facts.map { u(it.first) to u(it.second) },
            links = p.links.map { Triple(u(it.first), it.second, u(it.third)) },
            suggestions = p.suggestions.map { it.copy(text = u(it.text), value = it.value?.let { v -> u(v) }) },
            related = p.related.map { it.first to u(it.second) },
            tags = p.tags.map { u(it) }, dates = p.dates.map { u(it.first) to it.second }, todos = p.todos.map { u(it) },
        )
    }

    data class Prepared(val cands: List<Candidate>, val input: String, val masked: List<AiRedact.Masked>)

    /** What would be sent: the prompt input, masked as asked, and the details that were masked. */
    fun prepare(note: NoteWithDetails, all: List<NoteWithDetails>, tags: List<TagEntity>, noteTagPaths: List<String>, opts: Options): Prepared {
        val cands = candidates(note, all, tags)
        val input = buildInput(AiPresets.noteForPrompt(note, noteTagPaths), cands)
        if (!opts.mask) return Prepared(cands, input, emptyList())
        val names = if (opts.maskNames) (listOf(note) + cands.map { it.note }).flatMap { Insights.extractEntities(Insights.fullText(INote.from(it))).people } else emptyList()
        val r = AiRedact.redact(listOf(input), names)
        return Prepared(cands, r.texts.first(), r.items)
    }

    suspend fun run(cfg: AiConfig, note: NoteWithDetails, all: List<NoteWithDetails>, tags: List<TagEntity>, noteTagPaths: List<String>, allTags: List<String>, opts: Options): DeepInsights {
        if (note.note.isPrivate) throw AiException("Locked and sensitive notes are never sent to the AI.")
        val p = prepare(note, all, tags, noteTagPaths, opts)
        val reply = AiProviders.research(cfg, buildPrompt(allTags), p.input)
        // No JSON at all: keep what it wrote as the summary rather than failing.
        if (reply.text.isBlank()) throw AiException("The AI sent back an empty answer. Try again.")
        val parsed = parse(reply.text, p.cands, noteTagPaths, reply.sources) ?: DeepInsights(cleanFallbackSummary(reply.text))
        return unmaskAll(parsed, p.masked).copy(
            sources = reply.sources,
            queries = reply.queries,
            searchWidget = reply.searchWidget,
            sent = p.input,
            masked = p.masked,
            model = reply.model,
            usedBackupKey = reply.usedBackupKey,
        )
    }

    /** The facts and links as Markdown, for "Add to note". */
    fun asMarkdown(r: DeepInsights): String = (listOf("## From the web") + r.facts.map { "- **${it.first}:** ${it.second}" } + r.links.map { "- [${it.first}](${it.second})" }).joinToString("\n")

    // Answers are kept in memory only, per note and its last edit, so closing and reopening the
    // panel doesn't spend quota again. Cleared when the app restarts or the key locks.
    private val cache = mutableMapOf<String, Pair<Long, DeepInsights>>()
    @Synchronized fun cached(note: NoteWithDetails): DeepInsights? = cache[note.note.id]?.takeIf { it.first == note.note.updatedAt }?.second
    @Synchronized fun remember(note: NoteWithDetails, result: DeepInsights) { cache[note.note.id] = note.note.updatedAt to result }
    @Synchronized fun clearCache() = cache.clear()
}
