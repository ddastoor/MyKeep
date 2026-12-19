package com.example.domain

import com.example.data.local.AttachmentType
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The parts of a note the insight features read, so they can be unit tested without Room.
 * Built from a [NoteWithDetails] with [from].
 */
data class INote(
    val id: String,
    val title: String = "",
    val body: String = "",
    val isChecklist: Boolean = false,
    /** Checklist items in order: text and whether ticked. */
    val items: List<Pair<String, Boolean>> = emptyList(),
    /** Captions and recognised/transcribed text of attachments. */
    val attachmentText: List<String> = emptyList(),
    val attachmentCount: Int = 0,
    val imageAttachmentIds: List<String> = emptyList(),
    val tagIds: List<String> = emptyList(),
    val colorKey: String = "DEFAULT",
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isTrashed: Boolean = false,
    val isPrivate: Boolean = false,
    val reminderTimeMillis: Long? = null,
    val doneAt: Long? = null,
    val locationName: String? = null,
    val locationAddress: String? = null,
    val locationLat: Double? = null,
    val locationLng: Double? = null,
    val sourceFingerprint: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val lastOpenedAt: Long = 0L,
) {
    companion object {
        fun from(d: NoteWithDetails): INote = INote(
            id = d.note.id,
            title = d.note.title,
            body = d.note.body,
            isChecklist = d.note.noteType == NoteType.CHECKLIST,
            items = d.sortedChecklist.map { it.text to it.isChecked },
            attachmentText = d.attachments.map { "${it.caption} ${it.transcript}".trim() }.filter { it.isNotEmpty() },
            attachmentCount = d.attachments.size,
            imageAttachmentIds = d.attachments.filter { it.type == AttachmentType.IMAGE || it.type == AttachmentType.DRAWING }.map { it.id },
            tagIds = d.tags.map { it.id },
            colorKey = d.note.colorKey,
            isPinned = d.note.isPinned,
            isArchived = d.note.isArchived,
            isTrashed = d.note.isTrashed,
            isPrivate = d.note.isPrivate,
            reminderTimeMillis = d.note.reminderTimeMillis,
            doneAt = d.note.doneAt,
            locationName = d.note.locationName,
            locationAddress = d.note.locationAddress,
            locationLat = d.note.locationLat,
            locationLng = d.note.locationLng,
            sourceFingerprint = d.note.sourceFingerprint,
            createdAt = d.note.createdAt,
            updatedAt = d.note.updatedAt,
            lastOpenedAt = d.note.lastOpenedAt,
        )
    }
}

/**
 * Knowledge and insight features, kept in step with web/src/domain/insights.ts: Ask MyKeep,
 * related notes, tag suggestions, entity extraction, the knowledge graph, search parsing,
 * receipts, habits, journal, statistics, random and resurfaced notes, follow-ups, the daily
 * summary, covers, custom order, the cross-device clipboard and the map.
 */
object Insights {
    // ---------------- Text ----------------
    private val STOPWORDS = (
        "a an and are as at be been but by can could did do does for from had has have he her his how i if in into is it its " +
            "me my no not of on or our she so than that the their them then there these they this to too up us was we were what " +
            "when where which who why will with would you your about after again all also am any because before being both each " +
            "few further here just more most must now only other over own same should some such through under until very while " +
            "yes yet get got let lets im ive dont doesnt didnt cant wont isnt"
        ).split(' ').toSet()
    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

    /** Lower-case words of [text] without stop words; a trailing plural is dropped so "receipts" matches "receipt". */
    fun tokenize(text: String): List<String> =
        text.lowercase().replace("'", "").replace("\u2019", "").split(SPLIT)
            .filter { it.length >= 2 && it !in STOPWORDS }
            .map { stem(it) }

    private fun stem(w: String): String = when {
        w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"
        w.length > 4 && (w.endsWith("sses") || w.endsWith("xes") || w.endsWith("ches") || w.endsWith("shes")) -> w.dropLast(2)
        w.length > 3 && w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us") && !w.endsWith("is") -> w.dropLast(1)
        else -> w
    }

    /** Everything a note says, attachments' captions and recognised text included. */
    fun fullText(n: INote): String = (listOf(n.title, n.body) + n.items.map { it.first } + n.attachmentText +
        listOf(n.locationName.orEmpty(), n.locationAddress.orEmpty())).filter { it.isNotBlank() }.joinToString("\n")

    /** Notes that insight features may read: not trashed, not locked or sensitive. */
    fun readable(notes: List<INote>): List<INote> = notes.filter { !it.isTrashed && !it.isPrivate }

    private val LIST_MARK = Regex("^\\s*(?:[-*•]|\\d+[.)]|\\[[ xX]])\\s+")
    private val SENTENCE = Regex("(?<=[.!?])\\s+(?=[\\p{Lu}\\p{N}\"“(])")

    /** Splits text into passages: sentences, list lines and checklist items, each at most ~300 characters. */
    fun splitPassages(text: String): List<String> {
        val out = mutableListOf<String>()
        for (line in text.split('\n')) {
            val l = line.replace(LIST_MARK, "").trim()
            if (l.isEmpty()) continue
            for (s in l.split(SENTENCE)) {
                val t = s.trim()
                if (t.isEmpty()) continue
                if (t.length <= 300) out += t
                else {
                    var i = 0
                    while (i < t.length) { out += t.substring(i, min(t.length, i + 300)).trim(); i += 280 }
                }
            }
        }
        return out
    }

    fun noteTitle(n: INote): String =
        n.title.trim().ifEmpty { n.body.trim().lineSequence().firstOrNull().orEmpty().take(60) }
            .ifEmpty { n.items.firstOrNull()?.first?.take(60).orEmpty() }
            .ifEmpty { "Untitled note" }

    private fun round3(x: Double) = (x * 1000).roundToInt() / 1000.0

    // ---------------- Ask MyKeep ----------------
    data class AskPassage(val text: String, val score: Double)
    data class AskSource(val noteId: String, val title: String, val score: Double, val passages: List<AskPassage>)
    data class AskResult(val question: String, val answer: List<String>, val sources: List<AskSource>)

    private class Indexed(val noteId: String, val text: String, val tokens: List<String>, val titleTokens: Set<String>)

    /** Ranks every passage with BM25 (title words count too) and answers with the best ones, each cited to its note. */
    fun ask(notes: List<INote>, question: String, maxSources: Int = 5, maxAnswer: Int = 3): AskResult {
        val q = tokenize(question).distinct()
        if (q.isEmpty()) return AskResult(question, emptyList(), emptyList())
        val passages = mutableListOf<Indexed>()
        for (n in readable(notes)) {
            val titleTokens = tokenize(n.title).toSet()
            val texts = splitPassages((listOf(n.body) + n.items.map { it.first } + n.attachmentText + listOf(n.locationName.orEmpty())).joinToString("\n")).toMutableList()
            if (texts.isEmpty() && n.title.isNotBlank()) texts += n.title.trim()
            for (t in texts) passages += Indexed(n.id, t, tokenize(t), titleTokens)
        }
        if (passages.isEmpty()) return AskResult(question, emptyList(), emptyList())
        val df = HashMap<String, Int>()
        for (p in passages) for (t in (p.tokens + p.titleTokens).toSet()) df[t] = (df[t] ?: 0) + 1
        val count = passages.size
        val avgLen = (passages.sumOf { it.tokens.size }.toDouble() / count).takeIf { it > 0 } ?: 1.0
        val k1 = 1.2
        val b = 0.75
        val scored = mutableListOf<Pair<Indexed, Double>>()
        for (p in passages) {
            val tf = p.tokens.groupingBy { it }.eachCount()
            var score = 0.0
            var matched = 0
            for (t in q) {
                val f = (tf[t] ?: 0) + if (t in p.titleTokens) 1 else 0
                if (f == 0) continue
                matched++
                val d = (df[t] ?: 0).toDouble()
                val idf = ln(1 + (count - d + 0.5) / (d + 0.5))
                score += idf * (f * (k1 + 1)) / (f + k1 * (1 - b + b * p.tokens.size / avgLen))
            }
            if (score > 0) scored += p to score * (0.5 + 0.5 * matched / q.size)
        }
        val sorted = scored.sortedByDescending { it.second }
        val titles = notes.associate { it.id to noteTitle(it) }
        val byNote = LinkedHashMap<String, Triple<String, Double, MutableList<AskPassage>>>()
        for ((p, score) in sorted) {
            var s = byNote[p.noteId]
            if (s == null) {
                if (byNote.size >= maxSources) continue
                s = Triple(titles[p.noteId] ?: "Untitled note", score, mutableListOf())
                byNote[p.noteId] = s
            }
            if (s.third.size < 3 && s.third.none { it.text == p.text }) s.third += AskPassage(p.text, round3(score))
        }
        val sources = byNote.map { (id, s) -> AskSource(id, s.first, round3(s.second), s.third.toList()) }
        val answer = sorted.filter { byNote.containsKey(it.first.noteId) }.map { it.first.text }.distinct().take(maxAnswer)
        return AskResult(question, answer, sources)
    }

    /** A prompt for the Gemini bridge: the question plus the cited passages, numbered like [1]. */
    fun askGeminiPrompt(result: AskResult): String = buildString {
        appendLine("Answer my question using only the notes below. Cite the notes you use like [1] or [2]. If the notes do not contain the answer, say so.")
        appendLine()
        appendLine("Question: ${result.question.trim()}")
        appendLine()
        result.sources.forEachIndexed { i, s ->
            appendLine("[${i + 1}] ${s.title}")
            s.passages.forEach { appendLine("- ${it.text}") }
            appendLine()
        }
    }.trim()

    // ---------------- Related notes and tag suggestions ----------------
    data class Related(val note: INote, val score: Double, val reasons: List<String>)

    private fun tfidf(notes: List<INote>): Map<String, Map<String, Double>> {
        val toks = notes.associate { it.id to tokenize(fullText(it)) }
        val df = HashMap<String, Int>()
        for (ts in toks.values) for (t in ts.toSet()) df[t] = (df[t] ?: 0) + 1
        val n = notes.size.toDouble()
        return toks.mapValues { (_, ts) ->
            val tf = ts.groupingBy { it }.eachCount()
            val v = tf.mapValues { (t, f) -> (1 + ln(f.toDouble())) * ln(1 + n / (df[t] ?: 1)) }
            val norm = sqrt(v.values.sumOf { it * it }).takeIf { it > 0 } ?: 1.0
            v.mapValues { it.value / norm }
        }
    }

    private fun cosine(a: Map<String, Double>, b: Map<String, Double>): Double {
        val (s, l) = if (a.size < b.size) a to b else b to a
        return s.entries.sumOf { (t, w) -> w * (l[t] ?: 0.0) }
    }

    private fun topShared(a: Map<String, Double>, b: Map<String, Double>, n: Int): List<String> =
        a.entries.mapNotNull { (t, w) -> b[t]?.let { t to w * it } }
            .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
            .take(n).map { it.first }

    /** Notes similar to [note] (TF-IDF cosine, plus a bonus per shared tag), leaving out notes it already links to. */
    fun related(note: INote, notes: List<INote>, tags: List<TagEntity> = emptyList(), limit: Int = 5, minScore: Double = 0.08): List<Related> {
        val pool = readable(notes).filter { it.id != note.id }
        if (pool.isEmpty()) return emptyList()
        val vecs = tfidf(pool + note)
        val mine = vecs.getValue(note.id)
        val titleIndex = notes.filter { !it.isTrashed && it.title.isNotBlank() }.sortedByDescending { it.updatedAt }
        val linked = NoteLinks.extractLinkTargets((listOf(note.body) + note.items.map { it.first }).joinToString("\n"))
            .mapNotNull { t -> titleIndex.firstOrNull { NoteLinks.normalize(it.title) == NoteLinks.normalize(t) }?.id }.toSet()
        val tagName = tags.associate { it.id to it.name }
        return pool.filter { it.id !in linked }.mapNotNull { o ->
            val shared = o.tagIds.filter { it in note.tagIds }
            val score = cosine(mine, vecs.getValue(o.id)) + 0.15 * shared.size
            if (score < minScore) null
            else Related(o, round3(score), shared.map { "#${tagName[it] ?: "tag"}" } + topShared(mine, vecs.getValue(o.id), 3))
        }.sortedWith(compareByDescending<Related> { it.score }.thenByDescending { it.note.updatedAt }).take(limit)
    }

    /** Tags used by the most similar notes (or named in the note) that it doesn't have yet. */
    fun suggestTags(note: INote, notes: List<INote>, tags: List<TagEntity>, limit: Int = 3): List<TagEntity> {
        val score = HashMap<String, Double>()
        for (r in related(note, notes, tags, 8, 0.12)) for (t in r.note.tagIds) if (t !in note.tagIds) score[t] = (score[t] ?: 0.0) + r.score
        val words = tokenize(fullText(note)).toSet()
        for (t in tags) if (t.id !in note.tagIds && tokenize(t.name).any { it in words }) score[t.id] = (score[t.id] ?: 0.0) + 0.5
        val byId = tags.associateBy { it.id }
        return score.entries.filter { it.key in byId && it.value >= 0.2 }.sortedByDescending { it.value }.take(limit).map { byId.getValue(it.key) }
    }

    // ---------------- Entities ----------------
    data class Entities(
        val people: List<String> = emptyList(),
        val places: List<String> = emptyList(),
        val dates: List<String> = emptyList(),
        val amounts: List<String> = emptyList(),
        val emails: List<String> = emptyList(),
        val phones: List<String> = emptyList(),
        val links: List<String> = emptyList(),
        val topics: List<String> = emptyList(),
    ) {
        val isEmpty: Boolean get() = listOf(people, places, dates, amounts, emails, phones, links, topics).all { it.isEmpty() }
    }

    private const val MONTH = "(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private val DATE_RES = listOf(
        Regex("\\b\\d{4}-\\d{2}-\\d{2}\\b"),
        Regex("\\b\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4}\\b"),
        Regex("\\b\\d{1,2}(?:st|nd|rd|th)?\\s+$MONTH\\.?(?:,?\\s+\\d{4})?\\b", RegexOption.IGNORE_CASE),
        Regex("\\b$MONTH\\.?\\s+\\d{1,2}(?:st|nd|rd|th)?(?:,?\\s+\\d{4})?\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:today|tomorrow|yesterday|tonight|(?:next|this|last)\\s+(?:week|month|year|monday|tuesday|wednesday|thursday|friday|saturday|sunday))\\b", RegexOption.IGNORE_CASE),
    )
    private val AMOUNT_RE = Regex("(?:₹|rs\\.?|inr|\\$|usd|€|eur|£|gbp)\\s?\\d[\\d,]*(?:\\.\\d{1,2})?|\\b\\d[\\d,]*(?:\\.\\d{1,2})?\\s?(?:₹|rs|inr|usd|eur|gbp|dollars|rupees|euros|pounds)\\b", RegexOption.IGNORE_CASE)
    private val EMAIL_RE = Regex("\\b[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+\\b")
    private val PHONE_RE = Regex("(?:\\+\\d{1,3}[\\s-]?)?(?:\\(\\d{2,5}\\)[\\s-]?)?\\d{3,5}[\\s-]?\\d{3,4}[\\s-]?\\d{0,4}")
    private val URL_RE = Regex("\\bhttps?://[^\\s<>()]*[^\\s<>().,;:!?'\"]", RegexOption.IGNORE_CASE)
    private val MENTION_RE = Regex("(?:^|[^\\w@])@(\\p{L}[\\p{L}\\p{N}_.-]*)")
    private val PLACE_RE = Regex("\\b(?:in|at|to|from|near|visit(?:ing)?)\\s+(\\p{Lu}[\\p{L}'-]+(?:\\s+(?:\\p{Lu}[\\p{L}'-]+|of|de|la|del))*)")
    private val TITLE_NAME_RE = Regex("\\b(?:[Mm]rs?|[Mm]s|[Dd]r|[Pp]rof)\\.?\\s+(\\p{Lu}[\\p{L}'-]+(?:\\s+\\p{Lu}[\\p{L}'-]+)?)")
    private val VERB_NAME_RE = Regex("\\b(?:with|met|call|called|email|emailed|ask|asked|tell|told|meet|meeting|from)\\s+(\\p{Lu}[\\p{Ll}'-]+(?:\\s+\\p{Lu}[\\p{Ll}'-]+)?)")
    private val NOT_NAMES = setOf(
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "january", "february", "march", "april", "may",
        "june", "july", "august", "september", "october", "november", "december", "today", "tomorrow", "the", "google", "mykeep",
        "dr", "mr", "mrs", "ms", "prof",
    )

    private fun uniq(xs: List<String>, limit: Int = 12): List<String> {
        val seen = HashSet<String>()
        val out = mutableListOf<String>()
        for (x in xs) {
            val t = x.trim().trimEnd('.', ',', ';', ':')
            if (t.isEmpty() || !seen.add(t.lowercase())) continue
            out += t
            if (out.size >= limit) break
        }
        return out
    }

    private fun firstWord(s: String) = s.lowercase().split(Regex("\\s+")).first()

    /** People, places, dates, amounts, emails, phone numbers, links and topics mentioned in [text]. */
    fun extractEntities(text: String, topicCount: Int = 5): Entities {
        val emails = uniq(EMAIL_RE.findAll(text).map { it.value }.toList())
        val links = uniq(URL_RE.findAll(text).map { it.value }.toList())
        val plain = text.replace(URL_RE, " ; ").replace(EMAIL_RE, " ; ")
        val dates = uniq(DATE_RES.flatMap { re -> re.findAll(plain).map { it.value }.toList() })
        val amounts = uniq(AMOUNT_RE.findAll(plain).map { it.value }.toList())
        val dateText = dates.map { it.lowercase() }.toSet()
        val phones = uniq(PHONE_RE.findAll(plain).map { it.value.trim() }.filter { p ->
            val digits = p.count { it.isDigit() }
            digits in 8..15 && p.lowercase() !in dateText && !Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(p)
        }.toList())
        val people = uniq(
            (MENTION_RE.findAll(plain).map { it.groupValues[1] } +
                TITLE_NAME_RE.findAll(plain).map { it.groupValues[1] } +
                VERB_NAME_RE.findAll(plain).map { it.groupValues[1] }).filter { firstWord(it) !in NOT_NAMES }.toList(),
        )
        val peopleSet = people.map { it.lowercase() }.toSet()
        val places = uniq(PLACE_RE.findAll(plain).map { it.groupValues[1] }.filter { firstWord(it) !in NOT_NAMES && it.lowercase() !in peopleSet }.toList())
        val freq = tokenize(plain).filter { it.length >= 4 && !it.all { c -> c.isDigit() } }.groupingBy { it }.eachCount()
        val topics = freq.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(topicCount).map { it.key }
        return Entities(people, places, dates, amounts, emails, phones, links, topics)
    }

    // ---------------- Knowledge graph ----------------
    enum class EdgeKind(val rank: Int) { TAG(1), SIMILAR(2), LINK(3) }
    data class GraphNode(val id: String, val title: String, val x: Int, val y: Int, val degree: Int, val colorKey: String)
    data class GraphEdge(val from: String, val to: String, val kind: EdgeKind, val weight: Double)
    data class Graph(val nodes: List<GraphNode>, val edges: List<GraphEdge>)

    /** Notes and how they connect: [[links]], the two strongest similarities per note and shared tags; laid out deterministically. */
    fun buildGraph(notes: List<INote>, similar: Boolean = true, tags: Boolean = true, maxNodes: Int = 150): Graph {
        val pool = readable(notes).filter { !it.isArchived && it.sourceFingerprint != HABIT && it.sourceFingerprint != CLIPBOARD }
            .sortedByDescending { it.updatedAt }.take(maxNodes)
        val ids = pool.map { it.id }.toSet()
        val edges = LinkedHashMap<String, GraphEdge>()
        fun add(a: String, b: String, kind: EdgeKind, weight: Double) {
            if (a == b) return
            val (x, y) = if (a < b) a to b else b to a
            val key = "$x|$y"
            val prev = edges[key]
            if (prev == null || kind.rank > prev.kind.rank) edges[key] = GraphEdge(x, y, kind, round3(max(weight, prev?.weight ?: 0.0)))
        }
        val titled = pool.filter { it.title.isNotBlank() }.sortedByDescending { it.updatedAt }
        for (n in pool) {
            for (t in NoteLinks.extractLinkTargets((listOf(n.body) + n.items.map { it.first }).joinToString("\n"))) {
                val target = titled.firstOrNull { NoteLinks.normalize(it.title) == NoteLinks.normalize(t) }
                if (target != null && target.id in ids) add(n.id, target.id, EdgeKind.LINK, 1.0)
            }
        }
        if (tags) {
            val byTag = LinkedHashMap<String, MutableList<String>>()
            for (n in pool) for (t in n.tagIds) byTag.getOrPut(t) { mutableListOf() } += n.id
            for (members in byTag.values) {
                if (members.size > 12) continue
                for (i in members.indices) for (j in i + 1 until members.size) add(members[i], members[j], EdgeKind.TAG, 0.4)
            }
        }
        if (similar && pool.size > 1) {
            val vecs = tfidf(pool)
            for (n in pool) {
                pool.filter { it.id != n.id }.map { it to cosine(vecs.getValue(n.id), vecs.getValue(it.id)) }
                    .filter { it.second >= 0.2 }.sortedByDescending { it.second }.take(2)
                    .forEach { (o, s) -> add(n.id, o.id, EdgeKind.SIMILAR, s) }
            }
        }
        val edgeList = edges.values.sortedBy { it.from + it.to }
        val degree = HashMap<String, Int>()
        for (e in edgeList) { degree[e.from] = (degree[e.from] ?: 0) + 1; degree[e.to] = (degree[e.to] ?: 0) + 1 }
        val pos = layout(pool.map { it.id }, edgeList)
        return Graph(pool.map { n -> val p = pos.getValue(n.id); GraphNode(n.id, noteTitle(n), p.first, p.second, degree[n.id] ?: 0, n.colorKey) }, edgeList)
    }

    /** Fruchterman–Reingold layout from fixed spiral starting points, so it looks the same every time. */
    fun layout(ids: List<String>, edges: List<GraphEdge>, size: Double = 1000.0, iterations: Int = 120): Map<String, Pair<Int, Int>> {
        val n = ids.size
        val px = DoubleArray(n)
        val py = DoubleArray(n)
        for (i in 0 until n) {
            val a = i * 2.399963
            val r = (size / 2.4) * sqrt((i + 0.5) / max(1, n))
            px[i] = size / 2 + r * cos(a)
            py[i] = size / 2 + r * sin(a)
        }
        val index = ids.withIndex().associate { it.value to it.index }
        val k = sqrt(size * size / max(1, n)) * 0.6
        var temp = size / 10
        if (n > 1) repeat(iterations) {
            val dx = DoubleArray(n)
            val dy = DoubleArray(n)
            for (i in 0 until n) for (j in i + 1 until n) {
                val ddx = px[i] - px[j]
                val ddy = py[i] - py[j]
                val d = max(0.01, hypot(ddx, ddy))
                val f = k * k / d
                dx[i] += ddx / d * f; dy[i] += ddy / d * f
                dx[j] -= ddx / d * f; dy[j] -= ddy / d * f
            }
            for (e in edges) {
                val i = index.getValue(e.from)
                val j = index.getValue(e.to)
                val ddx = px[i] - px[j]
                val ddy = py[i] - py[j]
                val d = max(0.01, hypot(ddx, ddy))
                val f = d * d / k * (if (e.kind == EdgeKind.LINK) 1.0 else 0.5)
                dx[i] -= ddx / d * f; dy[i] -= ddy / d * f
                dx[j] += ddx / d * f; dy[j] += ddy / d * f
            }
            for (i in 0 until n) {
                dx[i] += (size / 2 - px[i]) * 0.02 * k / 10
                dy[i] += (size / 2 - py[i]) * 0.02 * k / 10
                val d = max(0.01, hypot(dx[i], dy[i]))
                val step = min(d, temp)
                px[i] = min(size - 20, max(20.0, px[i] + dx[i] / d * step))
                py[i] = min(size - 20, max(20.0, py[i] + dy[i] / d * step))
            }
            temp *= 0.96
        }
        // Round half up like JavaScript's Math.round, so both apps place dots identically.
        return ids.withIndex().associate { (i, id) -> id to (floor(px[i] + 0.5).toInt() to floor(py[i] + 0.5).toInt()) }
    }

    // ---------------- Search ----------------
    data class ParsedSearch(val terms: List<String>, val phrases: List<String>, val everywhere: Boolean, val text: String) {
        val isEmpty: Boolean get() = terms.isEmpty() && phrases.isEmpty()
    }

    private val PHRASE_RE = Regex("\"([^\"]+)\"")
    private val IN_ALL_RE = Regex("(^|\\s)in:(all|everywhere)\\b", RegexOption.IGNORE_CASE)

    /** `"exact phrase"` must appear as written; `in:all` also searches Archive and Trash. */
    fun parseSearch(query: String): ParsedSearch {
        val phrases = PHRASE_RE.findAll(query).map { it.groupValues[1].trim().lowercase() }.filter { it.isNotEmpty() }.toList()
        val withoutPhrases = query.replace(PHRASE_RE, " ")
        val everywhere = IN_ALL_RE.containsMatchIn(withoutPhrases)
        val terms = withoutPhrases.replace(IN_ALL_RE, " ").lowercase().split(Regex("\\s+")).map { it.replace("\"", "") }.filter { it.isNotEmpty() }
        return ParsedSearch(terms, phrases, everywhere, query.trim())
    }

    fun matchesSearch(n: INote, s: ParsedSearch, extra: String = ""): Boolean {
        if (s.isEmpty) return true
        val hay = (fullText(n) + "\n" + extra).lowercase()
        val flat = hay.replace(Regex("\\s+"), " ")
        return s.terms.all { hay.contains(it) } && s.phrases.all { flat.contains(it.replace(Regex("\\s+"), " ")) }
    }

    fun pushRecentSearch(recent: List<String>, query: String, max: Int = 10): List<String> {
        val q = query.trim()
        if (q.length < 2) return recent
        return (listOf(q) + recent.filter { !it.equals(q, ignoreCase = true) }).take(max)
    }

    enum class SuggestionKind { RECENT, TAG, TITLE, WORD }
    data class Suggestion(val kind: SuggestionKind, val text: String)

    fun searchSuggestions(query: String, notes: List<INote>, tags: List<TagEntity>, recent: List<String>, limit: Int = 8): List<Suggestion> {
        val q = query.trim().lowercase()
        val out = mutableListOf<Suggestion>()
        val seen = HashSet<String>()
        fun push(kind: SuggestionKind, text: String) {
            val k = text.lowercase()
            if (k == q || out.size >= limit || !seen.add(k)) return
            out += Suggestion(kind, text)
        }
        for (r in recent) if (q.isEmpty() || r.lowercase().startsWith(q) || r.lowercase().contains(" $q")) push(SuggestionKind.RECENT, r)
        if (q.isEmpty()) return out
        for (t in tags) if (t.name.lowercase().startsWith(q)) push(SuggestionKind.TAG, t.name)
        val readableNotes = readable(notes)
        for (n in readableNotes.sortedByDescending { it.updatedAt }) {
            val t = n.title.trim()
            if (t.isNotEmpty() && t.lowercase().split(Regex("\\s+")).any { it.startsWith(q) }) push(SuggestionKind.TITLE, t)
        }
        val last = q.split(Regex("\\s+")).last()
        if (last.length >= 2) {
            val freq = HashMap<String, Int>()
            for (n in readableNotes) for (w in fullText(n).lowercase().split(SPLIT)) if (w.length > last.length && w.startsWith(last)) freq[w] = (freq[w] ?: 0) + 1
            val prefix = q.dropLast(last.length)
            freq.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).forEach { push(SuggestionKind.WORD, prefix + it.key) }
        }
        return out
    }

    // ---------------- Receipts ----------------
    data class Receipt(val merchant: String, val date: String?, val total: String?, val currency: String?)

    private const val RECEIPT_ALT = "total|subtotal|sub-total|amount due|grand total|tax|gst|vat|cgst|sgst|invoice|receipt|bill no|cash|change|card|qty|paid"
    private val RECEIPT_WORDS = Regex("\\b($RECEIPT_ALT)\\b", RegexOption.IGNORE_CASE)
    private val MONEY_RE = Regex("(₹|rs\\.?|inr|\\$|usd|€|eur|£|gbp)?\\s?(\\d{1,3}(?:[,\\s]\\d{3})+(?:\\.\\d{2})|\\d+\\.\\d{2}|\\d+)\\b", RegexOption.IGNORE_CASE)
    private val TOTAL_LINE = Regex("\\b(grand total|total|amount due|amount payable|net amount|balance due)\\b", RegexOption.IGNORE_CASE)
    private val SUBTOTAL = Regex("\\bsub-?total\\b", RegexOption.IGNORE_CASE)

    private data class Money(val cur: String?, val value: Double, val raw: String)

    fun parseReceipt(text: String): Receipt? {
        val hits = RECEIPT_WORDS.findAll(text).map { it.groupValues[1].lowercase() }.toSet()
        if (hits.size < 2) return null
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val merchant = lines.firstOrNull { Regex("\\p{L}{3}").containsMatchIn(it) && !RECEIPT_WORDS.containsMatchIn(it) && !it.first().isDigit() }?.take(60).orEmpty()
        val date = DATE_RES.take(4).firstNotNullOfOrNull { it.find(text)?.value }
        fun amounts(l: String) = MONEY_RE.findAll(l).mapNotNull { m ->
            val cur = m.groups[1]?.value?.takeIf { it.isNotEmpty() }
            val raw = m.groupValues[2]
            val v = raw.replace(Regex("[,\\s]"), "").toDoubleOrNull()
            if (v == null || !(raw.contains('.') || cur != null)) null else Money(cur, v, raw)
        }.toList()
        var best: Money? = null
        for (l in lines) {
            if (!TOTAL_LINE.containsMatchIn(l) || SUBTOTAL.containsMatchIn(l)) continue
            val a = amounts(l).lastOrNull()
            if (a != null && (best == null || a.value >= best.value)) best = a
        }
        if (best == null) for (l in lines) for (a in amounts(l)) if (best == null || a.value > best!!.value) best = a
        val b = best ?: return null
        val cur = b.cur ?: MONEY_RE.findAll(text).firstNotNullOfOrNull { it.groups[1]?.value?.takeIf { v -> v.isNotEmpty() } }
        return Receipt(merchant, date, String.format(java.util.Locale.US, "%.2f", b.value), cur?.let { normalizeCurrency(it) })
    }

    private fun normalizeCurrency(c: String): String = when (c.lowercase().replace(".", "")) {
        "rs", "inr", "₹" -> "₹"
        "usd", "$" -> "$"
        "eur", "€" -> "€"
        "gbp", "£" -> "£"
        else -> c
    }

    fun receiptTitle(r: Receipt): String =
        listOf(r.merchant.ifEmpty { "Receipt" }, r.total?.let { "${r.currency.orEmpty()}$it" }.orEmpty(), r.date.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")

    // ---------------- Dates ----------------
    fun dayKey(ms: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        return "%04d-%02d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }
    private fun addDays(ms: Long, days: Int): Long = Calendar.getInstance().apply { timeInMillis = ms; add(Calendar.DAY_OF_MONTH, days) }.timeInMillis
    private fun startOfDay(ms: Long): Long = Calendar.getInstance().apply {
        timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    private val DAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    // ---------------- Habits ----------------
    const val HABIT = "habit"
    private val HABIT_LINE = Regex("^\\s*(?:[-*✓]\\s*)?(\\d{4}-\\d{2}-\\d{2})\\b")

    fun isHabit(n: INote) = n.sourceFingerprint == HABIT && !n.isTrashed

    fun habitDays(body: String): Set<String> = body.lines().mapNotNull { HABIT_LINE.find(it)?.groupValues?.get(1) }.toSet()

    /** The body with [key] ticked or unticked; other lines are kept, days newest first. */
    fun toggleHabitDay(body: String, key: String): String {
        val days = habitDays(body).toMutableSet()
        if (!days.remove(key)) days += key
        val other = body.split('\n').filter { it.isNotBlank() && !HABIT_LINE.containsMatchIn(it) }
        return (other + days.sortedDescending().map { "✓ $it" }).joinToString("\n")
    }

    data class HabitStats(val current: Int, val longest: Int, val doneToday: Boolean, val last30: Int)

    fun habitStats(days: Set<String>, now: Long = System.currentTimeMillis()): HabitStats {
        val today = dayKey(now)
        var current = 0
        var cursor = if (today in days) now else addDays(now, -1)
        while (dayKey(cursor) in days) { current++; cursor = addDays(cursor, -1) }
        var longest = 0
        var run = 0
        var prev: String? = null
        for (d in days.sorted()) {
            val (y, m, dd) = d.split('-').map { it.toInt() }
            val noon = Calendar.getInstance().apply { set(y, m - 1, dd, 12, 0, 0) }.timeInMillis
            run = if (prev != null && dayKey(addDays(noon, -1)) == prev) run + 1 else 1
            longest = max(longest, run)
            prev = d
        }
        val last30 = (0 until 30).count { dayKey(addDays(now, -it)) in days }
        return HabitStats(current, longest, today in days, last30)
    }

    /** Day keys for [weeks] columns ending this week (Monday first), oldest first. */
    fun habitGrid(weeks: Int = 12, now: Long = System.currentTimeMillis()): List<List<String>> {
        val today = startOfDay(now)
        val dow = Calendar.getInstance().apply { timeInMillis = today }.get(Calendar.DAY_OF_WEEK) - 1 // 0 = Sunday
        val mondayOffset = (dow + 6) % 7
        val start = addDays(today, -mondayOffset - (weeks - 1) * 7)
        return (0 until weeks).map { w -> (0 until 7).map { i -> dayKey(addDays(start, w * 7 + i)) } }
    }

    // ---------------- Journal ----------------
    fun journalKey(now: Long = System.currentTimeMillis()) = "journal:${dayKey(now)}"
    fun isJournal(fingerprint: String?) = fingerprint?.startsWith("journal:") == true
    fun journalTitle(now: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        return "Journal · ${DAYS[c.get(Calendar.DAY_OF_WEEK) - 1]}, ${c.get(Calendar.DAY_OF_MONTH)} ${MONTHS[c.get(Calendar.MONTH)]} ${c.get(Calendar.YEAR)}"
    }
    private val PROMPTS = listOf(
        "What went well today?", "What is on your mind?", "What did you learn today?", "What are you grateful for?",
        "What would make tomorrow great?", "Who did you talk to today, and what stood out?", "What drained or energised you today?",
    )
    fun journalPrompt(now: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val utc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear(); set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
        }
        val dayNumber = Math.floorDiv(utc.timeInMillis, 86_400_000L)
        return PROMPTS[Math.floorMod(dayNumber, PROMPTS.size.toLong()).toInt()]
    }

    // ---------------- Random and resurfaced ----------------
    private fun hash32(s: String): Long {
        var h = 0x811c9dc5L.toInt()
        for (ch in s) { h = h xor ch.code; h *= 0x01000193 }
        return h.toLong() and 0xffffffffL
    }

    private fun discoverable(notes: List<INote>) = readable(notes).filter { !isHabit(it) && fullText(it).isNotBlank() }

    fun randomNote(notes: List<INote>, rand: Double = Math.random(), excludeId: String? = null): INote? {
        val pool = discoverable(notes).filter { it.id != excludeId }
        return if (pool.isEmpty()) null else pool[(floor(rand * pool.size).toInt()) % pool.size]
    }

    /** One note older than 30 days and not opened in the last week; the same all day. */
    fun resurfacedNote(notes: List<INote>, now: Long = System.currentTimeMillis()): INote? {
        val cutoff = now - 30L * 86_400_000L
        val recent = now - 7L * 86_400_000L
        val pool = discoverable(notes).filter { it.createdAt < cutoff && it.lastOpenedAt < recent && it.sourceFingerprint?.startsWith("daily:") != true }
            .sortedBy { it.id }
        return if (pool.isEmpty()) null else pool[(hash32(dayKey(now)) % pool.size).toInt()]
    }

    // ---------------- Follow-ups ----------------
    data class FollowUp(val id: String, val label: String, val at: Long)

    fun followUpOptions(now: Long = System.currentTimeMillis()): List<FollowUp> {
        fun at9(days: Int) = Calendar.getInstance().apply {
            timeInMillis = addDays(now, days); set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return listOf(FollowUp("3d", "Follow up in 3 days", at9(3)), FollowUp("1w", "Follow up in 1 week", at9(7)), FollowUp("2w", "Follow up in 2 weeks", at9(14)))
    }

    // ---------------- Statistics ----------------
    data class Bar(val label: String, val count: Int)
    data class Stats(
        val total: Int, val checklists: Int, val archived: Int, val words: Int, val attachments: Int, val createdThisMonth: Int,
        val perMonth: List<Bar>, val perWeekday: List<Bar>, val topTags: List<Bar>, val currentStreak: Int, val longestStreak: Int, val activeDays: Int,
    )

    fun stats(notes: List<INote>, tags: List<TagEntity>, now: Long = System.currentTimeMillis()): Stats {
        val live = notes.filter { !it.isTrashed }
        val readableNotes = live.filter { !it.isPrivate }
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val months = (0 until 12).map { i ->
            val m = Calendar.getInstance().apply { clear(); set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), 1); add(Calendar.MONTH, i - 11) }
            Triple("${MONTHS[m.get(Calendar.MONTH)]} ${m.get(Calendar.YEAR).toString().takeLast(2)}", m.get(Calendar.YEAR) * 12 + m.get(Calendar.MONTH), intArrayOf(0))
        }
        val weekday = IntArray(7)
        val days = HashSet<String>()
        for (n in live) {
            val cc = Calendar.getInstance().apply { timeInMillis = n.createdAt }
            months.firstOrNull { it.second == cc.get(Calendar.YEAR) * 12 + cc.get(Calendar.MONTH) }?.let { it.third[0]++ }
            for (t in setOf(n.createdAt, n.updatedAt)) {
                if (t <= 0) continue
                val dow = Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.DAY_OF_WEEK) - 1
                weekday[(dow + 6) % 7]++
                days += dayKey(t)
            }
        }
        val tagCount = HashMap<String, Int>()
        for (n in live) for (t in n.tagIds) tagCount[t] = (tagCount[t] ?: 0) + 1
        val tagName = tags.associate { it.id to it.name }
        val streak = habitStats(days, now)
        val monthStart = Calendar.getInstance().apply { clear(); set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), 1) }.timeInMillis
        return Stats(
            total = live.count { !it.isArchived },
            checklists = live.count { it.isChecklist },
            archived = live.count { it.isArchived },
            words = readableNotes.sumOf { n -> fullText(n).split(Regex("\\s+")).count { it.isNotEmpty() } },
            attachments = live.sumOf { it.attachmentCount },
            createdThisMonth = live.count { it.createdAt >= monthStart },
            perMonth = months.map { Bar(it.first, it.third[0]) },
            perWeekday = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").mapIndexed { i, l -> Bar(l, weekday[i]) },
            topTags = tagCount.entries.filter { it.key in tagName }.sortedByDescending { it.value }.take(5).map { Bar(tagName.getValue(it.key), it.value) },
            currentStreak = streak.current,
            longestStreak = streak.longest,
            activeDays = days.size,
        )
    }

    // ---------------- Daily summary and dashboard ----------------
    data class DailySummary(val dueToday: List<INote>, val overdue: List<INote>, val openTasks: List<Pair<INote, String>>, val habitsLeft: List<INote>)

    fun dailySummary(notes: List<INote>, now: Long = System.currentTimeMillis()): DailySummary {
        val live = notes.filter { !it.isTrashed && !it.isArchived }
        val start = startOfDay(now)
        val end = addDays(start, 1)
        val due = live.filter { it.reminderTimeMillis != null && it.doneAt == null }
        val daily = live.firstOrNull { it.sourceFingerprint == "daily:${dayKey(now)}" }
        return DailySummary(
            dueToday = due.filter { it.reminderTimeMillis!! in start until end }.sortedBy { it.reminderTimeMillis },
            overdue = due.filter { it.reminderTimeMillis!! < start }.sortedByDescending { it.reminderTimeMillis }.take(10),
            openTasks = daily?.items?.filter { !it.second && it.first.isNotBlank() }?.map { daily to it.first }.orEmpty(),
            habitsLeft = live.filter { isHabit(it) && dayKey(now) !in habitDays(it.body) },
        )
    }

    enum class DashboardCard(val label: String) {
        TODAY("Today"), HABITS("Habits"), JOURNAL("Journal"), RESURFACED("From your notes"), STATS("Statistics"), RECENT("Recently edited"), PINNED("Pinned")
    }

    /** The saved card order (comma-separated names), unknown cards dropped; null means all, in the default order. */
    fun normalizeDashboard(saved: String?): List<DashboardCard> =
        if (saved == null) DashboardCard.entries.toList()
        else saved.split(',').mapNotNull { s -> DashboardCard.entries.firstOrNull { it.name == s.trim().uppercase() } }.distinct()

    fun moveCard(cards: List<DashboardCard>, card: DashboardCard, delta: Int): List<DashboardCard> {
        val i = cards.indexOf(card)
        val j = i + delta
        if (i < 0 || j < 0 || j >= cards.size) return cards
        return cards.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
    }

    // ---------------- Covers ----------------
    /** Gradient covers, as ARGB pairs, matching the web's COVER_GRADIENTS. */
    val COVER_GRADIENTS: Map<String, Pair<Long, Long>> = linkedMapOf(
        "sunrise" to (0xFFF6D365 to 0xFFFDA085),
        "ocean" to (0xFF89F7FE to 0xFF66A6FF),
        "forest" to (0xFFA8E063 to 0xFF56AB2F),
        "dusk" to (0xFFC471F5 to 0xFFFA71CD),
        "slate" to (0xFFBDC3C7 to 0xFF2C3E50),
        "sand" to (0xFFE6DADA to 0xFFD3B88C),
    )

    sealed class Cover {
        data class Image(val attachmentId: String) : Cover()
        data class Gradient(val name: String, val colors: Pair<Long, Long>) : Cover()
    }

    fun parseCover(raw: String?, attachmentIds: Collection<String>? = null): Cover? = when {
        raw == null -> null
        raw.startsWith("img:") -> raw.removePrefix("img:").takeIf { attachmentIds == null || it in attachmentIds }?.let { Cover.Image(it) }
        raw.startsWith("grad:") -> COVER_GRADIENTS[raw.removePrefix("grad:")]?.let { Cover.Gradient(raw.removePrefix("grad:"), it) }
        else -> null
    }

    // ---------------- Custom order ----------------
    fun orderBetween(before: Double?, after: Double?): Double = when {
        before == null && after == null -> 0.0
        before == null -> after!! - 1
        after == null -> before + 1
        else -> (before + after) / 2
    }

    // ---------------- Cross-device clipboard ----------------
    const val CLIPBOARD = "clipboard"
    const val CLIP_SEPARATOR = "\n\n---\n\n"

    fun addClip(body: String, text: String, device: String, now: Long = System.currentTimeMillis(), max: Int = 20): String {
        val clips = body.split(CLIP_SEPARATOR).filter { it.isNotBlank() }
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val head = "From $device · ${dayKey(now)} %02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
        return (listOf("$head\n${text.trim()}") + clips).take(max).joinToString(CLIP_SEPARATOR)
    }

    fun latestClip(body: String): Pair<String, String>? {
        val first = body.split(CLIP_SEPARATOR).firstOrNull { it.isNotBlank() } ?: return null
        val lines = first.split('\n')
        return lines.first() to lines.drop(1).joinToString("\n").trim()
    }

    // ---------------- Map ----------------
    const val TILE_SIZE = 256

    fun project(lat: Double, lng: Double, zoom: Int): Pair<Double, Double> {
        val scale = TILE_SIZE * 2.0.pow(zoom)
        val s = sin(max(-85.0, min(85.0, lat)) * PI / 180)
        return ((lng + 180) / 360 * scale) to ((0.5 - ln((1 + s) / (1 - s)) / (4 * PI)) * scale)
    }

    data class MapPoint(val id: String, val lat: Double, val lng: Double, val title: String)

    fun mapPoints(notes: List<INote>): List<MapPoint> = readable(notes)
        .filter { it.locationLat != null && it.locationLng != null && !(it.locationLat == 0.0 && it.locationLng == 0.0) }
        .map { MapPoint(it.id, it.locationLat!!, it.locationLng!!, noteTitle(it)) }

    data class MapView(val zoom: Int, val cx: Double, val cy: Double)

    fun fitMap(points: List<MapPoint>, width: Double, height: Double, padding: Double = 40.0, maxZoom: Int = 16): MapView {
        if (points.isEmpty()) return MapView(2, TILE_SIZE * 2.0, TILE_SIZE * 2.0)
        for (z in maxZoom downTo 1) {
            val px = points.map { project(it.lat, it.lng, z) }
            val xs = px.map { it.first }
            val ys = px.map { it.second }
            if (xs.max() - xs.min() <= width - 2 * padding && ys.max() - ys.min() <= height - 2 * padding) {
                return MapView(z, (xs.max() + xs.min()) / 2, (ys.max() + ys.min()) / 2)
            }
        }
        val p = project(points[0].lat, points[0].lng, 1)
        return MapView(1, p.first, p.second)
    }

    data class Tile(val x: Int, val y: Int, val left: Int, val top: Int, val url: String)

    fun visibleTiles(v: MapView, width: Double, height: Double): List<Tile> {
        val n = 1 shl v.zoom
        val x0 = floor((v.cx - width / 2) / TILE_SIZE).toInt()
        val x1 = kotlin.math.ceil((v.cx + width / 2) / TILE_SIZE).toInt() - 1
        val y0 = max(0, floor((v.cy - height / 2) / TILE_SIZE).toInt())
        val y1 = min(n - 1, kotlin.math.ceil((v.cy + height / 2) / TILE_SIZE).toInt() - 1)
        val out = mutableListOf<Tile>()
        for (x in x0..x1) for (y in y0..y1) {
            val wx = Math.floorMod(x, n)
            out += Tile(x, y, floor(x * TILE_SIZE - (v.cx - width / 2) + 0.5).toInt(), floor(y * TILE_SIZE - (v.cy - height / 2) + 0.5).toInt(), "https://tile.openstreetmap.org/${v.zoom}/$wx/$y.png")
        }
        return out
    }

}
