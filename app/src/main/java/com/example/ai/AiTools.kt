package com.example.ai

import com.example.data.local.AttachmentEntity
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.repository.ChecklistSnapshotItem
import com.example.domain.DuplicateFinder
import com.example.domain.INote
import com.example.domain.MergeSuggestions
import com.example.domain.Insights
import com.example.ui.theme.NoteColorTint
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * The app actions the AI assistant can take, as tools the model calls. Kept in step with
 * web/src/ai/tools.ts: same names, arguments and results.
 *
 * Private notes (vault-locked or with their own password) are never searchable, readable or
 * changeable here: the model doesn't even learn their titles. Every change is recorded so the
 * whole turn can be undone with one tap.
 */
interface AiNotesPort {
    /** Every note; private ones are skipped. */
    suspend fun notes(): List<NoteWithDetails>
    suspend fun tags(): List<TagEntity>
    suspend fun ensureTag(path: String): TagEntity?
    suspend fun create(title: String, body: String, items: List<String>, tagIds: List<String>, colorKey: String, pinned: Boolean, reminderAt: Long?): String
    /** Saves title, text, type and list, recording a version labelled [label]. */
    suspend fun saveContent(before: NoteWithDetails, title: String, body: String, noteType: String, items: List<ChecklistItemEntity>, colorKey: String, label: String)
    suspend fun setTags(noteId: String, tagIds: List<String>)
    suspend fun setReminder(noteId: String, at: Long?)
    suspend fun setFlags(noteId: String, pinned: Boolean? = null, archived: Boolean? = null, trashed: Boolean? = null)
    /** Keeps the note's current state in its history before the AI changes it. */
    suspend fun snapshot(noteId: String, label: String)
    /** Puts a note back exactly as [before] (content, flags, reminder, tags and attachments). */
    suspend fun restore(before: NoteWithDetails)
    /** Merges [otherIds] into [primaryId] (text, list, tags, attachments); the others go to Trash. */
    suspend fun merge(primaryId: String, otherIds: List<String>)
    /** Creates a note with ticks and indents kept; its history starts with [label]. */
    suspend fun createWith(title: String, body: String, noteType: String, items: List<ChecklistSnapshotItem>, tagIds: List<String>, colorKey: String, label: String, locked: Boolean = false): String
    /** Copies attachments onto a new note; the originals keep theirs. */
    suspend fun copyAttachments(attachments: List<AttachmentEntity>, toNoteId: String)
    /** Moves attachments (and their files) to another note. */
    suspend fun moveAttachments(attachments: List<AttachmentEntity>, toNoteId: String)
    /** Deletes notes for good, with their files and history. */
    suspend fun deleteForever(ids: List<String>)
    /** Renames and/or moves a tag (a null [parentId] is the top level). */
    suspend fun updateTag(tagId: String, name: String, parentId: String?)
    /** Deletes a tag; its notes keep their other tags and its sub-tags move up a level. */
    suspend fun deleteTag(tagId: String)
    /** Moves a note into the Private Vault; false when the vault must be unlocked first. */
    suspend fun lock(noteId: String): Boolean
    suspend fun templates(): List<com.example.data.local.NoteTemplateEntity>
    suspend fun saveTemplate(t: com.example.data.local.NoteTemplateEntity)
    suspend fun deleteTemplate(id: String)
    /** Today's daily note, made (with yesterday's unticked items) when there's none yet; second is true when it was made. */
    suspend fun dailyNote(): Pair<String, Boolean>
    suspend fun createHabit(name: String): String
    /** Pins or unpins a note at the top of one tag's list. */
    suspend fun togglePinInTag(noteId: String, tagId: String)
    /** Today's journal entry, made with today's question when there's none yet; second is true when it was made. */
    suspend fun journal(): Pair<String, Boolean>
    /** Sets or clears (null) how a checklist repeats. */
    suspend fun setRepeat(noteId: String, recurrence: com.example.domain.Recurrence?)
    /** What happens when the note is done, and an optional end date. */
    suspend fun setWhenDone(noteId: String, choice: com.example.domain.WhenDone.Choice, expiresAt: Long?)
    /** Mark done now: the note's when-done action runs (archive, countdown, or nothing). */
    suspend fun markDone(noteId: String)
    /** Sets (or clears, with null) the card cover: `img:<attachment id>` or `grad:<name>`. */
    suspend fun setCover(noteId: String, coverKey: String?)
    suspend fun savedSearches(): List<com.example.domain.SavedSearch>
    suspend fun setSavedSearches(list: List<com.example.domain.SavedSearch>)
    /** App settings the assistant may change, by the names in [AiTools.SETTINGS], with values as text. */
    suspend fun settings(): Map<String, String>
    suspend fun setSetting(name: String, value: String)
    /** Syncs with Google Drive now; returns a short result ("Synced", or what's wrong). */
    suspend fun syncNow(): String
    /** Sets (or clears, with all nulls) a note's place; with coordinates the phone alerts on arrival. */
    suspend fun setPlace(noteId: String, name: String?, address: String?, lat: Double?, lng: Double?, radiusMeters: Float)
    /** Live shared lists: note id, who it's shared with, and whether this account started it. */
    suspend fun sharedLists(): List<Triple<String, String, Boolean>>
    /** Stops a live shared list on every device; the note and the Drive file stay. */
    suspend fun stopSharing(noteId: String)
    /** Syncs one shared list (or all with null); returns a short result. */
    suspend fun syncShared(noteId: String?): String
    /** Exports notes as a JSON backup ("json_backup") or Markdown archive ("markdown_zip"); returns a short status. */
    suspend fun exportNotes(format: String): String = "Export isn't available here."
    /** True on Android phones that support lock-screen pinned notes. */
    fun supportsLockScreen(): Boolean = false
    /** Pins or unpins a note on the lock screen. */
    suspend fun setLockScreen(noteId: String, pinned: Boolean) {}
    /** True when [d] is a locked note that is unlocked right now (vault PIN, or its own password this session). */
    fun isUnlockedNow(d: NoteWithDetails): Boolean = false
    /** True for a locked note the AI may use: only with "Include locked notes" on (see [IncludeLockedPort]). */
    fun canUsePrivate(d: NoteWithDetails): Boolean = false
}

/** The notes with "Include locked notes" on: locked notes that are unlocked right now can be read and changed; changes are sealed again as they're saved. */
class IncludeLockedPort(private val inner: AiNotesPort) : AiNotesPort by inner {
    override fun canUsePrivate(d: NoteWithDetails): Boolean = inner.isUnlockedNow(d)
}

/** A change the user approves before it happens (merge, split, move), or a plan. */
data class AiApproval(
    val title: String,
    val lines: List<String>,
    val plan: Boolean = false,
    /** A question rather than a change: [yes] and [no] label the buttons (e.g. "Move them to Trash" / "Keep them"). */
    val question: Boolean = false,
    val yes: String? = null,
    val no: String? = null,
    /** For a plan: which lines can be ticked (steps that can run). */
    val pickable: List<Boolean> = emptyList(),
    /** For a plan: which lines the user left ticked, filled in by the card (all ticked when empty). */
    val picked: MutableList<Boolean> = mutableListOf(),
)

/** Asks the user; true goes ahead. Without one, changes go ahead (tests). */
typealias AiConfirm = suspend (AiApproval) -> Boolean

class TurnEffects {
    /** Notes to show under the reply, in order. */
    val sources = mutableListOf<String>()
    /** Short lines describing what changed. */
    val actions = mutableListOf<String>()
    /** Note states before this turn changed them (first snapshot per note). */
    val before = mutableListOf<NoteWithDetails>()
    val created = mutableListOf<String>()
    /** A note the assistant asked the app to open. */
    var open: String? = null
    /** Steps the app can't do yet, for the AI wish list. */
    val wishes = mutableListOf<String>()
    /** The user approved a plan this turn, so its merge, split and move steps don't ask again. */
    var planApproved = false
    /** A screen the assistant asked the app to show (see [AiTools.SCREENS]). */
    var screen: String? = null
    /** A note colour filter the assistant asked the Notes screen to apply ("" clears the filter). */
    var colorFilter: String? = null
    /** A capture flow the assistant asked the app to open (see [AiTools.CAPTURE_ACTIONS]). */
    var capture: String? = null
    /** Lock-screen pin states before this turn changed them (noteId -> wasPinned). */
    val lockScreenBefore = linkedMapOf<String, Boolean>()
    /** Tags as they were before this turn renamed or moved them. */
    val tagsBefore = mutableListOf<TagEntity>()
    /** Things this turn did that Undo can't take back (deletions). */
    val permanent = mutableListOf<String>()
    /** Templates this turn saved (Undo deletes them). */
    val templatesCreated = mutableListOf<String>()
    /** Pins in tags this turn toggled (Undo toggles them back). */
    val pinToggles = mutableListOf<Pair<String, String>>()
    /** Tags this turn deleted (merged away), with their path, so Undo can make them again. */
    val tagsDeleted = mutableListOf<Pair<TagEntity, String>>()
    /** Tags this turn made; Undo removes them again when nothing uses them. */
    val tagsCreated = mutableListOf<String>()
    /** Saved searches as they were before this turn changed them. */
    var searchesBefore: List<com.example.domain.SavedSearch>? = null
    /** Settings as they were before this turn changed them. */
    val settingsBefore = linkedMapOf<String, String>()
    val changed: Boolean get() = before.isNotEmpty() || created.isNotEmpty() || tagsBefore.isNotEmpty() || templatesCreated.isNotEmpty() || pinToggles.isNotEmpty() || searchesBefore != null || settingsBefore.isNotEmpty() || tagsDeleted.isNotEmpty() || tagsCreated.isNotEmpty() || lockScreenBefore.isNotEmpty()
}

object AiTools {
    private val colorKeys = NoteColorTint.entries.map { it.key }
    /** Screens the assistant can open; the same names on the web. */
    val SCREENS = listOf("notes", "reminders", "archive", "trash", "tags", "templates", "vault", "sync", "duplicates", "timeline", "tasks", "dashboard", "habits", "graph", "map", "stats", "shared_lists", "meeting_notes", "import")
    val CAPTURE_ACTIONS = listOf("photo", "video", "scan", "ocr", "voice", "sketch", "clipboard")
    val EXPORT_ACTIONS = listOf("json_backup", "markdown_zip", "import_keep")
    val LOCK_SCREEN_ACTIONS = listOf("list", "pin", "unpin")
    val CLEANUP_ACTIONS = listOf("sort_lines", "deduplicate_lines", "clean_blank_lines", "to_bullets", "to_numbered", "to_tasks", "calculate")
    val CHECKLIST_ACTIONS = listOf("uncheck_all", "check_all", "delete_checked", "checked_to_bottom", "sort_az")
    val NOTE_ACTIONS = listOf("duplicate", "lock")
    val TAG_ACTIONS = listOf("create", "rename", "move", "merge", "delete")
    val TRASH_ACTIONS = listOf("delete_forever", "empty_trash")
    val HISTORY_ACTIONS = listOf("list", "restore")
    val TEMPLATE_ACTIONS = listOf("list", "use", "save")
    val HABIT_ACTIONS = listOf("list", "add", "tick", "untick")
    val REPEAT_ACTIONS = listOf("daily", "weekly", "monthly", "off", "reset_now")
    val WHEN_DONE_ACTIONS = listOf("mark_done", "keep", "archive", "self_destruct")
    val SEARCH_ACTIONS = listOf("list", "save", "delete")
    val COVERS = listOf("none", "image") + Insights.COVER_GRADIENTS.keys
    val PLACE_ACTIONS = listOf("set", "remove")
    val SHARED_ACTIONS = listOf("list", "sync", "stop")
    val SETTINGS_ACTIONS = listOf("list", "change")
    /** Settings the assistant may change, with their allowed values; the same on the web. */
    val SETTINGS: Map<String, List<String>> = linkedMapOf(
        "theme" to listOf("system", "light", "dark"),
        "layout" to listOf("grid", "list"),
        "move_checked_to_bottom" to listOf("on", "off"),
        "hide_previews" to listOf("on", "off"),
        "spell_check" to listOf("on", "off"),
        "auto_capitalize" to listOf("on", "off"),
        "weekly_backup" to listOf("on", "off"),
        "auto_archive_months" to listOf("0", "3", "6", "12"),
    )
    private val WEEKDAYS = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")

    private fun str(description: String? = null) = JSONObject().put("type", "string").apply { description?.let { put("description", it) } }
    private fun strs(description: String) = JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", description)
    private fun enumOf(values: List<String>, description: String? = null) = str(description).put("enum", JSONArray(values))
    private fun obj(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()) = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
        .apply { if (required.isNotEmpty()) put("required", JSONArray(required)) }
    private val ids get() = strs("Note ids from search_notes or get_note results")
    private fun positionsSpec(description: String) = JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer")).put("description", description)

    val TOOLS: List<ToolSpec> = listOf(
        ToolSpec(
            "search_notes",
            "Find notes by words in their title, text, list items, tags or attachments, and/or by filters. With no query, lists notes matching the filters, newest first. Returns ids and short snippets.",
            obj(
                "query" to str("Words to look for. Put related words and synonyms in ONE search, separated by OR, e.g. \"doctor OR dr OR physician OR clinic OR dentist\". Try another language if nothing is found."),
                "tag" to str("Only notes with this tag (or its sub-tags)"),
                "untagged" to JSONObject().put("type", "boolean").put("description", "Only notes without any tag (true) or with at least one (false)"),
                "where" to enumOf(listOf("notes", "archive", "trash", "all"), "notes = main list (default), archive, trash, or all but trash"),
                "has_reminder" to JSONObject().put("type", "boolean").put("description", "Only notes with (true) or without (false) a time reminder"),
                "type" to enumOf(listOf("text", "checklist")),
                "color" to enumOf(colorKeys, "Only notes with this colour"),
                "has_phone" to JSONObject().put("type", "boolean").put("description", "Only notes that contain a phone number (true). Each result then lists its phone numbers."),
                "journal" to JSONObject().put("type", "boolean").put("description", "Only daily journal entries (true) or only other notes (false)"),
                "days" to JSONObject().put("type", "integer").put("description", "Only notes created or edited in the last this many days"),
                "full_text" to JSONObject().put("type", "boolean").put("description", "Return each note's full text (up to 2000 characters) instead of a snippet, so you need no get_note calls. Use it to read several notes at once, e.g. to reflect on recent journal entries."),
                "limit" to JSONObject().put("type", "integer").put("description", "Most results to return, default 10, at most 50"),
            ),
        ),
        ToolSpec("get_note", "Read one note in full: title, text, checklist items, tags, color, reminder, dates and attachment text.", obj("id" to str("The note id"), required = listOf("id"))),
        ToolSpec("list_tags", "List every tag (nested tags as Parent/Child) with how many notes have it.", obj()),
        ToolSpec(
            "create_note", "Create a note. Give items to make a checklist instead of a text note.",
            obj(
                "title" to str(),
                "body" to str("The note text (Markdown is fine). Leave out for a checklist."),
                "items" to strs("Checklist items; makes the note a checklist"),
                "tags" to strs("Tag names; use Parent/Child for nested tags. New tags are created."),
                "color" to enumOf(colorKeys),
                "pinned" to JSONObject().put("type", "boolean"),
                "reminder" to str("Reminder time in the user's local time, YYYY-MM-DDTHH:MM"),
            ),
        ),
        ToolSpec(
            "update_note", "Change a note. Only the fields you give change. Use append_text or add_items to add without rewriting.",
            obj(
                "id" to str(),
                "title" to str(),
                "body" to str("Replaces the whole text"),
                "append_text" to str("Added as a new paragraph at the end of the text"),
                "items" to strs("Replaces the whole checklist (makes it a checklist)"),
                "add_items" to strs("Added to the end of the checklist (makes it a checklist)"),
                "check_items" to strs("Tick the items whose text contains these words"),
                "uncheck_items" to strs("Untick the items whose text contains these words"),
                "color" to enumOf(colorKeys),
                required = listOf("id"),
            ),
        ),
        ToolSpec("tag_notes", "Add and/or remove tags on notes. New tags are created.", obj("ids" to ids, "add" to strs("Tags to add, as Parent/Child paths"), "remove" to strs("Tags to remove"), "clear" to JSONObject().put("type", "boolean").put("description", "Remove every tag first"), required = listOf("ids"))),
        ToolSpec("organize_overview", "Scans every note in ONE call and returns duplicate_groups (exact and near-duplicate notes with similarity % and snippets), related_groups (notes that share an identifier, title word or small tag, with snippets), untagged notes, and the tag tree (empty, similar or very big tags). Always call this FIRST when asked to find duplicates, merge duplicates, or reorganise notes/tags.", obj()),
        ToolSpec("set_reminder", "Set a time reminder on notes, or clear it when at is left out.", obj("ids" to ids, "at" to str("Local time, YYYY-MM-DDTHH:MM"), required = listOf("ids"))),
        ToolSpec(
            "organize_notes", "Pin, unpin, archive, unarchive, move to trash, or restore from trash.",
            obj("ids" to ids, "action" to enumOf(listOf("pin", "unpin", "archive", "unarchive", "trash", "restore")), required = listOf("ids", "action")),
        ),
        ToolSpec(
            "plan_steps",
            "Before a request with several steps or bulk changes, or one you can only partly do with your tools, show the user your plan: each step marked doable or not. The user picks Run the doable steps or Cancel. Steps you can't do go on the app's AI wish list. Give a workaround where there is a close alternative you can do (it then counts as a doable step).",
            obj(
                "steps" to JSONObject().put("type", "array").put(
                    "items",
                    obj(
                        "step" to str("What the step does, in a few plain words"),
                        "doable" to JSONObject().put("type", "boolean").put("description", "true if your tools can do it"),
                        "why_not" to str("For a step you can't do: one plain line on what the app can't do"),
                        "workaround" to str("For a step you can't do: a close alternative you can do instead"),
                        required = listOf("step", "doable"),
                    ),
                ),
                required = listOf("steps"),
            ),
        ),
        ToolSpec(
            "merge_notes",
            "Merge notes into one new note, oldest first, keeping all text, checklist items (ticks kept, repeats once), images and other attachments, and tags. The originals go to the trash (their history stays) unless keep_originals. The user approves it first.",
            obj(
                "ids" to strs("Two or more note ids to merge"),
                "title" to str("Title of the merged note; defaults to the first note's title"),
                "keep_originals" to JSONObject().put("type", "boolean").put("description", "Keep the original notes instead of moving them to the trash"),
                required = listOf("ids"),
            ),
        ),
        ToolSpec(
            "split_note",
            "Split one note into several new notes. Read it with get_note first. Each part gets its own title and text and/or checklist items (an item that matches one in the note keeps its tick), and attachments by their position in get_note's attachments list (attachments not given to any part go to the first part). New notes keep the tags and color. The original goes to the trash (its history stays) unless keep_original. The user approves it first.",
            obj(
                "id" to str(),
                "parts" to JSONObject().put("type", "array").put("description", "Two or more new notes").put(
                    "items",
                    obj(
                        "title" to str(),
                        "body" to str("Text of this part"),
                        "items" to strs("Checklist items of this part; makes it a checklist"),
                        "attachments" to positionsSpec("0-based positions in the note's attachments list"),
                    ),
                ),
                "keep_original" to JSONObject().put("type", "boolean").put("description", "Keep the original note instead of moving it to the trash"),
                required = listOf("id", "parts"),
            ),
        ),
        ToolSpec(
            "move_items",
            "Move checklist items, a passage of text and/or attachments from one note to another, keeping ticks and files. The user approves it first.",
            obj(
                "from" to str("Id of the note to take them from"),
                "to" to str("Id of the note to put them in"),
                "items" to strs("Move the checklist items whose text contains these words"),
                "text" to str("A passage copied exactly from the source note's text; it is cut there and added at the end of the other note"),
                "attachments" to positionsSpec("0-based positions in the source note's attachments list"),
                required = listOf("from", "to"),
            ),
        ),
        ToolSpec("checklist_tools", "Tidy a checklist: untick or tick every item, delete the ticked items, move ticked items to the bottom, or sort A to Z.", obj("id" to str(), "action" to enumOf(CHECKLIST_ACTIONS), required = listOf("id", "action"))),
        ToolSpec("note_tools", "duplicate: make a copy of each note (with its images). lock: move notes into the Private Vault (needs the vault unlocked). Unlocking is only done by the user.", obj("ids" to ids, "action" to enumOf(NOTE_ACTIONS), required = listOf("ids", "action"))),
        ToolSpec(
            "tag_tools", "Tags can nest (Parent/Child/Grandchild). create: a tag path (tag), with any missing parents. rename a tag (name). move it under another tag (parent; empty for the top level), with its sub-tags. merge it into another tag (into, made if missing): its notes get that tag and its sub-tags move under it. delete it (notes keep their other tags, sub-tags move up; asks the user first). All can be undone.",
            obj("action" to enumOf(TAG_ACTIONS), "tag" to str("The tag, as Parent/Child or just its name"), "name" to str("New name for rename"), "parent" to str("For move: the new parent tag, or empty for the top level"), "into" to str("For merge: the tag to merge into"), required = listOf("action", "tag")),
        ),
        ToolSpec("trash_tools", "delete_forever: delete notes that are in the trash for good. empty_trash: delete everything in the trash for good. Both ask the user first and can't be undone. Locked notes are left alone.", obj("action" to enumOf(TRASH_ACTIONS), "ids" to ids, required = listOf("action"))),
        ToolSpec(
            "note_history", "list: a note's saved versions (newest first, numbered from 1). restore: put the note back to one of them (version number from list).",
            obj("id" to str(), "action" to enumOf(HISTORY_ACTIONS), "version" to JSONObject().put("type", "integer").put("description", "For restore: the number from list"), required = listOf("id", "action")),
        ),
        ToolSpec("template_tools", "list: the note templates. use: make a new note from a template (name). save: save a note (id) as a new template (name).", obj("action" to enumOf(TEMPLATE_ACTIONS), "name" to str("Template name"), "id" to str("For save: the note id"), required = listOf("action"))),
        ToolSpec("repeat_tools", "A repeating checklist unticks itself on a schedule. daily, weekly (day: a weekday name) or monthly (day: 1-31) sets it; off stops it; reset_now unticks everything now.", obj("id" to str(), "action" to enumOf(REPEAT_ACTIONS), "day" to str("Weekday name for weekly, or day of the month for monthly"), required = listOf("id", "action"))),
        ToolSpec(
            "replace_text", "Find and replace words across notes (titles, text and list items). Asks the user first when more than one note changes.",
            obj("find" to str(), "replace" to str("The new words; empty removes them"), "ids" to strs("Only these notes; all notes when left out"), "match_case" to JSONObject().put("type", "boolean"), required = listOf("find", "replace")),
        ),
        ToolSpec("daily_note", "Open today's daily note, making it (with yesterday's unticked items) when there is none yet.", obj()),
        ToolSpec("habit_tools", "Habits are tracked day by day. list: habits with streaks and whether today is ticked. add: a new habit (name). tick / untick: mark a habit (id) done or not for a day (YYYY-MM-DD, default today).", obj("action" to enumOf(HABIT_ACTIONS), "id" to str(), "name" to str(), "day" to str("YYYY-MM-DD, default today"), required = listOf("action"))),
        ToolSpec("when_done", "What happens when a note is done (its last item is ticked, its end date passes, or Mark done is used). archive: it moves to Archive. self_destruct: it moves to Trash 24 h later unless the user taps Keep. keep: nothing happens. Optional ends: a date after which it counts as done. mark_done: the note is done now.", obj("id" to str(), "action" to enumOf(WHEN_DONE_ACTIONS), "ends" to str("Optional end date, YYYY-MM-DD or YYYY-MM-DDTHH:MM"), required = listOf("id", "action"))),
        ToolSpec("snooze_reminder", "Snooze notes' reminders: remind again in some minutes (default 60) or at a time (until).", obj("ids" to ids, "minutes" to JSONObject().put("type", "integer").put("description", "Minutes from now, default 60"), "until" to str("Local time, YYYY-MM-DDTHH:MM"), required = listOf("ids"))),
        ToolSpec("set_cover", "Give a note a cover on its card: image (its first image), a gradient (sunrise, ocean, forest, dusk, slate, sand), or none to remove it.", obj("id" to str(), "cover" to enumOf(COVERS), required = listOf("id", "cover"))),
        ToolSpec("saved_searches", "Saved searches appear first in the filter bar. list: every saved search. save: a new one (name, plus words in query and/or a tag and/or a color). delete: remove one by name. To run one, use search_notes with its query.", obj("action" to enumOf(SEARCH_ACTIONS), "name" to str(), "query" to str(), "tag" to str(), "color" to enumOf(colorKeys), required = listOf("action"))),
        ToolSpec("app_settings", "list: the app settings you can change and their values. change: set one (setting, value). theme: system, light or dark. layout: grid or list. move_checked_to_bottom, hide_previews (cards show titles only), spell_check, auto_capitalize, weekly_backup (to Google Drive): on or off. auto_archive_months: 0 (off), 3, 6 or 12. Security settings (vault, PIN, app lock, AI key) are only changed by the user.", obj("action" to enumOf(SETTINGS_ACTIONS), "setting" to enumOf(SETTINGS.keys.toList()), "value" to str(), required = listOf("action"))),
        ToolSpec("sync_now", "Sync notes with Google Drive now.", obj()),
        ToolSpec("place_reminder", "A location reminder on a note. set: a place label (place) and/or a street address, and optional lat/lng and radius_m (default 150). With coordinates the phone alerts on arrival. remove: take the place off the note.", obj("id" to str(), "action" to enumOf(PLACE_ACTIONS), "place" to str(), "address" to str(), "lat" to JSONObject().put("type", "number"), "lng" to JSONObject().put("type", "number"), "radius_m" to JSONObject().put("type", "integer"), required = listOf("id", "action"))),
        ToolSpec("shared_lists", "Live shared checklists. list: lists shared on this device and with whom. sync: sync one (id) or all now. stop: stop sharing a list on every device (asks the user first; the note stays). Starting to share with someone is done by the user from the note, because Google emails them.", obj("action" to enumOf(SHARED_ACTIONS), "id" to str(), required = listOf("action"))),
        ToolSpec("summarize_notes", "Write one new note that summarises or combines several notes in your own words (read them with get_note first). Tags and images of the originals come along. Then the app asks the user whether to keep the originals or move them to the trash; pass originals keep or trash only when the user already said which.", obj("ids" to ids, "title" to str(), "text" to str("The summary you wrote (Markdown is fine)"), "items" to strs("Optional checklist items, for a summary that is a list"), "originals" to enumOf(listOf("ask", "keep", "trash"), "Default ask"), required = listOf("ids", "title", "text"))),
        ToolSpec("pin_in_tag", "Pin a note at the top of one tag's list (pinned true), or unpin it there (false). The note must have the tag.", obj("id" to str(), "tag" to str("The tag, as Parent/Child or just its name"), "pinned" to JSONObject().put("type", "boolean"), required = listOf("id", "tag", "pinned"))),
        ToolSpec("journal_entry", "Open today's journal entry, making it with today's question when there is none yet.", obj()),
        ToolSpec("random_note", "Open a random note from the main list, to rediscover something.", obj()),
        ToolSpec("open_screen", "Show one of the app's screens, when the user asks to go to it. Includes meeting_notes (Calendar meeting notes) and import (Google Keep Takeout & backups).", obj("screen" to enumOf(SCREENS), required = listOf("screen"))),
        ToolSpec("filter_by_color", "Open the Notes screen filtered to one note colour (or \"all\" to clear the colour filter).", obj("color" to enumOf(listOf("all") + colorKeys, "Note colour key, or \"all\" to show every colour"), required = listOf("color"))),
        ToolSpec("open_capture", "Open a capture screen so the user can take a photo, record a video, scan a document, read text from a photo (ocr), record a voice note, draw a sketch, or save what is on their clipboard.", obj("action" to enumOf(CAPTURE_ACTIONS), required = listOf("action"))),
        ToolSpec("export_notes", "Export or import notes. import_keep: open Google Keep Takeout import. json_backup: save a JSON backup of all notes (locked notes stay encrypted; asks the user first). markdown_zip: save plain Markdown files and attachments as a .zip (locked notes are left out; asks the user first).", obj("action" to enumOf(EXPORT_ACTIONS), required = listOf("action"))),
        ToolSpec("lock_screen", "Notes pinned to the Android lock screen (phone only). list: notes currently pinned to the lock screen. pin: show a note on the lock screen (asks the user first; private and locked notes are never allowed). unpin: take a note off the lock screen.", obj("action" to enumOf(LOCK_SCREEN_ACTIONS), "id" to str("The note id (for pin and unpin)"), required = listOf("action"))),
        ToolSpec("text_cleanup", "Tidy or calculate text inside a note. sort_lines: sort lines A-Z. deduplicate_lines: remove duplicate lines. clean_blank_lines: trim trailing spaces and extra blank lines. to_bullets / to_numbered / to_tasks: convert lines to a bullet list, numbered list or Markdown tasks. calculate: evaluate math, percentages and unit conversions in the note.", obj("id" to str("The note id"), "action" to enumOf(CLEANUP_ACTIONS), required = listOf("id", "action"))),
        ToolSpec("show_notes", "Show notes to the user as tappable cards under your reply. Use it whenever the user asks to find, list or see notes.", obj("ids" to ids, required = listOf("ids"))),
        ToolSpec("open_note", "Open a note on screen for the user, when they ask to open or go to it.", obj("id" to str(), required = listOf("id"))),
    )

    // ---------------- Helpers ----------------
    /** Local time as YYYY-MM-DDTHH:MM. */
    fun localIso(ms: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        return String.format(Locale.US, "%04d-%02d-%02dT%02d:%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }

    private val LOCAL = Regex("^(\\d{4})-(\\d{2})-(\\d{2})(?:[T ](\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?$")

    /** Reads YYYY-MM-DD[THH:MM[:SS]] as local time (a date alone means 09:00); an explicit offset is honoured. */
    fun parseLocalTime(text: String): Long? {
        val s = text.trim()
        LOCAL.find(s)?.let { m ->
            val g = m.groupValues
            val c = Calendar.getInstance().apply {
                isLenient = false
                clear()
                set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].ifEmpty { "9" }.toInt(), g[5].ifEmpty { "0" }.toInt(), g[6].ifEmpty { "0" }.toInt())
            }
            return runCatching { c.timeInMillis }.getOrNull()
        }
        return runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrNull()
    }

    fun title(d: NoteWithDetails): String =
        d.note.title.trim().ifEmpty { d.note.body.trim().lineSequence().firstOrNull().orEmpty().take(60) }
            .ifEmpty { d.sortedChecklist.firstOrNull()?.text?.take(60).orEmpty() }.ifEmpty { "Untitled" }

    private fun JSONObject.strings(key: String): List<String> {
        val v = opt(key)
        return when (v) {
            is JSONArray -> (0 until v.length()).map { v.opt(it)?.toString().orEmpty().trim() }.filter { it.isNotEmpty() }
            is String -> listOfNotNull(v.trim().ifEmpty { null })
            else -> emptyList()
        }
    }
    private fun JSONObject.text(key: String): String? = if (has(key) && !isNull(key)) opt(key)?.toString() else null

    fun tagPath(tagId: String, tags: List<TagEntity>): String {
        val byId = tags.associateBy { it.id }
        val parts = mutableListOf<String>()
        var cur = byId[tagId]
        val seen = mutableSetOf<String>()
        while (cur != null && seen.add(cur.id)) {
            parts.add(0, cur.name)
            cur = cur.parentId?.let { byId[it] }
        }
        return parts.joinToString("/")
    }

    private fun snippet(d: NoteWithDetails, words: List<String>): String {
        val text = Insights.fullText(INote.from(d)).replace(Regex("\\s+"), " ").trim()
        if (words.isEmpty()) return text.take(160)
        val lower = text.lowercase()
        val at = words.mapNotNull { w -> lower.indexOf(w).takeIf { it >= 0 } }.minOrNull() ?: -1
        val start = maxOf(0, at - 50)
        return (if (start > 0) "…" else "") + text.drop(start).take(160)
    }

    private fun summary(d: NoteWithDetails, tags: List<TagEntity>, words: List<String> = emptyList()): JSONObject = JSONObject()
        .put("id", d.note.id)
        .put("title", title(d))
        .put("snippet", snippet(d, words))
        .put("type", if (d.note.noteType == NoteType.CHECKLIST) "checklist" else "text")
        .put("tags", JSONArray(d.tags.map { tagPath(it.id, tags) }))
        .put("pinned", d.note.isPinned)
        .put("archived", d.note.isArchived)
        .put("trashed", d.note.isTrashed)
        .put("reminder", d.note.reminderTimeMillis?.let { localIso(it) } ?: JSONObject.NULL)
        .put("updated", localIso(d.note.updatedAt).take(10))

    private fun detail(d: NoteWithDetails, tags: List<TagEntity>): JSONObject {
        val o = summary(d, tags)
        o.remove("snippet")
        val body = d.note.body
        o.put("body", if (body.length > 8000) body.take(8000) + "\n…(cut)" else body)
        if (d.note.noteType == NoteType.CHECKLIST) {
            o.put("items", JSONArray(d.sortedChecklist.map { JSONObject().put("text", it.text).put("done", it.isChecked) }))
        }
        o.put("color", NoteColorTint.fromKey(d.note.colorKey).key)
        o.put("created", localIso(d.note.createdAt).take(10))
        if (d.attachments.isNotEmpty()) {
            o.put("attachments", JSONArray(d.attachments.map { a ->
                JSONObject().put("type", a.type.lowercase()).apply {
                    listOf(a.caption, a.transcript).filter { it.isNotBlank() }.joinToString(" — ").takeIf { it.isNotEmpty() }?.let { put("text", it) }
                }
            }))
        }
        d.note.locationName?.let { o.put("location", it) }
        return o
    }

    /** Searches the readable notes; private notes are only counted. */
    suspend fun searchNotes(port: AiNotesPort, a: JSONObject, now: Long = System.currentTimeMillis()): JSONObject {
        val where = a.text("where") ?: "notes"
        val limit = (a.optInt("limit", 10).takeIf { it > 0 } ?: 10).coerceIn(1, 50)
        val all = port.notes()
        val tags = port.tags()
        val scoped = all.filter { d ->
            val n = d.note
            when (where) {
                "trash" -> n.isTrashed
                "archive" -> n.isArchived && !n.isTrashed
                "all" -> !n.isTrashed
                else -> !n.isArchived && !n.isTrashed
            }
        }
        val locked = scoped.count { hidden(port, it) }
        var list = scoped.filter { !hidden(port, it) }
        a.text("tag")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { wanted ->
            val leaf = wanted.split('/', '›').last().trim()
            val roots = tags.filter { it.name.lowercase() == leaf || tagPath(it.id, tags).lowercase() == wanted }
            val ids = mutableSetOf<String>()
            fun add(id: String) { if (ids.add(id)) tags.filter { it.parentId == id }.forEach { add(it.id) } }
            roots.forEach { add(it.id) }
            list = list.filter { d -> d.tags.any { it.id in ids } }
        }
        if (a.has("untagged") && !a.isNull("untagged")) {
            val want = a.optBoolean("untagged")
            list = list.filter { it.tags.isEmpty() == want }
        }
        if (a.has("has_reminder") && !a.isNull("has_reminder")) {
            val want = a.optBoolean("has_reminder")
            list = list.filter { (it.note.reminderTimeMillis != null) == want }
        }
        when (a.text("type")) {
            "checklist" -> list = list.filter { it.note.noteType == NoteType.CHECKLIST }
            "text" -> list = list.filter { it.note.noteType != NoteType.CHECKLIST }
        }
        a.text("color")?.trim()?.takeIf { it.isNotEmpty() }?.let { rawColor ->
            val key = resolveColorKey(rawColor) ?: return err("Unknown colour “$rawColor”. Choose from ${colorKeys.joinToString(", ")}.")
            list = list.filter { NoteColorTint.fromKey(it.note.colorKey).key == key }
        }
        if (a.has("has_phone") && !a.isNull("has_phone")) {
            val want = a.optBoolean("has_phone")
            list = list.filter { phoneNumbers(Insights.fullText(INote.from(it))).isNotEmpty() == want }
        }
        if (a.has("journal") && !a.isNull("journal")) {
            val want = a.optBoolean("journal")
            list = list.filter { Insights.isJournal(it.note.sourceFingerprint) == want }
        }
        a.optInt("days", 0).takeIf { it > 0 }?.let { days ->
            val from = now - days * 86_400_000L
            list = list.filter { maxOf(it.note.createdAt, it.note.updatedAt) >= from }
        }
        val query = a.text("query")?.trim().orEmpty()
        // "doctor OR dr OR clinic" (or "doctor | dr") finds notes with any of them, in one search.
        val alternatives = query.split(Regex("\\s+OR\\s+|\\s*\\|\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
        val words = alternatives.flatMap { Insights.tokenize(it) }.distinct()
        val scored: List<Pair<NoteWithDetails, Double>> = if (query.isEmpty()) {
            list.map { it to 0.0 }.sortedWith(compareByDescending<Pair<NoteWithDetails, Double>> { it.first.note.isPinned }.thenByDescending { it.first.note.updatedAt })
        } else {
            list.map { d ->
                val body = Insights.fullText(INote.from(d)).lowercase()
                val titleWords = Insights.tokenize(d.note.title).toSet()
                val bodyWords = Insights.tokenize(body).toSet()
                val tagWords = d.tags.flatMap { Insights.tokenize(tagPath(it.id, tags)) }.toSet()
                var score = 0.0
                for (alt in alternatives) if (alt.length >= 4 && body.contains(alt.lowercase())) score += 4
                for (w in words) {
                    if (w in titleWords) score += 3
                    if (w in tagWords) score += 2
                    if (w in bodyWords) score += 1 else if (w.length >= 4 && body.contains(w)) score += 0.5
                }
                d to score
            }.filter { it.second > 0 }
                .sortedWith(compareByDescending<Pair<NoteWithDetails, Double>> { it.second }.thenByDescending { it.first.note.updatedAt })
        }
        val snippetWords = words.ifEmpty { if (query.isEmpty()) emptyList() else listOf(query.lowercase()) }
        return JSONObject()
            .put("count", scored.size)
            .put("notes", JSONArray(scored.take(limit).map { (d, _) ->
                (if (a.optBoolean("full_text")) summary(d, tags).apply {
                    remove("snippet")
                    val t = Insights.fullText(INote.from(d))
                    put("text", if (t.length > 2000) t.take(2000) + "…(cut)" else t)
                } else summary(d, tags, snippetWords)).apply {
                    if (a.optBoolean("has_phone")) put("phones", JSONArray(phoneNumbers(Insights.fullText(INote.from(d))).take(10)))
                }
            }))
            .apply { if (locked > 0) put("locked_notes_not_searched", locked) }
            .apply {
                if (scored.isEmpty() && query.isNotEmpty()) put("hint", "Nothing matched these words. Search once more with related words joined by OR, or with filters only (for example has_phone: true) and full_text: true to look through the notes yourself.")
            }
    }

    private val PHONE = Regex("(?<![\\w])\\+?\\(?\\d[\\d\\s().-]{5,}\\d(?![\\w])")
    private val DATE_LIKE = Regex("^\\d{4}-\\d{2}-\\d{2}$|^\\d{1,2}[./-]\\d{1,2}[./-]\\d{2,4}$")

    /** Phone numbers in a text: 7 to 15 digits, with spaces, dots, dashes, brackets or a leading +. Same as phoneNumbers on the web. */
    fun phoneNumbers(text: String): List<String> {
        val out = mutableListOf<String>()
        for (m in PHONE.findAll(text)) {
            val raw = m.value.trim()
            val digits = raw.count { it.isDigit() }
            if (digits !in 7..15) continue
            // Dates and times like 2026-12-20 or 10.30.2025 aren't phone numbers.
            if (DATE_LIKE.matches(raw)) continue
            if (raw !in out) out += raw
        }
        return out
    }

    private suspend fun readable(port: AiNotesPort, id: String?): Any {
        val d = port.notes().firstOrNull { it.note.id == id } ?: return "No note has that id. Search for it first."
        if (hidden(port, d)) return "That note is locked and private; it can't be read or changed here."
        return d
    }

    /** A private note the AI can't use now. */
    fun hidden(port: AiNotesPort, d: NoteWithDetails): Boolean = d.note.isPrivate && !port.canUsePrivate(d)

    private fun err(message: String) = JSONObject().put("error", message)
    private fun quote(d: NoteWithDetails) = "“${title(d)}”"
    private fun TurnEffects.source(id: String) { if (id !in sources) sources += id }

    /** Keeps a note's state so Undo can put it back (and a "Before AI" version of its content). */
    suspend fun rememberBefore(fx: TurnEffects, d: NoteWithDetails, port: AiNotesPort) = remember(fx, d, port, content = true)

    private suspend fun remember(fx: TurnEffects, d: NoteWithDetails, port: AiNotesPort, content: Boolean = false) {
        if (fx.before.any { it.note.id == d.note.id } || d.note.id in fx.created) return
        fx.before += d
        if (content) port.snapshot(d.note.id, "Before AI")
    }

    private suspend fun tagIds(port: AiNotesPort, names: List<String>): List<String> =
        names.mapNotNull { port.ensureTag(it)?.id }.distinct()

    private fun whenText(ms: Long): String =
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(ms))

    private val DECLINED get() = JSONObject().put("declined", true).put("message", "The user said no, so nothing changed. Don't try again or another way unless they ask.")
    private suspend fun ask(confirm: AiConfirm?, fx: TurnEffects, approval: AiApproval): Boolean =
        if (confirm == null || fx.planApproved) true else confirm(approval)
    private fun plural(n: Int, word: String) = "$n $word" + if (n == 1) "" else "s"
    private fun short(t: String, max: Int = 80): String { val s = t.replace(Regex("\\s+"), " ").trim(); return if (s.length > max) s.take(max - 1) + "…" else s }
    private fun normal(t: String) = t.lowercase().replace(Regex("\\s+"), " ").trim()

    /** Checklist items for [texts]; one that matches an item of [source] keeps its tick and indent. */
    private fun itemsFrom(texts: List<String>, source: List<ChecklistItemEntity>): List<ChecklistSnapshotItem> {
        val unused = source.toMutableList()
        return texts.map { text ->
            val at = unused.indexOfFirst { normal(it.text) == normal(text) }
            val match = if (at >= 0) unused.removeAt(at) else null
            ChecklistSnapshotItem(text, match?.isChecked ?: false, match?.indentLevel ?: 0)
        }
    }

    /** Valid, distinct 0-based attachment positions. */
    private fun positions(v: Any?, count: Int, taken: MutableSet<Int> = mutableSetOf()): MutableList<Int> {
        val out = mutableListOf<Int>()
        val arr = v as? JSONArray ?: return out
        for (k in 0 until arr.length()) {
            val i = (arr.opt(k) as? Number)?.toDouble() ?: arr.opt(k)?.toString()?.toDoubleOrNull() ?: continue
            if (i % 1.0 != 0.0) continue
            val n = i.toInt()
            if (n in 0 until count && taken.add(n)) out += n
        }
        return out
    }

    private fun objects(v: Any?): List<JSONObject> = (v as? JSONArray)?.let { arr -> (0 until arr.length()).mapNotNull { arr.opt(it) as? JSONObject } } ?: emptyList()

    private suspend fun trashOriginal(fx: TurnEffects, d: NoteWithDetails, port: AiNotesPort) {
        remember(fx, d, port, content = true)
        port.setFlags(d.note.id, trashed = true, pinned = false)
    }

    private suspend fun fresh(port: AiNotesPort, id: String): NoteWithDetails? = port.notes().firstOrNull { it.note.id == id }

    private suspend fun planSteps(a: JSONObject, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        data class Step(val step: String, val doable: Boolean, val why: String, val workaround: String)
        val steps = objects(a.opt("steps")).map { p ->
            Step(p.text("step")?.trim().orEmpty(), p.optBoolean("doable", false), p.text("why_not")?.trim().orEmpty(), p.text("workaround")?.trim().orEmpty())
        }.filter { it.step.isNotEmpty() }
        if (steps.isEmpty()) return err("Give the steps.")
        val cant = steps.filter { !it.doable }
        cant.forEach { if (it.step !in fx.wishes) fx.wishes += it.step }
        val runnable = steps.filter { it.doable || it.workaround.isNotEmpty() }
        val lines = steps.map { p ->
            if (p.doable) "✓ ${p.step}"
            else "✗ ${p.step}" + (if (p.why.isNotEmpty()) " (${p.why})" else "") + (if (p.workaround.isNotEmpty()) ". Instead: ${p.workaround}" else "")
        }
        if (runnable.isEmpty()) {
            return JSONObject().put("approved", false)
                .put("message", "None of these steps can be done. Tell the user in one plain line what the app can't do yet; it is on their AI wish list.")
                .put("wish_list", JSONArray(cant.map { it.step }))
        }
        val title = if (cant.isNotEmpty()) "I can do ${runnable.size} of ${steps.size} steps" else "Plan: ${plural(steps.size, "step")}"
        val approval = AiApproval(title, lines, plan = true, pickable = steps.map { it in runnable })
        val ok = confirm?.invoke(approval) ?: true
        if (!ok) return DECLINED
        // The card lets the user untick steps; only the ticked ones run.
        val ticked = runnable.filter { approval.picked.getOrNull(steps.indexOf(it)) != false }
        val unticked = runnable - ticked.toSet()
        if (ticked.isEmpty()) return DECLINED
        fx.planApproved = true
        return JSONObject().put("approved", true)
            .put("do_now", JSONArray(ticked.map { if (it.doable) it.step else it.workaround }))
            .apply {
                if (unticked.isNotEmpty()) put("user_unticked", JSONArray(unticked.map { it.step })).put("note", "The user unticked these; don't do them.")
                if (cant.isNotEmpty()) {
                    put("skip", JSONArray(cant.filter { it.workaround.isEmpty() }.map { it.step }))
                    put("message", "Do only do_now. In your reply say in one plain line which steps were skipped and that they are on the AI wish list.")
                }
            }
    }

    private suspend fun mergeNotes(a: JSONObject, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        val ids = a.strings("ids").distinct()
        if (ids.size < 2) return err("Give two or more note ids.")
        val notes = mutableListOf<NoteWithDetails>()
        for (id in ids) {
            val d = readable(port, id) as? NoteWithDetails ?: return err("$id: ${readable(port, id)}")
            if (d.note.isTrashed) return err("${quote(d)} is in the trash. Restore it first.")
            notes += d
        }
        if (notes.any { it.note.isSensitive }) return err("Notes with their own password can't be merged. Move items between them instead.")
        notes.sortBy { it.note.createdAt }
        val t = a.text("title")?.trim().orEmpty().ifEmpty { notes.firstOrNull { it.note.title.isNotBlank() }?.note?.title?.trim().orEmpty() }
        val keep = a.optBoolean("keep_originals", false)
        val ok = ask(confirm, fx, AiApproval("Merge ${notes.size} notes into “${t.ifEmpty { "Untitled" }}”?", notes.map { quote(it) } + (if (keep) "The originals are kept." else "The originals go to the trash.")))
        if (!ok) return DECLINED
        val c = MergeSuggestions.combine(notes, t)
        val id = port.createWith(t, c.body, c.noteType, c.checklist.map { (text, checked, indent) -> ChecklistSnapshotItem(text, checked, indent) }, c.tagIds.toList(), notes.first().note.colorKey, "Merged ${notes.size} notes by AI", locked = notes.any { it.note.isLocked })
        port.copyAttachments(notes.flatMap { it.attachments }.sortedBy { it.createdAt }, id)
        fx.created += id
        fx.source(id)
        if (!keep) notes.forEach { trashOriginal(fx, it, port) }
        val merged = fresh(port, id)
        fx.actions += "Merged ${notes.size} notes into “${merged?.let { title(it) } ?: t}”" + if (keep) "" else "; the originals are in the trash"
        return JSONObject().put("merged", merged?.let { detail(it, port.tags()) } ?: JSONObject().put("id", id)).put("originals", if (keep) "kept" else "moved to trash")
    }

    private suspend fun summarizeNotes(a: JSONObject, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        val ids = a.strings("ids").distinct()
        if (ids.isEmpty()) return err("Give the note ids to summarise.")
        val notes = mutableListOf<NoteWithDetails>()
        for (id in ids) notes += readable(port, id) as? NoteWithDetails ?: return err("$id: ${readable(port, id)}")
        if (notes.any { it.note.isSensitive }) return err("Notes with their own password can't be summarised into a new note.")
        notes.sortBy { it.note.createdAt }
        val t = a.text("title")?.trim().orEmpty().ifEmpty { "Summary" }
        val items = a.strings("items").map { it.trim() }.filter { it.isNotEmpty() }
        val text = a.text("text").orEmpty()
        if (text.isBlank() && items.isEmpty()) return err("Write the summary in text (or items).")
        val tagIds = notes.flatMap { d -> d.tags.map { it.id } }.distinct()
        val id = port.createWith(t, text, if (items.isEmpty()) NoteType.TEXT else NoteType.CHECKLIST, items.map { ChecklistSnapshotItem(it, false, 0) }, tagIds, "DEFAULT", "Summary of ${plural(notes.size, "note")} by AI", locked = notes.any { it.note.isLocked })
        port.copyAttachments(notes.flatMap { it.attachments }.sortedBy { it.createdAt }, id)
        fx.created += id
        fx.source(id)
        fx.actions += "Wrote “${fresh(port, id)?.let { title(it) } ?: t}” from ${plural(notes.size, "note")}"
        val want = a.text("originals") ?: "ask"
        val live = notes.filter { !it.note.isTrashed }
        var trash = want == "trash"
        if (want == "ask" && live.isNotEmpty() && confirm != null) {
            trash = confirm(AiApproval(
                "Keep the ${if (live.size == 1) "original note" else "${live.size} original notes"}?", live.map { quote(it) },
                question = true, yes = "Move them to Trash", no = "Keep them",
            ))
        }
        if (trash) live.forEach { trashOriginal(fx, it, port) }
        if (trash && live.isNotEmpty()) fx.actions += "Moved ${plural(live.size, "original")} to the trash"
        return JSONObject().put("created", fresh(port, id)?.let { detail(it, port.tags()) } ?: JSONObject().put("id", id)).put("originals", if (trash) "moved to trash" else "kept")
    }

    private suspend fun splitNote(a: JSONObject, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
        if (d.note.isTrashed) return err("That note is in the trash. Restore it first.")
        if (d.note.isSensitive) return err("A note with its own password can't be split. Move items out of it instead.")
        val keep = a.optBoolean("keep_original", false)
        val raw = objects(a.opt("parts"))
        if (raw.size < (if (keep) 1 else 2)) return err("Give two or more parts.")
        data class Part(val title: String, val body: String, val items: List<String>, val atts: MutableList<Int>)
        val taken = mutableSetOf<Int>()
        val atts = d.attachments
        val parts = raw.map { p -> Part(p.text("title")?.trim().orEmpty(), p.text("body").orEmpty(), p.strings("items"), positions(p.opt("attachments"), atts.size, taken)) }
        if (parts.any { it.title.isEmpty() && it.body.isBlank() && it.items.isEmpty() && it.atts.isEmpty() }) return err("Every part needs a title, body, items or attachments.")
        atts.indices.filter { it !in taken }.forEach { parts[0].atts += it }
        val lines = parts.map { p ->
            "“${p.title.ifEmpty { short(p.body.ifBlank { p.items.firstOrNull() ?: "Untitled" }, 60) }}”" +
                (if (p.items.isNotEmpty()) " · ${plural(p.items.size, "item")}" else "") +
                (if (p.atts.isNotEmpty()) " · ${plural(p.atts.size, "attachment")}" else "")
        } + (if (keep) "The original is kept." else "The original goes to the trash.")
        if (!ask(confirm, fx, AiApproval("Split ${quote(d)} into ${plural(parts.size, "note")}?", lines))) return DECLINED
        val source = d.sortedChecklist
        val made = mutableListOf<String>()
        for (p in parts) {
            val id = port.createWith(p.title, p.body, if (p.items.isNotEmpty()) NoteType.CHECKLIST else NoteType.TEXT, itemsFrom(p.items, source), d.tags.map { it.id }, d.note.colorKey, "Split from “${title(d)}” by AI", locked = d.note.isLocked)
            port.copyAttachments(p.atts.sorted().map { atts[it] }, id)
            fx.created += id
            fx.source(id)
            made += id
        }
        if (!keep) trashOriginal(fx, d, port)
        val after = made.mapNotNull { fresh(port, it) }
        fx.actions += "Split ${quote(d)} into ${after.joinToString(", ") { quote(it) }}" + if (keep) "" else "; the original is in the trash"
        val tags = port.tags()
        return JSONObject().put("created", JSONArray(after.map { summary(it, tags) })).put("original", if (keep) "kept" else "moved to trash")
    }

    private suspend fun moveItems(a: JSONObject, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        val from = readable(port, a.text("from")) as? NoteWithDetails ?: return err("from: ${readable(port, a.text("from"))}")
        val to = readable(port, a.text("to")) as? NoteWithDetails ?: return err("to: ${readable(port, a.text("to"))}")
        if (from.note.id == to.note.id) return err("from and to are the same note.")
        if (from.note.isTrashed || to.note.isTrashed) return err("One of those notes is in the trash. Restore it first.")
        val words = a.strings("items").map { it.lowercase() }
        val fromItems = from.sortedChecklist
        val moving = fromItems.filter { c -> words.any { c.text.lowercase().contains(it) } }
        if (words.isNotEmpty() && moving.isEmpty()) return err("No checklist item in that note contains those words.")
        val text = a.text("text")?.trim().orEmpty()
        if (text.isNotEmpty() && !from.note.body.contains(text)) return err("That text isn't in the note word for word. Copy it exactly from get_note.")
        val atts = positions(a.opt("attachments"), from.attachments.size)
        if (moving.isEmpty() && text.isEmpty() && atts.isEmpty()) return err("Give items, text or attachments to move.")
        val what = listOfNotNull(
            plural(moving.size, "item").takeIf { moving.isNotEmpty() },
            "the text “${short(text, 60)}”".takeIf { text.isNotEmpty() },
            plural(atts.size, "attachment").takeIf { atts.isNotEmpty() },
        ).joinToString(", ")
        val lines = moving.take(8).map { "${if (it.isChecked) "☑" else "☐"} ${it.text}" } + (if (moving.size > 8) listOf("…and ${moving.size - 8} more") else emptyList())
        if (!ask(confirm, fx, AiApproval("Move $what from ${quote(from)} to ${quote(to)}?", lines))) return DECLINED
        remember(fx, from, port, content = true)
        remember(fx, to, port, content = true)
        val movedIds = moving.map { it.id }.toSet()
        val fromBody = if (text.isNotEmpty()) from.note.body.replaceFirst(text, "").replace(Regex("\n{3,}"), "\n\n").trim() else from.note.body
        val left = fromItems.filter { it.id !in movedIds }.mapIndexed { i, c -> c.copy(sortOrder = i) }
        port.saveContent(from, from.note.title, fromBody, from.note.noteType, left, from.note.colorKey, "Moved out by AI")
        val toItems = to.sortedChecklist.toMutableList()
        var body = to.note.body
        fun addText(t: String) { body = if (body.isNotBlank()) body.trimEnd() + "\n\n" + t else t }
        if (moving.isNotEmpty() && to.note.noteType == NoteType.CHECKLIST) {
            moving.forEach { c -> toItems += ChecklistItemEntity(noteId = to.note.id, text = c.text, isChecked = c.isChecked, indentLevel = c.indentLevel, sortOrder = toItems.size) }
        } else if (moving.isNotEmpty()) {
            addText(moving.joinToString("\n") { c -> "  ".repeat(c.indentLevel) + "- [" + (if (c.isChecked) "x" else " ") + "] " + c.text })
        }
        if (text.isNotEmpty()) addText(text)
        port.saveContent(to, to.note.title, body, to.note.noteType, toItems.mapIndexed { i, c -> c.copy(sortOrder = i) }, to.note.colorKey, "Moved in by AI")
        port.moveAttachments(atts.map { from.attachments[it] }, to.note.id)
        fx.source(to.note.id)
        fx.source(from.note.id)
        fx.actions += "Moved $what from ${quote(from)} to ${quote(to)}"
        val tags = port.tags()
        return JSONObject()
            .put("moved", JSONObject().put("items", moving.size).put("text", text.isNotEmpty()).put("attachments", atts.size))
            .put("from", fresh(port, from.note.id)?.let { detail(it, tags) } ?: JSONObject.NULL)
            .put("to", fresh(port, to.note.id)?.let { detail(it, tags) } ?: JSONObject.NULL)
    }

    private suspend fun checklistTools(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
        if (d.note.noteType != NoteType.CHECKLIST) return err("That note isn't a checklist.")
        var items = d.sortedChecklist
        val done = items.count { it.isChecked }
        val what = when (a.text("action")) {
            "uncheck_all" -> { items = items.map { it.copy(isChecked = false) }; "Unticked ${plural(done, "item")}" }
            "check_all" -> { items = items.map { it.copy(isChecked = true) }; "Ticked ${plural(items.size - done, "item")}" }
            "delete_checked" -> { items = items.filter { !it.isChecked }; "Deleted ${plural(done, "ticked item")}" }
            "checked_to_bottom" -> { items = items.filter { !it.isChecked } + items.filter { it.isChecked }; "Moved ticked items to the bottom" }
            "sort_az" -> { items = items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.text }); "Sorted A to Z" }
            else -> return err("Unknown action")
        }
        remember(fx, d, port, content = true)
        port.saveContent(d, d.note.title, d.note.body, d.note.noteType, items.mapIndexed { i, c -> c.copy(sortOrder = i) }, d.note.colorKey, "Tidied by AI")
        fx.source(d.note.id)
        fx.actions += "$what in ${quote(d)}"
        return JSONObject().put("updated", fresh(port, d.note.id)?.let { detail(it, port.tags()) } ?: JSONObject.NULL)
    }

    private suspend fun noteTools(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val action = a.text("action").orEmpty()
        if (action !in NOTE_ACTIONS) return err("Unknown action")
        val done = mutableListOf<String>()
        for (id in a.strings("ids")) {
            val d = readable(port, id) as? NoteWithDetails ?: continue
            if (action == "duplicate") {
                if (d.note.isSensitive) continue
                val copy = port.createWith(
                    if (d.note.title.isNotBlank()) "${d.note.title} (Copy)" else "Copy", d.note.body, d.note.noteType,
                    d.sortedChecklist.map { ChecklistSnapshotItem(it.text, it.isChecked, it.indentLevel) }, d.tags.map { it.id }, d.note.colorKey,
                    "Copied from “${title(d)}” by AI", locked = d.note.isLocked,
                )
                port.copyAttachments(d.attachments, copy)
                fx.created += copy
                fx.source(copy)
                done += copy
            } else {
                if (d.note.isLocked) continue
                remember(fx, d, port, content = true)
                if (port.lock(d.note.id)) done += d.note.id
            }
        }
        if (done.isEmpty()) return err(if (action == "lock") "None of those notes could be locked. The vault may need unlocking first." else "None of those notes could be copied.")
        val first = fresh(port, done.first())
        fx.actions += if (action == "duplicate") (if (done.size == 1) "Made a copy: “${first?.let { title(it) } ?: "Copy"}”" else "Made ${done.size} copies")
            else "Locked ${if (done.size == 1) first?.let { quote(it) } ?: "1 note" else "${done.size} notes"} in the vault"
        return if (action == "duplicate") JSONObject().put("created", JSONArray(done.mapNotNull { fresh(port, it) }.map { summary(it, port.tags()) }))
            else JSONObject().put("locked", done.size)
    }

    /** Runs [make] and records the tags it created, so Undo can remove them again. */
    private suspend fun <T> trackTags(fx: TurnEffects, port: AiNotesPort, make: suspend () -> T): T {
        val before = port.tags().map { it.id }.toSet()
        val out = make()
        fx.tagsCreated += port.tags().map { it.id }.filter { it !in before }
        return out
    }

    /** Deletes a tag, remembering its notes and its path so Undo can bring it back; returns how many locked notes lost it. */
    private suspend fun deleteTagUndoably(fx: TurnEffects, port: AiNotesPort, tag: TagEntity): Int {
        var locked = 0
        port.notes().filter { d -> d.tags.any { it.id == tag.id } }.forEach { d -> if (hidden(port, d)) locked++ else remember(fx, d, port) }
        port.tags().filter { it.parentId == tag.id }.forEach { c -> if (fx.tagsBefore.none { it.id == c.id }) fx.tagsBefore += c }
        fx.tagsDeleted += tag to tagPath(tag.id, port.tags())
        port.deleteTag(tag.id)
        return locked
    }

    private suspend fun tagTools(a: JSONObject, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        val wanted = a.text("tag")?.trim().orEmpty()
        if (a.text("action") == "create") {
            if (wanted.isEmpty()) return err("Give the tag path, e.g. Work/Projects.")
            val made = trackTags(fx, port) { port.ensureTag(wanted) } ?: return err("That tag couldn't be made.")
            val p = tagPath(made.id, port.tags())
            fx.actions += "Made the tag $p"
            return JSONObject().put("created", p)
        }
        val tags = port.tags()
        val tag = findTag(tags, wanted) ?: return err("No tag called $wanted. Use list_tags.")
        val path = tagPath(tag.id, tags)
        fun rememberTag() { if (fx.tagsBefore.none { it.id == tag.id }) fx.tagsBefore += tag }
        return when (a.text("action")) {
            "rename" -> {
                val name = a.text("name")?.trim().orEmpty().ifEmpty { return err("Give the new name.") }
                rememberTag()
                port.updateTag(tag.id, name, tag.parentId)
                fx.actions += "Renamed the tag $path to $name"
                JSONObject().put("renamed", name)
            }
            "move" -> {
                val parentName = a.text("parent")?.trim().orEmpty()
                var parentId: String? = null
                if (parentName.isNotEmpty()) {
                    val p = trackTags(fx, port) { port.ensureTag(parentName) } ?: return err("That parent tag couldn't be made.")
                    val all = port.tags()
                    var cur: TagEntity? = p
                    while (cur != null) { if (cur.id == tag.id) return err("A tag can't go inside itself or its own sub-tag."); cur = all.firstOrNull { it.id == cur!!.parentId } }
                    parentId = p.id
                }
                rememberTag()
                port.updateTag(tag.id, tag.name, parentId)
                fx.actions += if (parentName.isNotEmpty()) "Moved the tag $path under $parentName" else "Moved the tag $path to the top level"
                JSONObject().put("moved", tagPath(tag.id, port.tags()))
            }
            "merge" -> {
                val intoName = a.text("into")?.trim().orEmpty().ifEmpty { return err("Give the tag to merge into.") }
                val target = findTag(tags, intoName) ?: trackTags(fx, port) { port.ensureTag(intoName) } ?: return err("That tag couldn't be made.")
                val all = port.tags()
                var cur: TagEntity? = target
                while (cur != null) { if (cur.id == tag.id) return err("A tag can't merge into itself or its own sub-tag."); cur = all.firstOrNull { it.id == cur!!.parentId } }
                val into = tagPath(target.id, all)
                val notes = port.notes().filter { d -> d.tags.any { it.id == tag.id } && !hidden(port, d) }
                val subs = all.filter { it.parentId == tag.id }
                val ok = ask(confirm, fx, AiApproval("Merge the tag $path into $into?", listOfNotNull(
                    "${plural(notes.size, "note")} get $into instead.",
                    "${plural(subs.size, "sub-tag")} move under $into.".takeIf { subs.isNotEmpty() },
                    "$path is then removed.",
                )))
                if (!ok) return DECLINED
                notes.forEach { d ->
                    remember(fx, d, port)
                    port.setTags(d.note.id, d.tags.map { if (it.id == tag.id) target.id else it.id }.distinct())
                }
                subs.forEach { c -> if (fx.tagsBefore.none { it.id == c.id }) fx.tagsBefore += c; port.updateTag(c.id, c.name, target.id) }
                val locked = deleteTagUndoably(fx, port, port.tags().firstOrNull { it.id == tag.id } ?: tag)
                if (locked > 0) fx.permanent += "the tag $path on ${plural(locked, "locked note")}"
                fx.actions += "Merged the tag $path into $into (${plural(notes.size, "note")})"
                JSONObject().put("merged", path).put("into", into).put("notes", notes.size)
            }
            "delete" -> {
                val count = port.notes().count { d -> d.tags.any { it.id == tag.id } }
                val ok = confirm?.invoke(AiApproval("Delete the tag $path?", listOf("${plural(count, "note")} keep their other tags; sub-tags move up a level."))) ?: true
                if (!ok) return DECLINED
                val locked = deleteTagUndoably(fx, port, tag)
                if (locked > 0) fx.permanent += "the tag $path on ${plural(locked, "locked note")}"
                fx.actions += "Deleted the tag $path"
                JSONObject().put("deleted", path)
            }
            else -> err("Unknown action")
        }
    }

    private fun findTag(tags: List<TagEntity>, wanted: String): TagEntity? {
        val w = wanted.trim().replace(" › ", "/")
        return tags.firstOrNull { tagPath(it.id, tags).equals(w, true) } ?: tags.firstOrNull { it.name.equals(w.substringAfterLast('/'), true) }
    }

    private fun similarKey(x: String) = java.text.Normalizer.normalize(x.lowercase(), java.text.Normalizer.Form.NFKD).replace(Regex("[^\\p{L}\\p{N}]"), "").replace(Regex("(es|s)$"), "")
    private fun editDistance(x: String, y: String): Int {
        val d = Array(x.length + 1) { i -> IntArray(y.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
        for (i in 1..x.length) for (j in 1..y.length) d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
        return d[x.length][y.length]
    }

    /** What a reorganisation could start from; the same shape on the web. */
    suspend fun organizeOverview(port: AiNotesPort): JSONObject {
        val notes = port.notes().filter { !it.note.isTrashed && !hidden(port, it) && it.note.sourceFingerprint != Insights.HABIT }
        val tags = port.tags()
        fun below(id: String): Set<String> { val out = mutableSetOf(id); var grew = true; while (grew) { grew = false; tags.forEach { t -> if (t.parentId != null && t.parentId in out && out.add(t.id)) grew = true } }; return out }
        data class Row(val tag: String, val notes: Int, val withSub: Int, val subs: Int)
        val tree = tags.map { t -> val sub = below(t.id); Row(tagPath(t.id, tags), notes.count { d -> d.tags.any { it.id == t.id } }, notes.count { d -> d.tags.any { it.id in sub } }, sub.size - 1) }.sortedBy { it.tag }
        val similar = mutableListOf<List<String>>()
        for (i in tags.indices) for (j in i + 1 until tags.size) {
            val x = similarKey(tags[i].name); val y = similarKey(tags[j].name)
            if (x.isNotEmpty() && (x == y || (minOf(x.length, y.length) >= 5 && editDistance(x, y) <= 1))) similar += listOf(tagPath(tags[i].id, tags), tagPath(tags[j].id, tags))
        }
        val active = notes.filter { !it.note.isArchived }
        val untagged = active.filter { it.tags.isEmpty() }
        val dupes = DuplicateFinder.findDuplicates(active, 0.65).take(15)
        val groups = MergeSuggestions.suggest(active).take(10)
        fun noteSnippet(d: NoteWithDetails) = short(d.note.body.ifBlank { d.sortedChecklist.joinToString(", ") { it.text } }, 100)
        return JSONObject()
            .put("notes", notes.size)
            .put("tags", JSONArray(tree.map { JSONObject().put("tag", it.tag).put("notes", it.notes).put("with_subtags", it.withSub).put("subtags", it.subs) }))
            .put("empty_tags", JSONArray(tree.filter { it.withSub == 0 }.map { it.tag }))
            .put("similar_tags", JSONArray(similar.take(20).map { JSONArray(it) }))
            .put("big_tags", JSONArray(tree.filter { it.notes > 40 }.map { it.tag }))
            .put("untagged", JSONObject().put("count", untagged.size).put("notes", JSONArray(untagged.take(40).map { d ->
                JSONObject().put("id", d.note.id).put("title", title(d)).put("snippet", short(d.note.body.ifBlank { d.sortedChecklist.joinToString(", ") { it.text } }, 70))
            })))
            .put("duplicate_groups", JSONArray(dupes.map { g ->
                val all = listOf(g.primary) + g.duplicates
                JSONObject()
                    .put("similarity_pct", kotlin.math.round(g.similarity * 100).toInt())
                    .put("ids", JSONArray(all.map { it.note.id }))
                    .put("titles", JSONArray(all.map { title(it) }))
                    .put("snippets", JSONArray(all.map { noteSnippet(it) }))
            }))
            .put("related_groups", JSONArray(groups.map { g ->
                JSONObject()
                    .put("why", g.reason)
                    .put("ids", JSONArray(g.notes.map { it.note.id }))
                    .put("titles", JSONArray(g.notes.map { title(it) }))
                    .put("snippets", JSONArray(g.notes.map { noteSnippet(it) }))
            }))
    }

    private suspend fun trashTools(a: JSONObject, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        val inTrash = port.notes().filter { it.note.isTrashed }
        val ids = a.strings("ids")
        val pick = when (a.text("action")) {
            "empty_trash" -> inTrash
            "delete_forever" -> inTrash.filter { it.note.id in ids }
            else -> return err("Unknown action")
        }
        val usable = pick.filter { !hidden(port, it) }
        val lockedLeft = pick.size - usable.size
        if (usable.isEmpty()) return err(if (a.text("action") == "empty_trash") "The trash has nothing I can delete." else "None of those notes are in the trash. Move them there first.")
        val lines = usable.take(6).map { quote(it) } + (if (usable.size > 6) listOf("…and ${usable.size - 6} more") else emptyList()) +
            (if (lockedLeft > 0) listOf("${plural(lockedLeft, "locked note")} stay in the trash.") else emptyList()) + "This can't be undone."
        val ok = confirm?.invoke(AiApproval("Delete ${plural(usable.size, "note")} for good?", lines)) ?: true
        if (!ok) return DECLINED
        port.deleteForever(usable.map { it.note.id })
        val line = "Deleted ${plural(usable.size, "note")} from the trash for good"
        fx.permanent += line
        fx.actions += line
        return JSONObject().put("deleted", usable.size).apply { if (lockedLeft > 0) put("locked_left_in_trash", lockedLeft) }
    }

    private suspend fun noteHistory(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
        val list = d.sortedVersions
        return when (a.text("action")) {
            "list" -> JSONObject().put("versions", JSONArray(list.take(20).mapIndexed { i, v ->
                val items = runCatching { JSONArray(v.checklistJsonSnapshot).let { j -> (0 until j.length()).joinToString(", ") { j.getJSONObject(it).optString("text") } } }.getOrDefault("")
                JSONObject().put("version", i + 1).put("saved", localIso(v.savedAt)).put("label", v.changeLabel).put("title", v.titleSnapshot).put("text", short(v.bodySnapshot.ifBlank { items }, 120))
            }))
            "restore" -> {
                val v = list.getOrNull(a.optInt("version", 0) - 1) ?: return err("No version with that number. Use list first.")
                val items = runCatching { JSONArray(v.checklistJsonSnapshot).let { j -> (0 until j.length()).map { j.getJSONObject(it) } } }.getOrDefault(emptyList())
                remember(fx, d, port, content = true)
                port.saveContent(d, v.titleSnapshot, v.bodySnapshot, d.note.noteType,
                    items.mapIndexed { i, o -> ChecklistItemEntity(noteId = d.note.id, text = o.optString("text"), isChecked = o.optBoolean("isChecked"), indentLevel = o.optInt("indentLevel"), sortOrder = i) },
                    d.note.colorKey, "Restored version from ${whenText(v.savedAt)} by AI")
                fx.source(d.note.id)
                fx.actions += "Put ${quote(d)} back to the version from ${whenText(v.savedAt)}"
                JSONObject().put("restored", fresh(port, d.note.id)?.let { detail(it, port.tags()) } ?: JSONObject.NULL)
            }
            else -> err("Unknown action")
        }
    }

    private suspend fun templateTools(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val list = port.templates()
        fun find(name: String) = list.firstOrNull { it.name.equals(name, true) } ?: list.firstOrNull { it.name.lowercase().contains(name.lowercase()) }
        return when (a.text("action")) {
            "list" -> JSONObject().put("templates", JSONArray(list.map { t ->
                JSONObject().put("name", t.name).put("type", if (t.defaultNoteType == NoteType.CHECKLIST) "checklist" else "text").apply { if (t.description.isNotBlank()) put("description", t.description) }
            }))
            "use" -> {
                val t = find(a.text("name")?.trim().orEmpty()) ?: return err("No template has that name. Use list first.")
                val items = runCatching { JSONArray(t.defaultChecklistJson).let { j -> (0 until j.length()).map { j.getJSONObject(it) } } }.getOrDefault(emptyList())
                val id = port.createWith(t.defaultTitle, t.defaultBody, t.defaultNoteType, items.map { ChecklistSnapshotItem(it.optString("text"), it.optBoolean("isChecked"), it.optInt("indentLevel")) }, emptyList(), t.defaultColorKey, "From template: ${t.name} (AI)")
                fx.created += id
                fx.source(id)
                val n = fresh(port, id)
                fx.actions += "Made “${n?.let { title(it) } ?: t.defaultTitle}” from the ${t.name} template"
                JSONObject().put("created", n?.let { summary(it, port.tags()) } ?: JSONObject().put("id", id))
            }
            "save" -> {
                val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
                if (d.note.isPrivate) return err("A locked note can't become a template: templates aren't locked.")
                val name = a.text("name")?.trim().orEmpty().ifEmpty { title(d) }
                val t = com.example.data.local.NoteTemplateEntity(
                    name = name, description = "Saved by the AI assistant", category = "Custom", defaultTitle = d.note.title, defaultBody = d.note.body, defaultNoteType = d.note.noteType,
                    defaultChecklistJson = JSONArray(d.sortedChecklist.map { JSONObject().put("text", it.text).put("isChecked", false).put("indentLevel", it.indentLevel) }).toString(),
                    defaultColorKey = d.note.colorKey,
                )
                port.saveTemplate(t)
                fx.templatesCreated += t.id
                fx.actions += "Saved ${quote(d)} as the template $name"
                JSONObject().put("saved", name)
            }
            else -> err("Unknown action")
        }
    }

    private suspend fun repeatTools(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
        val action = a.text("action").orEmpty()
        val day = a.text("day")?.trim()?.lowercase().orEmpty()
        remember(fx, d, port, content = true)
        val what = when (action) {
            "reset_now" -> {
                port.saveContent(d, d.note.title, com.example.domain.Recurrence.uncheckMarkdownTasks(d.note.body), d.note.noteType, d.sortedChecklist.map { it.copy(isChecked = false) }, d.note.colorKey, "Repeat reset by AI")
                "Unticked everything in ${quote(d)}"
            }
            "off" -> { port.setRepeat(d.note.id, null); "${quote(d)} no longer repeats" }
            "daily" -> { port.setRepeat(d.note.id, com.example.domain.Recurrence.Daily); "${quote(d)} now unticks itself every day" }
            "weekly" -> {
                val i = if (day.length >= 3) WEEKDAYS.indexOfFirst { it.startsWith(day.take(3)) } else -1
                if (i < 0) return err("For weekly, give day as a weekday name.")
                port.setRepeat(d.note.id, com.example.domain.Recurrence.Weekly(i + 1))
                "${quote(d)} now unticks itself every ${WEEKDAYS[i].replaceFirstChar { it.uppercase() }}"
            }
            "monthly" -> {
                val n = day.toIntOrNull()?.takeIf { it in 1..31 } ?: return err("For monthly, give day as 1 to 31.")
                port.setRepeat(d.note.id, com.example.domain.Recurrence.Monthly(n))
                "${quote(d)} now unticks itself on day $n of each month"
            }
            else -> return err("Unknown action")
        }
        fx.source(d.note.id)
        fx.actions += what
        return JSONObject().put("done", true).put("repeats", fresh(port, d.note.id)?.note?.recurrenceRule ?: JSONObject.NULL)
    }

    private suspend fun whenDone(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
        val action = a.text("action").orEmpty()
        if (action !in WHEN_DONE_ACTIONS) return err("Unknown action")
        if (d.note.isTrashed) return err("That note is in the trash.")
        remember(fx, d, port)
        fx.source(d.note.id)
        if (action == "mark_done") {
            if (d.note.doneAt != null) return JSONObject().put("unchanged", true).put("message", "It is already done.")
            port.markDone(d.note.id)
            val after = fresh(port, d.note.id)?.note
            val archived = after?.isArchived == true && !d.note.isArchived
            fx.actions += "Marked ${quote(d)} done" + when {
                archived -> " and archived it"
                after?.destructAt != null -> ". It self-destructs in 24 h unless you tap Keep"
                else -> ""
            }
            return JSONObject().put("done", true).put("archived", after?.isArchived == true).put("destructAt", after?.destructAt?.let { localIso(it) } ?: JSONObject.NULL)
        }
        val endsText = a.text("ends")?.trim().orEmpty()
        val ends = if (endsText.isNotEmpty()) parseLocalTime(endsText) ?: return err("ends must be YYYY-MM-DD or YYYY-MM-DDTHH:MM") else null
        val choice = when (action) {
            "archive" -> com.example.domain.WhenDone.Choice.ARCHIVE
            "self_destruct" -> com.example.domain.WhenDone.Choice.SELF_DESTRUCT
            else -> com.example.domain.WhenDone.Choice.KEEP
        }
        port.setWhenDone(d.note.id, choice, ends.takeIf { choice != com.example.domain.WhenDone.Choice.KEEP })
        fx.actions += when (choice) {
            com.example.domain.WhenDone.Choice.KEEP -> "${quote(d)} stays put when done"
            else -> "${quote(d)} ${if (choice == com.example.domain.WhenDone.Choice.ARCHIVE) "archives" else "self-destructs"} when done" + (ends?.let { " (ends ${whenText(it)})" } ?: "")
        }
        return JSONObject().put("whenDone", action).put("ends", ends?.let { localIso(it) } ?: JSONObject.NULL)
    }

    private suspend fun savedSearches(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val list = port.savedSearches()
        val tags = port.tags()
        fun shown(x: com.example.domain.SavedSearch) = JSONObject().put("name", x.name).put("query", x.query)
            .put("tag", x.tagId?.takeIf { id -> tags.any { it.id == id } }?.let { tagPath(it, tags) } ?: JSONObject.NULL)
            .put("color", x.color ?: JSONObject.NULL)
        val name = a.text("name")?.trim().orEmpty()
        return when (a.text("action")) {
            "list" -> JSONObject().put("searches", JSONArray(list.map { shown(it) }))
            "delete" -> {
                val hit = list.firstOrNull { it.name.equals(name, true) } ?: return err("No saved search has that name. Use list.")
                if (fx.searchesBefore == null) fx.searchesBefore = list
                port.setSavedSearches(list.filterNot { it.id == hit.id })
                fx.actions += "Deleted the saved search “${hit.name}”"
                JSONObject().put("deleted", hit.name)
            }
            "save" -> {
                val query = a.text("query")?.trim().orEmpty()
                val tagText = a.text("tag")?.trim().orEmpty()
                val tag = if (tagText.isEmpty()) null else tags.firstOrNull { tagPath(it.id, tags).equals(tagText, true) } ?: tags.firstOrNull { it.name.equals(tagText, true) } ?: return err("No tag has that name. Use list_tags.")
                val color = a.text("color")?.takeIf { it in colorKeys }
                if (query.isEmpty() && tag == null && color == null) return err("Give some words, a tag or a color to search for.")
                val item = com.example.domain.SavedSearch(name = name.ifEmpty { query.ifEmpty { "My search" } }.take(60), query = query, color = color, tagId = tag?.id)
                if (fx.searchesBefore == null) fx.searchesBefore = list
                port.setSavedSearches(list + item)
                fx.actions += "Saved the search “${item.name}”"
                JSONObject().put("saved", shown(item))
            }
            else -> err("Unknown action")
        }
    }

    private suspend fun placeReminder(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
        val n = d.note
        when (a.text("action")) {
            "remove" -> {
                if (n.locationName == null && n.locationAddress == null && n.locationLat == null) return JSONObject().put("unchanged", true)
                remember(fx, d, port)
                port.setPlace(n.id, null, null, null, null, n.locationRadiusMeters)
                fx.source(n.id)
                fx.actions += "Removed the place from ${quote(d)}"
                return JSONObject().put("removed", true)
            }
            "set" -> Unit
            else -> return err("Unknown action")
        }
        val place = a.text("place")?.trim()?.ifEmpty { null }
        val address = a.text("address")?.trim()?.ifEmpty { null }
        val lat = a.optDouble("lat").takeIf { !it.isNaN() && kotlin.math.abs(it) <= 90 }
        val lng = a.optDouble("lng").takeIf { !it.isNaN() && kotlin.math.abs(it) <= 180 }
        val geo = lat != null && lng != null
        if (place == null && address == null && !geo) return err("Give a place, an address or coordinates.")
        val radius = a.optDouble("radius_m", n.locationRadiusMeters.toDouble()).let { if (it.isNaN()) 150.0 else it }.toFloat().coerceIn(50f, 5000f)
        remember(fx, d, port)
        port.setPlace(n.id, place, address, if (geo) lat else null, if (geo) lng else null, radius)
        fx.source(n.id)
        fx.actions += "Added the place ${place ?: address ?: "$lat, $lng"} to ${quote(d)}"
        return JSONObject().put("place", place ?: JSONObject.NULL).put("address", address ?: JSONObject.NULL)
            .put("lat", if (geo) lat else JSONObject.NULL).put("lng", if (geo) lng else JSONObject.NULL)
            .put("radius_m", radius.toInt()).put("arrivalAlert", geo)
    }

    private suspend fun sharedListsTool(a: JSONObject, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        val links = port.sharedLists()
        val notes = port.notes()
        fun label(id: String) = notes.firstOrNull { it.note.id == id }?.note?.title?.trim()?.ifEmpty { null } ?: "A list"
        if (a.text("action") == "list") return JSONObject().put("lists", JSONArray(links.map { (id, who, owner) ->
            JSONObject().put("id", id).put("title", label(id)).put("sharedWith", who).put("startedHere", owner)
        }))
        val id = a.text("id")?.trim()?.ifEmpty { null }
        if (id != null && links.none { it.first == id }) return err("That note isn't a shared list. Use list.")
        return when (a.text("action")) {
            "sync" -> {
                val result = port.syncShared(id)
                fx.actions += result
                JSONObject().put("result", result)
            }
            "stop" -> {
                if (id == null) return err("Give the id of the list to stop sharing.")
                val who = links.first { it.first == id }.second
                val ok = confirm?.invoke(AiApproval("Stop sharing “${label(id)}”?", listOf(if (who.isNotBlank()) "It stops updating for $who." else "It stops updating on other devices.", "The note stays here. Undo can't restart sharing."))) ?: true
                if (!ok) return DECLINED
                port.stopSharing(id)
                fx.source(id)
                fx.permanent += "stopped sharing “${label(id)}”"
                fx.actions += "Stopped sharing “${label(id)}”"
                JSONObject().put("stopped", true)
            }
            else -> err("Unknown action")
        }
    }

    private suspend fun replaceText(a: JSONObject, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        val find = a.text("find").orEmpty()
        if (find.isBlank()) return err("Give the words to find.")
        val replacement = a.text("replace").orEmpty()
        val re = if (a.optBoolean("match_case", false)) Regex(Regex.escape(find)) else Regex(Regex.escape(find), RegexOption.IGNORE_CASE)
        val only = a.strings("ids")
        data class Change(val d: NoteWithDetails, val title: String, val body: String, val items: List<ChecklistItemEntity>, val count: Int)
        val changes = port.notes().filter { !it.note.isTrashed && !hidden(port, it) && (only.isEmpty() || it.note.id in only) }.mapNotNull { d ->
            var count = 0
            fun sub(t: String) = re.replace(t) { count++; replacement }
            val c = Change(d, sub(d.note.title), sub(d.note.body), d.sortedChecklist.map { it.copy(text = sub(it.text)) }, 0)
            if (count > 0) c.copy(count = count) else null
        }
        if (changes.isEmpty()) return err("No note contains “$find”.")
        val total = changes.sumOf { it.count }
        if (changes.size > 1 && !ask(confirm, fx, AiApproval(
                "Replace “$find” with “$replacement” in ${plural(changes.size, "note")}?",
                changes.take(6).map { "${quote(it.d)} · ${if (it.count == 1) "1 match" else "${it.count} matches"}" } + (if (changes.size > 6) listOf("…and ${changes.size - 6} more") else emptyList()),
            ))) return DECLINED
        for (c in changes) {
            remember(fx, c.d, port, content = true)
            port.saveContent(c.d, c.title, c.body, c.d.note.noteType, c.items, c.d.note.colorKey, "Replaced “$find” by AI")
            fx.source(c.d.note.id)
        }
        fx.actions += "Replaced “$find” with “$replacement” ${if (total == 1) "once" else "$total times"} in ${if (changes.size == 1) quote(changes[0].d) else plural(changes.size, "note")}"
        return JSONObject().put("notes", changes.size).put("matches", total)
    }

    private suspend fun habitTools(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val habits = port.notes().filter { it.note.sourceFingerprint == Insights.HABIT && !it.note.isTrashed && !hidden(port, it) }
        return when (val action = a.text("action")) {
            "list" -> JSONObject().put("habits", JSONArray(habits.map { h ->
                val st = Insights.habitStats(Insights.habitDays(h.note.body))
                JSONObject().put("id", h.note.id).put("name", title(h)).put("done_today", st.doneToday).put("streak", st.current).put("longest", st.longest).put("last_30_days", st.last30)
            }))
            "add" -> {
                val name = a.text("name")?.trim().orEmpty().ifEmpty { return err("Give the habit a name.") }
                val id = port.createHabit(name)
                fx.created += id
                fx.actions += "Added the habit “$name”"
                JSONObject().put("added", JSONObject().put("id", id).put("name", name))
            }
            "tick", "untick" -> {
                val h = habits.firstOrNull { it.note.id == a.text("id") } ?: return err("No habit has that id. Use list first.")
                val today = Insights.dayKey(System.currentTimeMillis())
                val day = a.text("day")?.trim().orEmpty().ifEmpty { today }
                if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(day)) return err("day must be YYYY-MM-DD")
                if ((day in Insights.habitDays(h.note.body)) == (action == "tick")) return JSONObject().put("unchanged", true)
                remember(fx, h, port)
                port.saveContent(h, h.note.title, Insights.toggleHabitDay(h.note.body, day), h.note.noteType, h.sortedChecklist, h.note.colorKey, "Habit by AI")
                fx.actions += "${if (action == "tick") "Ticked" else "Unticked"} ${quote(h)} for ${if (day == today) "today" else day}"
                JSONObject().put("done", true)
            }
            else -> err("Unknown action")
        }
    }

    private suspend fun dailyNote(port: AiNotesPort, fx: TurnEffects): JSONObject {
        val (id, created) = port.dailyNote()
        if (created) fx.created += id
        fx.open = id
        fx.source(id)
        if (created) fresh(port, id)?.let { fx.actions += "Started today's daily note ${quote(it)}" }
        return JSONObject().put("id", id).put("created", created)
    }

    /** Resolves a colour key, Keep alias (RED, PINK, BROWN, CERULEAN, GREY), or display name ("Buttercream"). */
    fun resolveColorKey(raw: String?): String? {
        val k = raw?.trim()?.uppercase()?.ifEmpty { return null } ?: return null
        return when (k) {
            "DEFAULT", "PAPER", "NONE" -> "DEFAULT"
            "RED", "CORAL", "PINK", "BLUSH CLAY" -> "CORAL"
            "ORANGE", "BROWN", "SOFT APRICOT" -> "ORANGE"
            "YELLOW", "BUTTERCREAM" -> "YELLOW"
            "GREEN", "SAGE MIST" -> "GREEN"
            "TEAL", "CERULEAN", "DEWDROP" -> "TEAL"
            "BLUE", "PERIWINKLE" -> "BLUE"
            "PURPLE", "LAVENDER" -> "PURPLE"
            "GRAY", "GREY", "WARM SAND" -> "GRAY"
            else -> NoteColorTint.entries.firstOrNull { it.key == k || it.displayName.equals(k, true) }?.key
        }
    }

    private suspend fun filterByColor(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val raw = a.text("color")?.trim().orEmpty()
        if (raw.isEmpty() || raw.equals("all", true) || raw.equals("any", true) || raw.equals("clear", true)) {
            fx.colorFilter = ""
            fx.screen = "notes"
            fx.actions += "Cleared the colour filter"
            return JSONObject().put("color", "all").put("opened", "notes")
        }
        val key = resolveColorKey(raw) ?: return err("Unknown colour “$raw”. Choose from all, ${colorKeys.joinToString(", ")}.")
        val count = port.notes().count { !it.note.isTrashed && !it.note.isArchived && !hidden(port, it) && NoteColorTint.fromKey(it.note.colorKey).key == key }
        val label = NoteColorTint.fromKey(key).displayName
        fx.colorFilter = key
        fx.screen = "notes"
        fx.actions += "Filtered notes to $label ($key)"
        return JSONObject().put("color", key).put("name", label).put("count", count).put("opened", "notes")
    }

    private fun openCapture(a: JSONObject, fx: TurnEffects): JSONObject {
        val action = a.text("action")?.trim()?.lowercase().orEmpty()
        if (action !in CAPTURE_ACTIONS) return err("Unknown capture action. Choose from ${CAPTURE_ACTIONS.joinToString(", ")}.")
        fx.capture = action
        val label = when (action) {
            "photo" -> "Opened the camera to take a photo"
            "video" -> "Opened the camera to record a video"
            "scan" -> "Opened the document scanner"
            "ocr" -> "Opened text from photo"
            "voice" -> "Opened the voice recorder"
            "sketch" -> "Opened a new sketch"
            "clipboard" -> "Checked the clipboard to save a note"
            else -> "Opened capture"
        }
        fx.actions += label
        return JSONObject().put("opened", action)
    }

    private suspend fun exportNotesTool(a: JSONObject, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        return when (val action = a.text("action")?.trim()?.lowercase().orEmpty()) {
            "import_keep" -> {
                fx.screen = "import"
                fx.actions += "Opened Google Keep import"
                JSONObject().put("opened", "import")
            }
            "json_backup" -> {
                val ok = confirm?.invoke(AiApproval(
                    "Export a JSON backup of your notes?",
                    listOf("Every note and tag will be written to a backup file.", "Locked and password-protected notes stay encrypted."),
                )) ?: true
                if (!ok) return DECLINED
                val result = port.exportNotes("json_backup")
                fx.actions += result
                JSONObject().put("exported", "json_backup").put("result", result)
            }
            "markdown_zip" -> {
                val locked = port.notes().count { !it.note.isTrashed && it.note.isPrivate }
                val lines = buildList {
                    add("Every non-private note and its attachments will be written as plain Markdown files in a .zip.")
                    if (locked > 0) add("$locked locked note${if (locked == 1) " is" else "s are"} left out.")
                    else add("Locked and password-protected notes are always left out.")
                }
                val ok = confirm?.invoke(AiApproval("Export your notes as Markdown .zip?", lines)) ?: true
                if (!ok) return DECLINED
                val result = port.exportNotes("markdown_zip")
                fx.actions += result
                JSONObject().put("exported", "markdown_zip").put("locked_notes_excluded", locked).put("result", result)
            }
            else -> err("Unknown action")
        }
    }

    private suspend fun lockScreenTool(a: JSONObject, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm?): JSONObject {
        if (!port.supportsLockScreen()) return err("Lock-screen notes are only available on Android phones.")
        val tags = port.tags()
        return when (val action = a.text("action")?.trim()?.lowercase().orEmpty()) {
            "list" -> {
                val pinned = port.notes().filter { !it.note.isTrashed && !it.note.isPrivate && it.note.pinnedToLockScreen }
                JSONObject().put("count", pinned.size).put("notes", JSONArray(pinned.map { summary(it, tags) }))
            }
            "pin" -> {
                val id = a.text("id")?.trim().orEmpty().ifEmpty { return err("Give the note id to pin to the lock screen.") }
                val d = port.notes().firstOrNull { it.note.id == id } ?: return err("No note has that id.")
                if (d.note.isPrivate) return err("Vault and password-protected notes can't be shown on the lock screen.")
                if (d.note.isTrashed) return err("That note is in the trash. Restore it first.")
                if (d.note.pinnedToLockScreen) return JSONObject().put("unchanged", true).put("pinned", true)
                val ok = confirm?.invoke(AiApproval(
                    "Show ${quote(d)} on your lock screen?",
                    listOf("Anyone who picks up your phone can read this note without unlocking it."),
                )) ?: true
                if (!ok) return DECLINED
                if (d.note.id !in fx.lockScreenBefore) fx.lockScreenBefore[d.note.id] = false
                port.setLockScreen(d.note.id, true)
                fx.source(d.note.id)
                fx.actions += "Pinned ${quote(d)} to the lock screen"
                JSONObject().put("pinned", true).put("id", d.note.id)
            }
            "unpin" -> {
                val id = a.text("id")?.trim().orEmpty().ifEmpty { return err("Give the note id to remove from the lock screen.") }
                val d = port.notes().firstOrNull { it.note.id == id } ?: return err("No note has that id.")
                if (d.note.isPrivate) return err("Vault and password-protected notes aren't shown on the lock screen.")
                if (!d.note.pinnedToLockScreen) return JSONObject().put("unchanged", true).put("pinned", false)
                if (d.note.id !in fx.lockScreenBefore) fx.lockScreenBefore[d.note.id] = true
                port.setLockScreen(d.note.id, false)
                fx.source(d.note.id)
                fx.actions += "Removed ${quote(d)} from the lock screen"
                JSONObject().put("pinned", false).put("id", d.note.id)
            }
            else -> err("Unknown action")
        }
    }

    private suspend fun textCleanupTool(a: JSONObject, port: AiNotesPort, fx: TurnEffects): JSONObject {
        val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
        if (d.note.isTrashed) return err("That note is in the trash. Restore it first.")
        val action = a.text("action")?.trim()?.lowercase().orEmpty()
        if (action == "calculate") {
            val hits = com.example.domain.ProductivityTools.detectInText(d.note.body)
            if (hits.isEmpty()) return err("No calculations or unit conversions found in ${quote(d)}.")
            var body = d.note.body
            for (h in hits) body = com.example.domain.ProductivityTools.applyMathResult(body, h)
            remember(fx, d, port, content = true)
            port.saveContent(d, d.note.title, body, d.note.noteType, d.sortedChecklist, d.note.colorKey, "Calculated by AI")
            fx.source(d.note.id)
            fx.actions += "Calculated ${hits.size} expression${if (hits.size == 1) "" else "s"} in ${quote(d)}"
            return JSONObject().put("calculated", hits.size).put("results", JSONArray(hits.map { "${it.expression} = ${it.formattedValue}" }))
        }
        val next = when (action) {
            "sort_lines" -> com.example.domain.ProductivityTools.sortLines(d.note.body)
            "deduplicate_lines" -> com.example.domain.ProductivityTools.deduplicateLines(d.note.body)
            "clean_blank_lines" -> com.example.domain.ProductivityTools.cleanBlankLines(d.note.body)
            "to_bullets" -> com.example.domain.ProductivityTools.convertListStyle(d.note.body, com.example.domain.ProductivityTools.ListStyle.BULLETS)
            "to_numbered" -> com.example.domain.ProductivityTools.convertListStyle(d.note.body, com.example.domain.ProductivityTools.ListStyle.NUMBERED)
            "to_tasks" -> com.example.domain.ProductivityTools.convertListStyle(d.note.body, com.example.domain.ProductivityTools.ListStyle.TASKS)
            else -> return err("Unknown action")
        }
        if (next == d.note.body) return JSONObject().put("unchanged", true)
        remember(fx, d, port, content = true)
        port.saveContent(d, d.note.title, next, d.note.noteType, d.sortedChecklist, d.note.colorKey, "Text cleanup by AI")
        fx.source(d.note.id)
        fx.actions += "Tidied ${quote(d)} (${action.replace('_', ' ')})"
        return JSONObject().put("updated", true).put("action", action)
    }

    /** Runs one tool call; the result goes back to the model. Errors come back as { error }. */
    suspend fun run(call: ToolCall, port: AiNotesPort, fx: TurnEffects, confirm: AiConfirm? = null): JSONObject {
        val a = call.args
        return try {
            when (call.name) {
                "plan_steps" -> planSteps(a, fx, confirm)
                "checklist_tools" -> checklistTools(a, port, fx)
                "note_tools" -> noteTools(a, port, fx)
                "tag_tools" -> tagTools(a, port, fx, confirm)
                "organize_overview" -> organizeOverview(port)
                "trash_tools" -> trashTools(a, port, fx, confirm)
                "note_history" -> noteHistory(a, port, fx)
                "template_tools" -> templateTools(a, port, fx)
                "repeat_tools" -> repeatTools(a, port, fx)
                "replace_text" -> replaceText(a, port, fx, confirm)
                "daily_note" -> dailyNote(port, fx)
                "habit_tools" -> habitTools(a, port, fx)
                "journal_entry" -> {
                    val (id, created) = port.journal()
                    if (created) fx.created += id
                    fx.open = id
                    fx.source(id)
                    JSONObject().put("id", id).put("created", created)
                }
                "when_done" -> whenDone(a, port, fx)
                "snooze_reminder" -> {
                    val untilText = a.text("until")?.trim().orEmpty()
                    val until = if (untilText.isNotEmpty()) parseLocalTime(untilText) ?: return err("until must be YYYY-MM-DDTHH:MM") else null
                    val minutes = (a.optDouble("minutes", 60.0).takeIf { !it.isNaN() } ?: 60.0).toLong().coerceAtLeast(1)
                    val at = until ?: (System.currentTimeMillis() + minutes * 60_000)
                    val done = mutableListOf<NoteWithDetails>()
                    for (id in a.strings("ids")) {
                        val d = readable(port, id) as? NoteWithDetails ?: continue
                        if (d.note.isTrashed) continue
                        remember(fx, d, port)
                        port.setReminder(d.note.id, at)
                        fx.source(d.note.id)
                        done += d
                    }
                    if (done.isEmpty()) return err("None of those notes could be snoozed.")
                    fx.actions += "Snoozed ${if (done.size == 1) quote(done[0]) else "${done.size} reminders"} until ${whenText(at)}"
                    JSONObject().put("snoozed", done.size).put("at", localIso(at))
                }
                "set_cover" -> {
                    val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
                    val cover = a.text("cover").orEmpty()
                    if (cover !in COVERS) return err("Unknown cover")
                    val key = when (cover) {
                        "none" -> null
                        "image" -> d.attachments.firstOrNull { it.type == com.example.data.local.AttachmentType.IMAGE || it.type == com.example.data.local.AttachmentType.DRAWING }?.let { "img:${it.id}" }
                            ?: return err("That note has no image. Pick a gradient instead.")
                        else -> "grad:$cover"
                    }
                    if (d.note.coverKey == key) return JSONObject().put("unchanged", true)
                    remember(fx, d, port)
                    port.setCover(d.note.id, key)
                    fx.source(d.note.id)
                    fx.actions += if (key == null) "Removed the cover from ${quote(d)}" else "Gave ${quote(d)} ${if (cover == "image") "its image" else "the $cover gradient"} as a cover"
                    JSONObject().put("cover", cover)
                }
                "saved_searches" -> savedSearches(a, port, fx)
                "app_settings" -> {
                    val now = port.settings()
                    when (a.text("action")) {
                        "list" -> JSONObject().put("settings", JSONObject(now as Map<*, *>)).put("choices", JSONObject(SETTINGS.mapValues { JSONArray(it.value) } as Map<*, *>))
                        "change" -> {
                            val name = a.text("setting").orEmpty()
                            val value = a.text("value")?.trim()?.lowercase().orEmpty()
                            val allowed = SETTINGS[name] ?: return err("You can't change that setting. Security settings are only changed by the user.")
                            if (value !in allowed) return err("$name can be ${allowed.joinToString(", ")}")
                            if (now[name] == value) return JSONObject().put("unchanged", true)
                            if (name !in fx.settingsBefore) now[name]?.let { fx.settingsBefore[name] = it }
                            port.setSetting(name, value)
                            fx.actions += "Set ${name.replace('_', ' ')} to $value"
                            JSONObject().put(name, value)
                        }
                        else -> err("Unknown action")
                    }
                }
                "summarize_notes" -> summarizeNotes(a, port, fx, confirm)
                "place_reminder" -> placeReminder(a, port, fx)
                "shared_lists" -> sharedListsTool(a, port, fx, confirm)
                "sync_now" -> {
                    val result = port.syncNow()
                    fx.actions += result
                    JSONObject().put("result", result)
                }
                "pin_in_tag" -> {
                    val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
                    val tags = port.tags()
                    val wanted = a.text("tag")?.trim().orEmpty()
                    val tag = tags.firstOrNull { tagPath(it.id, tags).equals(wanted, true) } ?: tags.firstOrNull { it.name.equals(wanted, true) } ?: return err("No tag has that name. Use list_tags.")
                    if (d.tags.none { it.id == tag.id }) return err("That note doesn't have that tag. Tag it first.")
                    val want = a.optBoolean("pinned", true)
                    if ((tag.id in com.example.domain.EditingTools.pinnedTagIds(d.note.pinnedInTags)) == want) return JSONObject().put("unchanged", true)
                    port.togglePinInTag(d.note.id, tag.id)
                    fx.pinToggles += d.note.id to tag.id
                    fx.source(d.note.id)
                    fx.actions += "${if (want) "Pinned" else "Unpinned"} ${quote(d)} ${if (want) "at the top of" else "in"} ${tagPath(tag.id, tags)}"
                    JSONObject().put("pinned", want)
                }
                "random_note" -> {
                    val pool = port.notes().filter { !it.note.isTrashed && !it.note.isArchived && !hidden(port, it) && it.note.sourceFingerprint != Insights.HABIT }
                    if (pool.isEmpty()) return err("There are no notes yet.")
                    val d = pool.random()
                    fx.open = d.note.id
                    fx.source(d.note.id)
                    JSONObject().put("opened", summary(d, port.tags()))
                }
                "open_screen" -> a.text("screen").takeIf { it in SCREENS }?.let { fx.screen = it; JSONObject().put("opened", it) } ?: err("Unknown screen")
                "filter_by_color" -> filterByColor(a, port, fx)
                "open_capture" -> openCapture(a, fx)
                "export_notes" -> exportNotesTool(a, port, fx, confirm)
                "lock_screen" -> lockScreenTool(a, port, fx, confirm)
                "text_cleanup" -> textCleanupTool(a, port, fx)
                "merge_notes" -> mergeNotes(a, port, fx, confirm)
                "split_note" -> splitNote(a, port, fx, confirm)
                "move_items" -> moveItems(a, port, fx, confirm)
                "search_notes" -> searchNotes(port, a)
                "get_note" -> when (val d = readable(port, a.text("id"))) {
                    is NoteWithDetails -> detail(d, port.tags())
                    else -> err(d as String)
                }
                "list_tags" -> {
                    val tags = port.tags()
                    val notes = port.notes().filter { !it.note.isTrashed && !hidden(port, it) }
                    JSONObject().put("tags", JSONArray(tags.map { t ->
                        JSONObject().put("tag", tagPath(t.id, tags)).put("notes", notes.count { d -> d.tags.any { it.id == t.id } })
                    }.sortedBy { it.getString("tag") }))
                }
                "create_note" -> {
                    val items = a.strings("items")
                    val reminderText = a.text("reminder")?.trim().orEmpty()
                    val reminder = if (reminderText.isNotEmpty()) parseLocalTime(reminderText) ?: return err("reminder must be YYYY-MM-DDTHH:MM") else null
                    val t = a.text("title")?.trim().orEmpty()
                    val body = a.text("body").orEmpty()
                    if (t.isEmpty() && body.isBlank() && items.isEmpty()) return err("Give a title, body or items.")
                    val color = a.text("color")?.let { NoteColorTint.fromKey(it).key } ?: "DEFAULT"
                    val id = port.create(t, body, items, tagIds(port, a.strings("tags")), color, a.optBoolean("pinned"), reminder)
                    fx.created += id
                    fx.source(id)
                    val d = port.notes().firstOrNull { it.note.id == id }
                    fx.actions += "Created “${d?.let { title(it) } ?: t.ifEmpty { "a note" }}”" + (reminder?.let { " with a reminder for ${whenText(it)}" } ?: "")
                    JSONObject().put("created", d?.let { summary(it, port.tags()) } ?: JSONObject().put("id", id))
                }
                "update_note" -> {
                    val d = readable(port, a.text("id")) as? NoteWithDetails ?: return err(readable(port, a.text("id")) as String)
                    if (d.note.isTrashed) return err("That note is in the trash. Restore it first.")
                    var title = d.note.title
                    var body = d.note.body
                    var type = d.note.noteType
                    var color = d.note.colorKey
                    var items = d.sortedChecklist.map { it.copy() }.toMutableList()
                    val changes = mutableListOf<String>()
                    a.text("title")?.let { title = it; changes += "title" }
                    a.text("body")?.let { body = it; changes += "text" }
                    a.text("append_text")?.takeIf { it.isNotBlank() }?.let { add ->
                        body = if (body.isNotBlank()) body.trimEnd() + "\n\n" + add else add
                        changes += "text"
                    }
                    if (a.optJSONArray("items") != null) {
                        type = NoteType.CHECKLIST
                        items = a.strings("items").mapIndexed { i, s -> ChecklistItemEntity(noteId = d.note.id, text = s, sortOrder = i) }.toMutableList()
                        changes += "list"
                    }
                    val add = a.strings("add_items")
                    if (add.isNotEmpty()) {
                        type = NoteType.CHECKLIST
                        add.forEachIndexed { i, s -> items += ChecklistItemEntity(noteId = d.note.id, text = s, sortOrder = items.size + i) }
                        changes += "${add.size} item${if (add.size == 1) "" else "s"} added"
                    }
                    fun mark(words: List<String>, checked: Boolean): Int {
                        var count = 0
                        for (w in words.map { it.lowercase() }) {
                            items.forEachIndexed { i, c ->
                                if (c.text.lowercase().contains(w) && c.isChecked != checked) { items[i] = c.copy(isChecked = checked); count++ }
                            }
                        }
                        return count
                    }
                    val ticked = mark(a.strings("check_items"), true)
                    val unticked = mark(a.strings("uncheck_items"), false)
                    if (ticked > 0) changes += "$ticked ticked"
                    if (unticked > 0) changes += "$unticked unticked"
                    a.text("color")?.let { color = NoteColorTint.fromKey(it).key; changes += "color" }
                    if (changes.isEmpty()) return err("Nothing to change: give title, body, append_text, items, add_items, check_items, uncheck_items or color.")
                    remember(fx, d, port, content = true)
                    port.saveContent(d, title, body, type, items, color, "Changed by AI")
                    fx.source(d.note.id)
                    val after = port.notes().firstOrNull { it.note.id == d.note.id } ?: d
                    fx.actions += "Updated ${quote(after)} (${changes.distinct().joinToString(", ")})"
                    JSONObject().put("updated", detail(after, port.tags()))
                }
                "tag_notes" -> {
                    val add = a.strings("add")
                    val remove = a.strings("remove").map { it.lowercase() }
                    val clear = a.optBoolean("clear", false)
                    val addIds = trackTags(fx, port) { tagIds(port, add) }
                    val tags = port.tags()
                    val removeIds = tags.filter { it.name.lowercase() in remove || tagPath(it.id, tags).lowercase() in remove }.map { it.id }.toSet()
                    val done = mutableListOf<String>()
                    for (id in a.strings("ids")) {
                        val d = readable(port, id) as? NoteWithDetails ?: continue
                        val now = d.tags.map { it.id }
                        val next = ((if (clear) emptyList() else now.filter { it !in removeIds }) + addIds).distinct()
                        if (next.toSet() == now.toSet()) continue
                        remember(fx, d, port)
                        port.setTags(d.note.id, next)
                        fx.source(d.note.id)
                        done += quote(d)
                    }
                    if (done.isEmpty()) return JSONObject().put("unchanged", true).put("message", "Those notes already had those tags, or couldn't be changed.")
                    val which = if (done.size == 1) done[0] else "${done.size} notes"
                    fx.actions += listOfNotNull(
                        "Cleared the tags".takeIf { clear },
                        "Tagged ${add.joinToString(", ")}".takeIf { add.isNotEmpty() },
                        "removed ${a.strings("remove").joinToString(", ")}".takeIf { remove.isNotEmpty() && !clear },
                    ).joinToString(", ").ifEmpty { "Changed tags" } + " on $which"
                    JSONObject().put("changed", done.size)
                }
                "set_reminder" -> {
                    val atText = a.text("at")?.trim().orEmpty()
                    val at = if (atText.isNotEmpty()) parseLocalTime(atText) ?: return err("at must be YYYY-MM-DDTHH:MM") else null
                    val done = mutableListOf<NoteWithDetails>()
                    for (id in a.strings("ids")) {
                        val d = readable(port, id) as? NoteWithDetails ?: continue
                        remember(fx, d, port)
                        port.setReminder(d.note.id, at)
                        fx.source(d.note.id)
                        done += d
                    }
                    if (done.isEmpty()) return err("None of those notes could be changed.")
                    val which = if (done.size == 1) quote(done[0]) else "${done.size} notes"
                    fx.actions += if (at != null) "Reminder on $which for ${whenText(at)}" else "Cleared the reminder on $which"
                    JSONObject().put("changed", done.size).put("at", at?.let { localIso(it) } ?: JSONObject.NULL)
                }
                "organize_notes" -> {
                    val action = a.text("action").orEmpty()
                    if (action !in listOf("pin", "unpin", "archive", "unarchive", "trash", "restore")) return err("Unknown action")
                    val done = mutableListOf<NoteWithDetails>()
                    for (id in a.strings("ids")) {
                        val d = readable(port, id) as? NoteWithDetails ?: continue
                        remember(fx, d, port)
                        when (action) {
                            "pin" -> port.setFlags(d.note.id, pinned = true, archived = false)
                            "unpin" -> port.setFlags(d.note.id, pinned = false)
                            "archive" -> port.setFlags(d.note.id, archived = true, pinned = false)
                            "unarchive" -> port.setFlags(d.note.id, archived = false)
                            "trash" -> port.setFlags(d.note.id, trashed = true, pinned = false)
                            "restore" -> port.setFlags(d.note.id, trashed = false)
                        }
                        if (action != "trash") fx.source(d.note.id)
                        done += d
                    }
                    if (done.isEmpty()) return err("None of those notes could be changed.")
                    val verb = mapOf("pin" to "Pinned", "unpin" to "Unpinned", "archive" to "Archived", "unarchive" to "Unarchived", "trash" to "Moved to trash", "restore" to "Restored")
                    fx.actions += "${verb[action]} ${if (done.size == 1) quote(done[0]) else "${done.size} notes"}"
                    JSONObject().put("changed", done.size)
                }
                "show_notes" -> {
                    var shown = 0
                    for (id in a.strings("ids")) {
                        val d = readable(port, id) as? NoteWithDetails ?: continue
                        fx.source(d.note.id)
                        shown++
                    }
                    JSONObject().put("shown", shown)
                }
                "open_note" -> when (val d = readable(port, a.text("id"))) {
                    is NoteWithDetails -> { fx.open = d.note.id; fx.source(d.note.id); JSONObject().put("opened", true) }
                    else -> err(d as String)
                }
                else -> err("Unknown tool ${call.name}")
            }
        } catch (e: Exception) {
            err(e.message ?: "That didn't work.")
        }
    }

    /** Puts every note this turn touched back the way it was, and trashes the notes it created. */
    suspend fun undo(fx: TurnEffects, port: AiNotesPort) {
        // Tags this turn deleted come back first (with new ids), so notes can get them again.
        val idMap = mutableMapOf<String, String>()
        fx.tagsDeleted.reversed().forEach { (t, path) ->
            val parent = t.parentId?.let { idMap[it] ?: it }
            val all = port.tags()
            val back = if (parent != null && all.any { it.id == parent }) port.ensureTag(tagPath(parent, all) + "/" + t.name) else port.ensureTag(path)
            back?.let { idMap[t.id] = it.id }
        }
        fun mapId(id: String) = idMap[id] ?: id
        val tags = port.tags()
        fx.tagsBefore.forEach { t -> if (tags.any { it.id == t.id }) port.updateTag(t.id, t.name, t.parentId?.let(::mapId)) }
        fx.templatesCreated.forEach { port.deleteTemplate(it) }
        fx.pinToggles.reversed().forEach { (n, t) -> if (port.tags().any { it.id == mapId(t) }) port.togglePinInTag(n, mapId(t)) }
        fx.searchesBefore?.let { port.setSavedSearches(it) }
        fx.settingsBefore.forEach { (name, value) -> port.setSetting(name, value) }
        fx.lockScreenBefore.forEach { (id, wasPinned) -> port.setLockScreen(id, wasPinned) }
        val now = port.tags()
        fx.before.forEach { b ->
            port.restore(if (idMap.isEmpty()) b else b.copy(tags = b.tags.map { t -> now.firstOrNull { it.id == mapId(t.id) } ?: t }))
        }
        fx.created.forEach { id ->
            val d = port.notes().firstOrNull { it.note.id == id }
            if (d != null && !d.note.isTrashed) port.setFlags(id, trashed = true, pinned = false)
        }
        // Tags this turn made go again, when nothing uses them any more.
        var left = fx.tagsCreated.distinct()
        while (left.isNotEmpty()) {
            val all = port.tags()
            val used = port.notes().flatMap { d -> d.tags.map { it.id } }.toSet()
            val free = left.filter { id -> all.any { it.id == id } && all.none { it.parentId == id } && id !in used }
            if (free.isEmpty()) break
            free.forEach { port.deleteTag(it) }
            left = left - free.toSet()
        }
    }
}
