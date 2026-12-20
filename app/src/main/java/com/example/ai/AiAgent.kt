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
    const val MAX_ROUNDS = 8

    data class Context(val noteId: String, val title: String)

    fun systemPrompt(now: Long = System.currentTimeMillis(), context: Context? = null): String {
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
            add("- Ask before moving more than 3 notes to the trash or replacing a note's whole text, unless the user clearly asked for exactly that.")
            add("- Keep replies short: a sentence or two on what you found or did. The user can undo all your changes with the Undo button under your reply.")
            add("- If the user asks something that isn't about their notes, just answer it.")
            if (context != null) {
                add("")
                add("The user opened you from the note \"${context.title}\" (id ${context.noteId}); \"this note\" means that one.")
            }
        }.joinToString("\n")
    }

    class TurnResult(val messages: List<AiMessage>, val reply: String, val effects: TurnEffects)

    /** Runs one user message through the model and the tools. */
    suspend fun runTurn(
        cfg: AiConfig,
        history: List<AiMessage>,
        text: String,
        port: AiNotesPort,
        images: List<AiImage> = emptyList(),
        context: Context? = null,
        now: Long = System.currentTimeMillis(),
        onStep: (String) -> Unit = {},
    ): TurnResult {
        val system = systemPrompt(now, context)
        val added = mutableListOf<AiMessage>(AiMessage.User(text, images))
        val fx = TurnEffects()
        // Images are only sent with the message they came with; later turns just keep the words.
        val past = history.map { if (it is AiMessage.User && it.images.isNotEmpty()) it.copy(images = emptyList()) else it }
        repeat(MAX_ROUNDS) {
            val reply = AiProviders.callModel(cfg, system, past + added, AiTools.TOOLS)
            added += AiMessage.Model(reply.text, reply.toolCalls, reply.raw, cfg.provider)
            if (reply.toolCalls.isEmpty()) return TurnResult(added, reply.text.trim(), fx)
            val results = reply.toolCalls.map { call ->
                onStep(stepLabel(call.name))
                ToolResult(call.id, call.name, AiTools.run(call, port, fx))
            }
            added += AiMessage.Tool(results)
        }
        val fallback = if (fx.actions.isNotEmpty()) "Done." else "I couldn't finish that. Try asking in a simpler way."
        added += AiMessage.Model(fallback, emptyList())
        return TurnResult(added, fallback, fx)
    }

    fun stepLabel(tool: String): String = when (tool) {
        "search_notes" -> "Searching your notes…"
        "get_note" -> "Reading a note…"
        "list_tags" -> "Looking at your tags…"
        "create_note" -> "Creating a note…"
        "update_note" -> "Updating a note…"
        "tag_notes" -> "Tagging…"
        "set_reminder" -> "Setting a reminder…"
        "organize_notes" -> "Organising…"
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

    /** The prompt library: presets grouped by what they help with. Picking one sends it. Same list on the web (PROMPT_LIBRARY). */
    val PROMPT_LIBRARY: List<Pair<String, List<String>>> = listOf(
        "Plan my day" to listOf(
            "What do I have to do this week?",
            "What's due today or overdue?",
            "Give me a daily briefing: reminders, open to-dos and what I wrote recently",
            "Collect every unticked to-do from my notes into one checklist",
            "Make a plan for my week from my notes and to-dos",
            "What did I say I would do but never finished?",
        ),
        "Find & recall" to listOf(
            "Find my notes about travel and show them",
            "What did I write most recently?",
            "Show my pinned notes",
            "Find notes with phone numbers, addresses or links and show them",
            "What did I write about last month?",
            "Find notes that look like duplicates of each other",
        ),
        "Summarise" to listOf(
            "Summarise my meeting notes from this month",
            "Summarise everything I wrote this week",
            "What topics do I write about most?",
            "Pull out the key decisions from my meeting notes",
            "What ideas have I noted but not acted on?",
            "Summarise my latest note in three bullet points",
        ),
        "Organise & tidy" to listOf(
            "Tag all my recipe notes with Cooking",
            "Suggest tags for my untagged notes and add them",
            "Archive notes I haven't changed in over a year",
            "Pin my three most important notes",
            "Move empty or near-empty notes to the trash",
            "Tag my shopping and grocery notes with Shopping",
        ),
        "Create" to listOf(
            "Make a packing list for a 3-day beach trip",
            "Make a grocery list for a week of healthy dinners",
            "Make a checklist for moving house",
            "Plan a 3-day weekend trip itinerary as a note",
            "Write a meal plan for this week as a note",
            "Start a journal entry for today with a few reflection questions",
        ),
        "Reminders" to listOf(
            "Remind me tomorrow at 8 to call the bank",
            "Remind me tonight at 9 to plan tomorrow",
            "Remind me on Friday at 5 to review my week",
            "Which reminders do I have coming up?",
            "Add reminders to my notes that mention a date or deadline",
            "Clear reminders that are already in the past",
        ),
        "Rewrite" to listOf(
            "Fix the spelling and grammar in my latest note",
            "Turn my latest note into a checklist of action items",
            "Translate my latest note into Spanish as a new note",
            "Make a 5-question quiz from my latest note",
            "Rewrite my latest note to be shorter and clearer",
            "Turn my latest meeting note into a follow-up email draft",
        ),
    )
}
