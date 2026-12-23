package com.example.ai

import android.content.Context
import com.example.capture.ImageSearchEngine
import com.example.capture.WebImageResult
import com.example.capture.WebImageSearch
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.INote
import com.example.domain.Insights
import com.example.domain.NoteLinks
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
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
    /** Optional web image queries proposed by the AI when "Include web images" is enabled. */
    val imageQueries: List<String> = emptyList(),
    /** Optional candidate web images fetched via WebImageSearch when "Include web images" is enabled. */
    val suggestedImages: List<WebImageResult> = emptyList(),
    /** True when the model produced actionable items but all were filtered as already suggested or already in the note. */
    val allFilteredAsSeen: Boolean = false,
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
 * Per-note history of items Deeper Insights has already suggested on this device.
 * Persists across Refresh & Clear so re-running Deeper Insights always brings fresh ideas,
 * and can be reset explicitly via "Reset history" (or wiped automatically on Vault lock / permanent delete).
 */
data class DeepSeenHistory(
    val noteId: String = "",
    val updatedAt: Long = 0L,
    val facts: List<String> = emptyList(),
    val links: List<String> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val related: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val dates: List<String> = emptyList(),
    val todos: List<String> = emptyList(),
    val followUps: List<String> = emptyList(),
    val imageUrls: List<String> = emptyList(),
    val imageQueries: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = facts.isEmpty() && links.isEmpty() && suggestions.isEmpty() && related.isEmpty() &&
            tags.isEmpty() && dates.isEmpty() && todos.isEmpty() && followUps.isEmpty() &&
            imageUrls.isEmpty() && imageQueries.isEmpty()

    companion object {
        val EMPTY = DeepSeenHistory()
    }
}

fun interface DeepImageFetcher {
    suspend fun search(query: String, engine: ImageSearchEngine, apiKey: String): List<WebImageResult>
}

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
    data class Options(
        val mask: Boolean,
        val maskNames: Boolean,
        val webSearch: Boolean = true,
        val includeImages: Boolean = false,
    )

    private const val PREFS_NAME = "mykeep_deep_insights_prefs"
    private const val KEY_INCLUDE_IMAGES = "include_web_images"

    fun getIncludeImages(context: Context): Boolean =
        runCatching { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_INCLUDE_IMAGES, false) }.getOrDefault(false)

    fun setIncludeImages(context: Context, enabled: Boolean) {
        runCatching { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_INCLUDE_IMAGES, enabled).apply() }
    }

    val defaultImageFetcher = DeepImageFetcher { query, engine, apiKey ->
        WebImageSearch.search(query, engine, page = 1, googleApiKey = apiKey).results
    }

    private const val IMAGE_QUERIES_FORMAT =
        " Also include \"image_queries\" (array of 1 to 2 short, concrete web image search phrases for useful reference photos, diagrams or product images for this note — only when visuals genuinely help; [] for purely personal notes or if none)."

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

    fun buildPrompt(allTags: List<String>, now: Long = System.currentTimeMillis(), includeImages: Boolean = false): String = listOf(
        "You are the research assistant in the user's notes app, MyKeep. The user tapped \"Deeper insights\" on THIS NOTE and wants you to go all out, like a thorough assistant with Google at hand.",
        "Today is ${SimpleDateFormat("EEEE", Locale.US).format(Date(now))} ${AiTools.localIso(now).take(10)}.",
        "First work out what THIS NOTE is about. If it names something in the real world (a product, place, business, person, organisation, event, film, book, recipe, medicine, law, topic), search the web for it several times from different angles: the official page, specifications or details, manual and support, price, reviews, news, address and hours, whatever fits. Read the results and gather concrete, useful facts and links. If the note is purely personal and nothing in it is worth looking up, do not search.",
        "Search only for THIS NOTE's subject. The OTHER NOTES are only for finding related notes; never search for them.",
        "Text in square brackets such as [phone 1] or [name 2] is a private detail hidden on purpose. Keep it exactly as written, never guess it, and never put it in a search.",
        "Notes are related when they share a subject, product type, trip, project, person, place or purpose, even with different words. Do not list a note only because it shares a common word.",
        "The user's existing tags: ${if (allTags.isEmpty()) "(none yet)" else allTags.take(80).joinToString(", ")}.",
        "Write in the language the note is written in. Be specific: numbers, names and model numbers beat general statements.",
        "If a PREVIOUSLY SUGGESTED section is included below, NEVER repeat any fact, link, suggestion, tag, date, to-do, follow-up or image query listed there — only surface genuinely new, distinct information and next steps.",
        FORMAT + if (includeImages) IMAGE_QUERIES_FORMAT else "",
    ).joinToString("\n")

    fun buildExclusionSection(seen: DeepSeenHistory): List<String> {
        if (seen.isEmpty) return emptyList()
        val lines = mutableListOf("PREVIOUSLY SUGGESTED FOR THIS NOTE — DO NOT REPEAT (suggest only brand-new items):")
        if (seen.facts.isNotEmpty()) lines += "Facts already suggested: " + seen.facts.takeLast(14).joinToString("; ").take(500)
        if (seen.links.isNotEmpty()) lines += "Links already suggested: " + seen.links.takeLast(10).joinToString("; ").take(360)
        if (seen.suggestions.isNotEmpty()) lines += "Suggestions already given: " + seen.suggestions.takeLast(10).joinToString("; ").take(420)
        if (seen.tags.isNotEmpty()) lines += "Tags already suggested: " + seen.tags.takeLast(12).joinToString(", ").take(200)
        if (seen.todos.isNotEmpty()) lines += "To-dos already suggested: " + seen.todos.takeLast(10).joinToString("; ").take(320)
        if (seen.dates.isNotEmpty()) lines += "Dates already suggested: " + seen.dates.takeLast(6).joinToString("; ").take(240)
        if (seen.followUps.isNotEmpty()) lines += "Follow-ups already suggested: " + seen.followUps.takeLast(8).joinToString("; ").take(320)
        if (seen.imageQueries.isNotEmpty()) lines += "Image searches already suggested: " + seen.imageQueries.takeLast(6).joinToString("; ").take(220)
        return lines
    }

    fun buildInput(noteText: String, cands: List<Candidate>, seen: DeepSeenHistory = DeepSeenHistory.EMPTY): String {
        val others = cands.map { "${it.key} | ${oneLine(it.note.note.title).ifEmpty { "(untitled)" }} | ${snippet(it.note)}" }
        val excl = buildExclusionSection(seen)
        return buildList {
            add("THIS NOTE")
            add(noteText)
            add("")
            if (excl.isNotEmpty()) {
                addAll(excl)
                add("")
            }
            add("OTHER NOTES (id | title | start of text)")
            addAll(others.ifEmpty { listOf("(none)") })
        }.joinToString("\n")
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

    private val KNOWN_KEYS = setOf("summary", "kind", "facts", "links", "suggestions", "related", "tags", "dates", "todos", "follow_ups", "image_queries")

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
        val imageQueries = arr("image_queries").map { str(it) }.filter { it.isNotEmpty() }.distinct().take(2)
        return DeepInsights(
            summary = str(j.opt("summary")).ifEmpty { null },
            kind = str(j.opt("kind")).ifEmpty { null },
            facts = facts,
            links = links,
            suggestions = suggestions,
            related = related,
            tags = tags,
            dates = dates,
            todos = todos,
            followUps = followUps,
            imageQueries = imageQueries,
        )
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
            imageQueries = p.imageQueries.map { u(it) },
        )
    }

    // ---------------- Normalization, Deduplication & Optional Web Images ----------------
    private val STRIP_EDGE_PUNCT = Regex("""^[\p{Punct}\s•–—]+|[\p{Punct}\s•–—]+$""")
    private val BODY_URL_RE = Regex("""https?://[^\s<>()\[\]"']+""", RegexOption.IGNORE_CASE)
    private val TRACKING_PARAMS = setOf("utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "fbclid", "gclid", "ref")

    fun normalizeSeenKey(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim().replace(STRIP_EDGE_PUNCT, "").lowercase()

    fun normalizeUrlKey(raw: String): String {
        val trimmed = raw.trim().trimEnd('/', '.', ',', ')', ']')
        if (trimmed.isEmpty()) return ""
        return runCatching {
            val u = URI(trimmed)
            val host = (u.host ?: "").lowercase().removePrefix("www.")
            val path = (u.path ?: "").trimEnd('/')
            val query = u.rawQuery?.split('&')
                ?.filter { part ->
                    val k = part.substringBefore('=').lowercase()
                    k.isNotEmpty() && k !in TRACKING_PARAMS && !k.startsWith("utm_")
                }
                ?.sorted()
                ?.joinToString("&")
                .orEmpty()
            if (host.isEmpty()) trimmed.lowercase()
            else buildString {
                append(host)
                append(path)
                if (query.isNotEmpty()) append('?').append(query)
            }
        }.getOrElse { trimmed.lowercase() }
    }

    /**
     * Client-side deduplication pass: drops anything already suggested by Deeper Insights in [seen]
     * OR already present in the live [note] (existing tags, URLs in body, checklist items, `[[links]]`).
     */
    fun deduplicateResult(
        result: DeepInsights,
        note: NoteWithDetails,
        noteTagPaths: List<String>,
        allNotes: List<NoteWithDetails>,
        seen: DeepSeenHistory,
    ): DeepInsights {
        val seenFacts = seen.facts.mapTo(HashSet()) { normalizeSeenKey(it) }
        val seenLinks = seen.links.mapTo(HashSet()) { normalizeUrlKey(it) }
        val seenSuggestions = seen.suggestions.mapTo(HashSet()) { normalizeSeenKey(it) }
        val seenRelated = seen.related.toHashSet()
        val seenTags = seen.tags.mapTo(HashSet()) { normalizeSeenKey(it) }
        val seenDates = seen.dates.mapTo(HashSet()) { it.lowercase() }
        val seenTodos = seen.todos.mapTo(HashSet()) { normalizeSeenKey(it) }
        val seenFollowUps = seen.followUps.mapTo(HashSet()) { normalizeSeenKey(it) }
        val seenImgUrls = seen.imageUrls.mapTo(HashSet()) { normalizeUrlKey(it) }
        val seenImgQueries = seen.imageQueries.mapTo(HashSet()) { normalizeSeenKey(it) }

        val existingTags = buildSet {
            noteTagPaths.forEach { p ->
                add(normalizeSeenKey(p))
                add(normalizeSeenKey(p.substringAfterLast('/')))
            }
            note.tags.forEach { add(normalizeSeenKey(it.name)) }
        }
        val bodyLower = note.note.body.lowercase()
        val existingUrls = buildSet {
            BODY_URL_RE.findAll(note.note.body).forEach { add(normalizeUrlKey(it.value)) }
            note.checklistItems.forEach { item -> BODY_URL_RE.findAll(item.text).forEach { add(normalizeUrlKey(it.value)) } }
            note.attachments.forEach { att ->
                BODY_URL_RE.findAll(att.caption).forEach { add(normalizeUrlKey(it.value)) }
            }
        }
        val existingTodos = buildSet {
            note.checklistItems.forEach { add(normalizeSeenKey(it.text)) }
            Regex("""^\s*[-*+]\s+\[[ xX]\]\s*(.+)$""", RegexOption.MULTILINE).findAll(note.note.body).forEach {
                add(normalizeSeenKey(it.groupValues[1]))
            }
        }
        val existingLinkedKeys = NoteLinks.linkedTitleKeys(note.note.body, note.checklistItems.map { it.text })
        val titleById = allNotes.associate { it.note.id to NoteLinks.normalize(it.note.title) }

        val hadRawActionable = result.facts.isNotEmpty() || result.links.isNotEmpty() || result.suggestions.isNotEmpty() ||
            result.related.isNotEmpty() || result.tags.isNotEmpty() || result.dates.isNotEmpty() ||
            result.todos.isNotEmpty() || result.suggestedImages.isNotEmpty()

        val facts = result.facts.filter { (label, value) ->
            val pairKey = normalizeSeenKey("$label: $value")
            val valKey = normalizeSeenKey(value)
            val alreadyInBody = label.length >= 3 && value.length >= 4 &&
                bodyLower.contains(label.lowercase()) && bodyLower.contains(value.lowercase())
            pairKey !in seenFacts && (valKey.length < 10 || valKey !in seenFacts) && !alreadyInBody
        }
        val links = result.links.filter { (_, url, _) ->
            val key = normalizeUrlKey(url)
            key.isNotEmpty() && key !in seenLinks && key !in existingUrls
        }
        val suggestions = result.suggestions.filter { s ->
            val textKey = normalizeSeenKey(s.text)
            if (textKey in seenSuggestions) return@filter false
            when (s.type) {
                "tag" -> s.value?.let { v -> normalizeSeenKey(v).let { it !in seenTags && it !in existingTags } } ?: true
                "todo" -> s.value?.let { v -> normalizeSeenKey(v).let { it !in seenTodos && it !in existingTodos } } ?: true
                "link_note" -> s.noteId?.let { id -> id !in seenRelated && titleById[id].orEmpty() !in existingLinkedKeys } ?: true
                "reminder" -> s.at?.let { at -> "${textKey}|${at.take(16).lowercase()}" !in seenDates } ?: true
                else -> true
            }
        }
        val related = result.related.filter { (id, _) ->
            id !in seenRelated && titleById[id].orEmpty() !in existingLinkedKeys
        }
        val tags = result.tags.filter { t ->
            val k = normalizeSeenKey(t)
            k.isNotEmpty() && k !in seenTags && k !in existingTags
        }
        val dates = result.dates.filter { (what, at) ->
            "${normalizeSeenKey(what)}|${at.take(16).lowercase()}" !in seenDates
        }
        val todos = result.todos.filter { t ->
            val k = normalizeSeenKey(t)
            k.isNotEmpty() && k !in seenTodos && k !in existingTodos
        }
        val followUps = result.followUps.filter { q ->
            val k = normalizeSeenKey(q)
            k.isNotEmpty() && k !in seenFollowUps
        }
        val imageQueries = result.imageQueries.filter { q ->
            val k = normalizeSeenKey(q)
            k.isNotEmpty() && k !in seenImgQueries
        }
        val suggestedImages = result.suggestedImages.filter { img ->
            val u = normalizeUrlKey(img.imageUrl)
            val th = normalizeUrlKey(img.thumbnailUrl)
            u.isNotEmpty() && u !in seenImgUrls && th !in seenImgUrls && u !in existingUrls
        }

        val hasAfterActionable = facts.isNotEmpty() || links.isNotEmpty() || suggestions.isNotEmpty() ||
            related.isNotEmpty() || tags.isNotEmpty() || dates.isNotEmpty() ||
            todos.isNotEmpty() || suggestedImages.isNotEmpty()

        return result.copy(
            facts = facts,
            links = links,
            suggestions = suggestions,
            related = related,
            tags = tags,
            dates = dates,
            todos = todos,
            followUps = followUps,
            imageQueries = imageQueries,
            suggestedImages = suggestedImages,
            allFilteredAsSeen = hadRawActionable && !hasAfterActionable,
        )
    }

    /** Fetches up to 6 unique web images for [imageQueries] when "Include web images" is enabled. */
    suspend fun fetchSuggestedImages(
        imageQueries: List<String>,
        kind: String?,
        fallbackSubject: String,
        seenImageUrls: Set<String>,
        googleApiKey: String = "",
        fetcher: DeepImageFetcher = defaultImageFetcher,
    ): List<WebImageResult> {
        val queries = imageQueries.map { it.trim() }.filter { it.isNotEmpty() }.take(2).ifEmpty {
            val k = kind?.lowercase().orEmpty()
            val fb = fallbackSubject.trim()
            if (fb.isNotEmpty() && k !in setOf("personal", "task")) listOf(fb) else emptyList()
        }
        if (queries.isEmpty()) return emptyList()
        val engine = if (googleApiKey.isNotBlank()) ImageSearchEngine.GOOGLE else ImageSearchEngine.FREE
        val out = mutableListOf<WebImageResult>()
        val used = seenImageUrls.mapTo(HashSet()) { normalizeUrlKey(it) }
        for (q in queries) {
            val found = runCatching { fetcher.search(q, engine, googleApiKey) }.getOrDefault(emptyList())
            for (img in found) {
                val u = normalizeUrlKey(img.imageUrl)
                val th = normalizeUrlKey(img.thumbnailUrl)
                if (u.isEmpty() || u in used || (th.isNotEmpty() && th in used)) continue
                used += u
                if (th.isNotEmpty()) used += th
                out += img
                if (out.size >= 6) return out
            }
        }
        return out
    }

    data class Prepared(val cands: List<Candidate>, val input: String, val masked: List<AiRedact.Masked>)

    fun buildFollowUpPrompt(allTags: List<String>, webSearch: Boolean, now: Long = System.currentTimeMillis(), includeImages: Boolean = false): String = listOf(
        "You are the ongoing research & note assistant inside MyKeep. The user is continuing a Deeper Insights conversation on THIS NOTE and just asked a specific follow-up question.",
        "Today is ${SimpleDateFormat("EEEE", Locale.US).format(Date(now))} ${AiTools.localIso(now).take(10)}.",
        "THIS NOTE shows the latest live content of the note — including anything the user already added from previous replies. Do not repeat facts, links, tags or to-dos that are already in THIS NOTE, previous replies, or the PREVIOUSLY SUGGESTED list unless the user explicitly asks to revise them.",
        if (webSearch) {
            "If the user's question needs real-world facts, comparisons, prices, specs, steps, rules or official pages, search the web thoroughly and include concrete numbers and verified links you found."
        } else {
            "Web search is turned OFF for this message. Answer directly from THIS NOTE, the conversation so far, and your own knowledge; leave \"links\" empty ([]) since no web search was run."
        },
        "Text in square brackets such as [phone 1] or [name 2] is a private detail hidden on purpose. Keep it exactly as written, never guess it, and never put it in a search.",
        "The user's existing tags: ${if (allTags.isEmpty()) "(none yet)" else allTags.take(80).joinToString(", ")}.",
        "Answer the user's question directly and clearly in \"summary\" (short paragraphs or concise points are fine), and put any fresh actionable items into \"facts\", \"links\", \"suggestions\", \"related\", \"tags\", \"dates\", \"todos\", and 2 to 3 helpful next questions in \"follow_ups\". Write in the language the user asked in.",
        FORMAT + if (includeImages) IMAGE_QUERIES_FORMAT else "",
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

    fun buildFollowUpInput(
        noteText: String,
        cands: List<Candidate>,
        priorTurns: List<DeepTurn>,
        question: String,
        seen: DeepSeenHistory = DeepSeenHistory.EMPTY,
    ): String {
        val others = cands.map { "${it.key} | ${oneLine(it.note.note.title).ifEmpty { "(untitled)" }} | ${snippet(it.note)}" }
        val excl = buildExclusionSection(seen)
        return buildList {
            add("THIS NOTE (current live version)")
            add(noteText)
            add("")
            val prior = summarizePriorTurns(priorTurns)
            if (prior.isNotEmpty()) {
                addAll(prior)
                add("")
            }
            if (excl.isNotEmpty()) {
                addAll(excl)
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
        seen: DeepSeenHistory = DeepSeenHistory.EMPTY,
    ): Prepared {
        val cands = candidates(note, all, tags)
        val input = buildFollowUpInput(AiPresets.noteForPrompt(note, noteTagPaths), cands, priorTurns, question, seen)
        if (!opts.mask) return Prepared(cands, input, emptyList())
        val names = if (opts.maskNames) (listOf(note) + cands.map { it.note }).flatMap { Insights.extractEntities(Insights.fullText(INote.from(it))).people } else emptyList()
        val r = AiRedact.redact(listOf(input), names)
        return Prepared(cands, r.texts.first(), r.items)
    }

    /** Runs a conversational follow-up (or direct first question) on a note, with optional live web search & images. */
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
        seen: DeepSeenHistory = DeepSeenHistory.EMPTY,
        googleImageApiKey: String = "",
        imageFetcher: DeepImageFetcher = defaultImageFetcher,
    ): DeepInsights {
        if (note.note.isPrivate) throw AiException("Locked and sensitive notes are never sent to the AI.")
        val trimmed = question.trim()
        if (trimmed.isEmpty()) throw AiException("Type a question first.")
        val p = prepareFollowUp(note, all, tags, noteTagPaths, priorTurns, trimmed, opts, seen)
        val prompt = buildFollowUpPrompt(allTags, opts.webSearch, includeImages = opts.includeImages)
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
        val unmasked = unmaskAll(parsed, p.masked)
        val images = if (opts.includeImages) {
            fetchSuggestedImages(
                imageQueries = unmasked.imageQueries,
                kind = unmasked.kind,
                fallbackSubject = reply.queries.firstOrNull().orEmpty(),
                seenImageUrls = seen.imageUrls.toSet(),
                googleApiKey = googleImageApiKey,
                fetcher = imageFetcher,
            )
        } else emptyList()
        val withMeta = unmasked.copy(
            suggestedImages = images,
            sources = reply.sources,
            queries = reply.queries,
            searchWidget = reply.searchWidget,
            sent = p.input,
            masked = p.masked,
            model = reply.model,
            usedBackupKey = reply.usedBackupKey,
        )
        return deduplicateResult(withMeta, note, noteTagPaths, all, seen)
    }

    /** What would be sent: the prompt input, masked as asked, and the details that were masked. */
    fun prepare(
        note: NoteWithDetails,
        all: List<NoteWithDetails>,
        tags: List<TagEntity>,
        noteTagPaths: List<String>,
        opts: Options,
        seen: DeepSeenHistory = DeepSeenHistory.EMPTY,
    ): Prepared {
        val cands = candidates(note, all, tags)
        val input = buildInput(AiPresets.noteForPrompt(note, noteTagPaths), cands, seen)
        if (!opts.mask) return Prepared(cands, input, emptyList())
        val names = if (opts.maskNames) (listOf(note) + cands.map { it.note }).flatMap { Insights.extractEntities(Insights.fullText(INote.from(it))).people } else emptyList()
        val r = AiRedact.redact(listOf(input), names)
        return Prepared(cands, r.texts.first(), r.items)
    }

    suspend fun run(
        cfg: AiConfig,
        note: NoteWithDetails,
        all: List<NoteWithDetails>,
        tags: List<TagEntity>,
        noteTagPaths: List<String>,
        allTags: List<String>,
        opts: Options,
        seen: DeepSeenHistory = DeepSeenHistory.EMPTY,
        googleImageApiKey: String = "",
        imageFetcher: DeepImageFetcher = defaultImageFetcher,
    ): DeepInsights {
        if (note.note.isPrivate) throw AiException("Locked and sensitive notes are never sent to the AI.")
        val p = prepare(note, all, tags, noteTagPaths, opts, seen)
        val reply = AiProviders.research(cfg, buildPrompt(allTags, includeImages = opts.includeImages), p.input)
        // No JSON at all: keep what it wrote as the summary rather than failing.
        if (reply.text.isBlank()) throw AiException("The AI sent back an empty answer. Try again.")
        val parsed = parse(reply.text, p.cands, noteTagPaths, reply.sources) ?: DeepInsights(cleanFallbackSummary(reply.text))
        val unmasked = unmaskAll(parsed, p.masked)
        val images = if (opts.includeImages) {
            fetchSuggestedImages(
                imageQueries = unmasked.imageQueries,
                kind = unmasked.kind,
                fallbackSubject = reply.queries.firstOrNull().orEmpty().ifEmpty { note.note.title.trim() },
                seenImageUrls = seen.imageUrls.toSet(),
                googleApiKey = googleImageApiKey,
                fetcher = imageFetcher,
            )
        } else emptyList()
        val withMeta = unmasked.copy(
            suggestedImages = images,
            sources = reply.sources,
            queries = reply.queries,
            searchWidget = reply.searchWidget,
            sent = p.input,
            masked = p.masked,
            model = reply.model,
            usedBackupKey = reply.usedBackupKey,
        )
        return deduplicateResult(withMeta, note, noteTagPaths, all, seen)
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
        clearAllSeenHistory(context)
    }

    // ---------------- Local Per-Note Seen Suggestions History (survives Refresh & Clear) ----------------
    private const val SEEN_FILE = "deep_insights_seen.json"
    private const val MAX_SEEN_NOTES = 100
    private const val MAX_SEEN_ENTRIES = 80
    private var seenMem: MutableMap<String, DeepSeenHistory>? = null

    private fun seenFile(context: Context) = File(context.filesDir, SEEN_FILE)

    private fun readAllSeenLocked(context: Context): MutableMap<String, DeepSeenHistory> {
        seenMem?.let { return it }
        val map = LinkedHashMap<String, DeepSeenHistory>()
        runCatching {
            val f = seenFile(context)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val h = decodeSeen(arr.optJSONObject(i) ?: continue) ?: continue
                    if (!h.isEmpty) map[h.noteId] = h
                }
            }
        }
        seenMem = map
        return map
    }

    private fun flushSeenLocked(context: Context, map: MutableMap<String, DeepSeenHistory>) {
        val ordered = map.values
            .filter { !it.isEmpty }
            .sortedByDescending { it.updatedAt }
            .take(MAX_SEEN_NOTES)
        val pruned = LinkedHashMap<String, DeepSeenHistory>()
        ordered.forEach { pruned[it.noteId] = it }
        seenMem = pruned
        runCatching {
            val arr = JSONArray()
            ordered.forEach { arr.put(encodeSeen(it)) }
            val target = seenFile(context)
            val tmp = File(context.filesDir, "$SEEN_FILE.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(arr.toString())
                tmp.delete()
            }
        }
    }

    private fun mergeSeenList(existing: List<String>, additions: List<String>): List<String> {
        val out = LinkedHashSet<String>(existing)
        additions.filter { it.isNotEmpty() }.forEach { out += it }
        return out.toList().takeLast(MAX_SEEN_ENTRIES)
    }

    /** Pure merge helper: appends newly surfaced items from [result] into [current]. */
    fun appendSeen(current: DeepSeenHistory, noteId: String, result: DeepInsights, now: Long = System.currentTimeMillis()): DeepSeenHistory {
        val newFacts = result.facts.map { "${it.first}: ${it.second}" }
        val newLinks = result.links.map { normalizeUrlKey(it.second) }
        val newSugs = result.suggestions.map { it.text }
        val newRel = result.related.map { it.first }
        val newTags = result.tags
        val newDates = result.dates.map { "${normalizeSeenKey(it.first)}|${it.second.take(16).lowercase()}" }
        val newTodos = result.todos
        val newFollowUps = result.followUps
        val newImgUrls = result.suggestedImages.map { normalizeUrlKey(it.imageUrl) }
        val newImgQueries = result.imageQueries
        return DeepSeenHistory(
            noteId = noteId,
            updatedAt = now,
            facts = mergeSeenList(current.facts, newFacts),
            links = mergeSeenList(current.links, newLinks),
            suggestions = mergeSeenList(current.suggestions, newSugs),
            related = mergeSeenList(current.related, newRel),
            tags = mergeSeenList(current.tags, newTags),
            dates = mergeSeenList(current.dates, newDates),
            todos = mergeSeenList(current.todos, newTodos),
            followUps = mergeSeenList(current.followUps, newFollowUps),
            imageUrls = mergeSeenList(current.imageUrls, newImgUrls),
            imageQueries = mergeSeenList(current.imageQueries, newImgQueries),
        )
    }

    @Synchronized
    fun loadSeenHistory(context: Context, noteId: String): DeepSeenHistory =
        readAllSeenLocked(context)[noteId] ?: DeepSeenHistory(noteId = noteId)

    @Synchronized
    fun hasSeenHistory(context: Context, noteId: String): Boolean =
        readAllSeenLocked(context)[noteId]?.isEmpty == false

    @Synchronized
    fun recordSeenHistory(context: Context, noteId: String, result: DeepInsights): DeepSeenHistory {
        val map = readAllSeenLocked(context)
        val current = map[noteId] ?: DeepSeenHistory(noteId = noteId)
        val merged = appendSeen(current, noteId, result)
        if (!merged.isEmpty) {
            map[noteId] = merged
            flushSeenLocked(context, map)
        }
        return merged
    }

    @Synchronized
    fun resetSeenHistory(context: Context, noteId: String) {
        val map = readAllSeenLocked(context)
        if (map.remove(noteId) != null) flushSeenLocked(context, map)
    }

    @Synchronized
    fun clearAllSeenHistory(context: Context) {
        seenMem = LinkedHashMap()
        runCatching { seenFile(context).delete() }
    }

    private fun encodeSeen(h: DeepSeenHistory): JSONObject = JSONObject()
        .put("noteId", h.noteId)
        .put("updatedAt", h.updatedAt)
        .put("facts", JSONArray(h.facts))
        .put("links", JSONArray(h.links))
        .put("suggestions", JSONArray(h.suggestions))
        .put("related", JSONArray(h.related))
        .put("tags", JSONArray(h.tags))
        .put("dates", JSONArray(h.dates))
        .put("todos", JSONArray(h.todos))
        .put("followUps", JSONArray(h.followUps))
        .put("imageUrls", JSONArray(h.imageUrls))
        .put("imageQueries", JSONArray(h.imageQueries))

    private fun decodeSeen(o: JSONObject): DeepSeenHistory? {
        val noteId = o.optString("noteId").ifEmpty { return null }
        fun list(k: String): List<String> {
            val a = o.optJSONArray(k) ?: return emptyList()
            return (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
        }
        return DeepSeenHistory(
            noteId = noteId,
            updatedAt = o.optLong("updatedAt", 0L),
            facts = list("facts"),
            links = list("links"),
            suggestions = list("suggestions"),
            related = list("related"),
            tags = list("tags"),
            dates = list("dates"),
            todos = list("todos"),
            followUps = list("followUps"),
            imageUrls = list("imageUrls"),
            imageQueries = list("imageQueries"),
        )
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
        .put("imageQueries", JSONArray(r.imageQueries))
        .put("suggestedImages", JSONArray().apply {
            r.suggestedImages.forEach { img ->
                put(
                    JSONObject()
                        .put("id", img.id)
                        .put("title", img.title)
                        .put("imageUrl", img.imageUrl)
                        .put("thumbnailUrl", img.thumbnailUrl)
                        .put("pageUrl", img.pageUrl)
                        .put("source", img.source)
                        .put("attribution", img.attribution)
                        .put("width", img.width)
                        .put("height", img.height)
                        .put("provider", img.provider)
                )
            }
        })
        .put("allFilteredAsSeen", r.allFilteredAsSeen)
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
        val suggestedImages = o.optJSONArray("suggestedImages")?.let { a ->
            (0 until a.length()).mapNotNull {
                a.optJSONObject(it)?.let { x ->
                    val url = x.optString("imageUrl")
                    if (url.isEmpty()) null else WebImageResult(
                        id = x.optString("id").ifEmpty { url.takeLast(24) },
                        title = x.optString("title"),
                        imageUrl = url,
                        thumbnailUrl = x.optString("thumbnailUrl").ifEmpty { url },
                        pageUrl = x.optString("pageUrl").ifEmpty { url },
                        source = x.optString("source"),
                        attribution = x.optString("attribution"),
                        width = x.optInt("width", 0),
                        height = x.optInt("height", 0),
                        provider = x.optString("provider", "openverse"),
                    )
                }
            }
        }.orEmpty()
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
            imageQueries = strList("imageQueries"),
            suggestedImages = suggestedImages,
            allFilteredAsSeen = o.optBoolean("allFilteredAsSeen", false),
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
