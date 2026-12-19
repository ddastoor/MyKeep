package com.example.domain

import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

/*
 * Organising and list power features, shared in behaviour with the web app's
 * web/src/domain/powerLists.ts: sub-checklists, price and quantity columns, voice to checklist,
 * packing lists, smart folders, color rules, the Kanban board, the week view, trash auto-empty,
 * messenger list text and Gmail label import. Keep the two files in step; the tests in
 * PowerListsTest.kt and powerLists.test.ts use the same cases.
 */

/** Sub-checklists: an item's children are the items right below it with a deeper indent. */
object SubChecklists {
    const val MAX_INDENT = 3

    /** Indexes of the items under [index] in [items] (already in display order). */
    fun childIndexes(indents: List<Int>, index: Int): IntRange {
        val level = indents[index]
        var end = index + 1
        while (end < indents.size && indents[end] > level) end++
        return (index + 1) until end
    }

    /** Index of the nearest item above [index] with a smaller indent, or -1. */
    fun parentIndex(indents: List<Int>, index: Int): Int {
        val level = indents[index]
        if (level == 0) return -1
        for (i in index - 1 downTo 0) if (indents[i] < level) return i
        return -1
    }

    /**
     * Flips one item. Ticking (or unticking) a parent does the same to all its children; ticking
     * the last open child ticks its parent, and unticking a child unticks its parents.
     * Returns the new checked state for every item, in the same order.
     */
    fun toggle(indents: List<Int>, checked: List<Boolean>, index: Int): List<Boolean> {
        val out = checked.toMutableList()
        val value = !out[index]
        out[index] = value
        for (c in childIndexes(indents, index)) out[c] = value
        var child = index
        while (true) {
            val p = parentIndex(indents, child)
            if (p < 0) break
            val kids = childIndexes(indents, p)
            out[p] = if (value) kids.all { out[it] } else false
            child = p
        }
        return out
    }

    /** [toggle] for Room checklist items in display order. */
    fun toggleItems(items: List<ChecklistItemEntity>, itemId: String): List<ChecklistItemEntity> {
        val index = items.indexOfFirst { it.id == itemId }
        if (index < 0) return items
        val result = toggle(items.map { it.indentLevel }, items.map { it.isChecked }, index)
        return items.mapIndexed { i, item -> if (item.isChecked == result[i]) item else item.copy(isChecked = result[i]) }
    }

    /** One indent deeper (at most one level below the item above, and [MAX_INDENT]) or shallower. */
    fun indent(indents: List<Int>, index: Int, deeper: Boolean): Int {
        val cur = indents[index]
        if (!deeper) return (cur - 1).coerceAtLeast(0)
        val limit = if (index == 0) 0 else indents[index - 1] + 1
        return (cur + 1).coerceAtMost(minOf(limit, MAX_INDENT))
    }
}

/** A checklist line with an optional quantity and price, e.g. "2 x Milk @ 1.20" or "Eggs ₹60". */
data class LineItem(val quantity: Double, val name: String, val unitPrice: Double?, val currency: String) {
    val lineTotal: Double? get() = unitPrice?.let { it * quantity }
}

data class ListTotals(
    val total: Double,
    /** Sum of items not ticked yet (still to buy). */
    val remaining: Double,
    /** Sum of ticked items (in the cart). */
    val inCart: Double,
    val pricedItems: Int,
    val currency: String,
)

object PriceQuantity {
    private val currencyRe = """(₹|\$|€|£|¥|Rs\.?|INR|USD|EUR|GBP)"""
    private val priceRes = listOf(
        // "@ 3.50", "@ ₹40", "@3"
        Regex("""\s*@\s*$currencyRe?\s*(\d+(?:[.,]\d{1,2})?)\s*$""", RegexOption.IGNORE_CASE),
        // "₹40", "$3.50", "Rs 40" at the end
        Regex("""\s*[-–:]?\s*$currencyRe\s*(\d+(?:[.,]\d{1,2})?)\s*$""", RegexOption.IGNORE_CASE),
        // "40₹", "3.50 €"
        Regex("""\s*[-–:]?\s*(\d+(?:[.,]\d{1,2})?)\s*(₹|\$|€|£|¥)\s*$"""),
    )
    private val leadingQty = Regex("""^\s*(\d+(?:[.,]\d+)?)\s*(?:x|×|\*)\s+""", RegexOption.IGNORE_CASE)
    private val leadingCount = Regex("""^\s*(\d{1,3})\s+(?=\p{L})""")
    private val trailingQty = Regex("""\s+(?:x|×|\*)\s*(\d+(?:[.,]\d+)?)\s*$""", RegexOption.IGNORE_CASE)

    private fun num(s: String) = s.replace(',', '.').toDoubleOrNull()

    private fun symbol(raw: String): String = when (raw.lowercase(Locale.US).trimEnd('.')) {
        "rs", "inr", "₹" -> "₹"
        "usd", "$" -> "$"
        "eur", "€" -> "€"
        "gbp", "£" -> "£"
        "¥" -> "¥"
        else -> raw
    }

    fun parse(text: String): LineItem {
        var rest = text.trim()
        var price: Double? = null
        var currency = ""
        for ((i, re) in priceRes.withIndex()) {
            val m = re.find(rest) ?: continue
            if (i == 2) {
                price = num(m.groupValues[1]); currency = symbol(m.groupValues[2])
            } else {
                price = num(m.groupValues[2]); currency = m.groupValues[1].takeIf { it.isNotEmpty() }?.let(::symbol).orEmpty()
            }
            rest = rest.substring(0, m.range.first).trim()
            break
        }
        var qty = 1.0
        val lead = leadingQty.find(rest)
        val trail = trailingQty.find(rest)
        when {
            lead != null -> { qty = num(lead.groupValues[1]) ?: 1.0; rest = rest.substring(lead.range.last + 1) }
            trail != null -> { qty = num(trail.groupValues[1]) ?: 1.0; rest = rest.substring(0, trail.range.first) }
            else -> leadingCount.find(rest)?.let { m ->
                // "3 eggs" counts as a quantity only when the line also has a price.
                if (price != null) { qty = m.groupValues[1].toDouble(); rest = rest.substring(m.range.last + 1) }
            }
        }
        return LineItem(qty, rest.trim(), price, currency)
    }

    fun totals(lines: List<Pair<String, Boolean>>): ListTotals? {
        var total = 0.0; var remaining = 0.0; var inCart = 0.0; var priced = 0; var currency = ""
        for ((text, checked) in lines) {
            val item = parse(text)
            val line = item.lineTotal ?: continue
            priced++
            if (currency.isEmpty()) currency = item.currency
            total += line
            if (checked) inCart += line else remaining += line
        }
        if (priced == 0) return null
        return ListTotals(total, remaining, inCart, priced, currency)
    }

    fun money(amount: Double, currency: String): String {
        val cents = (amount * 100).roundToLong()
        val whole = cents / 100
        val frac = abs(cents % 100)
        val body = if (frac == 0L) "$whole" else String.format(Locale.US, "%d.%02d", whole, frac)
        return if (currency.isEmpty()) body else "$currency$body"
    }

    fun format(name: String, quantity: Double, unitPrice: Double?, currency: String): String = buildString {
        if (quantity != 1.0) append(trimNumber(quantity)).append(" x ")
        append(name.trim())
        if (unitPrice != null) append(" @ ").append(money(unitPrice, currency))
    }

    private fun trimNumber(d: Double): String = if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()
}

/** Voice to checklist: "milk, eggs and bread" becomes three items. */
object SpokenList {
    private val separators = Regex("""\s*(?:,|;|\n|\bcomma\b|\bnext item\b|\bthen\b|\band also\b|\band\b|\bplus\b)\s*""", RegexOption.IGNORE_CASE)
    private val fillers = Regex("""^(?:um+|uh+|also|okay|ok|add|buy|get|i need|we need)\s+""", RegexOption.IGNORE_CASE)

    fun split(text: String): List<String> =
        text.split(separators)
            .map { it.trim().trimEnd('.', '!', '?').replace(fillers, "").trim() }
            .filter { it.isNotEmpty() }
            .map { it.replaceFirstChar { c -> c.uppercase() } }
}

/** Packing list templates: trip length and weather fill in a starter list. */
object PackingList {
    enum class Weather(val label: String) { HOT("Hot"), MILD("Mild"), COLD("Cold"), RAINY("Rainy"), SNOW("Snow") }
    enum class Activity(val label: String) { BUSINESS("Work"), BEACH("Beach"), HIKING("Hiking"), BABY("Baby or toddler"), FORMAL("Formal event"), FLIGHT("Flying") }

    data class Item(val text: String, val section: String)

    fun generate(days: Int, weather: Set<Weather>, activities: Set<Activity>): List<Item> {
        val d = days.coerceIn(1, 60)
        val laundry = d > 7
        val clothesDays = if (laundry) 7 else d
        val out = mutableListOf<Item>()
        fun add(section: String, vararg items: String) = items.forEach { out += Item(it, section) }
        fun q(n: Int, what: String) = if (n <= 1) what else "$what x $n"

        add("Documents", "Phone and charger", "Wallet and cards", "ID or passport", "Tickets and bookings")
        if (Activity.FLIGHT in activities) add("Documents", "Boarding pass", "Headphones", "Travel pillow")
        add("Clothes", q(clothesDays + 1, "Underwear"), q(clothesDays + 1, "Socks"), q((clothesDays + 1) / 2 + 1, "Tops"), q(maxOf(1, clothesDays / 3), "Trousers or skirts"), "Sleepwear")
        if (Weather.HOT in weather) add("Clothes", q(maxOf(1, clothesDays / 2), "Shorts"), "Sun hat", "Sunglasses", "Sandals")
        if (Weather.MILD in weather) add("Clothes", "Light jacket", "Comfortable shoes")
        if (Weather.COLD in weather || Weather.SNOW in weather) add("Clothes", "Warm coat", "Sweater", "Thermal layer", "Scarf", "Gloves", "Beanie")
        if (Weather.SNOW in weather) add("Clothes", "Snow boots", "Waterproof trousers")
        if (Weather.RAINY in weather) add("Clothes", "Umbrella", "Rain jacket", "Waterproof shoes")
        if (Activity.BUSINESS in activities) add("Work", "Laptop and charger", q(minOf(d, 5), "Work outfits"), "Notebook and pen", "Business cards")
        if (Activity.FORMAL in activities) add("Clothes", "Formal outfit", "Dress shoes")
        if (Activity.BEACH in activities) add("Beach", "Swimsuit", "Beach towel", "Flip-flops", "After-sun lotion")
        if (Activity.HIKING in activities) add("Outdoors", "Hiking boots", "Day backpack", "Water bottle", "First-aid kit", "Snacks")
        add("Toiletries", "Toothbrush and toothpaste", "Deodorant", "Shampoo", "Medicines", "Glasses or contacts")
        if (Weather.HOT in weather || Activity.BEACH in activities) add("Toiletries", "Sunscreen", "Insect repellent")
        if (Activity.BABY in activities) add("Baby", q(d * 6, "Nappies"), "Wipes", "Baby food and snacks", q(d * 2, "Baby outfits"), "Favourite toy", "Stroller or carrier")
        if (laundry) add("Other", "Laundry bag", "Travel detergent")
        add("Other", "Power adapter", "Reusable bag")
        return out.distinctBy { it.text.lowercase(Locale.US) }
    }

    fun title(days: Int, place: String): String =
        "Packing" + (if (place.isNotBlank()) " for ${place.trim()}" else "") + " ($days day${if (days == 1) "" else "s"})"
}

/** A saved rule like "tag Bills and has a reminder" that fills itself. Kept per device. */
data class SmartFolder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** The note must have every one of these tags (or one of their sub-tags). */
    val tagIds: List<String> = emptyList(),
    /** Words that must all appear in the title, body or items. */
    val text: String = "",
    val hasReminder: Boolean = false,
    val hasOpenItems: Boolean = false,
    val hasImages: Boolean = false,
    val pinnedOnly: Boolean = false,
    /** TEXT or CHECKLIST, or null for both. */
    val noteType: String? = null,
    val colorKey: String? = null,
    /** Only notes created or edited within this many days; 0 = any time. */
    val withinDays: Int = 0,
) {
    fun describe(tagName: (String) -> String): String = buildList {
        tagIds.forEach { add("tag ${tagName(it)}") }
        if (text.isNotBlank()) add("mentions \"${text.trim()}\"")
        if (hasReminder) add("has a reminder")
        if (hasOpenItems) add("has open items")
        if (hasImages) add("has images")
        if (pinnedOnly) add("pinned")
        noteType?.let { add(if (it == NoteType.CHECKLIST) "checklists" else "text notes") }
        colorKey?.let { add("color ${it.lowercase(Locale.US)}") }
        if (withinDays > 0) add("last $withinDays days")
    }.joinToString(" and ").ifEmpty { "every note" }

    /** True when [note] matches; [tagClosure] expands a tag to itself plus its sub-tags. */
    fun matches(note: NoteWithDetails, tagClosure: (String) -> Set<String>, now: Long = System.currentTimeMillis()): Boolean {
        val n = note.note
        if (n.isTrashed || n.isArchived || n.isPrivate) return false
        val noteTags = note.tags.map { it.id }.toSet()
        if (tagIds.any { tagClosure(it).intersect(noteTags).isEmpty() }) return false
        if (hasReminder && n.reminderTimeMillis == null && !note.hasLocation && n.attachedEventStart == null) return false
        if (hasOpenItems && note.checklistItems.none { !it.isChecked }) return false
        if (hasImages && note.attachments.none { it.type == AttachmentType.IMAGE || it.type == AttachmentType.DRAWING }) return false
        if (pinnedOnly && !n.isPinned) return false
        if (noteType != null && n.noteType != noteType) return false
        if (colorKey != null && !n.colorKey.equals(colorKey, ignoreCase = true)) return false
        if (withinDays > 0 && n.updatedAt < now - withinDays * 86_400_000L) return false
        if (text.isNotBlank()) {
            val hay = (n.title + "\n" + n.body + "\n" + note.checklistItems.joinToString("\n") { it.text }).lowercase(Locale.ROOT)
            if (text.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }.any { it !in hay }) return false
        }
        return true
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("tagIds", JSONArray(tagIds)); put("text", text)
        put("hasReminder", hasReminder); put("hasOpenItems", hasOpenItems); put("hasImages", hasImages)
        put("pinnedOnly", pinnedOnly); put("noteType", noteType ?: JSONObject.NULL); put("colorKey", colorKey ?: JSONObject.NULL)
        put("withinDays", withinDays)
    }

    companion object {
        fun fromJson(o: JSONObject) = SmartFolder(
            id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
            name = o.optString("name"),
            tagIds = o.optJSONArray("tagIds")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            text = o.optString("text"),
            hasReminder = o.optBoolean("hasReminder"),
            hasOpenItems = o.optBoolean("hasOpenItems"),
            hasImages = o.optBoolean("hasImages"),
            pinnedOnly = o.optBoolean("pinnedOnly"),
            noteType = o.optString("noteType").takeIf { !o.isNull("noteType") && it.isNotEmpty() },
            colorKey = o.optString("colorKey").takeIf { !o.isNull("colorKey") && it.isNotEmpty() },
            withinDays = o.optInt("withinDays"),
        )

        fun encodeAll(list: List<SmartFolder>): String = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
        fun decodeAll(raw: String?): List<SmartFolder> = runCatching {
            val a = JSONArray(raw ?: return emptyList())
            (0 until a.length()).map { fromJson(a.getJSONObject(it)) }.filter { it.name.isNotBlank() }
        }.getOrDefault(emptyList())
    }
}

/** Note colors by rule: notes left in the default color show the first matching rule's color. */
data class ColorRule(
    val id: String = UUID.randomUUID().toString(),
    /** TEXT (a word or phrase), MENTION (an @person) or TAG (a tag id). */
    val kind: String,
    val value: String,
    val colorKey: String,
) {
    fun matches(title: String, body: String, items: List<String>, tagIds: Collection<String>): Boolean {
        val v = value.trim()
        if (v.isEmpty()) return false
        return when (kind) {
            TAG -> v in tagIds
            MENTION -> {
                val name = v.removePrefix("@")
                Regex("""@${Regex.escape(name)}\b""", RegexOption.IGNORE_CASE).containsMatchIn("$title\n$body\n${items.joinToString("\n")}")
            }
            else -> Regex("""(?<![\p{L}\p{N}])${Regex.escape(v)}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
                .containsMatchIn("$title\n$body\n${items.joinToString("\n")}")
        }
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("kind", kind).put("value", value).put("colorKey", colorKey)

    companion object {
        const val TEXT = "TEXT"
        const val MENTION = "MENTION"
        const val TAG = "TAG"

        /** The color a note shows: its own unless it is the default, then the first matching rule's. */
        fun effectiveColor(note: NoteWithDetails, rules: List<ColorRule>): String {
            val own = note.note.colorKey
            if (rules.isEmpty() || !own.equals("DEFAULT", ignoreCase = true) || note.note.isPrivate) return own
            val items = note.checklistItems.map { it.text }
            val tags = note.tags.map { it.id }
            return rules.firstOrNull { it.matches(note.note.title, note.note.body, items, tags) }?.colorKey ?: own
        }

        fun encodeAll(list: List<ColorRule>): String = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
        fun decodeAll(raw: String?): List<ColorRule> = runCatching {
            val a = JSONArray(raw ?: return emptyList())
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                ColorRule(o.optString("id").ifEmpty { UUID.randomUUID().toString() }, o.optString("kind", TEXT), o.optString("value"), o.optString("colorKey", "YELLOW"))
            }.filter { it.value.isNotBlank() }
        }.getOrDefault(emptyList())
    }
}

/** Kanban: checklist notes in To do, Doing and Done, by how many items are ticked. */
object Kanban {
    enum class Column(val label: String) { TODO("To do"), DOING("Doing"), DONE("Done") }

    fun columnOf(checked: List<Boolean>, doneAt: Long? = null): Column = when {
        doneAt != null || (checked.isNotEmpty() && checked.all { it }) -> Column.DONE
        checked.any { it } -> Column.DOING
        else -> Column.TODO
    }

    /**
     * New checked states after dropping a note on [target]: Done ticks everything, To do unticks
     * everything, Doing ticks the first open item (or, coming from Done, unticks the last one).
     */
    fun moveTo(checked: List<Boolean>, target: Column): List<Boolean> = when (target) {
        Column.DONE -> checked.map { true }
        Column.TODO -> checked.map { false }
        Column.DOING -> when {
            checked.size < 2 && checked.all { it } -> checked.map { false }
            checked.isEmpty() -> checked
            checked.all { it } -> checked.toMutableList().also { it[it.lastIndex] = false }
            checked.any { it } -> checked
            else -> checked.toMutableList().also { it[0] = true }
        }
    }
}

/** Week view: reminders and dated checklist items between Monday and Sunday. */
object WeekView {
    data class Entry(
        val noteId: String,
        val noteTitle: String,
        val at: Long,
        /** REMINDER, EVENT or ITEM. */
        val kind: String,
        val text: String,
        val checked: Boolean = false,
    )

    fun weekStart(now: Long, offsetWeeks: Int = 0): Long = Calendar.getInstance().apply {
        timeInMillis = now
        firstDayOfWeek = Calendar.MONDAY
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        val dow = get(Calendar.DAY_OF_WEEK)
        add(Calendar.DAY_OF_MONTH, -((dow + 5) % 7))
        add(Calendar.WEEK_OF_YEAR, offsetWeeks)
    }.timeInMillis

    fun dayStart(weekStart: Long, day: Int): Long = Calendar.getInstance().apply {
        timeInMillis = weekStart; add(Calendar.DAY_OF_MONTH, day)
    }.timeInMillis

    private val dayWord = Regex("""(?i)\b(today|tonight|tomorrow|mon|tue|wed|thu|fri|sat|sun|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec|next|\d{1,2}[/.-]\d{1,2})""")

    fun entries(notes: List<NoteWithDetails>, weekStart: Long): List<Entry> {
        val end = dayStart(weekStart, 7)
        val out = mutableListOf<Entry>()
        for (d in notes) {
            val n = d.note
            if (n.isTrashed || n.isPrivate) continue
            val title = n.title.ifBlank { d.checklistItems.firstOrNull()?.text ?: n.body.take(40) }.ifBlank { "Untitled" }
            n.reminderTimeMillis?.takeIf { it in weekStart until end }?.let { out += Entry(n.id, title, it, "REMINDER", title) }
            n.attachedEventStart?.takeIf { it in weekStart until end }?.let { out += Entry(n.id, title, it, "EVENT", n.attachedEventTitle ?: title) }
            if (n.isArchived) continue
            for (item in d.checklistItems) {
                if (!dayWord.containsMatchIn(item.text)) continue
                val m = SmartDateParser.parse(item.text, weekStart - 1) ?: continue
                if (!dayWord.containsMatchIn(m.phrase)) continue
                if (m.triggerAtMillis in weekStart until end) out += Entry(n.id, title, m.triggerAtMillis, "ITEM", item.text, item.isChecked)
            }
        }
        return out.sortedBy { it.at }
    }
}

/** Trash auto-empty with a heads-up: a note is deleted only a day after the user was warned. */
object TrashPolicy {
    const val DAY = 86_400_000L

    data class Plan(val toWarn: List<String>, val toDelete: List<String>)

    /**
     * [trashed] maps note id to when it went to Trash; [warned] maps note id to when the heads-up
     * was shown. Notes within a day of [days] old get a heads-up; a day after that they are deleted.
     */
    fun plan(trashed: Map<String, Long>, days: Int, warned: Map<String, Long>, now: Long): Plan {
        if (days <= 0) return Plan(emptyList(), emptyList())
        val warnAt = (days - 1).coerceAtLeast(0) * DAY
        val toWarn = mutableListOf<String>(); val toDelete = mutableListOf<String>()
        for ((id, at) in trashed) {
            val age = now - at
            val w = warned[id]
            when {
                w != null && age >= days * DAY && now - w >= DAY -> toDelete += id
                w == null && age >= warnAt -> toWarn += id
            }
        }
        return Plan(toWarn, toDelete)
    }
}

/** Plain text for sharing a list to Telegram, Signal or WhatsApp. */
object MessengerText {
    fun format(title: String, body: String, items: List<Triple<String, Boolean, Int>>, includeTicked: Boolean = true): String = buildString {
        if (title.isNotBlank()) append(title.trim()).append('\n')
        if (body.isNotBlank()) {
            if (isNotEmpty()) append('\n')
            append(body.trim()).append('\n')
        }
        val shown = items.filter { includeTicked || !it.second }
        if (shown.isNotEmpty()) {
            if (isNotEmpty()) append('\n')
            shown.forEach { (text, checked, indent) ->
                append("    ".repeat(indent.coerceIn(0, 3))).append(if (checked) "✅ " else "⬜ ").append(text.trim()).append('\n')
            }
        }
    }.trimEnd()

    fun of(note: NoteWithDetails, includeTicked: Boolean = true): String =
        format(note.note.title, note.note.body, note.sortedChecklist.map { Triple(it.text, it.isChecked, it.indentLevel) }, includeTicked)

    const val TELEGRAM_PACKAGE = "org.telegram.messenger"
    const val SIGNAL_PACKAGE = "org.thoughtcrime.securesms"
    fun telegramWebUrl(text: String): String = "https://t.me/share/url?url=" + java.net.URLEncoder.encode(" ", "UTF-8") + "&text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
}

/** Email forwarding through a Gmail label: each labelled message becomes one note. */
object GmailLabelImport {
    const val DEFAULT_LABEL = "MyKeep"

    data class Draft(val fingerprint: String, val title: String, val body: String, val sourceUrl: String, val sourceLabel: String)

    fun fingerprint(messageId: String) = "gmail-label:$messageId"

    fun draft(messageId: String, threadId: String, subject: String, from: String, date: String, text: String): Draft {
        val sender = from.substringBefore('<').trim().trim('"').ifEmpty { from }
        val body = buildString {
            if (sender.isNotEmpty()) append("From: ").append(sender).append('\n')
            if (date.isNotBlank()) append("Date: ").append(date.trim()).append('\n')
            if (isNotEmpty()) append('\n')
            append(text.trim().replace(Regex("\n{3,}"), "\n\n").take(20_000))
        }
        val subj = subject.trim().ifEmpty { "(no subject)" }
        return Draft(fingerprint(messageId), subj, body, "https://mail.google.com/mail/u/0/#all/$threadId", "Gmail: ${subj.take(60)}")
    }

    /** Plain text from a simple HTML email body. */
    fun htmlToText(html: String): String = html
        .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), "")
        .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</li>|</tr>|</h[1-6]>"), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        .lines().joinToString("\n") { it.trim() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

/** Storage cleanup helpers. */
object StorageCleanup {
    fun humanBytes(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> String.format(Locale.US, "%d KB", bytes / (1L shl 10))
        else -> "$bytes B"
    }

    /** Images bigger than this are offered for compression. */
    const val COMPRESS_OVER = 600L * 1024
    /** Longest side of a compressed image, in pixels. */
    const val MAX_SIDE = 1600
}

/** Time-blocking: an event for a note dropped on a slot. */
object TimeBlock {
    fun slotStart(dayStart: Long, hour: Int, minute: Int = 0): Long = dayStart + hour * 3_600_000L + minute * 60_000L
    val DURATIONS = listOf(15, 30, 45, 60, 90, 120)
}
