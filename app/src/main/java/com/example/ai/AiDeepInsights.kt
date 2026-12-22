package com.example.ai

import android.content.Context
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.INote
import com.example.domain.Insights
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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
    /** 2–3 short follow-up questions the user can tap next to dig deeper or act on these insights. */
    val followUps: List<String> = emptyList(),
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

/** One turn in a note's conversational Deeper Insights thread. */
data class DeepTurn(
    val id: String,
    /** Null for the initial one-tap Deeper insights report; non-null for user questions. */
    val question: String?,
    val webSearch: Boolean,
    val result: DeepInsights,
    val createdAt: Long = System.currentTimeMillis(),
    /** Keys of items from this turn already added to the note (persisted locally). */
    val addedKeys: List<String> = emptyList(),
)

/** Locally persisted Deeper Insights conversation for one note. */
data class DeepThread(
    val noteId: String,
    val updatedAt: Long,
    val turns: List<DeepTurn>,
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
    data class Options(val mask: Boolean, val maskNames: Boolean, val webSearch: Boolean = true)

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
        "\"todos\" (array of short strings, one per task in the note that is not already ticked; [] if none), " +
        "\"follow_ups\" (array of 2 to 3 short, specific follow-up questions the user might ask next to dig deeper, compare options, or add more detail to this note; [] if none)."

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

    private val KNOWN_KEYS = setOf("summary", "kind", "facts", "links", "suggestions", "related", "tags", "dates", "todos", "follow_ups")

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
        val followUps = arr("follow_ups").map { str(it) }.filter { it.isNotEmpty() }.distinct().take(3)
        return DeepInsights(str(j.opt("summary")).ifEmpty { null }, str(j.opt("kind")).ifEmpty { null }, facts, links, suggestions, related, tags, dates, todos, followUps)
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
            followUps = p.followUps.map { u(it) },
        )
    }

    data class Prepared(val cands: List<Candidate>, val input: String, val masked: List<AiRedact.Masked>)

    fun buildFollowUpPrompt(allTags: List<String>, webSearch: Boolean, now: Long = System.currentTimeMillis()): String = listOf(
        "You are the ongoing research & note assistant inside MyKeep. The user is continuing a Deeper Insights conversation on THIS NOTE and just asked a specific follow-up question.",
        "Today is ${SimpleDateFormat("EEEE", Locale.US).format(Date(now))} ${AiTools.localIso(now).take(10)}.",
        "THIS NOTE shows the latest live content of the note — including anything the user already added from previous replies. Do not repeat facts, links, tags or to-dos that are already in THIS NOTE or previous replies unless the user explicitly asks to revise them.",
        if (webSearch) {
            "If the user's question needs real-world facts, comparisons, prices, specs, steps, rules or official pages, search the web thoroughly and include concrete numbers and verified links you found."
        } else {
            "Web search is turned OFF for this message. Answer directly from THIS NOTE, the conversation so far, and your own knowledge; leave \"links\" empty ([]) since no web search was run."
        },
        "Text in square brackets such as [phone 1] or [name 2] is a private detail hidden on purpose. Keep it exactly as written, never guess it, and never put it in a search.",
        "The user's existing tags: ${if (allTags.isEmpty()) "(none yet)" else allTags.take(80).joinToString(", ")}.",
        "Answer the user's question directly and clearly in \"summary\" (short paragraphs or concise points are fine), and put any fresh actionable items into \"facts\", \"links\", \"suggestions\", \"related\", \"tags\", \"dates\", \"todos\", and 2 to 3 helpful next questions in \"follow_ups\". Write in the language the user asked in.",
        FORMAT,
    ).joinToString("\n")

    private fun summarizePriorTurns(turns: List<DeepTurn>): List<String> {
        if (turns.isEmpty()) return emptyList()
        val lines = mutableListOf("PREVIOUS INSIGHTS & CONVERSATION")
        turns.takeLast(8).forEachIndexed { idx, t ->
            val head = if (t.question != null) "User asked: ${oneLine(t.question)}" else "Initial Deeper insights"
            lines += "Turn ${idx + 1} ($head):"
            t.result.summary?.takeIf { it.isNotBlank() }?.let { lines += "Answer: ${it.take(500)}" }
            if (t.result.facts.isNotEmpty()) {
                lines += "Facts given: " + t.result.facts.joinToString("; ") { "${it.first}: ${it.second}" }.take(400)
            }
            if (t.result.suggestions.isNotEmpty()) {
                lines += "Suggestions given: " + t.result.suggestions.joinToString("; ") { it.text }.take(300)
            }
            if (t.result.todos.isNotEmpty()) {
                lines += "To-dos given: " + t.result.todos.joinToString("; ").take(240)
            }
        }
        return lines
    }

    fun buildFollowUpInput(noteText: String, cands: List<Candidate>, priorTurns: List<DeepTurn>, question: String): String {
        val others = cands.map { "${it.key} | ${oneLine(it.note.note.title).ifEmpty { "(untitled)" }} | ${snippet(it.note)}" }
        return buildList {
            add("THIS NOTE (current live version)")
            add(noteText)
            add("")
            val prior = summarizePriorTurns(priorTurns)
            if (prior.isNotEmpty()) {
                addAll(prior)
                add("")
            }
            add("USER'S NEW QUESTION")
            add(question.trim())
            add("")
            add("OTHER NOTES (id | title | start of text)")
            addAll(others.ifEmpty { listOf("(none)") })
        }.joinToString("\n")
    }

    fun prepareFollowUp(
        note: NoteWithDetails,
        all: List<NoteWithDetails>,
        tags: List<TagEntity>,
        noteTagPaths: List<String>,
        priorTurns: List<DeepTurn>,
        question: String,
        opts: Options,
    ): Prepared {
        val cands = candidates(note, all, tags)
        val input = buildFollowUpInput(AiPresets.noteForPrompt(note, noteTagPaths), cands, priorTurns, question)
        if (!opts.mask) return Prepared(cands, input, emptyList())
        val names = if (opts.maskNames) (listOf(note) + cands.map { it.note }).flatMap { Insights.extractEntities(Insights.fullText(INote.from(it))).people } else emptyList()
        val r = AiRedact.redact(listOf(input), names)
        return Prepared(cands, r.texts.first(), r.items)
    }

    /** Runs a conversational follow-up (or direct first question) on a note, with optional live web search. */
    suspend fun askFollowUp(
        cfg: AiConfig,
        note: NoteWithDetails,
        all: List<NoteWithDetails>,
        tags: List<TagEntity>,
        noteTagPaths: List<String>,
        allTags: List<String>,
        priorTurns: List<DeepTurn>,
        question: String,
        opts: Options,
    ): DeepInsights {
        if (note.note.isPrivate) throw AiException("Locked and sensitive notes are never sent to the AI.")
        val trimmed = question.trim()
        if (trimmed.isEmpty()) throw AiException("Type a question first.")
        val p = prepareFollowUp(note, all, tags, noteTagPaths, priorTurns, trimmed, opts)
        val prompt = buildFollowUpPrompt(allTags, opts.webSearch)
        val reply = if (opts.webSearch) {
            AiProviders.research(cfg, prompt, p.input)
        } else {
            val r = AiProviders.callModel(cfg, prompt, listOf(AiMessage.User(p.input)), emptyList(), json = false)
            AiProviders.ResearchReply(
                text = r.text,
                sources = emptyList(),
                queries = emptyList(),
                searchWidget = null,
                model = r.model ?: cfg.model,
                usedBackupKey = r.usedBackupKey,
            )
        }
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
    fun asMarkdown(r: DeepInsights, heading: String = "## From the web"): String =
        (listOf(heading) + r.facts.map { "- **${it.first}:** ${it.second}" } + r.links.map { "- [${it.first}](${it.second})" }).joinToString("\n")

    /** Formats a follow-up answer cleanly as Markdown for one-tap "Add answer to note". */
    fun answerAsMarkdown(question: String?, summary: String): String {
        val clean = summary.trim()
        if (clean.isEmpty()) return ""
        return if (!question.isNullOrBlank()) "### ${question.trim()}\n$clean" else clean
    }

    // ---------------- Local Per-Note Thread Persistence (device-only JSON, zero DB schema changes) ----------------
    private const val THREADS_FILE = "deep_insights_threads.json"
    private const val MAX_STORED_THREADS = 40
    private const val MAX_TURNS_PER_THREAD = 24
    private var threadsMem: MutableMap<String, DeepThread>? = null

    private fun threadsFile(context: Context) = File(context.filesDir, THREADS_FILE)

    private fun readAllThreadsLocked(context: Context): MutableMap<String, DeepThread> {
        threadsMem?.let { return it }
        val map = LinkedHashMap<String, DeepThread>()
        runCatching {
            val f = threadsFile(context)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val t = decodeThread(arr.optJSONObject(i) ?: continue) ?: continue
                    if (t.turns.isNotEmpty()) map[t.noteId] = t
                }
            }
        }
        threadsMem = map
        return map
    }

    private fun flushThreadsLocked(context: Context, map: MutableMap<String, DeepThread>) {
        val ordered = map.values
            .filter { it.turns.isNotEmpty() }
            .sortedByDescending { it.updatedAt }
            .take(MAX_STORED_THREADS)
        val pruned = LinkedHashMap<String, DeepThread>()
        ordered.forEach { pruned[it.noteId] = it }
        threadsMem = pruned
        runCatching {
            val arr = JSONArray()
            ordered.forEach { arr.put(encodeThread(it)) }
            val target = threadsFile(context)
            val tmp = File(context.filesDir, "$THREADS_FILE.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(arr.toString())
                tmp.delete()
            }
        }
    }

    @Synchronized
    fun loadThread(context: Context, noteId: String): DeepThread? =
        readAllThreadsLocked(context)[noteId]

    @Synchronized
    fun saveThread(context: Context, thread: DeepThread) {
        val map = readAllThreadsLocked(context)
        val trimmed = thread.copy(
            updatedAt = if (thread.updatedAt > 0L) thread.updatedAt else System.currentTimeMillis(),
            turns = thread.turns.takeLast(MAX_TURNS_PER_THREAD),
        )
        if (trimmed.turns.isEmpty()) map.remove(thread.noteId) else map[thread.noteId] = trimmed
        flushThreadsLocked(context, map)
    }

    @Synchronized
    fun markTurnAdded(context: Context, noteId: String, turnId: String, key: String): DeepThread? {
        val map = readAllThreadsLocked(context)
        val existing = map[noteId] ?: return null
        val updated = existing.copy(
            updatedAt = System.currentTimeMillis(),
            turns = existing.turns.map { t ->
                if (t.id == turnId && key !in t.addedKeys) t.copy(addedKeys = t.addedKeys + key) else t
            },
        )
        map[noteId] = updated
        flushThreadsLocked(context, map)
        return updated
    }

    @Synchronized
    fun clearThread(context: Context, noteId: String) {
        val map = readAllThreadsLocked(context)
        if (map.remove(noteId) != null) flushThreadsLocked(context, map)
    }

    @Synchronized
    fun clearAllThreads(context: Context) {
        threadsMem = LinkedHashMap()
        runCatching { threadsFile(context).delete() }
    }

    private fun encodeThread(t: DeepThread): JSONObject = JSONObject()
        .put("noteId", t.noteId)
        .put("updatedAt", t.updatedAt)
        .put("turns", JSONArray().apply { t.turns.forEach { put(encodeTurn(it)) } })

    private fun encodeTurn(t: DeepTurn): JSONObject = JSONObject()
        .put("id", t.id)
        .put("question", t.question ?: JSONObject.NULL)
        .put("webSearch", t.webSearch)
        .put("createdAt", t.createdAt)
        .put("addedKeys", JSONArray(t.addedKeys))
        .put("result", encodeInsights(t.result))

    private fun encodeInsights(r: DeepInsights): JSONObject = JSONObject()
        .put("summary", r.summary ?: JSONObject.NULL)
        .put("kind", r.kind ?: JSONObject.NULL)
        .put("facts", JSONArray().apply { r.facts.forEach { put(JSONObject().put("l", it.first).put("v", it.second)) } })
        .put("links", JSONArray().apply { r.links.forEach { put(JSONObject().put("t", it.first).put("u", it.second).put("w", it.third)) } })
        .put("suggestions", JSONArray().apply {
            r.suggestions.forEach { s ->
                put(JSONObject().put("text", s.text).put("type", s.type).put("value", s.value ?: JSONObject.NULL).put("at", s.at ?: JSONObject.NULL).put("noteId", s.noteId ?: JSONObject.NULL))
            }
        })
        .put("related", JSONArray().apply { r.related.forEach { put(JSONObject().put("id", it.first).put("w", it.second)) } })
        .put("tags", JSONArray(r.tags))
        .put("dates", JSONArray().apply { r.dates.forEach { put(JSONObject().put("w", it.first).put("at", it.second)) } })
        .put("todos", JSONArray(r.todos))
        .put("followUps", JSONArray(r.followUps))
        .put("sources", JSONArray().apply { r.sources.forEach { put(JSONObject().put("t", it.title).put("u", it.url)) } })
        .put("queries", JSONArray(r.queries))
        .put("searchWidget", r.searchWidget ?: JSONObject.NULL)
        .put("sent", r.sent)
        .put("model", r.model ?: JSONObject.NULL)
        .put("usedBackupKey", r.usedBackupKey)

    private fun decodeThread(o: JSONObject): DeepThread? {
        val noteId = o.optString("noteId").ifEmpty { return null }
        val turnsArr = o.optJSONArray("turns") ?: return null
        val turns = (0 until turnsArr.length()).mapNotNull { decodeTurn(turnsArr.optJSONObject(it) ?: return@mapNotNull null) }
        return DeepThread(noteId = noteId, updatedAt = o.optLong("updatedAt", 0L), turns = turns)
    }

    private fun decodeTurn(o: JSONObject): DeepTurn? {
        val id = o.optString("id").ifEmpty { return null }
        val resObj = o.optJSONObject("result") ?: return null
        val addedArr = o.optJSONArray("addedKeys")
        val added = if (addedArr != null) (0 until addedArr.length()).map { addedArr.optString(it) }.filter { it.isNotEmpty() } else emptyList()
        return DeepTurn(
            id = id,
            question = if (o.isNull("question")) null else o.optString("question").ifEmpty { null },
            webSearch = o.optBoolean("webSearch", true),
            result = decodeInsights(resObj),
            createdAt = o.optLong("createdAt", 0L),
            addedKeys = added,
        )
    }

    private fun decodeInsights(o: JSONObject): DeepInsights {
        fun optStr(k: String) = if (o.isNull(k)) null else o.optString(k).ifEmpty { null }
        fun strList(k: String): List<String> {
            val a = o.optJSONArray(k) ?: return emptyList()
            return (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
        }
        val facts = o.optJSONArray("facts")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { x -> x.optString("l") to x.optString("v") } } }.orEmpty()
        val links = o.optJSONArray("links")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { x -> Triple(x.optString("t"), x.optString("u"), x.optString("w")) } } }.orEmpty()
        val suggestions = o.optJSONArray("suggestions")?.let { a ->
            (0 until a.length()).mapNotNull {
                a.optJSONObject(it)?.let { x ->
                    DeepSuggestion(
                        text = x.optString("text"),
                        type = x.optString("type", "tip"),
                        value = if (x.isNull("value")) null else x.optString("value").ifEmpty { null },
                        at = if (x.isNull("at")) null else x.optString("at").ifEmpty { null },
                        noteId = if (x.isNull("noteId")) null else x.optString("noteId").ifEmpty { null },
                    )
                }
            }
        }.orEmpty()
        val related = o.optJSONArray("related")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { x -> x.optString("id") to x.optString("w") } } }.orEmpty()
        val dates = o.optJSONArray("dates")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { x -> x.optString("w") to x.optString("at") } } }.orEmpty()
        val sources = o.optJSONArray("sources")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { x -> AiProviders.WebSource(x.optString("t"), x.optString("u")) } } }.orEmpty()
        return DeepInsights(
            summary = optStr("summary"),
            kind = optStr("kind"),
            facts = facts,
            links = links,
            suggestions = suggestions,
            related = related,
            tags = strList("tags"),
            dates = dates,
            todos = strList("todos"),
            followUps = strList("followUps"),
            sources = sources,
            queries = strList("queries"),
            searchWidget = optStr("searchWidget"),
            sent = o.optString("sent"),
            masked = emptyList(),
            model = optStr("model"),
            usedBackupKey = o.optBoolean("usedBackupKey", false),
        )
    }

    // Legacy single-result memory cache kept for backward compatibility with existing tests.
    private val cache = mutableMapOf<String, Pair<Long, DeepInsights>>()
    @Synchronized fun cached(note: NoteWithDetails): DeepInsights? = cache[note.note.id]?.takeIf { it.first == note.note.updatedAt }?.second
    @Synchronized fun remember(note: NoteWithDetails, result: DeepInsights) { cache[note.note.id] = note.note.updatedAt to result }
    @Synchronized fun clearCache() = cache.clear()
}
