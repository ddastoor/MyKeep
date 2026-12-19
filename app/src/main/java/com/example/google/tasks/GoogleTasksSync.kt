package com.example.google.tasks

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.GoogleTaskLinkEntity
import com.example.data.local.MyKeepDao
import com.example.data.local.NoteType
import com.example.data.repository.NotesRepository
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAppsSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.Response

/** What a sync did, for the settings screen. */
data class TasksSyncReport(
    val created: Int = 0,
    val updatedRemote: Int = 0,
    val updatedLocal: Int = 0,
    val imported: Int = 0,
    val deleted: Int = 0,
) {
    val summary: String
        get() {
            val parts = buildList {
                if (created > 0) add("$created sent to Google Tasks")
                if (updatedRemote > 0) add("$updatedRemote updated in Google Tasks")
                if (updatedLocal > 0) add("$updatedLocal updated from Google Tasks")
                if (imported > 0) add("$imported added from Google Tasks")
                if (deleted > 0) add("$deleted removed")
            }
            return if (parts.isEmpty()) "Up to date" else parts.joinToString(", ")
        }
}

class TasksApiException(message: String) : Exception(message)

/**
 * Two-way sync between dated checklist items and a Google Tasks list named "MyKeep".
 * [TasksSyncPlanner] decides what to do; this class talks to Google and the database.
 */
class GoogleTasksSync(
    private val dao: MyKeepDao,
    private val repository: NotesRepository,
    private val settings: GoogleAppsSettings,
    private val api: GoogleTasksApi = GoogleTasksApi.create(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun sync(token: String): Result<TasksSyncReport> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val bearer = "Bearer $token"
                val listId = ensureTaskList(bearer)
                val remote = fetchTasks(bearer, listId)
                val links = dao.getGoogleTaskLinks()
                val items = localItems()
                val ops = TasksSyncPlanner.plan(
                    items = items,
                    links = links.map { it.toState() },
                    remote = remote.mapNotNull { it.toRemote() },
                    dueDateOf = { TasksSyncPlanner.dueDateFromText(it, now()) },
                )
                val report = apply(bearer, listId, ops, links.associateBy { it.itemId })
                settings.recordTasksSync(now(), report.summary)
                report
            }.onFailure { err ->
                settings.recordTasksSync(now(), "Failed: ${err.message}")
            }
        }
    }

    /** Stops syncing and forgets every link; tasks already in Google stay there. */
    suspend fun disconnect() {
        dao.clearGoogleTaskLinks()
        settings.setTasksSyncEnabled(false)
    }

    private suspend fun localItems(): List<LocalTaskItem> =
        dao.getAllNotesWithDetailsOnce().flatMap { details ->
            val note = details.note
            val syncable = note.noteType == NoteType.CHECKLIST && !note.isTrashed && !note.isPrivate
            details.checklistItems.map { item ->
                LocalTaskItem(
                    itemId = item.id,
                    noteId = note.id,
                    noteTitle = note.title,
                    text = item.text,
                    checked = item.isChecked,
                    syncable = syncable && item.text.isNotBlank(),
                )
            }
        }

    private suspend fun apply(
        bearer: String,
        listId: String,
        ops: List<TasksSyncOp>,
        linksByItem: Map<String, GoogleTaskLinkEntity>,
    ): TasksSyncReport {
        var report = TasksSyncReport()
        val touchedNotes = mutableSetOf<String>()
        for (op in ops) {
            when (op) {
                is TasksSyncOp.CreateTask -> {
                    val created = api.insertTask(
                        bearer, listId,
                        TaskDto(
                            title = op.item.text,
                            notes = op.item.noteTitle.takeIf { it.isNotBlank() }?.let { "From MyKeep note: $it" },
                            status = GoogleTasksApi.STATUS_OPEN,
                            due = TasksSyncPlanner.toRfc3339(op.dueDate),
                        ),
                    ).bodyOrThrow()
                    val taskId = created.id ?: continue
                    dao.upsertGoogleTaskLinks(
                        listOf(
                            GoogleTaskLinkEntity(
                                itemId = op.item.itemId, noteId = op.item.noteId, taskListId = listId, taskId = taskId,
                                syncedTitle = op.item.text, syncedChecked = false, syncedDue = op.dueDate, syncedAt = now(),
                            )
                        )
                    )
                    report = report.copy(created = report.created + 1)
                }
                is TasksSyncOp.UpdateTask -> {
                    api.patchTask(
                        bearer, linksByItem[op.link.itemId]?.taskListId ?: listId, op.link.taskId,
                        TaskDto(
                            title = op.title,
                            status = op.completed?.let { if (it) GoogleTasksApi.STATUS_DONE else GoogleTasksApi.STATUS_OPEN },
                            due = op.dueDate?.let(TasksSyncPlanner::toRfc3339),
                        ),
                    ).bodyOrThrow()
                    saveState(op.newState, linksByItem, listId)
                    report = report.copy(updatedRemote = report.updatedRemote + 1)
                }
                is TasksSyncOp.UpdateItem -> {
                    if (op.text != null || op.checked != null) {
                        val item = dao.getChecklistItemsByIds(listOf(op.itemId)).firstOrNull()
                        if (item != null) {
                            dao.upsertChecklistItem(
                                item.copy(text = op.text ?: item.text, isChecked = op.checked ?: item.isChecked)
                            )
                            touchedNotes += op.noteId
                            report = report.copy(updatedLocal = report.updatedLocal + 1)
                        }
                    }
                    saveState(op.newState, linksByItem, listId)
                }
                is TasksSyncOp.DeleteTask -> {
                    val res = api.deleteTask(bearer, linksByItem[op.link.itemId]?.taskListId ?: listId, op.link.taskId)
                    if (!res.isSuccessful && res.code() != 404 && res.code() != 410) res.bodyOrThrow()
                    dao.deleteGoogleTaskLinks(listOf(op.link.itemId))
                    report = report.copy(deleted = report.deleted + 1)
                }
                is TasksSyncOp.Unlink -> dao.deleteGoogleTaskLinks(listOf(op.link.itemId))
                is TasksSyncOp.ImportTask -> {
                    val noteId = inboxNoteId()
                    val existing = dao.getNoteByIdOnce(noteId)?.checklistItems.orEmpty()
                    val item = ChecklistItemEntity(
                        noteId = noteId,
                        text = op.task.title,
                        isChecked = op.task.completed,
                        sortOrder = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1,
                    )
                    dao.upsertChecklistItem(item)
                    dao.upsertGoogleTaskLinks(
                        listOf(
                            GoogleTaskLinkEntity(
                                itemId = item.id, noteId = noteId, taskListId = listId, taskId = op.task.taskId,
                                syncedTitle = op.task.title, syncedChecked = op.task.completed,
                                syncedDue = op.task.dueDate, syncedAt = now(),
                            )
                        )
                    )
                    touchedNotes += noteId
                    report = report.copy(imported = report.imported + 1)
                }
            }
        }
        touchedNotes.forEach { dao.touchNote(it, now()) }
        return report
    }

    private suspend fun saveState(state: TaskLinkState, linksByItem: Map<String, GoogleTaskLinkEntity>, listId: String) {
        val old = linksByItem[state.itemId]
        dao.upsertGoogleTaskLinks(
            listOf(
                GoogleTaskLinkEntity(
                    itemId = state.itemId, noteId = state.noteId, taskListId = old?.taskListId ?: listId,
                    taskId = state.taskId, syncedTitle = state.syncedTitle, syncedChecked = state.syncedChecked,
                    syncedDue = state.syncedDue, syncedAt = now(),
                )
            )
        )
    }

    /** The checklist note that tasks added in Google Tasks go into; created when first needed. */
    private suspend fun inboxNoteId(): String {
        val saved = settings.current().tasksInboxNoteId
        val note = saved?.let { dao.getNoteByIdOnce(it)?.note }
        if (note != null && !note.isTrashed && note.noteType == NoteType.CHECKLIST) return note.id
        val id = repository.createNote(title = INBOX_TITLE, noteType = NoteType.CHECKLIST)
        settings.setTasksInboxNoteId(id)
        return id
    }

    private suspend fun ensureTaskList(bearer: String): String {
        val saved = settings.current().tasksListId
        val lists = mutableListOf<TaskListDto>()
        var page: String? = null
        do {
            val res = api.listTaskLists(bearer, pageToken = page).bodyOrThrow()
            lists += res.items.orEmpty()
            page = res.nextPageToken
        } while (page != null)
        val existing = lists.firstOrNull { it.id == saved } ?: lists.firstOrNull { it.title == LIST_TITLE }
        val id = existing?.id ?: api.createTaskList(bearer, TaskListDto(title = LIST_TITLE)).bodyOrThrow().id
            ?: throw TasksApiException("Google Tasks didn't create the MyKeep list.")
        if (id != saved) {
            // A different list means the old links point nowhere.
            if (saved != null) dao.clearGoogleTaskLinks()
            settings.setTasksListId(id)
        }
        return id
    }

    private suspend fun fetchTasks(bearer: String, listId: String): List<TaskDto> {
        val out = mutableListOf<TaskDto>()
        var page: String? = null
        do {
            val res = api.listTasks(bearer, listId, pageToken = page).bodyOrThrow()
            out += res.items.orEmpty()
            page = res.nextPageToken
        } while (page != null)
        return out.filter { it.deleted != true }
    }

    private fun <T> Response<T>.bodyOrThrow(): T {
        if (isSuccessful) {
            @Suppress("UNCHECKED_CAST")
            return body() ?: (Unit as T)
        }
        throw TasksApiException(GoogleApiAuth.explainHttpError("Google Tasks", code(), errorBody()?.string()))
    }

    companion object {
        const val LIST_TITLE = "MyKeep"
        const val INBOX_TITLE = "Google Tasks"
        private val mutex = Mutex()

        private fun GoogleTaskLinkEntity.toState() =
            TaskLinkState(itemId, noteId, taskId, syncedTitle, syncedChecked, syncedDue)

        private fun TaskDto.toRemote(): RemoteTask? {
            val taskId = id ?: return null
            return RemoteTask(
                taskId = taskId,
                title = title.orEmpty(),
                completed = status == GoogleTasksApi.STATUS_DONE,
                dueDate = TasksSyncPlanner.fromRfc3339(due),
            )
        }
    }
}
