package com.example.ai

import com.example.data.local.NoteWithDetails
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One-tap AI actions inside a note (the ✨ button). The model answers with a small JSON object,
 * which the app shows as a preview to Replace, Insert or save as a new note. Same presets, prompt
 * and JSON as the web (presets.ts).
 */
enum class AiPreset(
    val label: String,
    val hint: String,
    val group: Group,
    val instruction: String,
    val input: Input = Input.NONE,
    /** Sends the note's photos with the request; only offered when the note has some. */
    val usesImages: Boolean = false,
    /** Also sends the note's photos when it has some (a prescription, a bill, a school circular), but works on text alone too. */
    val photosToo: Boolean = false,
) {
    SUMMARIZE("Summarise", "The key points in a few bullets", Group.WRITE, "Summarise the note as a short list of key points (\"- \" bullets) in \"text\". Keep every important fact, name, number and date."),
    GRAMMAR("Fix spelling & grammar", "Same words, mistakes fixed", Group.WRITE, "Fix spelling, grammar and punctuation. Keep the meaning, tone, language, line breaks and Markdown. Put the corrected text in \"text\" (or corrected list entries in \"items\" for a checklist)."),
    SHORTEN("Make it shorter", "Tighter, nothing important lost", Group.WRITE, "Rewrite the note about half as long, keeping every important fact. Put it in \"text\" (or \"items\" for a checklist)."),
    EXPAND("Make it clearer", "Fuller sentences, nothing invented", Group.WRITE, "Rewrite the note in clear, complete sentences with a tidy structure. Do not add facts that are not in the note. Put it in \"text\"."),
    TONE("Change the tone", "More professional, friendlier…", Group.WRITE, "Rewrite the note in a {input} tone. Keep every fact, the language and the Markdown. Put it in \"text\" (or \"items\" for a checklist).", input = Input.TONE),
    CONTINUE("Continue writing", "Picks up where you left off", Group.WRITE, "Continue the note from where it ends, in the same voice, language and format: one to three paragraphs, or 3 to 8 more entries for a list. Put only the new part in \"text\" (or \"items\" for a list). Do not repeat what is already there."),
    TRANSLATE("Translate", "Into the language you pick", Group.WRITE, "Translate the note into {input}. Keep the Markdown and line breaks. Put the translation in \"text\" (and list entries in \"items\" for a checklist) and the translated title in \"title\".", input = Input.LANGUAGE),
    BILINGUAL("Side-by-side translation", "Original and translation together", Group.WRITE, "Make a bilingual version of the note: its own language and {input}, side by side. In \"text\" write a Markdown table with two columns, headed with the two language names, and one row per sentence, heading or list entry: the original on the left and the translation on the right. Keep the note's order.", input = Input.LANGUAGE),
    CHECKLIST("Make a checklist", "Turn the text into tickable items", Group.ORGANISE, "Turn the note into a checklist: put each task or item as a short entry in \"items\". Keep the order. Leave out headings and filler."),
    ACTIONS("Pull out to-dos", "A checklist of every task, voice notes too", Group.ORGANISE, "Find every task, to-do or action item in the note, its voice-note transcripts and attachment text. Put each as a short entry in \"items\". If there are none, say so in \"message\"."),
    STEPS("Break into steps", "A big task as dated steps", Group.ORGANISE, "Break the task or goal in the note (for example \"plan Diwali party\") into 5 to 15 concrete steps, in order. Put each step in \"items\", starting with its target date when that helps (\"Sat 12 Oct – Book the caterer\"). Plan backwards from any deadline in the note, starting no earlier than today. Add \"reminders\" for the 1 to 4 steps that matter most."),
    DATES("Find dates & reminders", "Set reminders or add to Google Calendar", Group.ORGANISE, "Find every date, deadline or appointment in the note. For each, add an entry to \"reminders\" with \"what\" (a few words) and \"at\" (local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like \"next Friday\" against today). If there are none, say so in \"message\"."),
    TITLE_TAGS("Suggest title & tags", "A clear title and 1 to 3 tags", Group.ORGANISE, "Suggest a short, specific title in \"title\" and 1 to 3 tags in \"tags\". Prefer tags the user already has: {tags}."),
    TEMPLATE("Fill a template", "Meeting note, trip plan, brief… from a rough line", Group.ORGANISE, "Turn the note, even if it is only a rough line, into a filled-in \"{input}\": use the usual headings and fields for that kind of document and fill them from the note. Where the note says nothing, put a short placeholder in square brackets such as [time]; never invent facts. Put it in \"text\" and a fitting title in \"title\".", input = Input.TEMPLATE),
    RESTRUCTURE("Restructure note", "Reorganise cleanly without losing any details", Group.ORGANISE, "Restructure and reorganise the note using this style or guidance: {input}. STRICT LOSSLESS RULE: keep 100% of every fact, URL, [[note link]], email, phone number, number, price, date, time, name, code/ID, caveat and checked [x]/unchecked [ ] task state from the note; never omit, summarise away or invent facts; only remove exact duplicate lines and improve hierarchy with clear Markdown headings, bullets, tables or logical groups. Put the restructured Markdown in \"text\" (or for a checklist note kept as a checklist, put entries in \"items\" prefixed with \"[x] \" for ticked items and \"[ ] \" for unticked items).", input = Input.RESTRUCTURE),
    STUDY("Flashcards & quiz", "Test yourself on this note", Group.CREATE, "Make study material from the note, using only its facts. In \"text\" write \"## Flashcards\" with 6 to 12 cards, each as a line \"**Q:** question\" followed by a line \"A: answer\"; then \"## Quiz\" with 5 multiple-choice questions (options a) to d)); then \"## Answers\" listing the quiz answers. Put a title like \"Study: <topic>\" in \"title\"."),
    TRIP("Trip plan", "Day-by-day itinerary, packing & bookings", Group.CREATE, "Turn the travel details in the note into a trip plan. In \"text\" write a day-by-day itinerary (\"### Day 1 · <date> · <place>\", then times and plans as \"- \" bullets). In \"items\" put the packing list and then the bookings still to make (start those with \"Book: \"). Put \"Trip: <destination>\" in \"title\". Add \"reminders\" for departures and bookings that have dates."),
    MINUTES("Meeting minutes", "Decisions, owners and dates, voice notes too", Group.CREATE, "Turn the meeting in the note and its voice-recording transcripts into minutes. In \"text\" write \"## Summary\" (two or three lines), \"## Decisions\" (bullets), \"## Action items\" as a Markdown table with the columns Action, Owner and Due, and \"## Open questions\". Use \"?\" for an unknown owner or date. Put \"Minutes: <topic>\" in \"title\". Add \"reminders\" for action items that have a due date. If the note has no meeting in it, say so in \"message\"."),
    DEBATE("Argue both sides", "For and against a decision you're weighing", Group.CREATE, "The note is about a decision the user is weighing. In \"text\" write \"## For\" and \"## Against\", each with the 3 to 6 strongest arguments (add ones the note does not mention and mark them \"(new)\"), then \"## Questions to settle\" and \"## Leaning\": one or two lines on which way the arguments lean and why. Be fair to both sides."),
    EMAIL("Draft an email", "A polished email from the note", Group.SHARE, "Write a polished, ready-to-send email based on the note. Put the subject line in \"title\" and the email itself (greeting, short paragraphs, sign-off; no subject line, no Markdown) in \"text\"."),
    MESSAGE("Draft a WhatsApp message", "Short and friendly, ready to send", Group.SHARE, "Write a short, friendly chat message (for WhatsApp) based on the note, ready to send. Plain text, no Markdown headings; short lines; a couple of emoji are fine. Put it in \"text\"."),
    // Everyday helpers (AI ideas 26 to 49). Dates they find can become separate reminder notes.
    REPLIES("Suggest replies", "Three replies to a pasted message or email", Group.EVERYDAY, "The note holds a message the user received (WhatsApp, SMS or email), maybe with some of their own thoughts. Write three replies the user could send, each with a different tone: warm and friendly, short and to the point, and polite but firm (or declining, if that fits). Match the language and formality of the message. Put them in \"text\" as Markdown, each under a bold heading like \"**1. Friendly**\", ready to copy. Leave \"title\" null."),
    BILLS("Bill due dates", "Spot amounts and due dates, then set reminders", Group.EVERYDAY, "Find every bill, invoice, fee or payment in the note and its photos. In \"text\" list each as \"- **Biller**: amount, due date\" (add the account or reference number when there is one). For each due date add two entries to \"reminders\": \"Pay <biller> (<amount>)\" two days before the due date, and \"<biller> due today\" on the due date; \"at\" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like \"next Friday\" against today; leave out dates already past. If you find no bills, say so in \"message\".", photosToo = true),
    EXPIRY("Warranty & expiry dates", "Warranties, passports, insurance: warn ahead", Group.EVERYDAY, "Find every warranty, guarantee, expiry, renewal or validity date in the note and its photos (warranties, passports, visas, licences, insurance policies, subscriptions, ID cards, food or medicine). In \"text\" list each as \"- **Item**: expires on DATE\" with the policy or document number when there is one. Work out end dates from purchase dates and warranty lengths when needed. For each, add a reminder \"Renew <item>\" (or \"<item> warranty ends\") ahead of time: six months before for passports and visas, one month before for everything else; \"at\" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like \"next Friday\" against today; leave out dates already past. If you find none, say so in \"message\".", photosToo = true),
    MEDICINE("Medicine schedule", "A prescription becomes a dose checklist", Group.EVERYDAY, "The note or its photos hold a prescription or medicine instructions. Make a dose checklist in \"items\", one entry per dose, grouped by time of day and in order, like \"Morning (8:00): Paracetamol 500 mg, 1 tablet after food\". Say how many days each medicine runs for. Add one reminder per daily dose time for the first day, with \"what\" like \"Morning medicines\", \"at\" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like \"next Friday\" against today; leave out dates already past. Put a title like \"Medicine schedule\" in \"title\". In \"message\" briefly say to check the schedule against the prescription and with a doctor or pharmacist, and mention anything you could not read clearly. Never invent a dose.", photosToo = true),
    RECIPE("Scale a recipe", "Double it, change servings, or convert units", Group.EVERYDAY, "The note is a recipe. Rewrite it {input}. Scale every ingredient amount (round to sensible kitchen amounts), convert units if asked, and adjust times, tin sizes and servings where they change. Keep the steps. Put the whole recipe in \"text\" as Markdown with an ingredient list, and a new title in \"title\" (like \"Pancakes (serves 8)\").", input = Input.SCALE),
    EXPLAIN("Explain simply", "Hard ideas in plain words, with an example", Group.EVERYDAY, "Explain what this note is about in simple, plain words, as if to a curious 15-year-old: what the main ideas mean, why they matter, and one everyday example or analogy. Define any jargon. Keep it under 250 words. Put it in \"text\" as Markdown."),
    CODE("Explain or fix code", "What a snippet or command does, and any bugs", Group.EVERYDAY, "The note holds code, a shell command or a config snippet. In \"text\" (Markdown): first explain in a few plain bullets what it does, then point out bugs, risks (like destructive commands) or mistakes, then give a corrected version in a fenced code block with the right language. If it looks correct, say so and suggest one improvement at most."),
    DECISION("Decision matrix", "Pros and cons become a scored table", Group.EVERYDAY, "The note weighs a decision (options, pros and cons). Pick 3 to 6 criteria that matter from the note, give each a weight from 1 to 3, and score every option from 1 to 5 on each. In \"text\" put a Markdown table (options as rows, criteria as columns, then a weighted total), then one short paragraph naming the winner, why, and what could change the answer. Base scores on what the note says; say when a score is a guess."),
    BREAKDOWN("Break into milestones", "An idea becomes steps you can tick", Group.EVERYDAY, "The note holds an idea, goal or project. Break it into 3 to 6 milestones, each with 2 to 5 concrete steps, in order. Put every step in \"items\" as \"Milestone name: step\" so they can be ticked off. In \"text\" put a short Markdown overview with each milestone as a heading and a rough time for it."),
    FOLLOWUPS("Find follow-ups", "Promises like \"I'll get back to…\" with reminders", Group.EVERYDAY, "Find every promise or open loop in the note: things the user said they would do, get back to, check, send, call or reply to, and things others owe them. Put each in \"items\" as \"Follow up with <who>: <what>\". For each, add a reminder: the date it was promised for if there is one, otherwise two working days from today; \"at\" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like \"next Friday\" against today; leave out dates already past. If there are none, say so in \"message\"."),
    CLEANUP("Clean up formatting", "Tidy messy pasted text, bullets and spacing", Group.EVERYDAY, "Clean up the formatting only: join broken lines, remove stray symbols, extra spaces and blank lines, turn list-like lines into \"- \" bullets or numbered lists, add headings where the text clearly has sections, and fix obvious copy-paste junk (like \"Sent from my iPhone\" or repeated headers). Do not change, add or drop any words otherwise. Put the result in \"text\"."),
    CIRCULAR("School circular to plan", "Dates, things to bring and to-dos for the family", Group.EVERYDAY, "The note or its photos hold a school, club or family notice. In \"items\" list every to-do: things to bring, forms to sign, fees to pay, clothes to prepare, each with its date (\"Fri 14 Mar: send PE kit\"). For each date, add a reminder the evening before at 19:00 with \"what\" saying what to get ready (and the event day itself at 08:00 when it is an event); \"at\" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like \"next Friday\" against today; leave out dates already past. Put a short title like \"Sports day plan\" in \"title\". In \"text\" give a two-line summary of what the notice is about.", photosToo = true),
    MAINTENANCE("Service schedule", "AC, car, water filter: when is the next service", Group.EVERYDAY, "The note is a log of home or vehicle servicing (AC, car, bike, water filter or purifier, boiler, pest control, chimney, and so on). In \"text\" put a Markdown table with each item, when it was last done and when the next one is due. Use the interval written in the note, otherwise a common one (AC every 6 months, car every 12 months or 10,000 km, water filter every 6 months, purifier candle every 3 months, pest control every 6 months) and say which you assumed. For each next due date add a reminder \"Service <item>\"; if it is already overdue, add one for tomorrow; \"at\" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like \"next Friday\" against today; leave out dates already past."),
    IMAGES("Read text from images", "Receipts, screenshots, documents", Group.PHOTOS, "Read all the text in the attached images, including handwriting. Put it in \"text\", tidied into lines and Markdown (a receipt as a list of items with prices and the total). Put a short title in \"title\".", usesImages = true),
    PHOTO_NOTE("Photo to tidy note", "Whiteboard, bill or label into a clean note", Group.PHOTOS, "Look at the attached photos (a whiteboard, bill, receipt, product label, form or document) and turn them into a clean, structured note. Put a short title in \"title\" and Markdown in \"text\": headings, bullets and tables where they help (a bill: who it is from, amount, due date and account number; a whiteboard: its points and any diagram described in words; a label: product, key facts, ingredients or specs, expiry). Add \"reminders\" for due dates and expiry dates. Leave out nothing important.", usesImages = true),
    HANDWRITING("Tidy handwriting", "Handwritten pages into clean text", Group.PHOTOS, "Read the handwriting in the attached photos. Put it in \"text\" as tidy, correctly spelled text that keeps the writer's words, order, headings and lists (use \"- \" bullets and \"[ ]\" for to-dos). Write [?] for a word you cannot read. Put a short title in \"title\".", usesImages = true),
    ASK_PHOTO("Ask about the photos", "e.g. When does the warranty end?", Group.PHOTOS, "Answer this question about the attached photos and the note: {input}\nPut a short, direct answer in \"message\", quoting what the photo says as evidence. If the answer is a date that matters (an end date, due date or expiry), also add it to \"reminders\". Leave \"text\" empty unless the question asks you to write something.", input = Input.PROMPT, usesImages = true),
    CUSTOM("Your own prompt", "Tell the AI what to do", Group.OWN, "{input}", input = Input.PROMPT);

    /** Its id on the web (presets.ts), e.g. "title_tags". */
    val id: String get() = name.lowercase()

    enum class Input { NONE, LANGUAGE, PROMPT, TONE, TEMPLATE, SCALE, RESTRUCTURE }

    /** Sections of the ✨ list, in order. */
    enum class Group(val label: String) { WRITE("Write"), ORGANISE("Organise"), CREATE("Create"), SHARE("Share"), EVERYDAY("Everyday helpers"), PHOTOS("Photos"), OWN("Your own") }

    companion object {
        /** Ready-made choices for the presets that ask for something. Same lists on the web. */
        val LANGUAGE_CHOICES = listOf("English", "Hindi", "Gujarati", "Marathi", "Spanish", "French", "German", "Arabic", "Chinese", "Japanese")
        val TONE_CHOICES = listOf("Professional", "Friendly", "Formal", "Casual", "Confident", "Polite", "Simple")
        /** Quick picks for the recipe scaler. */
        val SCALE_CHOICES = listOf("to double the amounts", "to halve the amounts", "for 6 people", "in metric units (g, ml, °C)", "in cups and spoons")
        /** Quick structure styles for lossless Restructure note. Same list on the web. */
        val RESTRUCTURE_STYLES = listOf(
            "Auto (best fit — pick the cleanest mix of headings, bullets, tables & sections)",
            "Sections & bullets (logical ## headings with grouped bullet points)",
            "Table / Reference card (structured Markdown table + key details)",
            "Action plan / Checklist (grouped tasks keeping [x]/[ ] states + reference details)",
            "Chronological / Timeline (ordered cleanly by date and time)",
        )
        /** Short UI chip labels matching RESTRUCTURE_STYLES order. */
        val RESTRUCTURE_STYLE_LABELS = listOf(
            "Auto (best fit)",
            "Sections & bullets",
            "Table / Reference card",
            "Action plan / Checklist",
            "Chronological / Timeline",
        )
        /** Everyday helpers that read a whole note's dates; they make no sense on a selected part. */
        val DATE_HELPERS = setOf(BILLS, EXPIRY, MEDICINE, CIRCULAR, MAINTENANCE)
        val TEMPLATE_CHOICES = listOf("Meeting notes", "Trip plan", "Project brief", "Weekly plan", "Event plan", "Recipe", "Bug report", "Daily journal")
        fun choices(input: Input): List<String> = when (input) {
            Input.LANGUAGE -> LANGUAGE_CHOICES
            Input.TONE -> TONE_CHOICES
            Input.TEMPLATE -> TEMPLATE_CHOICES
            Input.SCALE -> SCALE_CHOICES
            Input.RESTRUCTURE -> RESTRUCTURE_STYLE_LABELS
            else -> emptyList()
        }
        fun restructureGuidance(labelOrCustom: String): String {
            val trimmed = labelOrCustom.trim()
            if (trimmed.isEmpty()) return RESTRUCTURE_STYLES.first()
            val idx = RESTRUCTURE_STYLE_LABELS.indexOfFirst { it.equals(trimmed, ignoreCase = true) }
            return if (idx >= 0) RESTRUCTURE_STYLES[idx] else trimmed
        }
    }
}

data class PresetResult(
    val title: String? = null,
    val text: String? = null,
    val items: List<String>? = null,
    val tags: List<String>? = null,
    val reminders: List<Pair<String, String>>? = null,
    val message: String? = null,
) {
    val hasEdit: Boolean get() = text != null || items != null || title != null || tags != null
    /** The result as text: the text itself, or the items as a "- " list. */
    fun asText(): String = text ?: items?.joinToString("\n") { "- $it" }.orEmpty()
}

data class RestructureAudit(
    val passed: Boolean,
    val missingItems: List<String>,
    val checkedCount: Int,
    val preservedCount: Int,
)

object AiPresets {
    const val RESULT_FORMAT = "Answer with one JSON object with these keys, using null for any you don't fill: " +
        "\"title\" (string), \"text\" (string, Markdown allowed), \"items\" (array of strings, for checklist entries), " +
        "\"tags\" (array of strings), \"reminders\" (array of {\"what\": string, \"at\": \"YYYY-MM-DDTHH:MM\"}), \"message\" (string, a short note to the user)."

    private val CHECKBOX_PREFIX_RE = Regex("""^\[([xX ])\]\s*(.+)$""")

    /** Parses an optional `[x] ` / `[ ] ` prefix from a checklist entry string so checked states survive restructuring. */
    fun parseChecklistLine(raw: String): Pair<String, Boolean> {
        val t = raw.trim()
        val m = CHECKBOX_PREFIX_RE.matchEntire(t) ?: return t to false
        return m.groupValues[2].trim() to m.groupValues[1].equals("x", ignoreCase = true)
    }

    /** What the model sees of the note: title, text (or the selected part), list, tags, reminder and attachment text. */
    fun noteForPrompt(d: NoteWithDetails, tagNames: List<String>, selection: String? = null): String = buildList {
        add("Title: ${d.note.title.ifEmpty { "(none)" }}")
        if (selection != null) {
            add("Selected text (work on this part only):")
            add(selection)
        } else {
            if (d.note.body.isNotBlank()) { add("Text:"); add(d.note.body) }
            val items = d.sortedChecklist
            if (items.isNotEmpty()) {
                add("Checklist:")
                items.forEach { add("${"  ".repeat(it.indentLevel)}[${if (it.isChecked) "x" else " "}] ${it.text}") }
            }
            val extra = d.attachments.filter { it.transcript.isNotBlank() || it.caption.isNotBlank() }
            if (extra.isNotEmpty()) {
                add("Attachments:")
                extra.forEach { a -> add("- ${a.type.lowercase()}: ${listOf(a.caption, a.transcript).filter { it.isNotBlank() }.joinToString(" — ")}") }
            }
            d.note.reminderTimeMillis?.let { add("Reminder set: ${AiTools.localIso(it)}") }
        }
        if (tagNames.isNotEmpty()) add("Tags: ${tagNames.joinToString(", ")}")
    }.joinToString("\n")

    fun buildPrompt(preset: AiPreset, input: String, allTags: List<String>, now: Long = System.currentTimeMillis()): String {
        val instruction = preset.instruction
            .replace("{input}", input.trim())
            .replace("{tags}", if (allTags.isEmpty()) "(none yet)" else allTags.take(80).joinToString(", "))
        return listOf(
            "You help edit one note in the user's notes app, MyKeep.",
            "Today is ${SimpleDateFormat("EEEE", Locale.US).format(Date(now))} ${AiTools.localIso(now).take(10)}.",
            "Unless asked to translate, answer in the language the note is written in.",
            "Task: $instruction",
            RESULT_FORMAT,
        ).joinToString("\n")
    }

    /** Reads the model's JSON, tolerating code fences and stray text around it. */
    fun parse(raw: String): PresetResult? {
        var s = raw.trim()
        Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(s)?.let { s = it.groupValues[1].trim() }
        val start = s.indexOf('{')
        val end = s.lastIndexOf('}')
        if (start < 0 || end <= start) return if (raw.isNotBlank()) PresetResult(text = raw.trim()) else null
        val j = runCatching { JSONObject(s.substring(start, end + 1)) }.getOrNull() ?: return PresetResult(text = raw.trim())
        fun strOrNull(key: String) = if (j.isNull(key)) null else j.optString(key).takeIf { it.isNotBlank() }
        fun list(key: String): List<String>? {
            val arr = j.optJSONArray(key) ?: return null
            return (0 until arr.length()).map { i ->
                val v = arr.opt(i)
                (if (v is JSONObject) v.optString("text") else v?.toString().orEmpty()).trim()
            }.filter { it.isNotEmpty() && it != "null" }.ifEmpty { null }
        }
        val reminders = j.optJSONArray("reminders")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .map { it.optString("what").trim() to it.optString("at").trim() }
                .filter { it.second.isNotEmpty() }
        }?.ifEmpty { null }
        return PresetResult(strOrNull("title"), strOrNull("text"), list("items"), list("tags"), reminders, strOrNull("message"))
    }

    suspend fun run(cfg: AiConfig, preset: AiPreset, input: String, noteText: String, allTags: List<String>, images: List<AiImage> = emptyList()): PresetResult {
        val effectiveInput = if (preset == AiPreset.RESTRUCTURE) AiPreset.restructureGuidance(input) else input
        val reply = AiProviders.callModel(cfg, buildPrompt(preset, effectiveInput, allTags), listOf(AiMessage.User(noteText, images)), json = true)
        return parse(reply.text) ?: throw AiException("The AI sent back an empty answer. Try again.")
    }

    // ---------------- Lossless Restructure Preservation Audit & 1-Tap Restore Fix ----------------
    private val AUDIT_URL_RE = Regex("""https?://[^\s<>()\[\]"']+""", RegexOption.IGNORE_CASE)
    private val AUDIT_LINK_RE = Regex("""\[\[([^\]\n]+)\]\]""")
    private val AUDIT_EMAIL_RE = Regex("""[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}""")
    private val AUDIT_PHONE_RE = Regex("""(?<!\d)(?:\+?\d[\d\s().-]{8,16}\d)(?!\d)""")
    private val AUDIT_CODE_RE = Regex("""\b(?=[A-Za-z0-9-]*[A-Za-z])(?=[A-Za-z0-9-]*\d{2,})[A-Za-z0-9][A-Za-z0-9-]{3,}\b""")
    private val AUDIT_NUM_RE = Regex("""\b\d{1,3}(?:,\d{3})+(?:\.\d+)?|\b\d{2,}(?:\.\d+)?\b""")
    private val AUDIT_WORD_RE = Regex("""[\p{L}]{4,}""")
    private val AUDIT_STOP = setOf(
        "this", "that", "with", "from", "have", "were", "been", "they", "their", "there", "where", "when",
        "what", "which", "will", "would", "could", "should", "about", "into", "your", "more", "some", "also",
        "only", "just", "very", "than", "then", "them", "these", "those", "here", "each", "other", "note",
    )

    /**
     * Deterministic client-side lossless verification comparing the original note content against a
     * restructured draft across URLs, `[[note links]]`, emails, phones, codes/IDs, numbers/prices/dates,
     * checked `[x]` items, and substantive word coverage. Same algorithm on the web (presets.ts).
     */
    fun auditRestructurePreservation(
        originalBody: String,
        originalChecklist: List<Pair<String, Boolean>>,
        result: PresetResult,
    ): RestructureAudit {
        val origCombined = buildString {
            append(originalBody)
            if (originalChecklist.isNotEmpty()) {
                append('\n')
                originalChecklist.forEach { (text, checked) ->
                    append(if (checked) "[x] " else "[ ] ").append(text).append('\n')
                }
            }
        }
        val outCombined = buildString {
            result.title?.let { append(it).append('\n') }
            result.text?.let { append(it).append('\n') }
            result.items?.forEach { append(it).append('\n') }
        }
        val missing = mutableListOf<String>()
        var totalChecks = 0

        // 1. URLs
        val outUrls = AUDIT_URL_RE.findAll(outCombined).mapTo(HashSet()) { AiDeepInsights.normalizeUrlKey(it.value) }
        val seenOrigUrls = HashSet<String>()
        AUDIT_URL_RE.findAll(origCombined).forEach { m ->
            val key = AiDeepInsights.normalizeUrlKey(m.value)
            if (key.isNotEmpty() && seenOrigUrls.add(key)) {
                totalChecks++
                if (key !in outUrls) missing += "Link: ${m.value.trimEnd('.', ',', ')', ']')}"
            }
        }

        // 2. [[Note links]]
        val outWikiLinks = AUDIT_LINK_RE.findAll(outCombined)
            .mapTo(HashSet()) { it.groupValues[1].trim().replace(Regex("\\s+"), " ").lowercase() }
        val seenOrigLinks = HashSet<String>()
        AUDIT_LINK_RE.findAll(origCombined).forEach { m ->
            val rawTarget = m.groupValues[1].trim()
            val norm = rawTarget.replace(Regex("\\s+"), " ").lowercase()
            if (norm.isNotEmpty() && seenOrigLinks.add(norm)) {
                totalChecks++
                if (norm !in outWikiLinks) missing += "Note link: [[$rawTarget]]"
            }
        }

        // 3. Emails
        val outEmails = AUDIT_EMAIL_RE.findAll(outCombined).mapTo(HashSet()) { it.value.lowercase() }
        val seenEmails = HashSet<String>()
        AUDIT_EMAIL_RE.findAll(origCombined).forEach { m ->
            val e = m.value.lowercase()
            if (seenEmails.add(e)) {
                totalChecks++
                if (e !in outEmails) missing += "Email: ${m.value}"
            }
        }

        // 4. Phone numbers (last 10 digits or full digits >= 8)
        val outDigits = outCombined.filter { it.isDigit() }
        val outPhones = AUDIT_PHONE_RE.findAll(outCombined).mapTo(HashSet()) { m ->
            val d = m.value.filter { it.isDigit() }
            if (d.length >= 10) d.takeLast(10) else d
        }
        val seenPhones = HashSet<String>()
        AUDIT_PHONE_RE.findAll(origCombined).forEach { m ->
            val d = m.value.filter { it.isDigit() }
            if (d.length >= 8) {
                val key = if (d.length >= 10) d.takeLast(10) else d
                if (seenPhones.add(key)) {
                    totalChecks++
                    if (key !in outPhones && !outDigits.contains(key)) missing += "Phone: ${m.value.trim()}"
                }
            }
        }

        // 5. Alphanumeric IDs/codes (e.g. ARN-364941, WH-1000XM5)
        val origWithoutUrls = AUDIT_URL_RE.replace(origCombined, " ")
        val outWithoutUrls = AUDIT_URL_RE.replace(outCombined, " ")
        val outCodes = AUDIT_CODE_RE.findAll(outWithoutUrls).mapTo(HashSet()) { it.value.lowercase().replace("-", "") }
        val seenCodes = HashSet<String>()
        AUDIT_CODE_RE.findAll(origWithoutUrls).forEach { m ->
            val key = m.value.lowercase().replace("-", "")
            if (key.length >= 5 && seenCodes.add(key)) {
                totalChecks++
                if (key !in outCodes) missing += "Code: ${m.value}"
            }
        }

        // 6. Significant numbers / prices / dates (>= 2 digits, outside URLs & already-checked phones)
        val outNums = AUDIT_NUM_RE.findAll(outWithoutUrls).mapTo(HashSet()) { it.value.replace(",", "") }
        val seenNums = HashSet<String>()
        AUDIT_NUM_RE.findAll(origWithoutUrls).forEach { m ->
            val clean = m.value.replace(",", "")
            if (seenPhones.any { it.contains(clean) }) return@forEach
            if (seenNums.add(clean)) {
                totalChecks++
                if (clean !in outNums) missing += "Number: ${m.value}"
            }
        }

        // 7. Checked [x] checklist items must remain checked in the output
        val checkedOutputLines = buildList {
            Regex("""^\s*(?:[-*+]\s+)?\[[xX]\]\s*(.+)$""", RegexOption.MULTILINE).findAll(result.text.orEmpty()).forEach {
                add(AiDeepInsights.contentTokens(it.groupValues[1]))
            }
            result.items.orEmpty().forEach { raw ->
                val (txt, done) = parseChecklistLine(raw)
                if (done) add(AiDeepInsights.contentTokens(txt))
            }
        }
        originalChecklist.filter { it.second && it.first.isNotBlank() }.forEach { (text, _) ->
            totalChecks++
            val toks = AiDeepInsights.contentTokens(text)
            val keptDone = if (toks.isEmpty()) {
                checkedOutputLines.isNotEmpty()
            } else {
                checkedOutputLines.any { lineToks ->
                    val ov = toks.count { it in lineToks }
                    ov.toDouble() / toks.size >= 0.6
                }
            }
            if (!keptDone) missing += "Checked item: ${text.trim().take(60)}"
        }

        // 8. Substantive word retention ratio for non-trivial notes
        val origWords = AUDIT_WORD_RE.findAll(AiDeepInsights.stripMarkdown(origWithoutUrls).lowercase())
            .map { it.value }.filter { it !in AUDIT_STOP }.toSet()
        val outWords = AUDIT_WORD_RE.findAll(AiDeepInsights.stripMarkdown(outWithoutUrls).lowercase())
            .map { it.value }.filter { it !in AUDIT_STOP }.toSet()
        if (origWords.size >= 12) {
            totalChecks++
            val kept = origWords.count { it in outWords }
            if (kept.toDouble() / origWords.size < 0.80) {
                val dropped = origWords.filter { it !in outWords }.take(5)
                missing += "Words possibly dropped: ${dropped.joinToString(", ")}"
            }
        }

        val uniqueMissing = missing.distinct()
        return RestructureAudit(
            passed = uniqueMissing.isEmpty(),
            missingItems = uniqueMissing,
            checkedCount = totalChecks,
            preservedCount = (totalChecks - uniqueMissing.size).coerceAtLeast(0),
        )
    }

    /** Builds a targeted fix prompt asking the AI to restore exact missing items without breaking clean structure. */
    fun buildRestructureFixInput(
        originalNoteText: String,
        draft: PresetResult,
        missingItems: List<String>,
        style: String,
    ): String = buildList {
        add("ORIGINAL NOTE (source of truth — keep EVERY detail):")
        add(originalNoteText)
        add("")
        add("PREVIOUS RESTRUCTURED DRAFT (keep this clean organisation, style: ${AiPreset.restructureGuidance(style)}):")
        add(draft.asText())
        add("")
        add("MISSING DETAILS TO RESTORE (must ALL appear accurately in the fixed version):")
        missingItems.forEach { add("- $it") }
    }.joinToString("\n")

    suspend fun runRestructureFix(
        cfg: AiConfig,
        originalNoteText: String,
        draft: PresetResult,
        missingItems: List<String>,
        style: String,
        allTags: List<String>,
    ): PresetResult {
        val sys = buildPrompt(
            AiPreset.RESTRUCTURE,
            "${AiPreset.restructureGuidance(style)}. Fix the previous draft by restoring every single item listed under MISSING DETAILS TO RESTORE without dropping anything else.",
            allTags,
        )
        val userText = buildRestructureFixInput(originalNoteText, draft, missingItems, style)
        val reply = AiProviders.callModel(cfg, sys, listOf(AiMessage.User(userText)), json = true)
        return parse(reply.text) ?: throw AiException("The AI sent back an empty answer. Try again.")
    }
}
