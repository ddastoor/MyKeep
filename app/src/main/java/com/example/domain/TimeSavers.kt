package com.example.domain

import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteWithDetails
import java.util.Calendar
import java.util.UUID

/*
 * Time savers that behave the same as the web app's src/domain/timeSavers.ts: search date ranges
 * and saved searches, quick-switcher ranking, paste-to-checklist, the daily note, snooze times
 * and the read-aloud script. Keep the two files in step.
 */

/** Date filter for search, matched against when a note was created. */
enum class DateRange(val label: String) {
    ANY("Any time"),
    TODAY("Today"),
    WEEK("Last 7 days"),
    MONTH("This month"),
    DAYS30("Last 30 days"),
    YEAR("This year"),
    ;

    /** Start of the range in local time, or null for [ANY]. */
    fun start(now: Long = System.currentTimeMillis()): Long? {
        if (this == ANY) return null
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        when (this) {
            WEEK -> c.add(Calendar.DAY_OF_MONTH, -6)
            DAYS30 -> c.add(Calendar.DAY_OF_MONTH, -29)
            MONTH -> c.set(Calendar.DAY_OF_MONTH, 1)
            YEAR -> c.set(Calendar.DAY_OF_YEAR, 1)
            else -> Unit
        }
        return c.timeInMillis
    }

    fun contains(createdAt: Long, now: Long = System.currentTimeMillis()): Boolean = start(now)?.let { createdAt >= it } ?: true
}

/** A search the user saved, re-applied with one tap. Kept per device in preferences. */
data class SavedSearch(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val query: String = "",
    /** A [com.example.ui.NoteTypeFilter] name. */
    val type: String = "ALL",
    val color: String? = null,
    val tagId: String? = null,
    val date: DateRange = DateRange.ANY,
) {
    companion object {
        fun encodeAll(list: List<SavedSearch>): String = org.json.JSONArray().apply {
            list.forEach { s ->
                put(
                    org.json.JSONObject()
                        .put("id", s.id).put("name", s.name).put("query", s.query).put("type", s.type)
                        .put("color", s.color ?: org.json.JSONObject.NULL)
                        .put("tagId", s.tagId ?: org.json.JSONObject.NULL)
                        .put("date", s.date.name),
                )
            }
        }.toString()

        fun decodeAll(raw: String?): List<SavedSearch> = runCatching {
            if (raw.isNullOrBlank()) return emptyList()
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                SavedSearch(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    name = o.optString("name").ifBlank { "My search" },
                    query = o.optString("query"),
                    type = o.optString("type", "ALL"),
                    color = o.optString("color").takeIf { !o.isNull("color") && it.isNotBlank() },
                    tagId = o.optString("tagId").takeIf { !o.isNull("tagId") && it.isNotBlank() },
                    date = runCatching { DateRange.valueOf(o.optString("date", "ANY")) }.getOrDefault(DateRange.ANY),
                )
            }
        }.getOrDefault(emptyList())

        /** "“receipts” · Images · This month" */
        fun suggestName(query: String, typeLabel: String?, colorLabel: String?, tagLabel: String?, date: DateRange): String =
            listOfNotNull(
                query.trim().takeIf { it.isNotEmpty() }?.let { "“$it”" },
                typeLabel,
                colorLabel,
                tagLabel,
                date.takeIf { it != DateRange.ANY }?.label,
            ).joinToString(" · ").take(60).ifBlank { "My search" }
    }
}

/** Ranking for the quick switcher ("jump to a note by typing a few letters"). */
object QuickSwitcher {
    data class Hit(val details: NoteWithDetails, val score: Int)

    private fun isSubsequence(needle: String, hay: String): Boolean {
        var i = 0
        for (ch in hay) { if (i < needle.length && ch == needle[i]) i++ }
        return i == needle.length
    }

    private fun startsAtWord(title: String, token: String): Boolean {
        var from = 0
        while (true) {
            val idx = title.indexOf(token, from)
            if (idx < 0) return false
            if (idx == 0 || !title[idx - 1].isLetterOrDigit()) return true
            from = idx + 1
        }
    }

    /**
     * Every word typed must appear in the note (or, for one short word, its letters in order in the
     * title). Title matches beat text matches; recently opened notes come first among equals.
     * Private notes match on their title only. Notes in Trash are left out.
     */
    fun rank(notes: List<NoteWithDetails>, query: String, now: Long = System.currentTimeMillis(), limit: Int = 20): List<Hit> {
        val live = notes.filter { !it.note.isTrashed }
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            return live.sortedByDescending { maxOf(it.note.lastOpenedAt, it.note.updatedAt) }.take(limit).map { Hit(it, 0) }
        }
        val tokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val hits = mutableListOf<Hit>()
        for (d in live) {
            val title = d.note.title.lowercase()
            val text = if (d.note.isPrivate) "" else (d.note.body + "\n" + d.checklistItems.joinToString("\n") { it.text }).lowercase()
            var score = when {
                title == q -> 1000
                title.startsWith(q) -> 600
                title.contains(q) -> 400
                else -> 0
            }
            var ok = true
            for (t in tokens) {
                score += when {
                    startsAtWord(title, t) -> 50
                    title.contains(t) -> 30
                    text.contains(t) -> 10
                    tokens.size == 1 && t.length >= 2 && isSubsequence(t, title) -> 5
                    else -> { ok = false; 0 }
                }
                if (!ok) break
            }
            if (!ok) continue
            if (now - d.note.lastOpenedAt < 7 * 86_400_000L) score += 20
            if (d.note.isPinned) score += 5
            hits += Hit(d, score)
        }
        return hits.sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.details.note.updatedAt }).take(limit)
    }
}

/** Turns several pasted lines into checklist items. */
object PasteToChecklist {
    data class Item(val text: String, val checked: Boolean, val indent: Int)

    private val whatsAppPrefix = Regex("""^\[\d{1,2}[/.-]\d{1,2}[/.-]\d{2,4},?\s+\d{1,2}:\d{2}(?::\d{2})?(?:\s?[APap]\.?[Mm]\.?)?]\s+[^:]{1,40}:\s+""")
    private val checkedMark = Regex("""^(?:[-*+]\s+)?(?:\[[xX✓✔]]|☑|✅|✓|✔)\s*""")
    private val uncheckedMark = Regex("""^(?:[-*+]\s+)?(?:\[\s?]|☐|□)\s*""")
    private val bullet = Regex("""^(?:[-*+•·◦▪▫‣–—]|\d{1,3}[.)]|[a-zA-Z][.)])\s+""")

    /**
     * One item per non-empty line. Understands Markdown tasks, ☐/☑ boxes, bullets, numbering and
     * WhatsApp's "[date, time] Name:" prefix. Null when the text is a single line, so an ordinary
     * paste stays ordinary.
     */
    fun parse(text: String): List<Item>? {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').filter { it.isNotBlank() }
        if (lines.size < 2) return null
        return lines.map { raw ->
            val lead = raw.takeWhile { it == ' ' || it == '\t' }
            val width = lead.sumOf { if (it == '\t') 4 else 1 }
            var line = raw.trim().replace(whatsAppPrefix, "")
            var checked = false
            when {
                checkedMark.containsMatchIn(line) -> { checked = true; line = line.replaceFirst(checkedMark, "") }
                uncheckedMark.containsMatchIn(line) -> line = line.replaceFirst(uncheckedMark, "")
                else -> line = line.replaceFirst(bullet, "")
            }
            Item(line.trim(), checked, minOf(2, width / 2))
        }.filter { it.text.isNotEmpty() }
    }
}

/** One checklist note per day; yesterday's unticked items carry over. */
object DailyNote {
    private val days = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    private fun cal(now: Long) = Calendar.getInstance().apply { timeInMillis = now }

    /** Stored in [NoteEntity.sourceFingerprint], so the phone and the web find the same note. */
    fun key(now: Long = System.currentTimeMillis()): String {
        val c = cal(now)
        return String.format(java.util.Locale.US, "daily:%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    fun title(now: Long = System.currentTimeMillis()): String {
        val c = cal(now)
        return "Daily · ${days[c.get(Calendar.DAY_OF_WEEK) - 1]}, ${c.get(Calendar.DAY_OF_MONTH)} ${months[c.get(Calendar.MONTH)]} ${c.get(Calendar.YEAR)}"
    }

    fun isDaily(note: NoteEntity): Boolean = note.sourceFingerprint?.startsWith("daily:") == true

    fun findToday(notes: List<NoteWithDetails>, now: Long = System.currentTimeMillis()): NoteWithDetails? {
        val k = key(now)
        return notes.firstOrNull { it.note.sourceFingerprint == k && !it.note.isTrashed }
    }

    fun previous(notes: List<NoteWithDetails>, now: Long = System.currentTimeMillis()): NoteWithDetails? {
        val k = key(now)
        return notes.filter { isDaily(it.note) && !it.note.isTrashed && it.note.sourceFingerprint!! < k }
            .maxByOrNull { it.note.sourceFingerprint!! }
    }

    /** Copies of the unticked items (new ids), in order. */
    fun carryOver(prev: NoteWithDetails?, newNoteId: String): List<ChecklistItemEntity> =
        prev?.sortedChecklist.orEmpty().filter { !it.isChecked && it.text.isNotBlank() }.mapIndexed { i, c ->
            ChecklistItemEntity(noteId = newNoteId, text = c.text, sortOrder = i, indentLevel = c.indentLevel)
        }
}

/** Snooze times for reminders. */
object Snooze {
    enum class Option(val id: String, val label: String) {
        HOUR("1h", "In 1 hour"),
        EVENING("evening", "This evening"),
        TOMORROW("tomorrow", "Tomorrow morning"),
        ;

        companion object {
            fun of(id: String?): Option? = entries.firstOrNull { it.id == id }
        }
    }

    /** In 1 hour; this evening at 6 pm (until 5 pm); tomorrow at 9 am. */
    fun options(now: Long = System.currentTimeMillis()): List<Pair<Option, Long>> {
        val out = mutableListOf(Option.HOUR to now + 3_600_000L)
        val evening = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 18); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY) < 17) out += Option.EVENING to evening.timeInMillis
        val tomorrow = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        out += Option.TOMORROW to tomorrow.timeInMillis
        return out
    }

    /** "This evening" after 5 pm falls back to an hour from now. */
    fun time(option: Option, now: Long = System.currentTimeMillis()): Long =
        options(now).firstOrNull { it.first == option }?.second ?: (now + 3_600_000L)
}

/** What "Read aloud" says. */
object ReadAloud {
    fun speakable(md: String): String = md
        .replace(Regex("```[\\s\\S]*?```"), " ")
        .replace(Regex("!\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        .replace(Regex("\\[\\[([^\\]]+)]]"), "$1")
        .replace(Regex("(?m)^\\s*[-*+]\\s+\\[[xX]]\\s+"), "Done: ")
        .replace(Regex("(?m)^\\s*[-*+]\\s+\\[\\s?]\\s+"), "")
        .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s+"), "")
        .replace(Regex("(?m)^\\s*>\\s?"), "")
        .replace(Regex("(?m)^\\s*(?:[-*+•]|\\d+[.)])\\s+"), "")
        .replace(Regex("(\\*\\*|__|\\*|_|~~|`)"), "")
        .replace(Regex("https?://\\S+"), "link")
        .replace(Regex("[ \\t]+"), " ")
        .trim()

    /** The note as short pieces to speak one after another. */
    fun chunks(details: NoteWithDetails, maxLen: Int = 220): List<String> {
        val n = details.note
        val parts = mutableListOf<String>()
        if (n.title.isNotBlank()) parts += n.title.trim()
        speakable(n.body).split(Regex("\n+")).map { it.trim() }.filter { it.isNotEmpty() }.forEach { parts += it }
        val items = details.sortedChecklist
        val open = items.filter { !it.isChecked && it.text.isNotBlank() }
        val done = items.filter { it.isChecked && it.text.isNotBlank() }
        if (open.isNotEmpty()) {
            parts += if (open.size == 1) "1 item to do." else "${open.size} items to do."
            open.forEach { parts += it.text.trim() }
        }
        if (done.isNotEmpty()) {
            parts += if (done.size == 1) "1 item done." else "${done.size} items done."
            done.forEach { parts += it.text.trim() }
        }
        details.attachments.filter { it.type == AttachmentType.VOICE && it.transcript.isNotBlank() }.forEach { parts += it.transcript.trim() }
        return parts.flatMap { splitLong(it, maxLen) }
    }

    private fun splitLong(text: String, maxLen: Int): List<String> {
        if (text.length <= maxLen) return listOf(text)
        val out = mutableListOf<String>()
        var cur = ""
        for (s in text.split(Regex("(?<=[.!?;:])\\s+"))) {
            if (cur.isNotEmpty() && "$cur $s".length > maxLen) { out += cur; cur = "" }
            if (s.length > maxLen) {
                for (w in s.split(' ')) {
                    if (cur.isNotEmpty() && "$cur $w".length > maxLen) { out += cur; cur = "" }
                    cur = if (cur.isEmpty()) w else "$cur $w"
                }
            } else {
                cur = if (cur.isEmpty()) s else "$cur $s"
            }
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }
}
