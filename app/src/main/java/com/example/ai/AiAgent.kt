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
}
