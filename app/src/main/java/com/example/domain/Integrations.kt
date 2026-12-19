package com.example.domain

import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/**
 * Google Sheets export rows, the calendar agenda note and the "good morning" briefing, shared
 * with the web app (web/src/domain/integrations.ts).
 */
object SheetExport {
    data class Row(val item: String, val quantity: Double?, val unit: String, val price: Double?, val done: Boolean)

    private const val UNITS = "kg|g|gm|grams?|l|ltr|litres?|liters?|ml|pcs?|pieces?|packs?|pkts?|packets?|dozen|doz|boxes|box|bottles?|cans?|bags?|lbs?|oz|x"
    private val QTY_FRONT = Regex("""^(\d+(?:[.,]\d+)?)\s*($UNITS)?\b\s*(?:of\s+)?(.+)$""", RegexOption.IGNORE_CASE)
    private val QTY_BACK = Regex("""^(.+?)\s*[-–:,]?\s*(?:x\s*)?(\d+(?:[.,]\d+)?)\s*($UNITS)?$""", RegexOption.IGNORE_CASE)
    private val PRICE = Regex("""(?:^|\s|[-–:,(@])\s*(?:(?:₹|rs\.?|inr|\$|€|£)\s*(\d+(?:[.,]\d{1,2})?)|(\d+(?:[.,]\d{1,2})?)\s*(?:₹|rs\.?|inr|/-|\$|€|£))\)?\s*$""", RegexOption.IGNORE_CASE)

    private fun num(s: String) = s.replace(',', '.').toDouble()

    fun parseItem(text: String, done: Boolean = false): Row {
        var t = text.trim()
        var price: Double? = null
        PRICE.find(t)?.let { m ->
            price = num(m.groupValues[1].ifEmpty { m.groupValues[2] })
            t = t.substring(0, m.range.first).trimEnd(' ', '-', '–', ':', ',', '(', '@').trim()
        }
        var quantity: Double? = null
        var unit = ""
        val front = QTY_FRONT.matchEntire(t)
        val back = QTY_BACK.matchEntire(t)
        if (front != null && front.groupValues[3].isNotBlank()) {
            quantity = num(front.groupValues[1])
            unit = front.groupValues[2].let { if (it.equals("x", true)) "" else it }
            t = front.groupValues[3].trim()
        } else if (back != null && back.groupValues[1].any { !it.isDigit() }) {
            quantity = num(back.groupValues[2])
            unit = back.groupValues[3]
            t = back.groupValues[1].trim()
        }
        return Row(t, quantity, unit, price, done)
    }

    fun rows(isChecklist: Boolean, body: String, items: List<Pair<String, Boolean>>): List<Row> =
        if (isChecklist) items.filter { it.first.isNotBlank() }.map { parseItem(it.first, it.second) }
        else body.lines().mapNotNull { l ->
            val m = Regex("""^\s*(?:[-*+]\s+)?(?:\[([ xX])]\s+)?(.*)$""").matchEntire(l) ?: return@mapNotNull null
            m.groupValues[2].takeIf { it.isNotBlank() }?.let { parseItem(it, m.groupValues[1].isNotBlank()) }
        }

    private fun fmt(d: Double?) = when {
        d == null -> ""
        d == Math.floor(d) -> d.toLong().toString()
        else -> d.toString()
    }

    /** Header, a row per item (with a line-total formula) and a total when there are prices. */
    fun table(rows: List<Row>): List<List<String>> {
        val out = mutableListOf(listOf("Item", "Quantity", "Unit", "Price", "Line total", "Done"))
        rows.forEachIndexed { i, r ->
            val line = i + 2
            out += listOf(r.item, fmt(r.quantity), r.unit, fmt(r.price), if (r.price != null) "=IF(B$line=\"\",D$line,B$line*D$line)" else "", if (r.done) "Yes" else "No")
        }
        if (rows.any { it.price != null }) out += listOf("Total", "", "", "", "=SUM(E2:E${rows.size + 1})", "")
        return out
    }

    fun toCsv(table: List<List<String>>): String = table.joinToString("\r\n") { r ->
        r.joinToString(",") { v -> if (v.any { it == '"' || it == ',' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v }
    }
}

object AgendaNote {
    data class Event(val id: String, val title: String, val start: Long, val end: Long, val allDay: Boolean, val location: String? = null)

    private fun day(now: Long): Triple<Int, Int, Int> {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        return Triple(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    fun key(now: Long = System.currentTimeMillis()): String {
        val (y, m, d) = day(now)
        return "agenda:%04d-%02d-%02d".format(y, m, d)
    }

    fun title(now: Long = System.currentTimeMillis()): String =
        "Agenda · " + java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(Date(now))

    private fun time(ms: Long) = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

    fun body(events: List<Event>): String {
        if (events.isEmpty()) return "No events today.\n\n## Notes\n"
        val sorted = events.sortedWith(compareBy<Event> { !it.allDay }.thenBy { it.start })
        return sorted.joinToString("\n\n") { e ->
            val whenText = if (e.allDay) "All day" else "${time(e.start)}–${time(e.end)}"
            "## $whenText · ${e.title.ifBlank { "(No title)" }}" + (e.location?.takeIf { it.isNotBlank() }?.let { "\n_${it}_" } ?: "") + "\n- "
        } + "\n"
    }

    /** Adds events that aren't in the note yet, leaving what was written under the others alone. */
    fun refresh(body: String, events: List<Event>): Pair<String, Int> {
        val missing = events.filter { "· ${it.title.ifBlank { "(No title)" }}" !in body }
        if (missing.isEmpty()) return body to 0
        val cleaned = body.replace(Regex("""^No events today\.\n*"""), "")
        return (cleaned.trimEnd() + "\n\n" + body(missing)).trimStart() to missing.size
    }
}

object MorningBriefing {
    data class Reminder(val title: String, val at: Long)

    /** What "Good morning" reads out: today's reminders and today's open daily-checklist items. */
    fun text(reminders: List<Reminder>, openDailyItems: List<String>?, now: Long = System.currentTimeMillis()): String {
        val start = Calendar.getInstance().apply {
            timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val today = reminders.filter { it.at >= start && it.at < start + 86_400_000L }.sortedBy { it.at }
        val parts = mutableListOf("Good morning.")
        if (today.isNotEmpty()) {
            parts += "You have ${today.size} reminder${if (today.size == 1) "" else "s"} today."
            today.forEach { parts += "At ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it.at))}, ${it.title.ifBlank { "a note" }}." }
        } else parts += "No reminders today."
        when {
            openDailyItems == null -> Unit
            openDailyItems.isEmpty() -> parts += "Today's checklist is all done."
            else -> {
                parts += "On today's checklist: ${openDailyItems.take(12).joinToString(", ")}."
                if (openDailyItems.size > 12) parts += "And ${openDailyItems.size - 12} more."
            }
        }
        return parts.joinToString(" ")
    }
}
