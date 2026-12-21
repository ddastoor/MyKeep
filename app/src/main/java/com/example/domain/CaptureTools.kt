package com.example.domain

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Base64
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.Deflater
import java.util.zip.Inflater

/*
 * Messaging and capture helpers, the same as the web app's src/domain/capture.ts: WhatsApp lists
 * and replies, WhatsApp chat exports, tap-to-act text, Google Maps places, slash commands,
 * expiry dates, "On this day" and share-by-QR payloads. Keep the two files in step;
 * CaptureToolsTest.kt and capture.test.ts use the same cases.
 */
object CaptureTools {

    // ------------------------------------------------------------------ 1. WhatsApp lists

    const val BOX_OPEN = "☐"
    const val BOX_TICKED = "☑"

    data class Item(val id: String, val text: String, val isChecked: Boolean, val indentLevel: Int = 0)

    fun checklistToWhatsApp(title: String, items: List<Item>): String {
        val lines = items.filter { it.text.isNotBlank() }.map {
            "    ".repeat(it.indentLevel.coerceAtLeast(0)) + (if (it.isChecked) BOX_TICKED else BOX_OPEN) + " " + it.text.trim()
        }
        val head = if (title.isNotBlank()) "*${title.trim()}*\n" else ""
        return head + lines.joinToString("\n")
    }

    fun noteToWhatsApp(title: String, body: String, noteType: String, checklist: List<ChecklistItemEntity>): String {
        if (noteType == NoteType.CHECKLIST || checklist.isNotEmpty()) {
            val list = checklistToWhatsApp(title, checklist.sortedBy { it.sortOrder }.map { Item(it.id, it.text, it.isChecked, it.indentLevel) })
            return if (body.isNotBlank()) "$list\n\n${body.trim()}" else list
        }
        return listOf(if (title.isNotBlank()) "*${title.trim()}*" else "", body.trim()).filter { it.isNotEmpty() }.joinToString("\n")
    }

    fun noteToWhatsApp(d: NoteWithDetails): String = noteToWhatsApp(d.note.title, d.note.body, d.note.noteType, d.checklistItems)

    fun whatsAppSendUrl(text: String, phone: String? = null): String =
        "https://wa.me/${phone?.let { whatsAppNumber(it) } ?: ""}?text=${encode(text)}"

    private val TICK_MARKS = Regex("""^(?:[☑✅✔✓☒]|\[[xX]]|\(x\)|\+)\s*""")
    private val OPEN_MARKS = Regex("""^(?:[☐⬜□◻]|\[ ]|-\s*\[ ])\s*""")
    private val DONE_WORDS = Regex("""^(?:done|got|bought|picked up|picked|ticked|tick|check(?:ed)?|have|finished|completed|added)\b[\s:,-]*""", RegexOption.IGNORE_CASE)
    private val DONE_SUFFIX = Regex("""[\s,-]*(?:done|got it|bought|✅|✔️?|✓|☑️?)\s*$""", RegexOption.IGNORE_CASE)
    private val WHATSAPP_PREFIX = Regex("""^\u200e?\[?\d{1,4}[/.-]\d{1,2}[/.-]\d{1,4},?\s+\d{1,2}[:.]\d{2}(?:[:.]\d{2})?(?:\s?[apAP]\.?\s?[mM]\.?)?]?\s*(?:-\s*)?(?:[^:]{1,40}:\s)?""")
    private val SPLIT_PARTS = Regex("""\s*(?:,|;|&|\+|\band\b|\balso\b)\s*""", RegexOption.IGNORE_CASE)

    fun normalizeItem(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFKD)
            .replace(Regex("[\\u0300-\\u036f]"), "")
            .replace(Regex("[*_~`\"'’.!?]"), "")
            .replace(Regex("\\s+"), " ").trim()

    private fun singular(w: String) = w.replace(Regex("(?:es|s)$"), "")

    private fun sameThing(phrase: String, item: String): Boolean {
        if (phrase.isEmpty() || item.isEmpty()) return false
        if (phrase == item || singular(phrase) == singular(item)) return true
        val short = if (phrase.length < item.length) phrase else item
        val long = if (phrase.length < item.length) item else phrase
        if (short.length < 3) return false
        return Regex("(^|\\W)" + Regex.escape(short) + "(es|s)?($|\\W)").containsMatchIn(long)
    }

    data class ReplyMatch(val itemId: String, val text: String, val phrase: String)

    /** Items a WhatsApp reply says are done; see capture.ts matchReply. */
    fun matchReply(reply: String, items: List<Item>): List<ReplyMatch> {
        val open = items.filter { !it.isChecked && it.text.isNotBlank() }
        val found = LinkedHashMap<String, ReplyMatch>()
        fun tryPhrase(phrase: String, exactOnly: Boolean) {
            val p = normalizeItem(phrase)
            if (p.isEmpty()) return
            for (it in open) {
                if (found.containsKey(it.id)) continue
                val t = normalizeItem(it.text)
                if (if (exactOnly) singular(p) == singular(t) else sameThing(p, t)) found[it.id] = ReplyMatch(it.id, it.text, phrase.trim())
            }
        }
        for (raw in reply.split(Regex("\\r?\\n"))) {
            var line = raw.replace(WHATSAPP_PREFIX, "").trim()
            if (line.isEmpty() || OPEN_MARKS.containsMatchIn(line)) continue
            var marked = false
            when {
                TICK_MARKS.containsMatchIn(line) -> { line = line.replace(TICK_MARKS, ""); marked = true }
                DONE_WORDS.containsMatchIn(line) -> { line = line.replace(DONE_WORDS, ""); marked = true }
                DONE_SUFFIX.containsMatchIn(line) -> { line = line.replace(DONE_SUFFIX, ""); marked = true }
            }
            if (line.isEmpty()) continue
            val parts = if (marked) line.split(SPLIT_PARTS) else listOf(line)
            for (part in parts) tryPhrase(part.replace(Regex("^(?:the|some|a|an)\\s+", RegexOption.IGNORE_CASE), ""), !marked)
        }
        return found.values.toList()
    }

    // ------------------------------------------------------------------ 2. WhatsApp chat export

    data class ChatMessage(val date: String, val time: String, val sender: String, val text: String)

    private const val DATE = """\d{1,4}[/.-]\d{1,2}[/.-]\d{1,4}"""
    private const val TIME = """\d{1,2}[:.]\d{2}(?:[:.]\d{2})?(?:\s?[apAP]\.?\s?[mM]\.?)?"""
    private val ANDROID_LINE = Regex("""^($DATE),?\s+($TIME)\s+-\s+(.*)$""")
    private val IOS_LINE = Regex("""^\[($DATE),?\s+($TIME)]\s+(.*)$""")
    private val SKIP_TEXT = Regex(
        """^(?:<media omitted>|<attached: .*>|.*\b(?:image|video|audio|sticker|gif|document) omitted|this message was deleted|you deleted this message|null|<this message was edited>|missed (?:voice|video) call)$""",
        RegexOption.IGNORE_CASE,
    )

    fun parseWhatsAppChat(raw: String): List<ChatMessage> {
        data class M(val date: String, val time: String, val sender: String, val text: StringBuilder)
        val out = mutableListOf<M>()
        var last: M? = null
        for (rawLine in raw.removePrefix("\uFEFF").split(Regex("\\r?\\n"))) {
            val line = rawLine.replace(Regex("[\\u200e\\u200f\\u202a-\\u202e]"), "")
            val m = ANDROID_LINE.find(line) ?: IOS_LINE.find(line)
            if (m != null) {
                val rest = m.groupValues[3]
                val colon = rest.indexOf(": ")
                if (colon <= 0 || colon > 60) { last = null; continue }
                last = M(m.groupValues[1], m.groupValues[2].replace(Regex("\\s+"), " "), rest.substring(0, colon).trim(), StringBuilder(rest.substring(colon + 2)))
                out += last
            } else {
                last?.text?.append('\n')?.append(line)
            }
        }
        return out.map { ChatMessage(it.date, it.time, it.sender, it.text.toString().replace(Regex("\\s*<This message was edited>\\s*$", RegexOption.IGNORE_CASE), "").trim()) }
            .filter { it.text.isNotEmpty() && !SKIP_TEXT.matches(it.text) }
    }

    fun chatNameFromFile(fileName: String): String =
        fileName.replace(Regex("\\.(txt|zip)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^WhatsApp Chat (?:with |- )?", RegexOption.IGNORE_CASE), "").trim()
            .ifEmpty { "WhatsApp chat" }

    fun chatToNoteBody(messages: List<ChatMessage>): String {
        val lines = mutableListOf<String>()
        var day = ""
        for (m in messages) {
            if (m.date != day) { if (lines.isNotEmpty()) lines += ""; lines += "### ${m.date}"; day = m.date }
            lines += "**${m.sender}** ${m.time}: ${m.text.replace("\n", "\n    ")}"
        }
        return lines.joinToString("\n")
    }

    data class ListLine(val text: String, val isChecked: Boolean)

    fun chatToChecklistItems(messages: List<ChatMessage>): List<ListLine> {
        val seen = HashSet<String>()
        val out = mutableListOf<ListLine>()
        for (m in messages) for (rawLine in m.text.split('\n')) {
            var line = rawLine.trim()
            var ticked = false
            if (TICK_MARKS.containsMatchIn(line)) { ticked = true; line = line.replace(TICK_MARKS, "") }
            line = line.replace(OPEN_MARKS, "").replace(Regex("^(?:[-*•·]|\\d+[.)])\\s+"), "").trim()
            val key = normalizeItem(line)
            if (key.isEmpty()) continue
            if (!seen.add(key)) {
                if (ticked) out.indexOfFirst { normalizeItem(it.text) == key }.takeIf { it >= 0 }?.let { out[it] = out[it].copy(isChecked = true) }
                continue
            }
            out += ListLine(line, ticked)
        }
        return out
    }

    // ------------------------------------------------------------------ 3. Tap-to-act text

    enum class ActionKind { PHONE, UPI, ADDRESS }
    data class TextAction(val kind: ActionKind, val value: String)

    private val UPI_HANDLES = ("okaxis okhdfcbank okicici oksbi ybl ibl axl paytm upi apl ptyes ptaxis pthdfc ptsbi icici hdfcbank sbi axisbank " +
        "kotak yesbank yesbankltd freecharge jupiteraxis fbl airtel waicici wahdfcbank waaxis wasbi idfcfirst idfcbank indus rbl federal " +
        "barodampay unionbankofindia pnb cnrb boi kbl kvb aubank equitas dbs hsbc sc citi citigold timecosmos abfspay axisb yapl rapl ikwik pockets ezeepay jio " +
        "superyes naviaxis slice tapicici kmbl postbank mahb ubi uboi allbank indianbank iob idbi cboi ucobank psb dlb tjsb dcb csbpay").split(" ").toSet()

    private val PHONE = Regex("""(?<![\w/@.:-])(\+?\d[\d ()-]{6,18}\d)(?![\w/@-]|\.\d)""")
    private val UPI = Regex("""(?<![\w.@-])([a-zA-Z0-9][a-zA-Z0-9._-]{1,255})@([a-zA-Z][a-zA-Z0-9]{1,30})(?![\w.@-]*\.[a-zA-Z]{2,})(?![\w@-])""")
    private val ADDRESS_WORDS = Regex(
        """\b(road|rd|street|st|avenue|ave|lane|ln|marg|nagar|sector|colony|layout|cross|main|floor|flat|apartment|apt|building|bldg|tower|block|society|chs|phase|plot|near|opp|opposite|behind|highway|hwy|boulevard|blvd|drive|dr|chowk|bazaar|bazar|gali|wadi|vihar|enclave|park|estate)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val PIN_OR_ZIP = Regex("""\b(\d{3}\s?\d{3}|\d{5}(?:-\d{4})?)\b""")

    private fun looksLikeDateOrTime(s: String) =
        Regex("""^\d{1,4}[-/.]\d{1,2}[-/.]\d{1,4}$""").matches(s.trim()) || Regex("""^\d{1,2}:\d{2}""").containsMatchIn(s.trim())

    /** Digits for wa.me: keeps a +country code; a bare 10-digit number is taken as Indian (+91). */
    fun whatsAppNumber(phone: String): String {
        val plus = phone.trim().startsWith("+")
        var digits = phone.filter { it.isDigit() }
        if (plus) return digits
        if (digits.startsWith("00")) return digits.substring(2)
        if (digits.length == 11 && digits.startsWith("0")) digits = digits.substring(1)
        if (digits.length == 10) return "91$digits"
        return digits
    }

    fun findActions(text: String, limit: Int = 6): List<TextAction> {
        data class F(val action: TextAction, val at: Int)
        val found = mutableListOf<F>()
        val seen = HashSet<String>()
        fun add(kind: ActionKind, value: String, at: Int) {
            val key = kind.name + ":" + if (kind == ActionKind.PHONE) value.filter { it.isDigit() }.takeLast(10) else value.lowercase()
            if (seen.add(key)) found += F(TextAction(kind, value), at)
        }
        for (m in UPI.findAll(text)) if (m.groupValues[2].lowercase() in UPI_HANDLES) add(ActionKind.UPI, "${m.groupValues[1]}@${m.groupValues[2]}", m.range.first)
        for (m in PHONE.findAll(text)) {
            val v = m.groupValues[1].trim()
            val digits = v.filter { it.isDigit() }
            if (digits.length < 8 || digits.length > 15 || looksLikeDateOrTime(v)) continue
            if (!v.startsWith("+") && digits.length < 10 && !Regex("[-() ]").containsMatchIn(v)) continue
            if (Regex("""^\d{3}\s\d{3}$""").matches(v)) continue
            add(ActionKind.PHONE, v, m.range.first)
        }
        var offset = 0
        for (rawLine in text.split('\n')) {
            val labelled = Regex("""^\s*(?:address|addr|location|venue)\s*[:-]""", RegexOption.IGNORE_CASE).containsMatchIn(rawLine)
            val clean = rawLine.replace(Regex("""^\s*(?:[-*•]|\d+[.)])\s+"""), "")
                .replace(Regex("""^\s*(?:address|addr|location|venue)\s*[:-]\s*""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("[*_`]"), "").trim()
            val hasWords = ADDRESS_WORDS.containsMatchIn(clean)
            val hasCode = PIN_OR_ZIP.containsMatchIn(clean) && Regex("[a-zA-Z]{3,}").containsMatchIn(clean)
            if (clean.length in 8..200 && !clean.contains(Regex("https?://")) &&
                (labelled || (hasWords && (hasCode || (clean.any { it.isDigit() } && clean.contains(',')))))
            ) add(ActionKind.ADDRESS, clean.replace(Regex("[\\s,]+$"), ""), offset)
            offset += rawLine.length + 1
        }
        return found.sortedBy { it.at }.take(limit).map { it.action }
    }

    fun mapsSearchUrl(q: String) = "https://www.google.com/maps/search/?api=1&query=${encode(q)}"

    fun directionsUrl(name: String?, address: String?, lat: Double?, lng: Double?): String {
        val dest = if (lat != null && lng != null) "${fmt(lat)},${fmt(lng)}" else listOfNotNull(name, address).filter { it.isNotBlank() }.joinToString(", ")
        return "https://www.google.com/maps/dir/?api=1&destination=${encode(dest)}"
    }

    fun upiPayUrl(id: String, name: String = "") = "upi://pay?pa=${encode(id)}${if (name.isNotEmpty()) "&pn=${encode(name)}" else ""}&cu=INR"

    // ------------------------------------------------------------------ 5. Google Maps places

    data class MapsPlace(val name: String, val address: String, val url: String, val lat: Double?, val lng: Double?)

    private val MAPS_URL = Regex(
        """https?://(?:maps\.app\.goo\.gl/\S+|goo\.gl/maps/\S+|(?:www\.)?google\.[a-z.]+/maps\S*|maps\.google\.[a-z.]+/\S*|g\.co/kgs/\S+)""",
        RegexOption.IGNORE_CASE,
    )

    fun parseMapsShare(text: String?, subject: String? = null): MapsPlace? {
        if (text == null) return null
        val m = MAPS_URL.find(text) ?: return null
        val url = m.value.replace(Regex("[).,]+$"), "")
        var lat: Double? = null
        var lng: Double? = null
        var name = ""
        val at = Regex("""@(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)""").find(url)
            ?: Regex("""[?&](?:q|query|ll|destination)=(-?\d{1,2}\.\d+),\s*(-?\d{1,3}\.\d+)""").find(url)
            ?: Regex("""!3d(-?\d{1,2}\.\d+)!4d(-?\d{1,3}\.\d+)""").find(url)
        if (at != null) { lat = at.groupValues[1].toDouble(); lng = at.groupValues[2].toDouble() }
        Regex("""/maps/place/([^/@?]+)""").find(url)?.let { name = decode(it.groupValues[1]) }
        val q = Regex("""[?&](?:q|query)=([^&]+)""").find(url)
        if (name.isEmpty() && q != null && at == null) name = decode(q.groupValues[1])

        val before = text.substring(0, m.range.first).trimEnd()
        val after = text.substring(m.range.last + 1).trim()
        val lines = "$before\n$after".split(Regex("\\r?\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        var address = ""
        if (lines.size >= 2) {
            if (name.isEmpty()) name = lines[0]
            address = lines.drop(1).joinToString(", ")
        } else if (lines.size == 1) {
            val one = lines[0]
            val comma = one.indexOf(',')
            when {
                name.isNotEmpty() -> address = if (one.startsWith(name)) one.substring(name.length).replace(Regex("^[\\s,·-]+"), "") else one
                comma > 0 -> { name = one.substring(0, comma).trim(); address = one.substring(comma + 1).trim() }
                else -> name = one
            }
        }
        if (name.isEmpty() && !subject.isNullOrBlank()) name = subject.trim()
        if (name.isEmpty()) name = "Place from Google Maps"
        if (address == name) address = ""
        return MapsPlace(name, address, url, lat, lng)
    }

    // ------------------------------------------------------------------ 9. Slash commands

    data class SlashCommand(val id: String, val label: String, val hint: String, val keywords: String)

    val SLASH_COMMANDS = listOf(
        SlashCommand("checklist", "Checklist item", "- [ ] ", "todo task check box list"),
        SlashCommand("date", "Today's date", "19 Dec 2026", "today day"),
        SlashCommand("time", "Current time", "14:30", "now clock"),
        SlashCommand("tomorrow", "Tomorrow's date", "date", "next day"),
        SlashCommand("h1", "Heading", "# ", "title heading1 big"),
        SlashCommand("h2", "Subheading", "## ", "heading2 section"),
        SlashCommand("bullet", "Bulleted list", "- ", "list ul dot"),
        SlashCommand("numbered", "Numbered list", "1. ", "ol ordered number"),
        SlashCommand("table", "Table", "3 columns", "grid columns rows"),
        SlashCommand("quote", "Quote", "> ", "blockquote citation"),
        SlashCommand("code", "Code block", "```", "pre monospace codeblock"),
        SlashCommand("divider", "Divider", "---", "line hr rule separator"),
        SlashCommand("link", "Link to a note", "[[ ]]", "note wiki backlink"),
        SlashCommand("expiry", "Expiry date", "Expires: …", "expires valid until renew passport warranty insurance"),
        SlashCommand("template", "Insert a template", "pick one", "template preset"),
        SlashCommand("snippet", "Insert a snippet", "reusable text", "snippet snip block boilerplate address phrase"),
    )

    data class SlashQuery(val start: Int, val query: String)

    fun slashQuery(text: String, cursor: Int): SlashQuery? {
        if (cursor < 0 || cursor > text.length) return null
        val m = Regex("""(^|\s)/([a-zA-Z0-9]{0,12})$""").find(text.substring(0, cursor)) ?: return null
        val q = m.groupValues[2]
        return SlashQuery(cursor - q.length - 1, q.lowercase())
    }

    fun matchSlash(query: String): List<SlashCommand> {
        val q = query.lowercase()
        if (q.isEmpty()) return SLASH_COMMANDS
        return SLASH_COMMANDS.filter { c -> c.id.startsWith(q) || c.label.lowercase().contains(q) || c.keywords.split(' ').any { it.startsWith(q) } }
    }

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    fun formatDay(ms: Long): String {
        val c = cal(ms)
        return "${c.get(Calendar.DAY_OF_MONTH)} ${MONTHS[c.get(Calendar.MONTH)]} ${c.get(Calendar.YEAR)}"
    }

    data class SlashResult(val text: String, val cursor: Int, val needsTemplate: Boolean = false, val needsSnippet: Boolean = false)

    fun applySlash(id: String, text: String, start: Int, cursor: Int, now: Long = System.currentTimeMillis()): SlashResult {
        val head = text.substring(0, start)
        val tail = text.substring(cursor)
        val br = if (head.isEmpty() || head.endsWith("\n")) "" else "\n"
        fun insert(s: String, caretBack: Int = 0) = SlashResult(head + s + tail, head.length + s.length - caretBack)
        val c = cal(now)
        return when (id) {
            "checklist" -> insert("$br- [ ] ")
            "h1" -> insert("$br# ")
            "h2" -> insert("$br## ")
            "bullet" -> insert("$br- ")
            "numbered" -> insert("${br}1. ")
            "quote" -> insert("$br> ")
            "divider" -> insert("$br---\n")
            "code" -> insert("$br```\n\n```", 4)
            "table" -> insert("$br| Column 1 | Column 2 | Column 3 |\n| --- | --- | --- |\n|  |  |  |\n", 13)
            "link" -> insert("[[]]", 2)
            "date" -> insert(formatDay(now))
            "tomorrow" -> insert(formatDay(now + DAY))
            "time" -> insert("%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)))
            "expiry" -> insert("${br}Expires: ${formatDay(cal(now).apply { add(Calendar.YEAR, 1) }.timeInMillis)}")
            "template" -> SlashResult(head + tail, head.length, needsTemplate = true)
            "snippet" -> SlashResult(head + tail, head.length, needsSnippet = true)
            else -> SlashResult(text, cursor)
        }
    }

    // ------------------------------------------------------------------ 10. Expiry tracker

    const val EXPIRY_WARN_DAYS = 30
    private const val DAY = 86_400_000L
    private val EXPIRY_LINE = Regex(
        """^[ \t>*_-]*(?:expires?(?: on)?|expiry(?: date)?|exp(?:\.|iry)?|valid (?:until|till|upto|up to)|renew(?:al)? (?:by|on|date)|due for renewal)\s*[:\-–]?\s*\**\s*(.+?)\s*\**\s*$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
    )

    private fun monthIndex(s: String) = MONTHS.indexOfFirst { s.lowercase().startsWith(it.lowercase()) }

    private fun lastDay(y: Int, m: Int) = Calendar.getInstance().apply { clear(); set(y, m, 1) }.getActualMaximum(Calendar.DAY_OF_MONTH)

    fun parseLooseDate(raw: String): Long? {
        val s = raw.trim().replace(Regex("(\\d)(st|nd|rd|th)\\b", RegexOption.IGNORE_CASE), "$1").replace(",", " ").replace(Regex("\\s+"), " ")
        fun make(year: Int, m: Int, d: Int): Long? {
            val y = if (year < 100) year + 2000 else year
            if (m !in 0..11 || d !in 1..31 || y !in 1900..2200) return null
            val c = Calendar.getInstance().apply { clear(); set(y, m, d, 9, 0, 0); isLenient = true }
            return if (c.get(Calendar.MONTH) == m) c.timeInMillis else null
        }
        fun i(x: String) = x.toInt()
        Regex("""^(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})\b""").find(s)?.let { return make(i(it.groupValues[1]), i(it.groupValues[2]) - 1, i(it.groupValues[3])) }
        Regex("""^(\d{1,2})[-/.](\d{1,2})[-/.](\d{2,4})\b""").find(s)?.let { return make(i(it.groupValues[3]), i(it.groupValues[2]) - 1, i(it.groupValues[1])) }
        (Regex("""^(\d{1,2})[-/.](\d{4})\b""").find(s) ?: Regex("""^(\d{1,2})[-/.](\d{2})$""").find(s))?.let {
            val y = i(it.groupValues[2]).let { y -> if (y < 100) y + 2000 else y }
            val m = i(it.groupValues[1]) - 1
            return if (m in 0..11) make(y, m, lastDay(y, m)) else null
        }
        Regex("""^(\d{1,2}) ([a-zA-Z]{3,9})\.? (\d{2,4})\b""").find(s)?.let { if (monthIndex(it.groupValues[2]) >= 0) return make(i(it.groupValues[3]), monthIndex(it.groupValues[2]), i(it.groupValues[1])) }
        Regex("""^([a-zA-Z]{3,9})\.? (\d{1,2}) (\d{4})\b""").find(s)?.let { if (monthIndex(it.groupValues[1]) >= 0) return make(i(it.groupValues[3]), monthIndex(it.groupValues[1]), i(it.groupValues[2])) }
        Regex("""^([a-zA-Z]{3,9})\.? (\d{4})\b""").find(s)?.let {
            val mi = monthIndex(it.groupValues[1])
            if (mi >= 0) { val y = i(it.groupValues[2]); return make(y, mi, lastDay(y, mi)) }
        }
        return null
    }

    fun noteExpiry(title: String, body: String, checklistTexts: List<String> = emptyList()): Long? {
        for (t in listOf(body) + checklistTexts + listOf(title)) {
            val m = EXPIRY_LINE.find(t) ?: continue
            parseLooseDate(m.groupValues[1])?.let { return it }
        }
        return null
    }

    fun noteExpiry(d: NoteWithDetails): Long? = noteExpiry(d.note.title, d.note.body, d.checklistItems.map { it.text })

    fun withExpiryLine(body: String, expiry: Long?): String {
        val lines = body.split('\n').toMutableList()
        val i = lines.indexOfFirst { l -> EXPIRY_LINE.find(l)?.let { parseLooseDate(it.groupValues[1]) != null } == true }
        if (expiry == null) {
            if (i >= 0) lines.removeAt(i)
            return lines.joinToString("\n").trimStart('\n')
        }
        val line = "Expires: ${formatDay(expiry)}"
        if (i >= 0) { lines[i] = line; return lines.joinToString("\n") }
        return if (body.isNotBlank()) "$line\n$body" else line
    }

    fun expiryReminderTime(expiry: Long, now: Long): Long? {
        if (expiry <= now) return null
        val warn = expiry - EXPIRY_WARN_DAYS * DAY
        if (warn > now) return warn
        val tomorrow = cal(now).apply { add(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        return minOf(tomorrow, expiry)
    }

    fun daysUntil(expiry: Long, now: Long): Int {
        fun utcDay(ms: Long): Long {
            val c = cal(ms)
            return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)) }.timeInMillis
        }
        return Math.round((utcDay(expiry) - utcDay(now)).toDouble() / DAY).toInt()
    }

    fun expiryLabel(expiry: Long, now: Long): String {
        val d = daysUntil(expiry, now)
        return when {
            d < -1 -> "Expired ${-d} days ago"
            d == -1 -> "Expired yesterday"
            d == 0 -> "Expires today"
            d == 1 -> "Expires tomorrow"
            d <= 60 -> "Expires in $d days"
            else -> "Expires ${formatDay(expiry)}"
        }
    }

    enum class ExpiryState { EXPIRED, SOON, LATER }

    fun expiryState(expiry: Long, now: Long): ExpiryState {
        val d = daysUntil(expiry, now)
        return if (d < 0) ExpiryState.EXPIRED else if (d <= EXPIRY_WARN_DAYS) ExpiryState.SOON else ExpiryState.LATER
    }

    data class Expiring(val details: NoteWithDetails, val expiry: Long)

    fun expiringNotes(notes: List<NoteWithDetails>): List<Expiring> =
        notes.filter { !it.note.isTrashed && !it.note.isLocked && !it.note.isSensitive }
            .mapNotNull { d -> noteExpiry(d)?.let { Expiring(d, it) } }
            .sortedBy { it.expiry }

    data class PlannedReminder(val noteId: String, val key: String, val at: Long)

    fun expiryRemindersToSet(notes: List<NoteWithDetails>, handled: Set<String>, now: Long): List<PlannedReminder> =
        expiringNotes(notes).mapNotNull { (d, expiry) ->
            val key = "${d.note.id}@$expiry"
            if (key in handled || d.note.reminderTimeMillis != null) null
            else expiryReminderTime(expiry, now)?.let { PlannedReminder(d.note.id, key, it) }
        }

    // ------------------------------------------------------------------ 11. On this day

    data class OnThisDay(val note: NoteEntity, val yearsAgo: Int)

    fun onThisDay(notes: List<NoteEntity>, now: Long, limit: Int = 5): List<OnThisDay> {
        val today = cal(now)
        return notes.asSequence()
            .filter { !it.isTrashed && !it.isLocked && !it.isSensitive && it.createdAt > 0 }
            .mapNotNull { n ->
                val c = cal(n.createdAt)
                if (c.get(Calendar.MONTH) == today.get(Calendar.MONTH) && c.get(Calendar.DAY_OF_MONTH) == today.get(Calendar.DAY_OF_MONTH) &&
                    c.get(Calendar.YEAR) < today.get(Calendar.YEAR)
                ) OnThisDay(n, today.get(Calendar.YEAR) - c.get(Calendar.YEAR)) else null
            }
            .sortedWith(compareBy<OnThisDay> { it.yearsAgo }.thenByDescending { it.note.createdAt })
            .take(limit).toList()
    }

    fun yearsAgoLabel(n: Int) = if (n == 1) "1 year ago" else "$n years ago"

    fun dayKey(ms: Long): String {
        val c = cal(ms)
        return "%04d-%02d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    // ------------------------------------------------------------------ 13. Share via QR

    const val WEB_APP_URL = "https://ddastoor.github.io/MyKeep/"
    const val QR_MAX_PAYLOAD = 2100

    data class QrNote(val title: String, val body: String, val items: List<Pair<String, Boolean>>?)

    fun qrNoteOf(title: String, body: String, noteType: String, checklist: List<ChecklistItemEntity>): QrNote =
        QrNote(
            title, body,
            if (noteType == NoteType.CHECKLIST || checklist.isNotEmpty()) checklist.sortedBy { it.sortOrder }.filter { it.text.isNotBlank() }.map { it.text to it.isChecked } else null,
        )

    private fun qrJson(q: QrNote): String = JSONObject().apply {
        put("t", q.title)
        put("b", q.body)
        q.items?.let { list -> put("c", JSONArray().apply { list.forEach { (t, k) -> put(JSONArray().put(t).put(if (k) 1 else 0)) } }) }
    }.toString()

    private fun pack(q: QrNote): String {
        val input = qrJson(q).toByteArray(Charsets.UTF_8)
        val d = Deflater(9, true)
        d.setInput(input)
        d.finish()
        val buf = ByteArray(input.size + 64)
        val out = java.io.ByteArrayOutputStream()
        while (!d.finished()) { val n = d.deflate(buf); out.write(buf, 0, n) }
        d.end()
        return Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    data class QrLink(val url: String, val truncated: Boolean)

    fun qrLink(title: String, body: String, noteType: String, checklist: List<ChecklistItemEntity>): QrLink {
        var q = qrNoteOf(title, body, noteType, checklist)
        var truncated = false
        var data = pack(q)
        while (data.length > QR_MAX_PAYLOAD) {
            truncated = true
            q = when {
                q.body.length > 40 -> q.copy(body = q.body.substring(0, (q.body.length * 0.8).toInt()) + "…")
                q.items != null && q.items!!.size > 1 -> q.copy(items = q.items!!.take((q.items!!.size * 0.8).toInt()))
                else -> { data = pack(q.copy(body = q.body.take(40), title = q.title.take(80))); break }
            }
            data = pack(q)
        }
        return QrLink("$WEB_APP_URL#/qr?d=$data", truncated)
    }

    fun decodeQrPayload(data: String): QrNote? = runCatching {
        val bytes = Base64.getUrlDecoder().decode(data)
        val inf = Inflater(true)
        inf.setInput(bytes)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inf.finished()) {
            val n = inf.inflate(buf)
            if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
            out.write(buf, 0, n)
        }
        inf.end()
        val o = JSONObject(out.toString(Charsets.UTF_8.name()))
        val items = o.optJSONArray("c")?.let { arr -> (0 until arr.length()).map { arr.getJSONArray(it).let { p -> p.getString(0) to (p.getInt(1) == 1) } } }
        QrNote(o.getString("t"), o.getString("b"), items)
    }.getOrNull()

    // ------------------------------------------------------------------ Empty notes

    /**
     * True when a note holds nothing at all: no title, text, list item text, attachment, tag,
     * reminder or place. Such a note isn't kept when the editor closes (same rule as the web app).
     */
    fun isAbsolutelyEmpty(
        title: String, body: String, itemTexts: List<String>, attachments: Int, tags: Int,
        reminder: Long?, hasLocation: Boolean,
    ): Boolean = title.isBlank() && body.isBlank() && itemTexts.all { it.isBlank() } &&
        attachments == 0 && tags == 0 && reminder == null && !hasLocation

    // ------------------------------------------------------------------ helpers

    private fun cal(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }
    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("%7E", "~")
        .replace("%21", "!").replace("%27", "'").replace("%28", "(").replace("%29", ")").replace("%2A", "*")
    private fun decode(s: String) = runCatching { URLDecoder.decode(s.replace("+", " "), "UTF-8") }.getOrDefault(s)
    private fun fmt(d: Double): String = if (d == Math.floor(d)) d.toLong().toString() else d.toString()
}
