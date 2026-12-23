package com.example.ui

import com.example.ai.AiActions
import com.example.ai.AiTools

/** A command the search bar and Ctrl+K can run: a screen, a create action, a tool or a setting. */
data class AppCommand(
    val id: String,
    val title: String,
    val group: String,
    val keywords: List<String>,
    /** Keyboard shortcut shown as a hint, if any. */
    val shortcut: String? = null,
)

/** What a command needs from the app. MyKeepApp supplies the real one; tests a recording fake. */
interface CommandHost {
    fun navigate(route: String)
    fun section(section: NavSection)
    fun newNote(type: String)
    fun sketch()
    fun voice()
    fun camera()
    fun video()
    fun pickImages()
    fun webImages()
    fun scan()
    fun photoText()
    fun daily()
    fun journal()
    fun random()
    fun floating()
    fun briefing()
    fun sendClipboard()
    fun switcher(commandsOnly: Boolean)
    fun shortcuts()
    fun syncNow()
    fun openUrl(url: String)
    fun setSetting(name: String, value: String)
    fun askAi(prompt: String)
}

/**
 * Search everywhere: every screen, create action, tool and setting reachable with a tap, as commands.
 * The same list as testdata/commands.json, which the web reads (web/src/commands.ts); a unit test fails
 * if this list differs from that file, if a drawer or capture entry has no command, or if the shared
 * search examples rank differently. Settings commands come from [AiTools.SETTINGS], "Ask AI" rows from
 * the AI presets ([AiActions]). Add an entry with every new screen or action.
 */
object AppCommands {
    val GROUPS = listOf("Create", "Go to", "Tools", "Settings", "Help", "Ask AI")

    val STATIC = listOf(
        AppCommand("new_note", "New note", "Create", listOf("take a note", "text note", "write", "create new note"), "Ctrl+N"),
        AppCommand("new_checklist", "New checklist", "Create", listOf("checklist", "list", "to-do", "todo", "tick list"), "Ctrl+L"),
        AppCommand("new_sketch", "New sketch", "Create", listOf("sketch", "drawing", "draw", "doodle", "new drawing note")),
        AppCommand("new_voice", "New voice note", "Create", listOf("voice note", "record", "audio", "dictate", "microphone")),
        AppCommand("new_camera", "New note with camera", "Create", listOf("photo", "picture", "take a photo", "photo or video", "webcam")),
        AppCommand("new_video", "Record a video note", "Create", listOf("video", "record a video (up to 1 min)", "film", "webcam")),
        AppCommand("new_image", "New note with image", "Create", listOf("choose images", "upload image", "picture", "gallery", "attach photo")),
        AppCommand("new_web_images", "Search web images", "Create", listOf("web images", "google images", "image search", "find pictures", "internet photos")),
        AppCommand("scan_document", "Scan a document", "Create", listOf("scanner", "receipt", "paper", "pdf")),
        AppCommand("text_from_photo", "Text from photo", "Create", listOf("ocr", "read text", "recognise text", "copy text from image")),
        AppCommand("daily_note", "Today's daily note", "Create", listOf("today", "daily", "today's note"), "Ctrl+T"),
        AppCommand("journal", "Today's journal", "Create", listOf("diary", "journal entry")),
        AppCommand("whatsapp_import", "Import a WhatsApp chat", "Create", listOf("whatsapp", "chat export")),
        AppCommand("floating_note", "Floating quick note", "Create", listOf("picture in picture", "always on top", "sticky", "pip")),
        AppCommand("go_notes", "Notes", "Go to", listOf("home", "all notes")),
        AppCommand("go_reminders", "Reminders & locations", "Go to", listOf("alerts", "alarms")),
        AppCommand("go_archive", "Archive", "Go to", listOf("archived notes")),
        AppCommand("go_trash", "Trash", "Go to", listOf("bin", "deleted notes", "recycle")),
        AppCommand("go_tags", "Tags", "Go to", listOf("labels", "manage tags", "create tags")),
        AppCommand("go_templates", "Templates", "Go to", listOf("from a template", "new note from a template", "snippets", "reusable text")),
        AppCommand("go_vault", "Private vault", "Go to", listOf("vault", "locked notes", "pin", "secret")),
        AppCommand("go_sync", "Google Drive sync", "Go to", listOf("sync", "backup", "drive", "sign in")),
        AppCommand("go_duplicates", "Duplicates & merges", "Go to", listOf("duplicates", "merge", "pick notes", "select notes to merge")),
        AppCommand("go_timeline", "Timeline", "Go to", listOf("history", "by date", "on this day")),
        AppCommand("go_tasks", "Open tasks", "Go to", listOf("tasks", "to-do", "todo", "inbox", "unchecked", "checklist items")),
        AppCommand("go_dashboard", "Dashboard", "Go to", listOf("overview", "insights")),
        AppCommand("go_habits", "Habits", "Go to", listOf("new habit", "streaks", "tracker")),
        AppCommand("go_graph", "Knowledge graph", "Go to", listOf("graph", "links", "backlinks")),
        AppCommand("go_map", "Map", "Go to", listOf("places", "locations")),
        AppCommand("go_stats", "Statistics", "Go to", listOf("stats", "counts", "charts")),
        AppCommand("go_spending", "Spending & receipts", "Go to", listOf("spending", "expenses", "receipts", "totals", "money", "budget", "bills")),
        AppCommand("go_shared_lists", "Shared lists", "Go to", listOf("shared", "share", "family", "collaborate")),
        AppCommand("go_recent", "Recent notes", "Go to", listOf("recent", "recently opened", "tools")),
        AppCommand("go_import", "Import from Google Keep", "Go to", listOf("import keep", "takeout", "google keep")),
        AppCommand("go_organise", "Organise & lists", "Go to", listOf("organise", "organize", "smart folders")),
        AppCommand("go_board", "Kanban board", "Go to", listOf("board", "columns")),
        AppCommand("go_week", "Week view", "Go to", listOf("week", "planner", "calendar")),
        AppCommand("go_packing", "Packing lists", "Go to", listOf("packing", "travel", "trip")),
        AppCommand("go_cleanup", "Clean up notes", "Go to", listOf("clean up", "tidy", "old notes")),
        AppCommand("go_color_rules", "Color rules", "Go to", listOf("colour rules", "auto color")),
        AppCommand("go_expiry", "Capture & expiry", "Go to", listOf("expiry tracker", "expiry", "best before", "warranty")),
        AppCommand("go_ai", "AI assistant", "Go to", listOf("ai", "add an ai key", "chat", "assistant"), "Ctrl+J"),
        AppCommand("go_ask", "Ask MyKeep", "Go to", listOf("ask", "question", "answer from my notes")),
        AppCommand("go_settings", "Settings", "Go to", listOf("preferences", "options", "writing & privacy", "font size", "bold", "text size", "typography")),
        AppCommand("go_connect", "Connected apps", "Go to", listOf("integrations", "other apps")),
        AppCommand("go_meeting_notes", "Meeting notes from Calendar", "Go to", listOf("meeting", "meeting notes", "calendar events")),
        AppCommand("jump_to_note", "Jump to a note", "Tools", listOf("jump", "quick switcher", "go to note", "find note", "open note"), "Ctrl+K"),
        AppCommand("find_command", "Find a command", "Tools", listOf("command palette", "actions", "search everywhere"), "Ctrl+Shift+A"),
        AppCommand("find_replace", "Find & replace", "Tools", listOf("replace across notes", "find and replace", "find & replace, activity, privacy")),
        AppCommand("activity", "Activity", "Tools", listOf("devices", "activity log", "what changed")),
        AppCommand("agenda", "Today's agenda", "Tools", listOf("calendar", "events", "today's agenda (calendar)", "good morning & today's agenda")),
        AppCommand("briefing", "Good morning briefing", "Tools", listOf("morning", "read aloud", "summary of today")),
        AppCommand("random_note", "Random note", "Tools", listOf("shuffle", "surprise me")),
        AppCommand("send_clipboard", "Send clipboard to my devices", "Tools", listOf("clipboard", "copy to phone", "paste")),
        AppCommand("sync_now", "Sync now", "Tools", listOf("google drive", "refresh", "upload")),
        AppCommand("open_web_app", "MyKeep on your computer", "Tools", listOf("web app", "pc", "browser")),
        AppCommand("shortcuts", "Keyboard shortcuts", "Help", listOf("keys", "hotkeys", "keyboard"), "Meta+/"),
        AppCommand("privacy_policy", "Privacy policy & terms", "Help", listOf("privacy", "terms", "legal")),
    )

    data class SettingLabel(val title: String, val keywords: List<String>, val values: Map<String, String>)

    val SETTING_LABELS: Map<String, SettingLabel> = linkedMapOf(
        "theme" to SettingLabel("Theme", listOf("dark mode", "light mode", "night mode", "appearance"), linkedMapOf("system" to "System default", "light" to "Light", "dark" to "Dark")),
        "layout" to SettingLabel("Notes layout", listOf("view", "columns"), linkedMapOf("grid" to "Grid view", "list" to "List view")),
        "move_checked_to_bottom" to SettingLabel("Move ticked items to the bottom", listOf("checklist", "checked items"), linkedMapOf("on" to "On", "off" to "Off")),
        "hide_previews" to SettingLabel("Hide note previews", listOf("privacy", "titles only"), linkedMapOf("on" to "On", "off" to "Off")),
        "spell_check" to SettingLabel("Spell check", listOf("spelling", "check spelling as I type"), linkedMapOf("on" to "On", "off" to "Off")),
        "auto_capitalize" to SettingLabel("Capitalise sentences", listOf("auto-capitalise", "capital letter"), linkedMapOf("on" to "On", "off" to "Off")),
        "weekly_backup" to SettingLabel("Weekly Drive backup", listOf("backup", "scheduled backups"), linkedMapOf("on" to "On", "off" to "Off")),
        "auto_archive_months" to SettingLabel("Auto-archive", listOf("archive old notes", "auto archive"), linkedMapOf("0" to "Off", "3" to "After 3 months", "6" to "After 6 months", "12" to "After 12 months")),
    )

    /** One command per setting the assistant may change and each of its values, e.g. "Theme: Dark". */
    val SETTINGS: List<AppCommand> = AiTools.SETTINGS.flatMap { (name, values) ->
        val s = SETTING_LABELS.getValue(name)
        values.map { v ->
            val label = s.values.getValue(v)
            AppCommand("setting.$name.$v", "${s.title}: $label", "Settings", s.keywords + label + name.replace('_', ' '))
        }
    }

    val ALL: List<AppCommand> = STATIC + SETTINGS

    /** The AI presets as commands that open the assistant with the prompt ready to send. */
    fun aiCommands(): List<AppCommand> = AiActions.presets().mapIndexed { i, p -> AppCommand("ai.$i", p, "Ask AI", emptyList()) }

    // ---------------- Matching (the same rules as score() in web/src/commands.ts) ----------------
    fun normalize(s: String): String =
        s.lowercase().replace('\u2019', '\'').replace('\u2018', '\'').replace(Regex("\\s+"), " ").trim()

    private val SPLIT = Regex("[^\\p{L}\\p{N}']+")
    private fun words(s: String) = normalize(s).split(SPLIT).filter { it.isNotEmpty() }

    /** How well [c] matches [query]: 0 for no match, higher is better. */
    fun score(c: AppCommand, query: String): Int {
        val q = normalize(query)
        if (q.isEmpty()) return 0
        val t = normalize(c.title)
        val ks = c.keywords.map(::normalize)
        val qw = words(q)
        if (t == q) return 1000
        if (t.startsWith(q)) return 800
        if (q in ks) return 700
        val tw = words(t)
        if (qw.size == 1 && tw.any { it.startsWith(qw[0]) }) return 600
        if (ks.any { it.startsWith(q) }) return 500
        val all = tw + ks.flatMap(::words)
        if (qw.isNotEmpty() && qw.all { w -> all.any { it.startsWith(w) } }) return 400
        val hay = (listOf(t) + ks + normalize(c.group)).joinToString(" ")
        if (qw.isNotEmpty() && qw.all { hay.contains(it) }) return 200
        // Typos, like IntelliJ: every word close to a word of the command ("imort keep", "staistics").
        if (qw.isNotEmpty() && qw.all { w -> all.any { it.startsWith(w) } || closeTo(w, all) }) return 150
        // Letters in order, close together ("imprt", "ntsly"), in the title or a keyword.
        val squeezed = qw.joinToString("")
        if (squeezed.length >= 3 && (listOf(t) + ks).any { compactSubsequence(squeezed, it) }) return 120
        return 0
    }

    /** Edit distance with swaps (optimal string alignment). */
    fun editDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1).also { it[0] = i } }
        for (j in 1..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
            }
        }
        return d[a.length][b.length]
    }

    /** True when [w] (4+ letters) is one typo (two for 7+) from a word, or from the start of one. */
    private fun closeTo(w: String, words: List<String>): Boolean {
        if (w.length < 4) return false
        val max = if (w.length >= 7) 2 else 1
        return words.any { x -> editDistance(w, x) <= max || (x.length > w.length && editDistance(w, x.take(w.length)) <= max) }
    }

    /** [q]'s letters appear in [text] in order, within twice its length. */
    private fun compactSubsequence(q: String, text: String): Boolean {
        var start = text.indexOf(q[0])
        while (start >= 0) {
            var i = 0
            var j = start
            while (j < text.length && i < q.length && j - start < q.length * 2) { if (text[j] == q[i]) i++; j++ }
            if (i == q.length) return true
            start = text.indexOf(q[0], start + 1)
        }
        return false
    }

    /**
     * Whether commands go above notes in Ctrl+K: when the best command matches well, or no note's
     * title contains what was typed (then the notes found are weak, body or letter matches).
     */
    fun commandsFirst(query: String, commands: List<AppCommand>, noteTitles: List<String>): Boolean {
        if (commands.isEmpty()) return false
        val q = normalize(stripPrefix(query))
        return score(commands.first(), q) >= 400 || noteTitles.none { normalize(it).contains(q) }
    }

    /** True when the query asks for commands only ("> theme"). */
    fun commandsOnly(query: String) = query.trimStart().startsWith(">")
    fun stripPrefix(query: String) = query.trimStart().removePrefix(">").trimStart()

    /** Commands matching [query], best first (ties keep list order); "> " alone lists them all. */
    fun search(query: String, ai: Boolean = false, limit: Int = 6): List<AppCommand> {
        val q = stripPrefix(query)
        if (normalize(q).isEmpty()) return if (commandsOnly(query)) ALL.take(limit) else emptyList()
        val pool = if (ai) ALL + aiCommands() else ALL
        return pool.withIndex()
            .map { (i, c) -> Triple(c, i, score(c, q)) }
            .filter { (c, _, s) -> s > (if (c.group == "Ask AI") 300 else 0) }
            .sortedWith(compareByDescending<Triple<AppCommand, Int, Int>> { it.third }.thenBy { it.second })
            .take(limit)
            .map { it.first }
    }

    private val ROUTES = mapOf(
        "go_tags" to Routes.TAGS, "go_templates" to Routes.TEMPLATES, "go_vault" to Routes.VAULT, "go_sync" to Routes.SYNC,
        "go_duplicates" to Routes.DUPLICATES, "go_timeline" to Routes.TIMELINE, "go_tasks" to Routes.OPEN_TASKS, "go_dashboard" to Routes.DASHBOARD,
        "go_habits" to Routes.HABITS, "go_graph" to Routes.GRAPH, "go_map" to Routes.MAP, "go_stats" to Routes.STATS,
        "go_spending" to Routes.SPENDING,
        "go_shared_lists" to Routes.SHARED_LISTS, "go_recent" to Routes.tools("recent"), "go_import" to Routes.TAKEOUT,
        "go_organise" to Routes.organise(), "go_board" to Routes.organise("board"), "go_week" to Routes.organise("week"),
        "go_packing" to Routes.organise("pack"), "go_cleanup" to Routes.organise("cleanup"), "go_color_rules" to Routes.organise("colors"),
        "go_expiry" to Routes.CAPTURE, "whatsapp_import" to Routes.CAPTURE, "go_ai" to Routes.AI,
        "go_ask" to Routes.ASK, "go_settings" to Routes.tools("settings"), "go_connect" to Routes.CONNECT,
        "go_meeting_notes" to Routes.MEETING_NOTES, "find_replace" to Routes.tools("replace"), "activity" to Routes.tools("activity"),
        "agenda" to Routes.tools("today"),
    )

    /** The screen each "Go to" command opens (for the screen coverage test). */
    val COMMAND_ROUTES: Map<String, String> get() = ROUTES

    /** Runs a command; false if the id is unknown. */
    fun run(id: String, host: CommandHost): Boolean {
        ROUTES[id]?.let { host.navigate(it); return true }
        if (id.startsWith("setting.")) {
            val parts = id.split('.')
            if (parts.size != 3 || AiTools.SETTINGS[parts[1]]?.contains(parts[2]) != true) return false
            host.setSetting(parts[1], parts[2])
            return true
        }
        if (id.startsWith("ai.")) {
            val p = AiActions.presets().getOrNull(id.removePrefix("ai.").toIntOrNull() ?: -1) ?: return false
            host.askAi(p)
            return true
        }
        when (id) {
            "new_note" -> host.newNote(com.example.data.local.NoteType.TEXT)
            "new_checklist" -> host.newNote(com.example.data.local.NoteType.CHECKLIST)
            "new_sketch" -> host.sketch()
            "new_voice" -> host.voice()
            "new_camera" -> host.camera()
            "new_video" -> host.video()
            "new_image" -> host.pickImages()
            "new_web_images" -> host.webImages()
            "scan_document" -> host.scan()
            "text_from_photo" -> host.photoText()
            "daily_note" -> host.daily()
            "journal" -> host.journal()
            "floating_note" -> host.floating()
            "go_notes" -> host.section(NavSection.NOTES)
            "go_reminders" -> host.section(NavSection.REMINDERS)
            "go_archive" -> host.section(NavSection.ARCHIVE)
            "go_trash" -> host.section(NavSection.TRASH)
            "jump_to_note" -> host.switcher(commandsOnly = false)
            "find_command" -> host.switcher(commandsOnly = true)
            "briefing" -> host.briefing()
            "random_note" -> host.random()
            "send_clipboard" -> host.sendClipboard()
            "sync_now" -> host.syncNow()
            "open_web_app" -> host.openUrl(WEB_APP_URL)
            "shortcuts" -> host.shortcuts()
            "privacy_policy" -> host.openUrl(PRIVACY_POLICY_URL)
            else -> return false
        }
        return true
    }
}
