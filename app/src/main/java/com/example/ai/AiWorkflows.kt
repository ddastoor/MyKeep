package com.example.ai

import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.GroceryAisles
import com.example.domain.INote
import com.example.domain.Insights
import com.example.ui.theme.NoteColorTint
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * AI tools that work across all notes (the assistant's AI tools button): a weekly digest, a plan
 * for today, tidy-up suggestions, expenses from receipts, a grocery list from recipes, a trip
 * plan, memory lane, goals, contacts, smart search, titles and colours. Each tool gathers the notes
 * it needs here (never locked ones), asks the model once for a JSON answer and shows it first:
 * nothing changes until the user saves a note or approves a suggestion. Same tools, prompts and
 * JSON on the web (workflows.ts).
 */
enum class AiWorkflow(
    val label: String,
    val hint: String,
    val group: Group,
    val output: Output,
    val instruction: String,
    /** The user picks the notes to use first, from the likeliest ones. */
    val pick: Boolean = false,
    /** The user types something first (smart search). */
    val input: String? = null,
) {
    DIGEST("Weekly digest", "What you wrote, open to-dos, dates ahead and loose ends", Group.PLAN, Output.NOTE, "Write the user's weekly digest from the notes below (written or changed in the last 7 days, notes with open to-dos, and upcoming reminders). In \"text\" use these sections: \"## This week\" (what they wrote about, grouped by theme, 3 to 8 bullets naming the notes), \"## Open to-dos\" (the most important unticked items, with their note), \"## Coming up\" (dates and reminders in the next 14 days, soonest first), \"## Loose ends\" (things started but not finished, questions left open). Skip a section that would be empty. Put \"Weekly digest · <date range>\" in \"title\"."),
    BRIEFING("Plan my day", "Today's reminders and to-dos as a short plan", Group.PLAN, Output.NOTE, "Turn today's reminders, overdue items and open checklists below into a short, realistic plan for today. In \"text\": one encouraging line, then \"## Plan\" with time-ordered \"- \" bullets (fixed-time reminders at their times; fit the most important to-dos around them; at most 8 bullets), then \"## If there's time\" (up to 5 smaller to-dos). Put the plan's to-dos, in order, in \"items\" too. Put \"Plan for <weekday date>\" in \"title\"."),
    MEMORY("Memory lane", "On this day in past years, with a short recap", Group.PLAN, Output.NOTE, "These notes were written on this day (or within a few days of it) in past years. Write a warm, short recap in \"text\": for each year, \"### <N> years ago\" and two or three lines on what the user was doing, planning or thinking, naming the notes. End with one line that connects then and now if one fits. Put \"On this day\" in \"title\"."),
    GOALS("Goal tracker", "Goals and habits in your notes, week by week", Group.PLAN, Output.NOTE, "Find the goals and habits in the notes below (things the user wants to do regularly or achieve). In \"text\" write \"## Goals\" as a Markdown table with the columns Goal, Last 4 weeks (one mark per week, oldest first: ✅ done, ➖ some, ❌ none, from ticked items, dates and notes written that week) and Trend; then \"## Wins\" and \"## Nudges\" (2 to 4 bullets each, kind and specific). Base everything on the notes and say when there is too little to tell. Put \"Goals · week of <date>\" in \"title\"."),
    TIDY("Tidy-up assistant", "Duplicates, stale notes and messy tags; you approve each", Group.TIDY, Output.SUGGESTIONS, "Suggest how to tidy these notes. In \"suggestions\" give up to 15 of the clearest cases, each one of: {\"action\":\"merge\",\"ids\":[the ids, the one to keep first],\"reason\":...} for notes that repeat each other; {\"action\":\"archive\",\"ids\":[...],\"reason\":...} for notes that are done, out of date or not touched in a long time; {\"action\":\"retag\",\"ids\":[...],\"from\":\"old tag\",\"value\":\"better tag\",\"reason\":...} for messy, misspelled or duplicate tags; {\"action\":\"tag\",\"ids\":[...],\"value\":\"tag\",\"reason\":...} for untagged notes that clearly belong under an existing tag. Never suggest deleting. Keep each reason under 15 words. If everything looks tidy, say so in \"message\"."),
    TITLES("Auto-titles", "Names untitled notes from what they say", Group.TIDY, Output.SUGGESTIONS, "These notes have no title. For each, suggest a short, specific title (2 to 6 words, in the note's language) as {\"action\":\"title\",\"ids\":[id],\"value\":\"title\",\"reason\":\"a few words on why\"} in \"suggestions\". Skip notes too empty to name."),
    COLORS("Auto-colour & label", "Colours and tags notes by topic", Group.TIDY, Output.SUGGESTIONS, "Sort these notes by topic (such as finance, health, travel, work, home, family, shopping, food, ideas). For each note whose topic is clear give {\"action\":\"label\",\"ids\":[id],\"value\":\"tag\",\"color\":\"colour\",\"reason\":\"the topic\"} in \"suggestions\". Use one tag per topic, preferring the user's existing tags: {tags}. Give every note of a topic the same colour, from: {colors}. Skip notes whose topic is unclear."),
    SEARCH("Smart search", "\"notes from last March about the car\"", Group.TIDY, Output.RESULTS, "Turn the user's search into filters for their notes. Put them in \"filters\": {\"words\": [words to look for, with synonyms and translations, each a single word], \"from\": \"YYYY-MM-DD\" or null, \"to\": \"YYYY-MM-DD\" or null (dates the note was written or changed; resolve \"last March\", \"this week\" against today), \"tag\": a tag from {tags} or null, \"type\": \"text\", \"checklist\" or null, \"where\": \"notes\", \"archive\" or \"all\"}. Search: {input}", input = "What are you looking for?"),
    EXPENSES("Receipts to expenses", "Totals by month and category, as a table", Group.COLLECT, Output.NOTE, "From the receipts, bills and spending in the notes below, make an expense summary. In \"text\": \"## By month\" as a Markdown table (Month, Category, Amount, Notes) with a total row per month, then \"## By category\" as a table of totals, then one or two lines on what stands out. Use the currency in the notes; never invent amounts; list unreadable or unclear ones under \"## Check these\". Put \"Expenses · <period>\" in \"title\"."),
    GROCERY("Recipes to grocery list", "Pick recipes; get one combined list", Group.COLLECT, Output.NOTE, "Make one combined grocery list for cooking all the recipes below. Combine the same ingredient across recipes and add up the amounts (\"Onions – 4\"), leave out water, salt and other staples most kitchens have unless a recipe needs a lot, and put each as a short entry in \"items\", grouped by supermarket aisle (produce, bakery, meat, dairy, pantry, spices, frozen). Put \"Groceries for <recipe names>\" in \"title\" and one line in \"message\" listing the recipes.", pick = true),
    TRIP("Trip planner", "Pick travel notes; get an itinerary and checklists", Group.COLLECT, Output.NOTE, "Turn the travel notes below into one trip plan. In \"text\" write a day-by-day itinerary (\"### Day 1 · <date> · <place>\", then times and plans as \"- \" bullets, with bookings and confirmation numbers from the notes). In \"items\" put the packing list and then the bookings still to make (start those with \"Book: \"). Put \"Trip: <destination>\" in \"title\". Add \"reminders\" for departures and bookings that have dates.", pick = true),
    CONTACTS("Contacts & numbers", "Phone, account numbers and addresses into a locked note", Group.COLLECT, Output.NOTE, "Collect every phone number, email address, postal address, account or policy number, IFSC/IBAN/SWIFT code and membership or customer ID in the notes below. In \"text\" write a Markdown table per kind (\"## Phones\", \"## Accounts & IDs\", \"## Addresses\", \"## Emails\") with the columns Who/what, Number and From note. Copy numbers exactly. Put \"Contacts & numbers\" in \"title\".");

    /** Its id on the web (workflows.ts), e.g. "digest". */
    val id: String get() = name.lowercase()

    enum class Group(val label: String) { PLAN("Plan & reflect"), TIDY("Tidy up"), COLLECT("Collect") }
    enum class Output { NOTE, SUGGESTIONS, RESULTS }
}

data class Suggestion(val action: String, val ids: List<String>, val value: String?, val from: String?, val color: String?, val reason: String)
data class SearchFilters(val words: List<String>, val from: String?, val to: String?, val tag: String?, val type: String?, val where: String)
data class WorkflowResult(val base: PresetResult, val suggestions: List<Suggestion>?, val filters: SearchFilters?, val noteIds: List<String>?) {
    val title get() = base.title
    val text get() = base.text
    val items get() = base.items
    val reminders get() = base.reminders
    val message get() = base.message
}

/** A tool with nothing to read; its message is shown as-is. */
class NothingToDo(message: String) : Exception(message)

object AiWorkflows {
    val WORKFLOW_FORMAT = AiPresets.RESULT_FORMAT + " Also: \"suggestions\" (array of {\"action\", \"ids\", \"value\", \"from\", \"color\", \"reason\"}) and \"filters\" (object), only when the task asks for them."
    private const val DAY = 86_400_000L
    private val ACTIONS = setOf("merge", "archive", "retag", "tag", "title", "label")

    // ---------------- Gathering notes ----------------
    /** Notes the tools may read: not trashed, never locked or sensitive. */
    fun usable(notes: List<NoteWithDetails>) = notes.filter { !it.note.isTrashed && !it.note.isPrivate }
    private fun active(notes: List<NoteWithDetails>) = usable(notes).filter { !it.note.isArchived }
    private fun openItems(d: NoteWithDetails) = d.sortedChecklist.filter { !it.isChecked }
    fun fullText(d: NoteWithDetails) = Insights.fullText(INote.from(d))
    fun dayStart(ms: Long): Long = Calendar.getInstance().apply {
        timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private val RECIPE = Regex("\\b(recipe|ingredients?|tbsp|tsp|teaspoons?|tablespoons?|cups?|grams?|\\d+\\s?g\\b|bake|simmer|saut[eé]|marinate|preheat|serves)\\b", RegexOption.IGNORE_CASE)
    private val TRAVEL = Regex("\\b(trip|travel|flight|hotel|airbnb|itinerary|booking|visa|airport|train|holiday|vacation|passport|check-?in|pnr)\\b", RegexOption.IGNORE_CASE)
    private val MONEY = Regex("(₹|\\$|€|£|\\brs\\.?\\s?\\d|\\binr\\b|\\busd\\b|\\btotal\\b|\\bamount\\b|\\bpaid\\b|\\breceipt\\b|\\bbill\\b|\\binvoice\\b|\\bexpense|\\bspent\\b|\\bgst\\b)", RegexOption.IGNORE_CASE)
    private val GOAL = Regex("\\b(goals?|habits?|resolutions?|targets?|streak|every ?day|daily|weekly|workout|exercise|gym|run(ning)?|walk(ing)?|meditat\\w*|read(ing)?|learn(ing)?|practice|diet|weight|sleep|journal)\\b", RegexOption.IGNORE_CASE)
    private val NUMBERS = Regex("(\\+?\\d[\\d\\s\\-()]{7,}\\d|[\\w.+-]+@[\\w-]+\\.[\\w.]+|\\b[A-Z]{4}0[A-Z0-9]{6}\\b|\\b[A-Z]{2}\\d{2}[A-Z0-9]{10,30}\\b|\\b\\d{6}\\b|\\b(account|a/c|acct|policy|customer id|member(ship)? (no|number|id)|ifsc|iban|swift|address)\\b)", RegexOption.IGNORE_CASE)

    /** The notes a picking tool offers first: the likeliest at the top. */
    fun candidates(w: AiWorkflow, notes: List<NoteWithDetails>): List<NoteWithDetails> {
        val re = when (w) { AiWorkflow.GROCERY -> RECIPE; AiWorkflow.TRIP -> TRAVEL; else -> null }
        val list = usable(notes)
        if (re == null) return list
        fun score(d: NoteWithDetails) = (if (re.containsMatchIn(d.note.title)) 2 else 0) + (if (re.containsMatchIn(fullText(d))) 1 else 0)
        return list.sortedWith(compareByDescending<NoteWithDetails> { score(it) }.thenByDescending { it.note.updatedAt })
    }

    /** Whether a candidate is ticked to start with. */
    fun preselected(w: AiWorkflow, d: NoteWithDetails, now: Long = System.currentTimeMillis()): Boolean = when (w) {
        AiWorkflow.GROCERY -> RECIPE.containsMatchIn(d.note.title) || (RECIPE.containsMatchIn(fullText(d)) && fullText(d).contains("ingredient", ignoreCase = true))
        AiWorkflow.TRIP -> TRAVEL.containsMatchIn(fullText(d)) && now - d.note.updatedAt < 120 * DAY
        else -> false
    }

    /** On this day in past years; within 3 days when nothing falls on the day itself. */
    fun memoryNotes(notes: List<NoteWithDetails>, now: Long): List<NoteWithDetails> {
        val today = Calendar.getInstance().apply { timeInMillis = now }
        val todayStart = dayStart(now)
        fun near(window: Int) = usable(notes).filter { d ->
            if (d.note.createdAt <= 0) return@filter false
            val c = Calendar.getInstance().apply { timeInMillis = d.note.createdAt }
            if (c.get(Calendar.YEAR) >= today.get(Calendar.YEAR)) return@filter false
            val sameDay = Calendar.getInstance().apply { clear(); set(today.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)) }.timeInMillis
            kotlin.math.abs(sameDay - todayStart) <= window * DAY
        }
        return near(0).ifEmpty { near(3) }.sortedByDescending { it.note.createdAt }.take(20)
    }

    /** Which notes each tool reads, newest first, already capped. */
    fun gather(w: AiWorkflow, notes: List<NoteWithDetails>, now: Long, picked: List<String> = emptyList()): List<NoteWithDetails> {
        val all = active(notes)
        fun recent(days: Int) = all.filter { it.note.updatedAt >= now - days * DAY }
        val byNew = compareByDescending<NoteWithDetails> { it.note.updatedAt }
        fun uniq(list: List<NoteWithDetails>) = list.distinctBy { it.note.id }
        return when (w) {
            AiWorkflow.DIGEST -> uniq(
                recent(7).sortedWith(byNew).take(40) +
                    all.filter { openItems(it).isNotEmpty() }.sortedWith(byNew).take(15) +
                    all.filter { d -> d.note.reminderTimeMillis?.let { it >= now - DAY && it <= now + 14 * DAY } == true },
            )
            AiWorkflow.BRIEFING -> {
                val end = dayStart(now) + DAY
                uniq(
                    all.filter { d -> d.note.reminderTimeMillis?.let { it < end && it >= now - 7 * DAY } == true } +
                        all.filter { openItems(it).isNotEmpty() && (it.note.isPinned || it.note.updatedAt >= now - 14 * DAY) }.sortedWith(byNew).take(15),
                )
            }
            AiWorkflow.MEMORY -> memoryNotes(notes, now)
            AiWorkflow.GOALS -> all.filter { GOAL.containsMatchIn(fullText(it)) && it.note.updatedAt >= now - 120 * DAY }.sortedWith(byNew).take(30)
            AiWorkflow.TIDY -> usable(notes).sortedWith(byNew).take(150)
            AiWorkflow.TITLES -> all.filter { it.note.title.isBlank() && fullText(it).isNotBlank() }.sortedWith(byNew).take(40)
            AiWorkflow.COLORS -> all.filter { it.note.colorKey == "DEFAULT" || it.tags.isEmpty() }.filter { fullText(it).isNotBlank() }.sortedWith(byNew).take(60)
            AiWorkflow.SEARCH -> emptyList()
            AiWorkflow.EXPENSES -> usable(notes).filter { MONEY.containsMatchIn(fullText(it)) }.sortedWith(byNew).take(80)
            AiWorkflow.GROCERY, AiWorkflow.TRIP -> usable(notes).filter { it.note.id in picked }.take(12)
            AiWorkflow.CONTACTS -> usable(notes).filter { NUMBERS.containsMatchIn(fullText(it)) }.sortedWith(byNew).take(80)
        }
    }

    /** One note as the model sees it: id, title, dates, tags and its text (cut). */
    fun noteBlock(d: NoteWithDetails, tags: List<TagEntity>, maxChars: Int, now: Long): String {
        val n = d.note
        val meta = mutableListOf("written ${AiTools.localIso(n.createdAt).take(10)}", "changed ${AiTools.localIso(n.updatedAt).take(10)}")
        n.reminderTimeMillis?.let { meta += "reminder ${AiTools.localIso(it).replace('T', ' ')}${if (it < now) " (past)" else ""}" }
        val tagNames = d.tags.map { AiTools.tagPath(it.id, tags) }.filter { it.isNotEmpty() }
        if (tagNames.isNotEmpty()) meta += "tags: ${tagNames.joinToString(", ")}"
        if (n.isPinned) meta += "pinned"
        if (n.isArchived) meta += "archived"
        if (n.colorKey != "DEFAULT") meta += "colour ${n.colorKey.lowercase()}"
        val lines = mutableListOf("[${n.id}] ${n.title.trim().ifEmpty { "(untitled)" }} · ${meta.joinToString(" · ")}")
        if (n.body.isNotBlank()) lines += n.body.trim()
        d.sortedChecklist.forEach { lines += "${"  ".repeat(it.indentLevel)}[${if (it.isChecked) "x" else " "}] ${it.text}" }
        d.attachments.forEach { a ->
            val t = listOf(a.caption, a.transcript).filter { it.isNotBlank() }.joinToString(" — ")
            if (t.isNotEmpty()) lines += "(${a.type.lowercase()}: $t)"
        }
        val text = lines.joinToString("\n")
        return if (text.length > maxChars) text.take(maxChars) + " …(cut)" else text
    }

    /** How much of each note to send: short for tools that scan many notes. */
    private fun perNote(w: AiWorkflow) = when (w) {
        AiWorkflow.DIGEST -> 1200; AiWorkflow.BRIEFING, AiWorkflow.MEMORY, AiWorkflow.GOALS -> 1500; AiWorkflow.TIDY -> 300
        AiWorkflow.TITLES -> 600; AiWorkflow.COLORS -> 400; AiWorkflow.SEARCH -> 0; AiWorkflow.EXPENSES -> 2000
        AiWorkflow.GROCERY -> 4000; AiWorkflow.TRIP -> 5000; AiWorkflow.CONTACTS -> 2500
    }
    private const val BUDGET = 60_000

    fun buildContext(w: AiWorkflow, notes: List<NoteWithDetails>, tags: List<TagEntity>, now: Long): String {
        val out = mutableListOf<String>()
        var used = 0
        for (d in notes) {
            val block = noteBlock(d, tags, perNote(w), now)
            if (used + block.length > BUDGET) break
            out += block
            used += block.length + 2
        }
        return out.joinToString("\n\n")
    }

    fun buildPrompt(w: AiWorkflow, input: String, allTags: List<String>, now: Long): String {
        val instruction = w.instruction
            .replace("{input}", input.trim())
            .replace("{tags}", if (allTags.isEmpty()) "(none yet)" else allTags.take(80).joinToString(", "))
            .replace("{colors}", NoteColorTint.entries.map { it.key }.filter { it != "DEFAULT" }.joinToString(", "))
        return listOf(
            "You help the user of MyKeep, a notes app, with their notes. Notes are given as \"[id] title · details\" followed by their text.",
            "Today is ${SimpleDateFormat("EEEE", Locale.US).format(Date(now))} ${AiTools.localIso(now).take(10)}.",
            "Answer in the language most of the notes are written in. Use only note ids that appear below.",
            "Task: $instruction",
            WORKFLOW_FORMAT,
        ).joinToString("\n")
    }

    // ---------------- Reading the answer ----------------
    fun parse(raw: String, knownIds: Set<String>): WorkflowResult? {
        val base = AiPresets.parse(raw) ?: return null
        var s = raw.trim()
        Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(s)?.let { s = it.groupValues[1].trim() }
        val j = runCatching { JSONObject(s.substring(s.indexOf('{'), s.lastIndexOf('}') + 1)) }.getOrNull() ?: JSONObject()
        fun JSONObject.str(key: String) = if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() }
        val suggestions = j.optJSONArray("suggestions")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { x ->
                val ids = when (val v = x.opt("ids")) {
                    is JSONArray -> (0 until v.length()).map { v.opt(it)?.toString().orEmpty().trim() }
                    null -> emptyList()
                    else -> listOf(v.toString().trim())
                }.filter { it in knownIds }
                Suggestion(x.optString("action"), ids, x.str("value"), x.str("from"), x.str("color")?.uppercase(), x.str("reason").orEmpty())
            }.filter { x ->
                x.action in ACTIONS && x.ids.isNotEmpty() && (x.action != "merge" || x.ids.size > 1) &&
                    (x.action !in setOf("retag", "tag", "title", "label") || x.value != null)
            }
        }?.ifEmpty { null }
        val filters = j.optJSONObject("filters")?.let { f ->
            val words = f.optJSONArray("words")?.let { a -> (0 until a.length()).map { a.opt(it)?.toString().orEmpty().trim() }.filter { it.isNotEmpty() } }.orEmpty()
            val type = f.optString("type").takeIf { it == "text" || it == "checklist" }
            val where = f.optString("where").takeIf { it == "archive" || it == "all" } ?: "notes"
            SearchFilters(words, f.str("from"), f.str("to"), f.str("tag"), type, where)
        }
        return WorkflowResult(base, suggestions, filters, null)
    }

    // ---------------- Smart search ----------------
    /** Finds the notes that match the model's filters: any of the words, within the dates and tag. */
    fun applyFilters(f: SearchFilters, notes: List<NoteWithDetails>, tags: List<TagEntity>, limit: Int = 30): List<NoteWithDetails> {
        val fromMs = f.from?.take(10)?.let { AiTools.parseLocalTime(it) }?.let { dayStart(it) }
        val toMs = f.to?.take(10)?.let { AiTools.parseLocalTime(it) }?.let { dayStart(it) + DAY - 1 }
        val words = f.words.map { it.lowercase() }.filter { it.length >= 2 }
        val tag = f.tag?.lowercase()?.replace(" › ", "/")
        return usable(notes)
            .filter { if (f.where == "all") true else if (f.where == "archive") it.note.isArchived else !it.note.isArchived }
            .filter { f.type == null || (f.type == "checklist") == (it.note.noteType == NoteType.CHECKLIST) }
            .filter { fromMs == null || maxOf(it.note.createdAt, it.note.updatedAt) >= fromMs }
            .filter { toMs == null || minOf(it.note.createdAt, it.note.updatedAt) <= toMs }
            .filter { d -> tag == null || d.tags.any { t -> val p = AiTools.tagPath(t.id, tags).lowercase(); p == tag || p.startsWith("$tag/") || p.substringAfterLast('/') == tag } }
            .map { d ->
                val title = d.note.title.lowercase()
                val text = fullText(d).lowercase()
                d to words.sumOf { w -> (if (title.contains(w)) 3 else 0) + (if (text.contains(w)) 1 else 0) }
            }
            .filter { words.isEmpty() || it.second > 0 }
            .sortedWith(compareByDescending<Pair<NoteWithDetails, Int>> { it.second }.thenByDescending { it.first.note.updatedAt })
            .take(limit)
            .map { it.first }
    }

    // ---------------- Running a tool ----------------
    suspend fun run(
        cfg: AiConfig, w: AiWorkflow, notes: List<NoteWithDetails>, tags: List<TagEntity>,
        input: String = "", picked: List<String> = emptyList(), now: Long = System.currentTimeMillis(),
    ): WorkflowResult {
        val used = gather(w, notes, now, picked)
        if (w != AiWorkflow.SEARCH && used.isEmpty()) throw NothingToDo(emptyMessage(w))
        val allTags = tags.map { AiTools.tagPath(it.id, tags) }.distinct().sorted()
        val context = if (w == AiWorkflow.SEARCH) "Search: $input" else buildContext(w, used, tags, now)
        val reply = AiProviders.callModel(cfg, buildPrompt(w, input, allTags, now), listOf(AiMessage.User(context)), json = true)
        val r = parse(reply.text, used.map { it.note.id }.toSet()) ?: throw AiException("The AI sent back an empty answer. Try again.")
        if (w == AiWorkflow.SEARCH) {
            val f = r.filters ?: SearchFilters(input.split(Regex("\\s+")).filter { it.isNotBlank() }, null, null, null, null, "notes")
            return r.copy(filters = f, noteIds = applyFilters(f, notes, tags).map { it.note.id })
        }
        if (w == AiWorkflow.GROCERY && r.items != null) {
            // The app's own aisle order, the same as "Sort by aisle" on a list; the model's order within an aisle.
            val sorted = r.items!!.withIndex().sortedWith(compareBy<IndexedValue<String>> { GroceryAisles.classify(it.value).ordinal }.thenBy { it.index }).map { it.value }
            return r.copy(base = r.base.copy(items = sorted))
        }
        return r
    }

    fun emptyMessage(w: AiWorkflow): String = when (w) {
        AiWorkflow.MEMORY -> "No notes from this day in past years yet."
        AiWorkflow.TITLES -> "Every note already has a title."
        AiWorkflow.COLORS -> "Every note already has a colour and a tag."
        AiWorkflow.EXPENSES -> "No receipts, bills or amounts found in your notes."
        AiWorkflow.CONTACTS -> "No phone numbers, account numbers or addresses found in your notes."
        AiWorkflow.GOALS -> "No goals or habits found in notes from the last few months."
        AiWorkflow.BRIEFING -> "Nothing due today and no open to-dos. Enjoy the day!"
        AiWorkflow.GROCERY -> "Pick at least one recipe note."
        AiWorkflow.TRIP -> "Pick at least one travel note."
        else -> "There are no notes to work with yet."
    }

    /** A short line describing a suggestion, for the approve list. */
    fun describe(s: Suggestion, titleOf: (String) -> String): String {
        val names = s.ids.map { "“${titleOf(it)}”" }
        val list = if (names.size > 3) "${names.take(3).joinToString(", ")} and ${names.size - 3} more" else names.joinToString(", ")
        return when (s.action) {
            "merge" -> "Merge ${names.drop(1).joinToString(", ")} into ${names.first()}"
            "archive" -> "Archive $list"
            "retag" -> "Retag $list from ${s.from ?: "?"} to ${s.value}"
            "tag" -> "Tag $list with ${s.value}"
            "title" -> "Title $list: “${s.value}”"
            else -> "$list: tag ${s.value}${s.color?.let { ", ${it.lowercase()}" }.orEmpty()}"
        }
    }

    // ---------------- Approving a suggestion ----------------
    /** Carries out one approved suggestion with the assistant's own tools, so Undo puts it all back. Returns an error or null. */
    suspend fun apply(s: Suggestion, port: AiNotesPort, fx: TurnEffects): String? {
        suspend fun call(name: String, args: JSONObject): String? = AiTools.run(ToolCall(name, name, args), port, fx).optString("error").takeIf { it.isNotEmpty() }
        return when (s.action) {
            "archive" -> call("organize_notes", JSONObject().put("ids", JSONArray(s.ids)).put("action", "archive"))
            "tag" -> call("tag_notes", JSONObject().put("ids", JSONArray(s.ids)).put("add", JSONArray(listOf(s.value))))
            "retag" -> call("tag_notes", JSONObject().put("ids", JSONArray(s.ids)).put("add", JSONArray(listOf(s.value))).put("remove", JSONArray(listOfNotNull(s.from))))
            "title" -> call("update_note", JSONObject().put("id", s.ids.first()).put("title", s.value))
            "label" -> {
                val err = call("tag_notes", JSONObject().put("ids", JSONArray(s.ids)).put("add", JSONArray(listOf(s.value))))
                if (err == null && s.color != null && NoteColorTint.entries.any { it.key == s.color }) s.ids.forEach { call("update_note", JSONObject().put("id", it).put("color", s.color)) }
                err
            }
            "merge" -> {
                val all = port.notes()
                val notes = s.ids.mapNotNull { id -> all.firstOrNull { it.note.id == id } }.filter { !it.note.isPrivate && !it.note.isTrashed }
                if (notes.size < 2) return "Those notes have changed; nothing to merge."
                notes.forEach { AiTools.rememberBefore(fx, it, port) }
                port.merge(notes.first().note.id, notes.drop(1).map { it.note.id })
                fx.actions += "Merged ${notes.size} notes into “${notes.first().note.title.trim().ifEmpty { "Untitled" }}”"
                null
            }
            else -> "Unknown suggestion"
        }
    }

    // ---------------- The weekly digest, every Sunday ----------------
    /** Midnight at the start of the latest Sunday (today, on a Sunday). */
    fun lastSunday(now: Long): Long = Calendar.getInstance().apply {
        timeInMillis = dayStart(now)
        add(Calendar.DAY_OF_MONTH, -(get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY))
    }.timeInMillis

    /** Whether this week's automatic digest is still to be made. */
    fun digestDue(enabled: Boolean, lastAt: Long, now: Long): Boolean = enabled && lastAt < lastSunday(now)
}
