package com.example.ai

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.INote
import com.example.domain.Insights
import com.example.ui.theme.NoteColorTint
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * The app actions the AI assistant can take, as tools the model calls. Kept in step with
 * web/src/ai/tools.ts: same names, arguments and results.
 *
 * Private notes (vault-locked or with their own password) are never searchable, readable or
 * changeable here: the model doesn't even learn their titles. Every change is recorded so the
 * whole turn can be undone with one tap.
 */
interface AiNotesPort {
    /** Every note; private ones are skipped. */
    suspend fun notes(): List<NoteWithDetails>
    suspend fun tags(): List<TagEntity>
    suspend fun ensureTag(path: String): TagEntity?
    suspend fun create(title: String, body: String, items: List<String>, tagIds: List<String>, colorKey: String, pinned: Boolean, reminderAt: Long?): String
    /** Saves title, text, type and list, recording a version labelled [label]. */
    suspend fun saveContent(before: NoteWithDetails, title: String, body: String, noteType: String, items: List<ChecklistItemEntity>, colorKey: String, label: String)
    suspend fun setTags(noteId: String, tagIds: List<String>)
    suspend fun setReminder(noteId: String, at: Long?)
    suspend fun setFlags(noteId: String, pinned: Boolean? = null, archived: Boolean? = null, trashed: Boolean? = null)
    /** Keeps the note's current state in its history before the AI changes it. */
    suspend fun snapshot(noteId: String, label: String)
    /** Puts a note back exactly as [before] (content, flags, reminder and tags). */
    suspend fun restore(before: NoteWithDetails)
    /** Merges [otherIds] into [primaryId] (text, list, tags, attachments); the others go to Trash. */
    suspend fun merge(primaryId: String, otherIds: List<String>)
}

class TurnEffects {
    /** Notes to show under the reply, in order. */
    val sources = mutableListOf<String>()
    /** Short lines describing what changed. */
    val actions = mutableListOf<String>()
    /** Note states before this turn changed them (first snapshot per note). */
    val before = mutableListOf<NoteWithDetails>()
    val created = mutableListOf<String>()
    /** A note the assistant asked the app to open. */
    var open: String? = null
    val changed: Boolean get() = before.isNotEmpty() || created.isNotEmpty()
}

object AiTools {
    private val colorKeys = NoteColorTint.entries.map { it.key }

    private fun str(description: String? = null) = JSONObject().put("type", "string").apply { description?.let { put("description", it) } }
    private fun strs(description: String) = JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", description)
    private fun enumOf(values: List<String>, description: String? = null) = str(description).put("enum", JSONArray(values))
    private fun obj(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()) = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
        .apply { if (required.isNotEmpty()) put("required", JSONArray(required)) }
    private val ids get() = strs("Note ids from search_notes or get_note results")

    val TOOLS: List<ToolSpec> = listOf(
        ToolSpec(
            "search_notes",
            "Find notes by words in their title, text, list items, tags or attachments, and/or by filters. With no query, lists notes matching the filters, newest first. Returns ids and short snippets.",
            obj(
                "query" to str("Words to look for. Try synonyms or another language if nothing is found."),
                "tag" to str("Only notes with this tag (or its sub-tags)"),
                "where" to enumOf(listOf("notes", "archive", "trash", "all"), "notes = main list (default), archive, trash, or all but trash"),
                "has_reminder" to JSONObject().put("type", "boolean").put("description", "Only notes with (true) or without (false) a time reminder"),
                "type" to enumOf(listOf("text", "checklist")),
                "limit" to JSONObject().put("type", "integer").put("description", "Most results to return, default 10, at most 25"),
            ),
        ),
        ToolSpec("get_note", "Read one note in full: title, text, checklist items, tags, color, reminder, dates and attachment text.", obj("id" to str("The note id"), required = listOf("id"))),
        ToolSpec("list_tags", "List every tag (nested tags as Parent/Child) with how many notes have it.", obj()),
        ToolSpec(
            "create_note", "Create a note. Give items to make a checklist instead of a text note.",
            obj(
                "title" to str(),
                "body" to str("The note text (Markdown is fine). Leave out for a checklist."),
                "items" to strs("Checklist items; makes the note a checklist"),
                "tags" to strs("Tag names; use Parent/Child for nested tags. New tags are created."),
                "color" to enumOf(colorKeys),
                "pinned" to JSONObject().put("type", "boolean"),
                "reminder" to str("Reminder time in the user's local time, YYYY-MM-DDTHH:MM"),
            ),
        ),
        ToolSpec(
            "update_note", "Change a note. Only the fields you give change. Use append_text or add_items to add without rewriting.",
            obj(
                "id" to str(),
                "title" to str(),
                "body" to str("Replaces the whole text"),
                "append_text" to str("Added as a new paragraph at the end of the text"),
                "items" to strs("Replaces the whole checklist (makes it a checklist)"),
                "add_items" to strs("Added to the end of the checklist (makes it a checklist)"),
                "check_items" to strs("Tick the items whose text contains these words"),
                "uncheck_items" to strs("Untick the items whose text contains these words"),
                "color" to enumOf(colorKeys),
                required = listOf("id"),
            ),
        ),
        ToolSpec("tag_notes", "Add and/or remove tags on notes. New tags are created.", obj("ids" to ids, "add" to strs("Tags to add"), "remove" to strs("Tags to remove"), required = listOf("ids"))),
        ToolSpec("set_reminder", "Set a time reminder on notes, or clear it when at is left out.", obj("ids" to ids, "at" to str("Local time, YYYY-MM-DDTHH:MM"), required = listOf("ids"))),
        ToolSpec(
            "organize_notes", "Pin, unpin, archive, unarchive, move to trash, or restore from trash.",
            obj("ids" to ids, "action" to enumOf(listOf("pin", "unpin", "archive", "unarchive", "trash", "restore")), required = listOf("ids", "action")),
        ),
        ToolSpec("show_notes", "Show notes to the user as tappable cards under your reply. Use it whenever the user asks to find, list or see notes.", obj("ids" to ids, required = listOf("ids"))),
        ToolSpec("open_note", "Open a note on screen for the user, when they ask to open or go to it.", obj("id" to str(), required = listOf("id"))),
    )

    // ---------------- Helpers ----------------
    /** Local time as YYYY-MM-DDTHH:MM. */
    fun localIso(ms: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        return String.format(Locale.US, "%04d-%02d-%02dT%02d:%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }

    private val LOCAL = Regex("^(\\d{4})-(\\d{2})-(\\d{2})(?:[T ](\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?$")

    /** Reads YYYY-MM-DD[THH:MM[:SS]] as local time (a date alone means 09:00); an explicit offset is honoured. */
    fun parseLocalTime(text: String): Long? {
        val s = text.trim()
        LOCAL.find(s)?.let { m ->
            val g = m.groupValues
            val c = Calendar.getInstance().apply {
                isLenient = false
                clear()
                set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].ifEmpty { "9" }.toInt(), g[5].ifEmpty { "0" }.toInt(), g[6].ifEmpty { "0" }.toInt())
            }
            return runCatching { c.timeInMillis }.getOrNull()
        }
        return runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrNull()
    }

    fun title(d: NoteWithDetails): String =
        d.note.title.trim().ifEmpty { d.note.body.trim().lineSequence().firstOrNull().orEmpty().take(60) }
            .ifEmpty { d.sortedChecklist.firstOrNull()?.text?.take(60).orEmpty() }.ifEmpty { "Untitled" }

    private fun JSONObject.strings(key: String): List<String> {
        val v = opt(key)
        return when (v) {
            is JSONArray -> (0 until v.length()).map { v.opt(it)?.toString().orEmpty().trim() }.filter { it.isNotEmpty() }
            is String -> listOfNotNull(v.trim().ifEmpty { null })
            else -> emptyList()
        }
    }
    private fun JSONObject.text(key: String): String? = if (has(key) && !isNull(key)) opt(key)?.toString() else null

    fun tagPath(tagId: String, tags: List<TagEntity>): String {
        val byId = tags.associateBy { it.id }
        val parts = mutableListOf<String>()
        var cur = byId[tagId]
        val seen = mutableSetOf<String>()
        while (cur != null && seen.add(cur.id)) {
            parts.add(0, cur.name)
            cur = cur.parentId?.let { byId[it] }
        }
        return parts.joinToString("/")
    }

    private fun snippet(d: NoteWithDetails, words: List<String>): String {
        val text = Insights.fullText(INote.from(d)).replace(Regex("\\s+"), " ").trim()
        if (words.isEmpty()) return text.take(160)
        val lower = text.lowercase()
        val at = words.mapNotNull { w -> lower.indexOf(w).takeIf { it >= 0 } }.minOrNull() ?: -1
        val start = maxOf(0, at - 50)
        return (if (start > 0) "…" else "") + text.drop(start).take(160)
    }

    private fun summary(d: NoteWithDetails, tags: List<TagEntity>, words: List<String> = emptyList()): JSONObject = JSONObject()
        .put("id", d.note.id)
        .put("title", title(d))
        .put("snippet", snippet(d, words))
        .put("type", if (d.note.noteType == NoteType.CHECKLIST) "checklist" else "text")
        .put("tags", JSONArray(d.tags.map { tagPath(it.id, tags) }))
        .put("pinned", d.note.isPinned)
        .put("archived", d.note.isArchived)
        .put("trashed", d.note.isTrashed)
        .put("reminder", d.note.reminderTimeMillis?.let { localIso(it) } ?: JSONObject.NULL)
        .put("updated", localIso(d.note.updatedAt).take(10))

    private fun detail(d: NoteWithDetails, tags: List<TagEntity>): JSONObject {
        val o = summary(d, tags)
        o.remove("snippet")
        val body = d.note.body
        o.put("body", if (body.length > 8000) body.take(8000) + "\n…(cut)" else body)
        if (d.note.noteType == NoteType.CHECKLIST) {
            o.put("items", JSONArray(d.sortedChecklist.map { JSONObject().put("text", it.text).put("done", it.isChecked) }))
        }
        o.put("color", NoteColorTint.fromKey(d.note.colorKey).key)
        o.put("created", localIso(d.note.createdAt).take(10))
        if (d.attachments.isNotEmpty()) {
            o.put("attachments", JSONArray(d.attachments.map { a ->
                JSONObject().put("type", a.type.lowercase()).apply {
                    listOf(a.caption, a.transcript).filter { it.isNotBlank() }.joinToString(" — ").takeIf { it.isNotEmpty() }?.let { put("text", it) }
                }
            }))
        }
        d.note.locationName?.let { o.put("location", it) }
        return o
    }

    /** Searches the readable notes; private notes are only counted. */
    suspend fun searchNotes(port: AiNotesPort, a: JSONObject): JSONObject {
        val where = a.text("where") ?: "notes"
        val limit = (a.optInt("limit", 10).takeIf { it > 0 } ?: 10).coerceIn(1, 25)
        val all = port.notes()
        val tags = port.tags()
        val scoped = all.filter { d ->
            val n = d.note
            when (where) {
                "trash" -> n.isTrashed
                "archive" -> n.isArchived && !n.isTrashed
                "all" -> !n.isTrashed
                else -> !n.isArchived && !n.isTrashed
            }
        }
        val locked = scoped.count { it.note.isPrivate }
        var list = scoped.filter { !it.note.isPrivate }
        a.text("tag")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { wanted ->
            val leaf = wanted.split('/', '›').last().trim()
            val roots = tags.filter { it.name.lowercase() == leaf || tagPath(it.id, tags).lowercase() == wanted }
            val ids = mutableSetOf<String>()
            fun add(id: String) { if (ids.add(id)) tags.filter { it.parentId == id }.forEach { add(it.id) } }
            roots.forEach { add(it.id) }
            list = list.filter { d -> d.tags.any { it.id in ids } }
        }
        if (a.has("has_reminder") && !a.isNull("has_reminder")) {
            val want = a.optBoolean("has_reminder")
            list = list.filter { (it.note.reminderTimeMillis != null) == want }
        }
        when (a.text("type")) {
            "checklist" -> list = list.filter { it.note.noteType == NoteType.CHECKLIST }
            "text" -> list = list.filter { it.note.noteType != NoteType.CHECKLIST }
        }
        val query = a.text("query")?.trim().orEmpty()
        val words = Insights.tokenize(query)
        val scored: List<Pair<NoteWithDetails, Double>> = if (query.isEmpty()) {
            list.map { it to 0.0 }.sortedWith(compareByDescending<Pair<NoteWithDetails, Double>> { it.first.note.isPinned }.thenByDescending { it.first.note.updatedAt })
        } else {
            val phrase = query.lowercase()
            list.map { d ->
                val body = Insights.fullText(INote.from(d)).lowercase()
                val titleWords = Insights.tokenize(d.note.title).toSet()
                val bodyWords = Insights.tokenize(body).toSet()
                val tagWords = d.tags.flatMap { Insights.tokenize(tagPath(it.id, tags)) }.toSet()
                var score = if (body.contains(phrase)) 4.0 else 0.0
                for (w in words) {
                    if (w in titleWords) score += 3
                    if (w in tagWords) score += 2
                    if (w in bodyWords) score += 1 else if (w.length >= 4 && body.contains(w)) score += 0.5
                }
                d to score
            }.filter { it.second > 0 }
                .sortedWith(compareByDescending<Pair<NoteWithDetails, Double>> { it.second }.thenByDescending { it.first.note.updatedAt })
        }
        val snippetWords = words.ifEmpty { if (query.isEmpty()) emptyList() else listOf(query.lowercase()) }
        return JSONObject()
            .put("count", scored.size)
            .put("notes", JSONArray(scored.take(limit).map { summary(it.first, tags, snippetWords) }))
            .apply { if (locked > 0) put("locked_notes_not_searched", locked) }
    }

    private suspend fun readable(port: AiNotesPort, id: String?): Any {
        val d = port.notes().firstOrNull { it.note.id == id } ?: return "No note has that id. Search for it first."
        if (d.note.isPrivate) return "That note is locked and private; it can't be read or changed here."
        return d
    }

    private fun err(message: String) = JSONObject().put("error", message)
    private fun quote(d: NoteWithDetails) = "“${title(d)}”"
    private fun TurnEffects.source(id: String) { if (id !in sources) sources += id }

    /** Keeps a note's state so Undo can put it back (and a "Before AI" version of its content). */
    suspend fun rememberBefore(fx: TurnEffects, d: NoteWithDetails, port: AiNotesPort) = remember(fx, d, port, content = true)

    private suspend fun remember(fx: TurnEffects, d: NoteWithDetails, port: AiNotesPort, content: Boolean = false) {
        if (fx.before.any { it.note.id == d.note.id } || d.note.id in fx.created) return
        fx.before += d
        if (content) port.snapshot(d.note.id, "Before AI")
    }

    private suspend fun tagIds(port: AiNotesPort, names: List<String>): List<String> =
        names.mapNotNull { port.ensureTag(it)?.id }.distinct()

    private fun whenText(ms: Long): String =
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(ms))

    /** Runs one tool call; the result goes back to the model. Errors come back as { error }. */
    suspend fun run(call: ToolCall, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val a = call.args
        return try {
            when (call.name) {
                "search_notes" -> searchNotes(port, a)
                "get_note" -> when (val d = readable(port, a.text("id"))) {
                    is NoteWithDetails -> detail(d, port.tags())
                    else -> err(d as String)
                }
                "list_tags" -> {
                    val tags = port.tags()
                    val notes = port.notes().filter { !it.note.isTrashed && !it.note.isPrivate }
                    JSONObject().put("tags", JSONArray(tags.map { t ->
                        JSONObject().put("tag", tagPath(t.id, tags)).put("notes", notes.count { d -> d.tags.any { it.id == t.id } })
                    }.sortedBy { it.getString("tag") }))
                }
                "create_note" -> {
                    val items = a.strings("items")
                    val reminderText = a.text("reminder")?.trim().orEmpty()
                    val reminder = if (reminderText.isNotEmpty()) parseLocalTime(reminderText) ?: return err("reminder must be YYYY-MM-DDTHH:MM") else null
                    val t = a.text("title")?.trim().orEmpty()
                    val body = a.text("body").orEmpty()
                    if (t.isEmpty() && body.isBlank() && items.isEmpty()) return err("Give a title, body or items.")
                    val color = a.text("color")?.let { NoteColorTint.fromKey(it).key } ?: "DEFAULT"
                    val id = port.create(t, body, items, tagIds(port, a.strings("tags")), color, a.optBoolean("pinned"), reminder)
                    fx.created += id
                    fx.source(id)
                    val d = port.notes().firstOrNull { it.note.id == id }
                    fx.actions += "Created “${d?.let { title(it) } ?: t.ifEmpty { "a note" }}”" + (reminder?.let { " with a reminder for ${whenText(it)}" } ?: "")
                    JSONObject().put("created", d?.let { summary(it, port.tags()) } ?: JSONObject().put("id", id))
                }
                "update_note" -> {
                    val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
                    if (d.note.isTrashed) return err("That note is in the trash. Restore it first.")
                    var title = d.note.title
                    var body = d.note.body
                    var type = d.note.noteType
                    var color = d.note.colorKey
                    var items = d.sortedChecklist.map { it.copy() }.toMutableList()
                    val changes = mutableListOf<String>()
                    a.text("title")?.let { title = it; changes += "title" }
                    a.text("body")?.let { body = it; changes += "text" }
                    a.text("append_text")?.takeIf { it.isNotBlank() }?.let { add ->
                        body = if (body.isNotBlank()) body.trimEnd() + "\n\n" + add else add
                        changes += "text"
                    }
                    if (a.optJSONArray("items") != null) {
                        type = NoteType.CHECKLIST
                        items = a.strings("items").mapIndexed { i, s -> ChecklistItemEntity(noteId = d.note.id, text = s, sortOrder = i) }.toMutableList()
                        changes += "list"
                    }
                    val add = a.strings("add_items")
                    if (add.isNotEmpty()) {
                        type = NoteType.CHECKLIST
                        add.forEachIndexed { i, s -> items += ChecklistItemEntity(noteId = d.note.id, text = s, sortOrder = items.size + i) }
                        changes += "${add.size} item${if (add.size == 1) "" else "s"} added"
                    }
                    fun mark(words: List<String>, checked: Boolean): Int {
                        var count = 0
                        for (w in words.map { it.lowercase() }) {
                            items.forEachIndexed { i, c ->
                                if (c.text.lowercase().contains(w) && c.isChecked != checked) { items[i] = c.copy(isChecked = checked); count++ }
                            }
                        }
                        return count
                    }
                    val ticked = mark(a.strings("check_items"), true)
                    val unticked = mark(a.strings("uncheck_items"), false)
                    if (ticked > 0) changes += "$ticked ticked"
                    if (unticked > 0) changes += "$unticked unticked"
                    a.text("color")?.let { color = NoteColorTint.fromKey(it).key; changes += "color" }
                    if (changes.isEmpty()) return err("Nothing to change: give title, body, append_text, items, add_items, check_items, uncheck_items or color.")
                    remember(fx, d, port, content = true)
                    port.saveContent(d, title, body, type, items, color, "Changed by AI")
                    fx.source(d.note.id)
                    val after = port.notes().firstOrNull { it.note.id == d.note.id } ?: d
                    fx.actions += "Updated ${quote(after)} (${changes.distinct().joinToString(", ")})"
                    JSONObject().put("updated", detail(after, port.tags()))
                }
                "tag_notes" -> {
                    val add = a.strings("add")
                    val remove = a.strings("remove").map { it.lowercase() }
                    val addIds = tagIds(port, add)
                    val tags = port.tags()
                    val removeIds = tags.filter { it.name.lowercase() in remove || tagPath(it.id, tags).lowercase() in remove }.map { it.id }.toSet()
                    val done = mutableListOf<String>()
                    for (id in a.strings("ids")) {
                        val d = readable(port, id) as? NoteWithDetails ?: continue
                        remember(fx, d, port)
                        port.setTags(d.note.id, (d.tags.map { it.id }.filter { it !in removeIds } + addIds).distinct())
                        fx.source(d.note.id)
                        done += quote(d)
                    }
                    if (done.isEmpty()) return err("None of those notes could be changed.")
                    val which = if (done.size == 1) done[0] else "${done.size} notes"
                    fx.actions += (if (add.isNotEmpty()) "Tagged ${add.joinToString(", ")}" else "Removed tags") +
                        (if (add.isNotEmpty() && remove.isNotEmpty()) ", removed ${a.strings("remove").joinToString(", ")}" else "") + " on $which"
                    JSONObject().put("changed", done.size)
                }
                "set_reminder" -> {
                    val atText = a.text("at")?.trim().orEmpty()
                    val at = if (atText.isNotEmpty()) parseLocalTime(atText) ?: return err("at must be YYYY-MM-DDTHH:MM") else null
                    val done = mutableListOf<NoteWithDetails>()
                    for (id in a.strings("ids")) {
                        val d = readable(port, id) as? NoteWithDetails ?: continue
                        remember(fx, d, port)
                        port.setReminder(d.note.id, at)
                        fx.source(d.note.id)
                        done += d
                    }
                    if (done.isEmpty()) return err("None of those notes could be changed.")
                    val which = if (done.size == 1) quote(done[0]) else "${done.size} notes"
                    fx.actions += if (at != null) "Reminder on $which for ${whenText(at)}" else "Cleared the reminder on $which"
                    JSONObject().put("changed", done.size).put("at", at?.let { localIso(it) } ?: JSONObject.NULL)
                }
                "organize_notes" -> {
                    val action = a.text("action").orEmpty()
                    if (action !in listOf("pin", "unpin", "archive", "unarchive", "trash", "restore")) return err("Unknown action")
                    val done = mutableListOf<NoteWithDetails>()
                    for (id in a.strings("ids")) {
                        val d = readable(port, id) as? NoteWithDetails ?: continue
                        remember(fx, d, port)
                        when (action) {
                            "pin" -> port.setFlags(d.note.id, pinned = true, archived = false)
                            "unpin" -> port.setFlags(d.note.id, pinned = false)
                            "archive" -> port.setFlags(d.note.id, archived = true, pinned = false)
                            "unarchive" -> port.setFlags(d.note.id, archived = false)
                            "trash" -> port.setFlags(d.note.id, trashed = true, pinned = false)
                            "restore" -> port.setFlags(d.note.id, trashed = false)
                        }
                        if (action != "trash") fx.source(d.note.id)
                        done += d
                    }
                    if (done.isEmpty()) return err("None of those notes could be changed.")
                    val verb = mapOf("pin" to "Pinned", "unpin" to "Unpinned", "archive" to "Archived", "unarchive" to "Unarchived", "trash" to "Moved to trash", "restore" to "Restored")
                    fx.actions += "${verb[action]} ${if (done.size == 1) quote(done[0]) else "${done.size} notes"}"
                    JSONObject().put("changed", done.size)
                }
                "show_notes" -> {
                    var shown = 0
                    for (id in a.strings("ids")) {
                        val d = readable(port, id) as? NoteWithDetails ?: continue
                        fx.source(d.note.id)
                        shown++
                    }
                    JSONObject().put("shown", shown)
                }
                "open_note" -> when (val d = readable(port, a.text("id"))) {
                    is NoteWithDetails -> { fx.open = d.note.id; fx.source(d.note.id); JSONObject().put("opened", true) }
                    else -> err(d as String)
                }
                else -> err("Unknown tool ${call.name}")
            }
        } catch (e: Exception) {
            err(e.message ?: "That didn't work.")
        }
    }

    /** Puts every note this turn touched back the way it was, and trashes the notes it created. */
    suspend fun undo(fx: TurnEffects, port: AiNotesPort) {
        fx.before.forEach { port.restore(it) }
        fx.created.forEach { id ->
            val d = port.notes().firstOrNull { it.note.id == id }
            if (d != null && !d.note.isTrashed) port.setFlags(id, trashed = true, pinned = false)
        }
    }
}
