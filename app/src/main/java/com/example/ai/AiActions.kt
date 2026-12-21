package com.example.ai

/**
 * Every action the AI assistant can take, with a preset for each. The same list as
 * testdata/ai-actions.json, which the web reads (web/src/ai/actions.ts); a unit test fails if this
 * list differs from that file, or if a tool or action has no entry. Add an entry with every new AI action.
 */
data class AiAction(val tool: String, val action: String?, val group: String, val preset: String)

object AiActions {
    val GROUPS = listOf("Find & read", "Write & edit", "Checklists", "Organise", "Templates & repeats", "Tags", "Reminders", "Merge & split", "History & trash", "Go to", "Plans", "Habits & journal", "Settings & sync", "Places & sharing")

    val ALL = listOf(
        AiAction("search_notes", null, "Find & read", "Find my notes about travel and show them"),
        AiAction("get_note", null, "Find & read", "Read my latest note and tell me what it says"),
        AiAction("list_tags", null, "Tags", "List my tags and how many notes each has"),
        AiAction("show_notes", null, "Find & read", "Show my pinned notes"),
        AiAction("open_note", null, "Go to", "Open my most recent note"),
        AiAction("create_note", null, "Write & edit", "Make a packing list for a 3-day beach trip"),
        AiAction("update_note", null, "Write & edit", "Fix the spelling and grammar in my latest note"),
        AiAction("tag_notes", null, "Tags", "Tag all my recipe notes with Cooking"),
        AiAction("set_reminder", null, "Reminders", "Remind me tomorrow at 8 to call the bank"),
        AiAction("organize_notes", "pin", "Organise", "Pin my three most important notes"),
        AiAction("organize_notes", "unpin", "Organise", "Unpin notes I haven't opened in a month"),
        AiAction("organize_notes", "archive", "Organise", "Archive notes I haven't changed in over a year"),
        AiAction("organize_notes", "unarchive", "Organise", "Bring my archived travel notes back"),
        AiAction("organize_notes", "trash", "Organise", "Move empty or near-empty notes to the trash"),
        AiAction("organize_notes", "restore", "History & trash", "Restore the notes I trashed this week"),
        AiAction("merge_notes", null, "Merge & split", "Find notes that look like duplicates and merge them"),
        AiAction("split_note", null, "Merge & split", "Split my longest note into one note per topic"),
        AiAction("move_items", null, "Merge & split", "Move the ticked items from my shopping list into a Done list"),
        AiAction("plan_steps", null, "Plans", "Tidy up all my notes: merge duplicates, tag them and archive old ones"),
        AiAction("checklist_tools", "uncheck_all", "Checklists", "Untick everything in my shopping list so I can reuse it"),
        AiAction("checklist_tools", "check_all", "Checklists", "Tick off everything in my packing list"),
        AiAction("checklist_tools", "delete_checked", "Checklists", "Delete the ticked items from my to-do list"),
        AiAction("checklist_tools", "checked_to_bottom", "Checklists", "Move ticked items to the bottom of my checklists"),
        AiAction("checklist_tools", "sort_az", "Checklists", "Sort my grocery list A to Z"),
        AiAction("note_tools", "duplicate", "Write & edit", "Make a copy of my weekly template note"),
        AiAction("note_tools", "lock", "Organise", "Lock my notes with passwords or bank details in the vault"),
        AiAction("tag_tools", "rename", "Tags", "Rename my tag …"),
        AiAction("tag_tools", "move", "Tags", "Put my Recipes tag under Home"),
        AiAction("tag_tools", "delete", "Tags", "Delete tags that no note uses"),
        AiAction("tag_tools", "create", "Tags", "Make a tag Work/Projects/2026"),
        AiAction("tag_tools", "merge", "Tags", "Merge the tag Recipes into Cooking"),
        AiAction("trash_tools", "delete_forever", "History & trash", "Delete the notes in my trash that are older than a month for good"),
        AiAction("trash_tools", "empty_trash", "History & trash", "Empty my trash"),
        AiAction("note_history", "list", "History & trash", "Show the history of my latest note"),
        AiAction("note_history", "restore", "History & trash", "Undo yesterday's changes to my latest note from its history"),
        AiAction("open_screen", "notes", "Go to", "Go to my notes"),
        AiAction("open_screen", "reminders", "Go to", "Show my reminders screen"),
        AiAction("open_screen", "archive", "Go to", "Open the archive"),
        AiAction("open_screen", "trash", "Go to", "Open the trash"),
        AiAction("open_screen", "tags", "Go to", "Open my tags"),
        AiAction("open_screen", "templates", "Go to", "Open my templates"),
        AiAction("open_screen", "vault", "Go to", "Open the Private Vault"),
        AiAction("open_screen", "sync", "Go to", "Open sync settings"),
        AiAction("open_screen", "duplicates", "Go to", "Open the duplicates finder"),
        AiAction("open_screen", "timeline", "Go to", "Show my timeline"),
        AiAction("open_screen", "dashboard", "Go to", "Open my dashboard"),
        AiAction("open_screen", "habits", "Go to", "Open my habits"),
        AiAction("open_screen", "graph", "Go to", "Show the graph of linked notes"),
        AiAction("open_screen", "map", "Go to", "Show my notes on the map"),
        AiAction("open_screen", "stats", "Go to", "Show my note stats"),
        AiAction("open_screen", "shared_lists", "Go to", "Open my shared lists"),
        AiAction("open_screen", "meeting_notes", "Go to", "Open meeting notes from my calendar"),
        AiAction("open_screen", "import", "Go to", "Open Google Keep import and export"),
        AiAction("open_screen", "tasks", "Go to", "Show all my open tasks across my notes"),
        AiAction("text_cleanup", "sort_lines", "Write & edit", "Sort the lines in my latest note A to Z"),
        AiAction("text_cleanup", "deduplicate_lines", "Write & edit", "Remove duplicate lines from my latest note"),
        AiAction("text_cleanup", "clean_blank_lines", "Write & edit", "Clean up extra blank lines in my latest note"),
        AiAction("text_cleanup", "to_bullets", "Write & edit", "Turn the lines in my latest note into bullet points"),
        AiAction("text_cleanup", "to_numbered", "Write & edit", "Number the lines in my latest note"),
        AiAction("text_cleanup", "to_tasks", "Write & edit", "Turn the lines in my latest note into Markdown tasks"),
        AiAction("text_cleanup", "calculate", "Write & edit", "Calculate the math and unit conversions in my latest note"),
        AiAction("filter_by_color", null, "Find & read", "Show my yellow notes"),
        AiAction("open_capture", "photo", "Write & edit", "Take a photo for a new note"),
        AiAction("open_capture", "video", "Write & edit", "Record a video for a new note"),
        AiAction("open_capture", "scan", "Write & edit", "Scan a document into a new note"),
        AiAction("open_capture", "ocr", "Write & edit", "Read text from a photo into a new note"),
        AiAction("open_capture", "voice", "Write & edit", "Record a voice note"),
        AiAction("open_capture", "sketch", "Write & edit", "Start a new sketch"),
        AiAction("open_capture", "clipboard", "Write & edit", "Save what I copied to my clipboard as a note"),
        AiAction("export_notes", "json_backup", "Settings & sync", "Export a JSON backup of my notes"),
        AiAction("export_notes", "markdown_zip", "Settings & sync", "Export my notes as Markdown files"),
        AiAction("export_notes", "import_keep", "Settings & sync", "Import my notes from Google Keep Takeout"),
        AiAction("lock_screen", "list", "Organise", "Which notes are pinned to my lock screen?"),
        AiAction("lock_screen", "pin", "Organise", "Pin my shopping list to my lock screen"),
        AiAction("lock_screen", "unpin", "Organise", "Remove my shopping list from my lock screen"),
        AiAction("template_tools", "list", "Templates & repeats", "Which note templates do I have?"),
        AiAction("template_tools", "use", "Templates & repeats", "Start a new note from my Meeting notes template"),
        AiAction("template_tools", "save", "Templates & repeats", "Save my latest checklist as a template"),
        AiAction("repeat_tools", "daily", "Templates & repeats", "Make my daily habits checklist untick itself every day"),
        AiAction("repeat_tools", "weekly", "Templates & repeats", "Make my weekly chores list untick itself every Monday"),
        AiAction("repeat_tools", "monthly", "Templates & repeats", "Make my bills checklist untick itself on the 1st of each month"),
        AiAction("repeat_tools", "off", "Templates & repeats", "Stop my chores list from repeating"),
        AiAction("repeat_tools", "reset_now", "Checklists", "Untick my repeating checklist now"),
        AiAction("replace_text", null, "Write & edit", "Replace … with … in all my notes"),
        AiAction("daily_note", null, "Go to", "Open today's daily note"),
        AiAction("habit_tools", "list", "Habits & journal", "How are my habit streaks going?"),
        AiAction("habit_tools", "add", "Habits & journal", "Start tracking a habit: drink 8 glasses of water"),
        AiAction("habit_tools", "tick", "Habits & journal", "Tick off my walk habit for today"),
        AiAction("habit_tools", "untick", "Habits & journal", "Untick my workout habit for yesterday"),
        AiAction("journal_entry", null, "Habits & journal", "Open today's journal entry"),
        AiAction("random_note", null, "Find & read", "Show me a random note to rediscover"),
        AiAction("pin_in_tag", null, "Tags", "Pin my most important Work note at the top of the Work tag"),
        AiAction("when_done", "mark_done", "Reminders", "Mark my packing list as done"),
        AiAction("when_done", "keep", "Reminders", "Keep my shopping list when it's done instead of archiving it"),
        AiAction("when_done", "archive", "Reminders", "Archive my to-do list automatically once everything is ticked"),
        AiAction("when_done", "self_destruct", "Reminders", "Make my party checklist self-destruct when it's done"),
        AiAction("snooze_reminder", null, "Reminders", "Snooze my reminders for an hour"),
        AiAction("set_cover", null, "Organise", "Give my travel note an ocean cover"),
        AiAction("saved_searches", "list", "Find & read", "List my saved searches"),
        AiAction("saved_searches", "save", "Find & read", "Save a search for notes tagged Work that mention ideas"),
        AiAction("saved_searches", "delete", "Find & read", "Delete my saved search called Old stuff"),
        AiAction("app_settings", "list", "Settings & sync", "Which app settings can you change for me?"),
        AiAction("app_settings", "change", "Settings & sync", "Switch to dark mode"),
        AiAction("sync_now", null, "Settings & sync", "Sync my notes now"),
        AiAction("place_reminder", "set", "Places & sharing", "Remind me of my grocery list when I get to the supermarket"),
        AiAction("place_reminder", "remove", "Places & sharing", "Remove the place from my grocery list"),
        AiAction("shared_lists", "list", "Places & sharing", "Which of my lists are shared, and with whom?"),
        AiAction("shared_lists", "sync", "Places & sharing", "Sync my shared lists now"),
        AiAction("shared_lists", "stop", "Places & sharing", "Stop sharing my party checklist"),
        AiAction("summarize_notes", null, "Merge & split", "Summarise the selected notes into one note"),
        AiAction("organize_overview", null, "Tags", "Give me an overview of how my notes and tags are organised"),
    )

    /** The presets of every action, in list order, each once. */
    fun presets(): List<String> = ALL.map { it.preset }.distinct()

    /** Groups of the presets that fit a note the assistant was opened from ("this note"). */
    fun contextGroups(noteType: String?): List<String> = when (noteType) {
        null -> emptyList()
        com.example.data.local.NoteType.CHECKLIST -> listOf("Checklists", "Merge & split")
        else -> listOf("Write & edit", "Merge & split")
    }
}

/** How often each preset was used, so the most used come first. Same rule on the web (actions.ts). */
object PresetUses {
    private const val PREFS = "ai_preset_uses"
    fun all(context: android.content.Context): Map<String, Int> =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).all.mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap()
    fun note(context: android.content.Context, text: String) {
        val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        p.edit().putInt(text, p.getInt(text, 0) + 1).apply()
    }

    /** Most used first; the rest keep their order. */
    fun <T> byUse(list: List<T>, uses: Map<String, Int>, text: (T) -> String): List<T> =
        list.withIndex().sortedWith(compareByDescending<IndexedValue<T>> { uses[text(it.value)] ?: 0 }.thenBy { it.index }).map { it.value }

    /** Presets matching every word of [query], each once. */
    fun search(groups: List<LibraryGroup>, query: String): List<LibraryPrompt> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return groups.flatMap { it.prompts }.filter { p -> words.all { p.text.lowercase().contains(it) } }.distinctBy { it.text }
    }
}
