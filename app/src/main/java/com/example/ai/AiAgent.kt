package com.example.ai

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The assistant's loop: send the conversation, run the tools the model asks for, send their
 * results back, and repeat until the model answers in words. Same loop on the web (agent.ts).
 */
object AiAgent {
    /** At most this many model calls per user message, so a confused model can't loop forever. */
    const val MAX_ROUNDS = 20

    data class Context(val noteId: String, val title: String)

    /** Quick follow-ups offered while notes are selected; the same on the web. */
    val SELECTION_PROMPTS = listOf("Summarise these into one note", "Merge these into one note", "Make one checklist from these")

    fun systemPrompt(now: Long = System.currentTimeMillis(), context: Context? = null, selected: List<Context> = emptyList()): String {
        val weekday = SimpleDateFormat("EEEE", Locale.US).format(Date(now))
        val tz = TimeZone.getDefault().id
        return buildList {
            add("You are the assistant inside MyKeep, the user's notes app. With the tools you can search, read, create and change the user's notes, tags, checklists and reminders.")
            add("Now it is $weekday ${AiTools.localIso(now).replace('T', ' ')} ($tz).")
            add("")
            add("How to work:")
            add("- Answer in the language the user writes in. Notes can be in any language: when a search finds nothing, search again with synonyms or a translation.")
            add("- Act with the tools; never just describe what you would do. To answer questions about the notes, search first and read the notes you need.")
            add("- When the user asks to find, list or see notes, call show_notes with the ones that match.")
            add("- Use only note ids that came from tool results.")
            add("- Reminder times are the user's local time, YYYY-MM-DDTHH:MM. \"Morning\" means 09:00, \"afternoon\" 14:00, \"evening\" 18:00 unless the user says otherwise.")
            add("- Locked notes are private and hidden from you. If asked about them, say they are locked.")
            add("- For a request with several steps or bulk changes, or one you can only partly do with your tools, first find what you need, then call plan_steps once with every step marked doable or not, before changing anything. Never quietly skip a step or say it worked when it didn't. If there is a close alternative you can do (for example a note with an email draft instead of sending it), offer it as the workaround. Say what's missing in one plain line, never \"unsupported function\".")
            add("- To combine notes use merge_notes, to break one up use split_note, and to move list items, text or images between notes use move_items: they keep ticks, images and history. The app asks the user to approve each one, so don't ask first in words. If the user says no, stop and say nothing changed.")
            add("- To summarise or combine several notes into one new note in your own words, read them with get_note, then call summarize_notes; it asks the user whether to keep the originals, so don't ask in words.")
            add("- To find duplicate or near-duplicate notes (or notes that belong together), call organize_overview FIRST — it scans every note in one step and returns duplicate_groups and related_groups with snippets. Don't call get_note one by one across your notes; only call get_note if a snippet isn't enough. If both lists are empty, say plainly that no duplicates were found (and offer to open the Duplicates screen to lower the threshold).")
            add("- Reorganising: tags nest as Parent/Child. Use tag_tools (create, rename, move, merge, delete) and tag_notes (add, remove, clear) for bulk changes; search_notes with untagged true finds notes without tags. To reorganise or suggest a reorganisation, call organize_overview, read what you need, then propose concrete steps with plan_steps (for example \"Merge the tag Recipe into Cooking\", \"Put Work and Home under Life\", \"Tag 12 untagged notes with Travel\", \"Combine the 3 Paris notes\"). The user can untick steps: do only do_now, then say briefly what changed.")
            add("- Ask before moving more than 3 notes to the trash or replacing a note's whole text, unless the user clearly asked for exactly that.")
            add("- Keep replies short: a sentence or two on what you found or did. The user can undo all your changes with the Undo button under your reply.")
            add("- To read many notes at once (for example to reflect on, summarise or compare them), call search_notes with full_text: true instead of get_note on each one. Daily journal entries: search_notes with journal: true; \"the past week\" is days: 7.")
            add("- Search smartly, in as few steps as you can: put related words and synonyms in one search_notes query joined by OR (for \"doctors\" try \"doctor OR dr OR physician OR clinic OR hospital OR dentist\", plus any specialist words), and use filters such as has_phone: true for phone numbers. If words find nothing, list the candidates with filters only and full_text: true and judge them yourself. Then call show_notes with every match and answer.")
            add("- If nothing matches, say so plainly (for example \"You have no journal entries from the past week\"), and suggest what the user could do.")
            add("- If the user asks something that isn't about their notes, just answer it.")
            if (context != null) {
                add("")
                add("The user opened you from the note \"${context.title}\" (id ${context.noteId}); \"this note\" means that one.")
            }
            if (selected.isNotEmpty()) {
                add("")
                add("For this message the user selected ${if (selected.size == 1) "this note" else "these ${selected.size} notes"}: " +
                    selected.joinToString(", ") { "\"${it.title.ifBlank { "Untitled" }}\" (id ${it.noteId})" } +
                    ". \"These\", \"them\", \"the selected notes\" and \"all this\" mean exactly these notes.")
            }
        }.joinToString("\n")
    }

    /** [answeredBy] is set when a fallback model answered because the chosen one was busy. */
    /** [incomplete] says in plain words why the turn ended without a real answer; the app offers Retry. */
    class TurnResult(val messages: List<AiMessage>, val reply: String, val effects: TurnEffects, val answeredBy: String? = null, val usedBackupKey: Boolean = false, val incomplete: String? = null)

    /** Sent with the last allowed round so the model answers from what it has instead of calling more tools. */
    const val WRAP_UP = "You have used every tool step for this message. Do not call any more tools. Answer now from what you found so far, and say briefly what you could not check."
    const val STEPS_RAN_OUT = "I ran out of steps before I could answer. Try again, or ask about fewer notes at a time."
    const val EMPTY_REPLY = "The AI sent back an empty answer. Try again."

    /** Runs one user message through the model and the tools. */
    suspend fun runTurn(
        cfg: AiConfig,
        history: List<AiMessage>,
        text: String,
        port: AiNotesPort,
        images: List<AiImage> = emptyList(),
        context: Context? = null,
        now: Long = System.currentTimeMillis(),
        confirm: AiConfirm? = null,
        selected: List<Context> = emptyList(),
        onStep: (String) -> Unit = {},
    ): TurnResult {
        val system = systemPrompt(now, context, selected)
        val added = mutableListOf<AiMessage>(AiMessage.User(text, images))
        val fx = TurnEffects()
        var answeredBy: String? = null
        var usedBackupKey = false
        // Images are only sent with the message they came with; later turns just keep the words.
        val past = history.map { if (it is AiMessage.User && it.images.isNotEmpty()) it.copy(images = emptyList()) else it }
        for (round in 0 until MAX_ROUNDS) {
            val last = round == MAX_ROUNDS - 1
            val reply = AiProviders.callModel(cfg, if (last) "$system\n\n$WRAP_UP" else system, past + added, AiTools.TOOLS, allowTools = !last)
            if (reply.model != null && reply.model != cfg.model) answeredBy = reply.model
            if (reply.usedBackupKey) usedBackupKey = true
            val said = reply.text.trim()
            if (last && reply.toolCalls.isNotEmpty()) {
                // Out of steps: keep whatever the model said, and don't leave a tool call without its result.
                val answer = said.ifEmpty { if (fx.actions.isNotEmpty()) "Done." else STEPS_RAN_OUT }
                added += AiMessage.Model(answer, emptyList())
                return TurnResult(added, answer, fx, answeredBy, usedBackupKey, if (said.isEmpty() && fx.actions.isEmpty()) STEPS_RAN_OUT else null)
            }
            added += AiMessage.Model(reply.text, reply.toolCalls, reply.raw, cfg.provider, reply.model)
            if (reply.toolCalls.isEmpty()) {
                val empty = said.isEmpty() && fx.actions.isEmpty() && fx.sources.isEmpty()
                return TurnResult(added, if (empty) EMPTY_REPLY else said, fx, answeredBy, usedBackupKey, if (empty) EMPTY_REPLY else null)
            }
            val results = reply.toolCalls.map { call ->
                onStep(stepLabel(call.name))
                ToolResult(call.id, call.name, AiTools.run(call, port, fx, confirm))
            }
            added += AiMessage.Tool(results)
        }
        // Not reached: the last round always returns.
        return TurnResult(added, STEPS_RAN_OUT, fx, answeredBy, usedBackupKey, STEPS_RAN_OUT)
    }

    fun stepLabel(tool: String): String = when (tool) {
        "search_notes" -> "Searching your notes…"
        "get_note" -> "Reading a note…"
        "list_tags" -> "Looking at your tags…"
        "create_note" -> "Creating a note…"
        "update_note" -> "Updating a note…"
        "tag_notes" -> "Tagging…"
        "set_reminder" -> "Setting a reminder…"
        "organize_overview" -> "Scanning for duplicates and groups…"
        "organize_notes" -> "Organising…"
        "merge_notes" -> "Merging notes…"
        "split_note" -> "Splitting a note…"
        "move_items" -> "Moving items…"
        "plan_steps" -> "Planning…"
        "checklist_tools" -> "Tidying a checklist…"
        "note_tools" -> "Working on notes…"
        "tag_tools" -> "Changing a tag…"
        "trash_tools" -> "Emptying the trash…"
        "note_history" -> "Looking at the history…"
        "open_screen" -> "Opening…"
        "template_tools" -> "Using templates…"
        "repeat_tools" -> "Setting a repeat…"
        "replace_text" -> "Finding and replacing…"
        "daily_note" -> "Opening today's daily note…"
        "habit_tools" -> "Checking your habits…"
        "journal_entry" -> "Opening your journal…"
        "random_note" -> "Picking a note…"
        "pin_in_tag" -> "Pinning…"
        "when_done" -> "Setting when done…"
        "snooze_reminder" -> "Snoozing…"
        "set_cover" -> "Setting the cover…"
        "saved_searches" -> "Saved searches…"
        "app_settings" -> "Changing settings…"
        "sync_now" -> "Syncing…"
        "place_reminder" -> "Setting the place…"
        "shared_lists" -> "Checking shared lists…"
        "summarize_notes" -> "Writing the summary…"
        "filter_by_color" -> "Filtering by colour…"
        "open_capture" -> "Opening capture…"
        "export_notes" -> "Preparing export…"
        "lock_screen" -> "Updating lock-screen notes…"
        "text_cleanup" -> "Tidying text…"
        else -> "Working…"
    }

    /** Ideas shown on an empty chat, to show what the assistant can do. */
    val STARTER_PROMPTS = listOf(
        "What do I have to do this week?",
        "Find my notes about travel and show them",
        "Make a packing list for a 3-day beach trip",
        "Remind me tomorrow at 8 to call the bank",
        "Tag all my recipe notes with Cooking",
        "Summarise my meeting notes from this month",
    )

    /** The prompt library: presets grouped by what they help with. Picking one sends it; one that ends in "…" goes into the box to finish first. Same list on the web (PROMPT_LIBRARY). */
    val PROMPT_LIBRARY: List<BuiltInPromptGroup> = listOf(
        BuiltInPromptGroup("plan", "Plan my day", listOf(
            "What do I have to do this week?",
            "What's due today or overdue?",
            "Give me a daily briefing: reminders, open to-dos and what I wrote recently",
            "Collect every unticked to-do from my notes into one checklist",
            "Make a plan for my week from my notes and to-dos",
            "What did I say I would do but never finished?",
        )),
        BuiltInPromptGroup("find", "Find & recall", listOf(
            "Find my notes about travel and show them",
            "What did I write most recently?",
            "Show my pinned notes",
            "Find notes with phone numbers, addresses or links and show them",
            "What did I write about last month?",
            "Find notes that look like duplicates of each other",
        )),
        BuiltInPromptGroup("summarise", "Summarise", listOf(
            "Summarise my meeting notes from this month",
            "Summarise everything I wrote this week",
            "What topics do I write about most?",
            "Pull out the key decisions from my meeting notes",
            "What ideas have I noted but not acted on?",
            "Summarise my latest note in three bullet points",
        )),
        BuiltInPromptGroup("organise", "Organise & tidy", listOf(
            "Tag all my recipe notes with Cooking",
            "Suggest tags for my untagged notes and add them",
            "Archive notes I haven't changed in over a year",
            "Pin my three most important notes",
            "Move empty or near-empty notes to the trash",
            "Tag my shopping and grocery notes with Shopping",
        )),
        BuiltInPromptGroup("reorganise", "Reorganise", listOf(
            "Suggest a reorganisation of my notes and tags",
            "Tag my untagged notes, using my existing tags where they fit",
            "Merge tags that mean the same thing",
            "Group my tags under a few parent tags",
            "Split my biggest tag into sub-tags",
            "Remove tags I no longer use",
            "Find notes that belong together and combine them",
            "Find long notes that cover several topics and split them",
            "Restructure my note \"…\" into clean sections without losing any facts, links, numbers or details",
            "Move all notes tagged … under a new sub-tag",
            "Take all tags off the notes tagged …",
        )),
        BuiltInPromptGroup("create", "Create", listOf(
            "Make a packing list for a 3-day beach trip",
            "Make a grocery list for a week of healthy dinners",
            "Make a checklist for moving house",
            "Plan a 3-day weekend trip itinerary as a note",
            "Write a meal plan for this week as a note",
            "Start a journal entry for today with a few reflection questions",
        )),
        BuiltInPromptGroup("reminders", "Reminders", listOf(
            "Remind me tomorrow at 8 to call the bank",
            "Remind me tonight at 9 to plan tomorrow",
            "Remind me on Friday at 5 to review my week",
            "Which reminders do I have coming up?",
            "Add reminders to my notes that mention a date or deadline",
            "Clear reminders that are already in the past",
        )),
        BuiltInPromptGroup("rewrite", "Rewrite", listOf(
            "Fix the spelling and grammar in my latest note",
            "Turn my latest note into a checklist of action items",
            "Translate my latest note into Spanish as a new note",
            "Make a 5-question quiz from my latest note",
            "Rewrite my latest note to be shorter and clearer",
            "Turn my latest meeting note into a follow-up email draft",
        )),
        BuiltInPromptGroup("home", "Home & money", listOf(
            "Plan a week of meals from my recipe notes, with a shopping list, as a new note",
            "Check my expense notes: totals by category and where I'm overspending",
            "Compare the prices I've noted for the same items and show where it's cheapest",
            "Find bills in my notes that are due soon and add reminders",
            "Find warranty, passport and insurance dates in my notes and remind me before they expire",
            "Which home and car services are due? Check my maintenance notes and add reminders",
            "Make a packing list for my next trip from what I packed on past trips",
        )),
        BuiltInPromptGroup("people", "People & family", listOf(
            "What do I know about …",
            "Suggest gift ideas from what my notes say about …",
            "Whose birthdays are coming up, and what gift ideas do my notes suggest?",
            "Find promises like \"I'll get back to you\" in my notes and remind me to follow up",
            "Turn my latest school circular into dates, reminders and a checklist",
            "Summarise the books and movies I've logged and suggest what to read or watch next",
        )),
        BuiltInPromptGroup("reflect", "Reflect & review", listOf(
            "Reflect gently on my journal notes from the past week: mood, themes and one small suggestion",
            "Ask me a journaling question for today and start a journal note for it",
            "Suggest notes to archive because they're done or out of date, and ask before archiving",
            "Write my year in review from this year's notes: highlights, goals and what I learned, as a new note",
            "Explain my latest note in simpler words",
            "Break my latest idea note into milestones and a checklist",
            "Turn the pros and cons in my latest note into a scored decision table",
        )),
        // One preset for every action the assistant can take (AiActions, testdata/ai-actions.json).
        BuiltInPromptGroup("actions", "Every app action", AiActions.presets()),
    )

    /** A library prompt that ends in "…" needs a name or topic: it goes into the box instead of being sent. */
    fun needsCompletion(prompt: String): Boolean = prompt.endsWith("…")

    /** Prompted journaling (AI idea 39): one question a day, shown on the assistant's start screen. Same list on the web (JOURNAL_QUESTIONS). */
    val JOURNAL_QUESTIONS: List<String> = listOf(
        "What made you smile today?",
        "What is one thing you are grateful for right now, and why?",
        "What drained your energy today, and what gave you energy?",
        "What is something you learned this week?",
        "Who did you enjoy spending time with recently?",
        "What is a small win you had today?",
        "What is on your mind that you haven't said out loud?",
        "What would make tomorrow a good day?",
        "What are you looking forward to this month?",
        "What is something you would like to let go of?",
        "When did you feel most like yourself this week?",
        "What is a worry you can set down for today?",
        "What did you do today that your future self will thank you for?",
        "What is a habit you would like to build, and what is the first tiny step?",
        "What is something kind someone did for you recently?",
        "What is something kind you could do for someone tomorrow?",
        "What surprised you today?",
        "What is a decision you are putting off, and what is holding you back?",
        "How did you look after your body today?",
        "What is a place that makes you feel calm?",
        "What would you tell yourself from a year ago?",
        "What are three words that describe today?",
        "What is a goal you are proud of making progress on?",
        "What challenged you today, and how did you handle it?",
        "What is a memory you would like to keep from this week?",
        "What is something you are curious about lately?",
        "Who would you like to reconnect with?",
        "What does a perfect ordinary day look like for you?",
        "What is one thing you can simplify this week?",
        "What are you proud of that nobody else noticed?",
        "What did you read, watch or hear lately that stayed with you?",
        "How are you really feeling right now?",
        "What boundary would make your life easier?",
        "What is something you want more of in your life?",
        "What is something you want less of in your life?",
        "If today had a title, what would it be?",
        "What is a fear that turned out smaller than you expected?",
        "What would you do this weekend if nothing was required of you?",
        "What is a skill you would love to learn, and why?",
        "What did you notice today that you usually miss?",
    )

    /** Today's question: the same all day, a different one tomorrow. */
    fun journalQuestion(now: Long = System.currentTimeMillis()): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val utc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear(); set(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH), c.get(java.util.Calendar.DAY_OF_MONTH))
        }
        val day = Math.floorDiv(utc.timeInMillis, 86_400_000L)
        return JOURNAL_QUESTIONS[Math.floorMod(day, JOURNAL_QUESTIONS.size.toLong()).toInt()]
    }

    /** A reply as it should be read aloud in voice mode: no Markdown marks, links or code. Same as the web's speakable(). */
    fun speakable(text: String): String = text
        .replace(Regex("```[\\s\\S]*?```"), " ")
        .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        .replace(Regex("(?m)^\\s*#{1,6}\\s+"), "")
        .replace(Regex("(?m)^\\s*[-*•]\\s+"), "")
        .replace(Regex("(?m)^\\s*\\|.*\\|\\s*$"), "")
        .replace(Regex("[*_`~]"), "")
        .replace(Regex("\\n{2,}"), "\n")
        .trim()
}
