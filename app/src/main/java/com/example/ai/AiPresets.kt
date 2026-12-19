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
enum class AiPreset(val label: String, val hint: String, val instruction: String, val input: Input = Input.NONE) {
    SUMMARIZE("Summarise", "The key points in a few bullets", "Summarise the note as a short list of key points (\"- \" bullets) in \"text\". Keep every important fact, name, number and date."),
    CHECKLIST("Make a checklist", "Turn the text into tickable items", "Turn the note into a checklist: put each task or item as a short entry in \"items\". Keep the order. Leave out headings and filler."),
    GRAMMAR("Fix spelling & grammar", "Same words, mistakes fixed", "Fix spelling, grammar and punctuation. Keep the meaning, tone, language, line breaks and Markdown. Put the corrected text in \"text\" (or corrected list entries in \"items\" for a checklist)."),
    TRANSLATE("Translate", "Into the language you pick", "Translate the note into {input}. Keep the Markdown and line breaks. Put the translation in \"text\" (and list entries in \"items\" for a checklist) and the translated title in \"title\".", Input.LANGUAGE),
    SHORTEN("Make it shorter", "Tighter, nothing important lost", "Rewrite the note about half as long, keeping every important fact. Put it in \"text\" (or \"items\" for a checklist)."),
    EXPAND("Make it clearer", "Fuller sentences, nothing invented", "Rewrite the note in clear, complete sentences with a tidy structure. Do not add facts that are not in the note. Put it in \"text\"."),
    ACTIONS("Pull out to-dos", "A checklist of every task, voice notes too", "Find every task, to-do or action item in the note, its voice-note transcripts and attachment text. Put each as a short entry in \"items\". If there are none, say so in \"message\"."),
    DATES("Find dates & reminders", "Spot deadlines and set reminders", "Find every date, deadline or appointment in the note. For each, add an entry to \"reminders\" with \"what\" (a few words) and \"at\" (local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like \"next Friday\" against today). If there are none, say so in \"message\"."),
    TITLE_TAGS("Suggest title & tags", "A clear title and 1 to 3 tags", "Suggest a short, specific title in \"title\" and 1 to 3 tags in \"tags\". Prefer tags the user already has: {tags}."),
    IMAGES("Read text from images", "Receipts, handwriting, whiteboards", "Read all the text in the attached images, including handwriting. Put it in \"text\", tidied into lines and Markdown (a receipt as a list of items with prices and the total). Put a short title in \"title\"."),
    CUSTOM("Your own prompt", "Tell the AI what to do", "{input}", Input.PROMPT);

    enum class Input { NONE, LANGUAGE, PROMPT }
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
