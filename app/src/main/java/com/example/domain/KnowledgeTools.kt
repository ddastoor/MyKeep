package com.example.domain

import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Shared pure domain logic for Quick-Peek linked notes, Spending & receipt totals,
 * and Reusable text snippets. Mirrored 1:1 in web/src/domain/knowledgeTools.ts.
 */
object KnowledgeTools {

    // ------------------------------------------------------------------ 1. Quick-Peek linked notes

    data class QuickPeekPreview(
        val noteId: String,
        val title: String,
        val isPrivate: Boolean,
        val bodyPreview: String,
        val checklistPreview: List<Pair<String, Boolean>>,
        val totalChecklistCount: Int,
        val tagNames: List<String>,
        val attachmentCount: Int,
        val updatedAt: Long,
        val colorKey: String,
    )

    private const val MAX_PREVIEW_CHARS = 600
    private const val MAX_CHECKLIST_PREVIEW = 12

    /** Builds a read-only peek preview for a linked note. Locked/sensitive notes are always masked. */
    fun buildQuickPeek(details: NoteWithDetails, tags: List<TagEntity> = details.tags): QuickPeekPreview {
        val note = details.note
        if (note.isPrivate) {
            return QuickPeekPreview(
                noteId = note.id,
                title = "Locked note",
                isPrivate = true,
                bodyPreview = "",
                checklistPreview = emptyList(),
                totalChecklistCount = 0,
                tagNames = emptyList(),
                attachmentCount = 0,
                updatedAt = note.updatedAt,
                colorKey = note.colorKey,
            )
        }
        val tagById = tags.associateBy { it.id }
        val tagNames = details.tags.map { tagById[it.id]?.name ?: it.name }.distinct()
        val bodyTrimmed = note.body.trim()
        val bodyPreview = if (bodyTrimmed.length > MAX_PREVIEW_CHARS) {
            bodyTrimmed.take(MAX_PREVIEW_CHARS).trimEnd() + "…"
        } else {
            bodyTrimmed
        }
        val items = details.sortedChecklist.filter { it.text.isNotBlank() }
        return QuickPeekPreview(
            noteId = note.id,
            title = note.title.trim().ifEmpty { "Untitled note" },
            isPrivate = false,
            bodyPreview = bodyPreview,
            checklistPreview = items.take(MAX_CHECKLIST_PREVIEW).map { it.text.trim() to it.isChecked },
            totalChecklistCount = items.size,
            tagNames = tagNames,
            attachmentCount = details.attachments.size,
            updatedAt = note.updatedAt,
            colorKey = note.colorKey,
        )
    }

    // ------------------------------------------------------------------ 2. Spending & receipt totals

    enum class SpendingPeriod(val label: String) {
        ALL("All time"),
        THIS_MONTH("This month"),
        LAST_30_DAYS("Last 30 days"),
        THIS_YEAR("This year"),
    }

    data class ExpenseEntry(
        val noteId: String,
        val noteTitle: String,
        val label: String,
        val currency: String,
        val amount: Double,
        val timestamp: Long,
        val monthKey: String,
        val monthLabel: String,
        val tagIds: List<String>,
    )

    data class CurrencyTotal(
        val currency: String,
        val total: Double,
        val count: Int,
        val formatted: String,
    )

    data class MonthSpending(
        val monthKey: String,
        val monthLabel: String,
        val totals: List<CurrencyTotal>,
        val entryCount: Int,
    )

    data class TagSpending(
        val tagId: String?,
        val tagName: String,
        val totals: List<CurrencyTotal>,
        val entryCount: Int,
    )

    data class SpendingSummary(
        val entries: List<ExpenseEntry>,
        val byCurrency: List<CurrencyTotal>,
        val byMonth: List<MonthSpending>,
        val byTag: List<TagSpending>,
        val noteCount: Int,
    )

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private const val DAY_MS = 86_400_000L
    private const val MAX_AMOUNT = 1_000_000_000_000.0

    // Matches either prefix currency (₹25,000 / Rs. 1,200 / $49.99 / USD 120) or suffix (450 AED / 2500 INR / 500₹).
    private val AMOUNT_REGEX = Regex(
        """(?:(₹|\$|€|£|¥|\bRs\.|\bUS\$|\b(?:Rs|INR|USD|EUR|GBP|JPY|AED|SGD|AUD|CAD)\b)\s*(\d{1,3}(?:,\d{2,3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)(?![\p{L}\p{N}])|(?<![\p{L}\p{N}])(\d{1,3}(?:,\d{2,3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)\s*(₹|\b(?:INR|USD|EUR|GBP|JPY|AED|SGD|AUD|CAD)\b)(?![\p{L}\p{N}]))""",
        RegexOption.IGNORE_CASE,
    )
    private val LEADING_MARKUP = Regex("""^\s*(?:[-*+•]\s+(?:\[[ xX]]\s+)?|\d+[.)]\s+|#{1,6}\s+|>\s+)*""")

    fun normalizeCurrency(raw: String): String = when (raw.trim().uppercase(Locale.ROOT).trimEnd('.')) {
        "₹", "RS", "INR" -> "₹"
        "$", "US$", "USD" -> "$"
        "€", "EUR" -> "€"
        "£", "GBP" -> "£"
        "¥", "JPY" -> "¥"
        else -> raw.trim().uppercase(Locale.ROOT)
    }

    /** Formats a currency total cleanly (Indian comma grouping for ₹, 3-digit grouping otherwise). */
    fun formatMoney(currency: String, amount: Double): String {
        val roundedCents = (abs(amount) * 100.0).roundToLong()
        val whole = roundedCents / 100L
        val cents = (roundedCents % 100L).toInt()
        val grouped = if (currency == "₹") formatIndianInt(whole) else formatWesternInt(whole)
        val num = if (cents == 0) grouped else "$grouped.${cents.toString().padStart(2, '0')}"
        val sign = if (amount < 0) "-" else ""
        val spacer = if (currency.length > 1) " " else ""
        return "$sign$currency$spacer$num"
    }

    private fun formatWesternInt(n: Long): String {
        val s = n.toString()
        val out = StringBuilder()
        for (i in s.indices) {
            val fromRight = s.length - i
            if (i > 0 && fromRight % 3 == 0) out.append(',')
            out.append(s[i])
        }
        return out.toString()
    }

    private fun formatIndianInt(n: Long): String {
        val s = n.toString()
        if (s.length <= 3) return s
        val last3 = s.takeLast(3)
        val head = s.dropLast(3)
        val out = StringBuilder()
        for (i in head.indices) {
            val fromRight = head.length - i
            if (i > 0 && fromRight % 2 == 0) out.append(',')
            out.append(head[i])
        }
        return "$out,$last3"
    }

    /** Extracts (currency, amount, cleanedLabel) pairs from a single line of text. */
    fun extractLineAmounts(line: String, fallbackLabel: String): List<Triple<String, Double, String>> {
        if (line.isBlank()) return emptyList()
        val matches = AMOUNT_REGEX.findAll(line).toList()
        if (matches.isEmpty()) return emptyList()
        val cleaned = line
            .replace(AMOUNT_REGEX, " ")
            .replace(LEADING_MARKUP, "")
            .replace(Regex("""[*_`~]+"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', ':', '-', '–', '—', '·', '|', '(', ')', ',', ';')
            .take(80)
            .ifBlank { fallbackLabel }
        return matches.mapNotNull { m ->
            val rawCurr = m.groupValues[1].ifEmpty { m.groupValues[4] }
            val rawNum = m.groupValues[2].ifEmpty { m.groupValues[3] }
            val amount = rawNum.replace(",", "").toDoubleOrNull() ?: return@mapNotNull null
            if (amount <= 0.0 || amount >= MAX_AMOUNT) return@mapNotNull null
            Triple(normalizeCurrency(rawCurr), round2(amount), cleaned)
        }
    }

    private fun round2(v: Double): Double = (v * 100.0).roundToLong() / 100.0

    /** Computes spending totals across non-trashed, non-private notes. */
    fun summarizeSpending(
        notes: List<NoteWithDetails>,
        tags: List<TagEntity>,
        period: SpendingPeriod = SpendingPeriod.ALL,
        tagId: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): SpendingSummary {
        val nowCal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
        val nowYear = nowCal.get(Calendar.YEAR)
        val nowMonth = nowCal.get(Calendar.MONTH)
        val tagNameById = tags.associate { it.id to it.name }

        val entries = mutableListOf<ExpenseEntry>()
        for (d in notes) {
            val n = d.note
            if (n.isTrashed || n.isPrivate) continue
            val noteTagIds = d.tags.map { it.id }
            if (tagId != null && tagId !in noteTagIds) continue
            val ts = if (n.createdAt > 0L) n.createdAt else n.updatedAt
            val cal = Calendar.getInstance(timeZone).apply { timeInMillis = ts }
            val y = cal.get(Calendar.YEAR)
            val m = cal.get(Calendar.MONTH)
            val inPeriod = when (period) {
                SpendingPeriod.ALL -> true
                SpendingPeriod.THIS_MONTH -> y == nowYear && m == nowMonth
                SpendingPeriod.LAST_30_DAYS -> ts >= nowMillis - 30L * DAY_MS
                SpendingPeriod.THIS_YEAR -> y == nowYear
            }
            if (!inPeriod) continue

            val noteTitle = n.title.trim().ifEmpty { "Untitled note" }
            val monthKey = "%04d-%02d".format(Locale.US, y, m + 1)
            val monthLabel = "${MONTHS[m]} $y"
            val lines = buildList {
                if (n.title.isNotBlank()) add(n.title)
                addAll(n.body.lines())
                d.sortedChecklist.forEach { add(it.text) }
            }
            for (line in lines) {
                extractLineAmounts(line, noteTitle).forEach { (currency, amount, label) ->
                    entries += ExpenseEntry(
                        noteId = n.id,
                        noteTitle = noteTitle,
                        label = label,
                        currency = currency,
                        amount = amount,
                        timestamp = ts,
                        monthKey = monthKey,
                        monthLabel = monthLabel,
                        tagIds = noteTagIds,
                    )
                }
            }
        }

        val sortedEntries = entries.sortedWith(compareByDescending<ExpenseEntry> { it.timestamp }.thenByDescending { it.amount })
        val byCurrency = aggregateCurrencies(sortedEntries)
        val byMonth = sortedEntries
            .groupBy { it.monthKey }
            .entries
            .sortedByDescending { it.key }
            .map { (mk, list) ->
                MonthSpending(
                    monthKey = mk,
                    monthLabel = list.first().monthLabel,
                    totals = aggregateCurrencies(list),
                    entryCount = list.size,
                )
            }

        val tagBuckets = linkedMapOf<String?, MutableList<ExpenseEntry>>()
        for (e in sortedEntries) {
            if (e.tagIds.isEmpty()) {
                tagBuckets.getOrPut(null) { mutableListOf() } += e
            } else {
                e.tagIds.forEach { tid -> tagBuckets.getOrPut(tid) { mutableListOf() } += e }
            }
        }
        val byTag = tagBuckets.entries
            .map { (tid, list) ->
                TagSpending(
                    tagId = tid,
                    tagName = if (tid == null) "Untagged" else tagNameById[tid] ?: "Tag",
                    totals = aggregateCurrencies(list),
                    entryCount = list.size,
                )
            }
            .sortedWith(compareByDescending<TagSpending> { it.totals.sumOf { t -> t.total } }.thenBy { it.tagName.lowercase(Locale.ROOT) })

        return SpendingSummary(
            entries = sortedEntries,
            byCurrency = byCurrency,
            byMonth = byMonth,
            byTag = byTag,
            noteCount = sortedEntries.map { it.noteId }.toSet().size,
        )
    }

    private fun aggregateCurrencies(list: List<ExpenseEntry>): List<CurrencyTotal> =
        list.groupBy { it.currency }
            .map { (curr, items) ->
                val sum = round2(items.sumOf { it.amount })
                CurrencyTotal(curr, sum, items.size, formatMoney(curr, sum))
            }
            .sortedWith(compareByDescending<CurrencyTotal> { it.count }.thenByDescending { it.total })

    // ------------------------------------------------------------------ 3. Reusable text snippets

    data class TextSnippet(
        val id: String,
        val title: String,
        val trigger: String,
        val body: String,
        val category: String = "Personal",
        val isBuiltIn: Boolean = false,
    )

    val BUILT_IN_SNIPPETS: List<TextSnippet> = listOf(
        TextSnippet(
            id = "snip_action",
            title = "Action item",
            trigger = "action",
            body = "- [ ] **Owner:** Next step (due date)",
            category = "Work",
            isBuiltIn = true,
        ),
        TextSnippet(
            id = "snip_call",
            title = "Call notes",
            trigger = "call",
            body = "**Call with:** \n**Summary:** \n**Follow-up:** \n- [ ] ",
            category = "Work",
            isBuiltIn = true,
        ),
        TextSnippet(
            id = "snip_decision",
            title = "Decision log",
            trigger = "decision",
            body = "> **Decision:** \n> **Why:** \n> **Owner:** ",
            category = "Work",
            isBuiltIn = true,
        ),
        TextSnippet(
            id = "snip_signoff",
            title = "Email sign-off",
            trigger = "signoff",
            body = "Thanks,\n",
            category = "Personal",
            isBuiltIn = true,
        ),
        TextSnippet(
            id = "snip_pros_cons",
            title = "Pros & cons",
            trigger = "pros",
            body = "### Pros\n- \n\n### Cons\n- ",
            category = "Personal",
            isBuiltIn = true,
        ),
    )

    fun normalizeTrigger(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9_-]+"""), "").take(24)

    fun filterSnippets(snippets: List<TextSnippet>, query: String): List<TextSnippet> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return snippets
        return snippets.mapNotNull { s ->
            val trig = s.trigger.lowercase(Locale.ROOT)
            val title = s.title.lowercase(Locale.ROOT)
            val cat = s.category.lowercase(Locale.ROOT)
            val body = s.body.lowercase(Locale.ROOT)
            val rank = when {
                trig.startsWith(q) -> 0
                title.startsWith(q) -> 1
                title.contains(q) || trig.contains(q) -> 2
                cat.contains(q) || body.contains(q) -> 3
                else -> return@mapNotNull null
            }
            rank to s
        }.sortedWith(compareBy<Pair<Int, TextSnippet>> { it.first }.thenBy { it.second.title.lowercase(Locale.ROOT) })
            .map { it.second }
    }

    fun upsertSnippet(list: List<TextSnippet>, snippet: TextSnippet): List<TextSnippet> {
        val title = snippet.title.trim()
        val body = snippet.body.trimEnd()
        if (title.isEmpty() || body.isBlank()) return list
        val clean = snippet.copy(
            title = title,
            trigger = normalizeTrigger(snippet.trigger).ifEmpty { normalizeTrigger(title) },
            body = body,
            category = snippet.category.trim().ifEmpty { "Personal" },
        )
        val idx = list.indexOfFirst { it.id == clean.id }
        return if (idx >= 0) list.toMutableList().also { it[idx] = clean } else list + clean
    }

    fun deleteSnippet(list: List<TextSnippet>, id: String): List<TextSnippet> =
        list.filterNot { it.id == id }

    fun encodeSnippets(list: List<TextSnippet>): String {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("trigger", s.trigger)
                    .put("body", s.body)
                    .put("category", s.category)
                    .put("isBuiltIn", s.isBuiltIn)
            )
        }
        return arr.toString()
    }

    /** Decodes stored JSON; null/blank returns [BUILT_IN_SNIPPETS], while explicit `"[]"` stays empty. */
    fun decodeSnippets(raw: String?): List<TextSnippet> {
        if (raw == null || raw.isBlank()) return BUILT_IN_SNIPPETS
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").trim()
                val title = o.optString("title").trim()
                val body = o.optString("body")
                if (id.isEmpty() || title.isEmpty() || body.isBlank()) return@mapNotNull null
                TextSnippet(
                    id = id,
                    title = title,
                    trigger = normalizeTrigger(o.optString("trigger")).ifEmpty { normalizeTrigger(title) },
                    body = body,
                    category = o.optString("category").trim().ifEmpty { "Personal" },
                    isBuiltIn = o.optBoolean("isBuiltIn", false),
                )
            }
        }.getOrElse { BUILT_IN_SNIPPETS }
    }
}
