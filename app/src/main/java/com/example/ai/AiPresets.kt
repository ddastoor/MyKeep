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
    STUDY("Flashcards & quiz", "Test yourself on this note", Group.CREATE, "Make study material from the note, using only its facts. In \"text\" write \"## Flashcards\" with 6 to 12 cards, each as a line \"**Q:** question\" followed by a line \"A: answer\"; then \"## Quiz\" with 5 multiple-choice questions (options a) to d)); then \"## Answers\" listing the quiz answers. Put a title like \"Study: <topic>\" in \"title\"."),
    TRIP("Trip plan", "Day-by-day itinerary, packing & bookings", Group.CREATE, "Turn the travel details in the note into a trip plan. In \"text\" write a day-by-day itinerary (\"### Day 1 · <date> · <place>\", then times and plans as \"- \" bullets). In \"items\" put the packing list and then the bookings still to make (start those with \"Book: \"). Put \"Trip: <destination>\" in \"title\". Add \"reminders\" for departures and bookings that have dates."),
    MINUTES("Meeting minutes", "Decisions, owners and dates, voice notes too", Group.CREATE, "Turn the meeting in the note and its voice-recording transcripts into minutes. In \"text\" write \"## Summary\" (two or three lines), \"## Decisions\" (bullets), \"## Action items\" as a Markdown table with the columns Action, Owner and Due, and \"## Open questions\". Use \"?\" for an unknown owner or date. Put \"Minutes: <topic>\" in \"title\". Add \"reminders\" for action items that have a due date. If the note has no meeting in it, say so in \"message\"."),
    DEBATE("Argue both sides", "For and against a decision you're weighing", Group.CREATE, "The note is about a decision the user is weighing. In \"text\" write \"## For\" and \"## Against\", each with the 3 to 6 strongest arguments (add ones the note does not mention and mark them \"(new)\"), then \"## Questions to settle\" and \"## Leaning\": one or two lines on which way the arguments lean and why. Be fair to both sides."),
    EMAIL("Draft an email", "A polished email from the note", Group.SHARE, "Write a polished, ready-to-send email based on the note. Put the subject line in \"title\" and the email itself (greeting, short paragraphs, sign-off; no subject line, no Markdown) in \"text\"."),
    MESSAGE("Draft a WhatsApp message", "Short and friendly, ready to send", Group.SHARE, "Write a short, friendly chat message (for WhatsApp) based on the note, ready to send. Plain text, no Markdown headings; short lines; a couple of emoji are fine. Put it in \"text\"."),
    IMAGES("Read text from images", "Receipts, screenshots, documents", Group.PHOTOS, "Read all the text in the attached images, including handwriting. Put it in \"text\", tidied into lines and Markdown (a receipt as a list of items with prices and the total). Put a short title in \"title\".", usesImages = true),
    PHOTO_NOTE("Photo to tidy note", "Whiteboard, bill or label into a clean note", Group.PHOTOS, "Look at the attached photos (a whiteboard, bill, receipt, product label, form or document) and turn them into a clean, structured note. Put a short title in \"title\" and Markdown in \"text\": headings, bullets and tables where they help (a bill: who it is from, amount, due date and account number; a whiteboard: its points and any diagram described in words; a label: product, key facts, ingredients or specs, expiry). Add \"reminders\" for due dates and expiry dates. Leave out nothing important.", usesImages = true),
    HANDWRITING("Tidy handwriting", "Handwritten pages into clean text", Group.PHOTOS, "Read the handwriting in the attached photos. Put it in \"text\" as tidy, correctly spelled text that keeps the writer's words, order, headings and lists (use \"- \" bullets and \"[ ]\" for to-dos). Write [?] for a word you cannot read. Put a short title in \"title\".", usesImages = true),
    ASK_PHOTO("Ask about the photos", "e.g. When does the warranty end?", Group.PHOTOS, "Answer this question about the attached photos and the note: {input}\nPut a short, direct answer in \"message\", quoting what the photo says as evidence. If the answer is a date that matters (an end date, due date or expiry), also add it to \"reminders\". Leave \"text\" empty unless the question asks you to write something.", input = Input.PROMPT, usesImages = true),
    CUSTOM("Your own prompt", "Tell the AI what to do", Group.OWN, "{input}", input = Input.PROMPT);

    /** Its id on the web (presets.ts), e.g. "title_tags". */
    val id: String get() = name.lowercase()

    enum class Input { NONE, LANGUAGE, PROMPT, TONE, TEMPLATE }

    /** Sections of the ✨ list, in order. */
    enum class Group(val label: String) { WRITE("Write"), ORGANISE("Organise"), CREATE("Create"), SHARE("Share"), PHOTOS("Photos"), OWN("Your own") }

    companion object {
        /** Ready-made choices for the presets that ask for something. Same lists on the web. */
        val LANGUAGE_CHOICES = listOf("English", "Hindi", "Gujarati", "Marathi", "Spanish", "French", "German", "Arabic", "Chinese", "Japanese")
        val TONE_CHOICES = listOf("Professional", "Friendly", "Formal", "Casual", "Confident", "Polite", "Simple")
        val TEMPLATE_CHOICES = listOf("Meeting notes", "Trip plan", "Project brief", "Weekly plan", "Event plan", "Recipe", "Bug report", "Daily journal")
        fun choices(input: Input): List<String> = when (input) {
            Input.LANGUAGE -> LANGUAGE_CHOICES
            Input.TONE -> TONE_CHOICES
            Input.TEMPLATE -> TEMPLATE_CHOICES
            else -> emptyList()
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

object AiPresets {
    const val RESULT_FORMAT = "Answer with one JSON object with these keys, using null for any you don't fill: " +
        "\"title\" (string), \"text\" (string, Markdown allowed), \"items\" (array of strings, for checklist entries), " +
        "\"tags\" (array of strings), \"reminders\" (array of {\"what\": string, \"at\": \"YYYY-MM-DDTHH:MM\"}), \"message\" (string, a short note to the user)."

    /** What the model sees of the note: title, text (or the selected part), list, tags and attachment text. */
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
        val reply = AiProviders.callModel(cfg, buildPrompt(preset, input, allTags), listOf(AiMessage.User(noteText, images)), json = true)
        return parse(reply.text) ?: throw AiException("The AI sent back an empty answer. Try again.")
    }
}
