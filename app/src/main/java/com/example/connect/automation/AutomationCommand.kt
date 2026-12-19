package com.example.connect.automation

/**
 * The broadcast intents that Tasker, Home Assistant, MacroDroid, Automate and similar apps can send
 * to create or add to notes. Every intent must carry the secret token shown in Connected apps.
 *
 * Home Assistant splits `intent_extras` on commas and colons, so list extras also accept `;` or `|`
 * between entries.
 */
object AutomationContract {
    const val ACTION_CREATE_NOTE = "com.mykeep.action.CREATE_NOTE"
    const val ACTION_APPEND_TO_NOTE = "com.mykeep.action.APPEND_TO_NOTE"

    const val EXTRA_TOKEN = "token"
    const val EXTRA_TITLE = "title"
    const val EXTRA_TEXT = "text"
    const val EXTRA_ITEMS = "items"
    const val EXTRA_CHECKLIST = "checklist"
    const val EXTRA_TAGS = "tags"
    const val EXTRA_COLOR = "color"
    const val EXTRA_PINNED = "pinned"
    const val EXTRA_NOTE_ID = "note_id"
    const val EXTRA_NOTE_TITLE = "note_title"
    const val EXTRA_CREATE_IF_MISSING = "create_if_missing"

    /** Result codes set on ordered broadcasts (Tasker's "Send Intent" reads them back). */
    const val RESULT_OK = 1
    const val RESULT_DISABLED = 2
    const val RESULT_BAD_TOKEN = 3
    const val RESULT_INVALID = 4
    const val RESULT_NOT_FOUND = 5

    val COLORS = setOf("DEFAULT", "RED", "ORANGE", "YELLOW", "GREEN", "TEAL", "BLUE", "PURPLE", "PINK", "BROWN", "GRAY")
}

sealed interface AutomationCommand {
    data class CreateNote(
        val title: String,
        val text: String,
        val items: List<String>,
        val asChecklist: Boolean,
        val tagPaths: List<String>,
        val colorKey: String,
        val pinned: Boolean,
    ) : AutomationCommand

    data class AppendToNote(
        val noteId: String?,
        val noteTitle: String?,
        val text: String,
        val items: List<String>,
        val createIfMissing: Boolean,
    ) : AutomationCommand
}

object AutomationParser {

    /** Splits a list extra on new lines, `;` or `|`. Commas are kept so items like "Milk, 2%" work. */
    fun splitList(raw: String?): List<String> =
        raw.orEmpty().split('\n', ';', '|').map { it.trim() }.filter { it.isNotEmpty() }

    private fun Any?.asText(): String? = when (this) {
        null -> null
        is String -> this
        is Array<*> -> joinToString("\n") { it.toString() }
        is Collection<*> -> joinToString("\n") { it.toString() }
        else -> toString()
    }

    private fun Any?.asBool(): Boolean? = when (this) {
        is Boolean -> this
        is String -> when (trim().lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> null
        }
        is Number -> toInt() != 0
        else -> null
    }

    /**
     * Turns an intent action and its extras into a command, or explains what is missing.
     * Extras are passed as a plain map so the parser can be tested without Android.
     */
    fun parse(action: String?, extras: Map<String, Any?>): Result<AutomationCommand> {
        val text = extras[AutomationContract.EXTRA_TEXT].asText()?.trim().orEmpty()
        val items = splitList(extras[AutomationContract.EXTRA_ITEMS].asText())
        return when (action) {
            AutomationContract.ACTION_CREATE_NOTE -> {
                val title = extras[AutomationContract.EXTRA_TITLE].asText()?.trim().orEmpty()
                if (title.isEmpty() && text.isEmpty() && items.isEmpty()) {
                    return Result.failure(IllegalArgumentException("Give a title, text or items for the new note."))
                }
                val color = extras[AutomationContract.EXTRA_COLOR].asText()?.trim()?.uppercase()
                    ?.takeIf { it in AutomationContract.COLORS } ?: "DEFAULT"
                Result.success(
                    AutomationCommand.CreateNote(
                        title = title,
                        text = text,
                        items = items,
                        asChecklist = extras[AutomationContract.EXTRA_CHECKLIST].asBool() ?: items.isNotEmpty(),
                        tagPaths = splitList(extras[AutomationContract.EXTRA_TAGS].asText()),
                        colorKey = color,
                        pinned = extras[AutomationContract.EXTRA_PINNED].asBool() ?: false,
                    )
                )
            }
            AutomationContract.ACTION_APPEND_TO_NOTE -> {
                val noteId = extras[AutomationContract.EXTRA_NOTE_ID].asText()?.trim()?.takeIf { it.isNotEmpty() }
                val noteTitle = (extras[AutomationContract.EXTRA_NOTE_TITLE] ?: extras[AutomationContract.EXTRA_TITLE])
                    .asText()?.trim()?.takeIf { it.isNotEmpty() }
                when {
                    noteId == null && noteTitle == null ->
                        Result.failure(IllegalArgumentException("Say which note to add to with note_id or note_title."))
                    text.isEmpty() && items.isEmpty() ->
                        Result.failure(IllegalArgumentException("Give text or items to add."))
                    else -> Result.success(
                        AutomationCommand.AppendToNote(
                            noteId = noteId,
                            noteTitle = noteTitle,
                            text = text,
                            items = items,
                            createIfMissing = extras[AutomationContract.EXTRA_CREATE_IF_MISSING].asBool() ?: true,
                        )
                    )
                }
            }
            else -> Result.failure(IllegalArgumentException("Unknown action: $action"))
        }
    }

    /** Compares tokens in constant time. */
    fun tokenMatches(expected: String, given: String?): Boolean {
        if (expected.isEmpty() || given == null) return false
        val a = expected.toByteArray()
        val b = given.trim().toByteArray()
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }
}
