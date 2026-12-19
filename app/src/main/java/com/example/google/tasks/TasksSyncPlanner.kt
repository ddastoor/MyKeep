package com.example.google.tasks

import com.example.domain.SmartDateParser
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** A checklist item as the Tasks sync sees it. */
data class LocalTaskItem(
    val itemId: String,
    val noteId: String,
    val noteTitle: String,
    val text: String,
    val checked: Boolean,
    /** False for items whose note is trashed, locked in the vault, or no longer a checklist. */
    val syncable: Boolean = true,
)

/** A Google Task in MyKeep's task list, with its due date reduced to yyyy-MM-dd. */
data class RemoteTask(
    val taskId: String,
    val title: String,
    val completed: Boolean,
    val dueDate: String?,
)

/** What a link remembers from the last sync. */
data class TaskLinkState(
    val itemId: String,
    val noteId: String,
    val taskId: String,
    val syncedTitle: String,
    val syncedChecked: Boolean,
    val syncedDue: String?,
)

sealed interface TasksSyncOp {
    /** Make a new Google Task for a dated item. */
    data class CreateTask(val item: LocalTaskItem, val dueDate: String) : TasksSyncOp
    /** Change an existing Google Task; null fields stay as they are. */
    data class UpdateTask(
        val link: TaskLinkState,
        val title: String?,
        val completed: Boolean?,
        val dueDate: String?,
        val newState: TaskLinkState,
    ) : TasksSyncOp
    /** The item was deleted or its note trashed/locked: delete the task and forget the link. */
    data class DeleteTask(val link: TaskLinkState) : TasksSyncOp
    /** The task changed in Google Tasks: copy the change to the checklist item. */
    data class UpdateItem(
        val itemId: String,
        val noteId: String,
        val text: String?,
        val checked: Boolean?,
        val newState: TaskLinkState,
    ) : TasksSyncOp
    /** The task was deleted in Google Tasks: keep the item, forget the link. */
    data class Unlink(val link: TaskLinkState) : TasksSyncOp
    /** A task added in Google Tasks: add it as a checklist item in the inbox note. */
    data class ImportTask(val task: RemoteTask) : TasksSyncOp
}

/**
 * Decides what a Google Tasks sync has to do, without touching the network or the database.
 *
 * Checklist items with a date in their text ("Call the dentist friday 3pm") become tasks in a
 * Google Tasks list named "MyKeep", due on that date. After that each side's changes go to the
 * other: ticking either one ticks both, and renaming either one renames both. The synced* values
 * of each link are the common ancestor: a field changed on only one side takes that side's value;
 * if both sides changed the same field, MyKeep's value wins. Due dates follow the item's text
 * (Google Tasks can't change the words in the item). Tasks added directly to the MyKeep list in
 * Google Tasks are imported as new items.
 */
object TasksSyncPlanner {

    fun plan(
        items: List<LocalTaskItem>,
        links: List<TaskLinkState>,
        remote: List<RemoteTask>,
        dueDateOf: (String) -> String?,
    ): List<TasksSyncOp> {
        val ops = mutableListOf<TasksSyncOp>()
        val itemsById = items.associateBy { it.itemId }
        val remoteById = remote.associateBy { it.taskId }
        val linkedTaskIds = links.map { it.taskId }.toSet()

        for (link in links) {
            val item = itemsById[link.itemId]
            val task = remoteById[link.taskId]
            when {
                item == null || !item.syncable -> {
                    // A task already deleted in Google needs only the link removed.
                    ops += if (task == null) TasksSyncOp.Unlink(link) else TasksSyncOp.DeleteTask(link)
                }
                task == null -> ops += TasksSyncOp.Unlink(link)
                else -> ops += reconcile(link, item, task, dueDateOf)
            }
        }

        val linkedItemIds = links.map { it.itemId }.toSet()
        for (item in items) {
            if (!item.syncable || item.checked || item.itemId in linkedItemIds) continue
            val due = dueDateOf(item.text) ?: continue
            ops += TasksSyncOp.CreateTask(item, due)
        }

        for (task in remote) {
            if (task.taskId in linkedTaskIds || task.completed || task.title.isBlank()) continue
            ops += TasksSyncOp.ImportTask(task)
        }
        return ops
    }

    private fun reconcile(
        link: TaskLinkState,
        item: LocalTaskItem,
        task: RemoteTask,
        dueDateOf: (String) -> String?,
    ): List<TasksSyncOp> {
        val localTitleChanged = item.text != link.syncedTitle
        val remoteTitleChanged = task.title != link.syncedTitle
        val localCheckChanged = item.checked != link.syncedChecked
        val remoteCheckChanged = task.completed != link.syncedChecked

        val title = when {
            localTitleChanged -> item.text
            remoteTitleChanged -> task.title
            else -> item.text
        }
        val checked = when {
            localCheckChanged -> item.checked
            remoteCheckChanged -> task.completed
            else -> item.checked
        }
        // A new date in the item's text moves the task; text without a date leaves it alone.
        val parsedDue = if (localTitleChanged) dueDateOf(item.text) else null
        val due = parsedDue ?: task.dueDate ?: link.syncedDue

        val newState = link.copy(syncedTitle = title, syncedChecked = checked, syncedDue = due)
        val out = mutableListOf<TasksSyncOp>()

        val pushTitle = title != task.title
        val pushChecked = checked != task.completed
        val pushDue = parsedDue != null && parsedDue != task.dueDate
        if (pushTitle || pushChecked || pushDue) {
            out += TasksSyncOp.UpdateTask(
                link = link,
                title = title.takeIf { pushTitle },
                completed = checked.takeIf { pushChecked },
                dueDate = due.takeIf { pushDue },
                newState = newState,
            )
        }
        val pullTitle = title != item.text
        val pullChecked = checked != item.checked
        if (pullTitle || pullChecked) {
            out += TasksSyncOp.UpdateItem(
                itemId = item.itemId,
                noteId = item.noteId,
                text = title.takeIf { pullTitle },
                checked = checked.takeIf { pullChecked },
                newState = newState,
            )
        }
        if (out.isEmpty() && newState != link) {
            // Nothing to send either way, but remember the latest values (e.g. a due date moved in Google).
            out += TasksSyncOp.UpdateItem(item.itemId, item.noteId, null, null, newState)
        }
        return out
    }

    /** The date (yyyy-MM-dd, local time) written in [text], or null if it has none. */
    fun dueDateFromText(
        text: String,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String? {
        val match = SmartDateParser.parse(text, nowMillis, timeZone) ?: return null
        val cal = Calendar.getInstance(timeZone, Locale.US).apply { timeInMillis = match.triggerAtMillis }
        return String.format(
            Locale.US, "%04d-%02d-%02d",
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
        )
    }

    /** Google Tasks wants an RFC 3339 timestamp; it keeps only the date. */
    fun toRfc3339(date: String): String = "${date}T00:00:00.000Z"

    /** The yyyy-MM-dd part of a Google Tasks due timestamp. */
    fun fromRfc3339(due: String?): String? = due?.takeIf { it.length >= 10 }?.substring(0, 10)
}
