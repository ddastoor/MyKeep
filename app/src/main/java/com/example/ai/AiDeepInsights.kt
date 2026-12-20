package com.example.ai

import com.example.data.local.NoteWithDetails
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What ✨ Deeper insights found for one note. Related notes are real note ids. */
data class DeepInsights(
    val summary: String?,
    val related: List<Pair<String, String>>,
    val tags: List<String>,
    val dates: List<Pair<String, String>>,
    val todos: List<String>,
)

/**
 * ✨ Deeper insights: the AI version of a note's Connections panel, run only when the user taps the
 * button. The model reads this note plus a short excerpt of the other notes and answers with notes
 * related in meaning (not just shared words), tags, a one-line summary, and any dates and to-dos.
 * Locked and sensitive notes are never sent, neither as the note nor as one of the others.
 * Same prompt, JSON and rules on the web (deepInsights.ts).
 */
object AiDeepInsights {
    /** How many other notes the model gets to compare against, newest first. */
    const val MAX_CANDIDATES = 60
    /** How much of each other note it sees. */
    const val SNIPPET_CHARS = 160

    data class Candidate(val key: String, val note: NoteWithDetails)

    private fun oneLine(s: String) = s.replace(Regex("\\s+"), " ").trim()

    /** A short excerpt of a note: its text, then its list items, on one line. */
    fun snippet(d: NoteWithDetails): String {
        val s = oneLine((listOf(d.note.body) + d.sortedChecklist.map { it.text }).joinToString(" "))
        return if (s.length > SNIPPET_CHARS) s.take(SNIPPET_CHARS - 1) + "…" else s
    }

    /** Notes the model may compare against: live, not private, not this one, newest first. Keys are short (n1, n2…) so real ids never leave the phone. */
    fun candidates(note: NoteWithDetails, all: List<NoteWithDetails>): List<Candidate> = all
        .filter { it.note.id != note.note.id && !it.note.isTrashed && !it.note.isPrivate && (it.note.title.isNotBlank() || snippet(it).isNotEmpty()) }
        .sortedByDescending { it.note.updatedAt }
        .take(MAX_CANDIDATES)
        .mapIndexed { i, n -> Candidate("n${i + 1}", n) }

    const val FORMAT = "Answer with one JSON object with these keys: " +
        "\"summary\" (string, one sentence of at most 25 words saying what the note is about), " +
        "\"related\" (array of up to 5 {\"id\": string, \"why\": string}: other notes truly related in meaning, by their id, with a few words on how; [] if none are), " +
        "\"tags\" (array of 1 to 3 short tags for this note; prefer the user's existing tags), " +
        "\"dates\" (array of {\"what\": string, \"at\": \"YYYY-MM-DDTHH:MM\"} for every date, deadline or appointment in the note; use 09:00 when no time is given; resolve words like \"next Friday\" against today; [] if none), " +
        "\"todos\" (array of short strings, one per task or action item in the note that is not already ticked; [] if none)."

    fun buildPrompt(allTags: List<String>, now: Long = System.currentTimeMillis()): String = listOf(
        "You find connections for one note in the user's notes app, MyKeep.",
        "Today is ${SimpleDateFormat("EEEE", Locale.US).format(Date(now))} ${AiTools.localIso(now).take(10)}.",
        "Notes are related when they share a subject, trip, project, person, place or purpose, even if they use different words. Do not list a note only because it shares a common word.",
        "The user's existing tags: ${if (allTags.isEmpty()) "(none yet)" else allTags.take(80).joinToString(", ")}.",
        "Write the summary, reasons, dates and to-dos in the language the note is written in.",
        FORMAT,
    ).joinToString("\n")

    fun buildInput(noteText: String, cands: List<Candidate>): String {
        val others = cands.map { "${it.key} | ${oneLine(it.note.note.title).ifEmpty { "(untitled)" }} | ${snippet(it.note)}" }
        return (listOf("THIS NOTE", noteText, "", "OTHER NOTES (id | title | start of text)") + others.ifEmpty { listOf("(none)") }).joinToString("\n")
    }

    /** Reads the model's JSON, tolerating code fences and stray text; drops unknown ids and tags the note already has. */
    fun parse(raw: String, cands: List<Candidate>, noteTags: List<String> = emptyList()): DeepInsights? {
        var s = raw.trim()
        Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(s)?.let { s = it.groupValues[1].trim() }
        val start = s.indexOf('{')
        val end = s.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val j = runCatching { JSONObject(s.substring(start, end + 1)) }.getOrNull() ?: return null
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
        return DeepInsights(str(j.opt("summary")).ifEmpty { null }, related, tags, dates, todos)
    }

    suspend fun run(cfg: AiConfig, note: NoteWithDetails, all: List<NoteWithDetails>, noteTagPaths: List<String>, allTags: List<String>): DeepInsights {
        if (note.note.isPrivate) throw AiException("Locked and sensitive notes are never sent to the AI.")
        val cands = candidates(note, all)
        val reply = AiProviders.callModel(cfg, buildPrompt(allTags), listOf(AiMessage.User(buildInput(AiPresets.noteForPrompt(note, noteTagPaths), cands))), json = true)
        return parse(reply.text, cands, noteTagPaths) ?: throw AiException("The AI sent back an answer MyKeep couldn't read. Try again.")
    }

    // Answers are kept in memory only, per note and its last edit, so closing and reopening the
    // panel doesn't spend quota again. Cleared when the app restarts or the key locks.
    private val cache = mutableMapOf<String, Pair<Long, DeepInsights>>()
    @Synchronized fun cached(note: NoteWithDetails): DeepInsights? = cache[note.note.id]?.takeIf { it.first == note.note.updatedAt }?.second
    @Synchronized fun remember(note: NoteWithDetails, result: DeepInsights) { cache[note.note.id] = note.note.updatedAt to result }
    @Synchronized fun clearCache() = cache.clear()
}
