package com.example

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteContactEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.google.GoogleAppsSettings
import com.example.google.NoteDeepLink
import com.example.google.assistant.AssistantActions
import com.example.google.contacts.ContactMentions
import com.example.google.docs.NoteHtml
import com.example.google.gmail.GmailCapture
import com.example.google.tasks.GoogleTasksApi
import com.example.google.tasks.GoogleTasksSync
import com.example.google.tasks.LocalTaskItem
import com.example.google.tasks.RemoteTask
import com.example.google.tasks.TaskDto
import com.example.google.tasks.TaskLinkState
import com.example.google.tasks.TaskListDto
import com.example.google.tasks.TaskListsPage
import com.example.google.tasks.TasksPage
import com.example.google.tasks.TasksSyncOp
import com.example.google.tasks.TasksSyncPlanner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GoogleAppsIntegrationTest {

    // ---------- Google Tasks planner ----------

    private val due: (String) -> String? = { text -> if (text.contains("friday")) "2026-12-25" else null }

    private fun item(id: String, text: String, checked: Boolean = false, syncable: Boolean = true) =
        LocalTaskItem(id, "n1", "Errands", text, checked, syncable)

    private fun link(id: String, task: String, title: String, checked: Boolean = false, dueDate: String? = "2026-12-25") =
        TaskLinkState(id, "n1", task, title, checked, dueDate)

    @Test
    fun `dated unchecked items become tasks, undated and checked ones do not`() {
        val ops = TasksSyncPlanner.plan(
            items = listOf(item("a", "Dentist friday"), item("b", "Milk"), item("c", "Gym friday", checked = true)),
            links = emptyList(), remote = emptyList(), dueDateOf = due,
        )
        assertEquals(listOf("a"), ops.filterIsInstance<TasksSyncOp.CreateTask>().map { it.item.itemId })
        assertEquals("2026-12-25", (ops.single() as TasksSyncOp.CreateTask).dueDate)
    }

    @Test
    fun `ticking a task in Google ticks the item, ticking the item ticks the task`() {
        val fromGoogle = TasksSyncPlanner.plan(
            listOf(item("a", "Dentist friday")),
            listOf(link("a", "t1", "Dentist friday")),
            listOf(RemoteTask("t1", "Dentist friday", completed = true, dueDate = "2026-12-25")),
            due,
        ).single() as TasksSyncOp.UpdateItem
        assertEquals(true, fromGoogle.checked)
        assertNull(fromGoogle.text)

        val fromMyKeep = TasksSyncPlanner.plan(
            listOf(item("a", "Dentist friday", checked = true)),
            listOf(link("a", "t1", "Dentist friday")),
            listOf(RemoteTask("t1", "Dentist friday", completed = false, dueDate = "2026-12-25")),
            due,
        ).single() as TasksSyncOp.UpdateTask
        assertEquals(true, fromMyKeep.completed)
        assertNull(fromMyKeep.title)
    }

    @Test
    fun `a rename on each side goes to the other, MyKeep wins when both changed`() {
        val renamedInGoogle = TasksSyncPlanner.plan(
            listOf(item("a", "Dentist friday")),
            listOf(link("a", "t1", "Dentist friday")),
            listOf(RemoteTask("t1", "Dentist friday 4pm", false, "2026-12-25")),
            due,
        ).single() as TasksSyncOp.UpdateItem
        assertEquals("Dentist friday 4pm", renamedInGoogle.text)

        val both = TasksSyncPlanner.plan(
            listOf(item("a", "Dentist friday at 3")),
            listOf(link("a", "t1", "Dentist friday")),
            listOf(RemoteTask("t1", "Dentist (moved)", false, "2026-12-25")),
            due,
        )
        val push = both.filterIsInstance<TasksSyncOp.UpdateTask>().single()
        assertEquals("Dentist friday at 3", push.title)
        assertTrue(both.none { it is TasksSyncOp.UpdateItem })
    }

    @Test
    fun `deleting either side removes the link, and the task when the item went away`() {
        val ops = TasksSyncPlanner.plan(
            items = listOf(item("a", "Dentist friday"), item("b", "Call mom friday", syncable = false)),
            links = listOf(link("a", "t1", "Dentist friday"), link("b", "t2", "Call mom friday"), link("gone", "t3", "Old friday")),
            remote = listOf(RemoteTask("t2", "Call mom friday", false, null), RemoteTask("t3", "Old friday", false, null)),
            dueDateOf = due,
        )
        assertTrue(ops.contains(TasksSyncOp.Unlink(link("a", "t1", "Dentist friday"))))
        assertEquals(setOf("t2", "t3"), ops.filterIsInstance<TasksSyncOp.DeleteTask>().map { it.link.taskId }.toSet())
    }

    @Test
    fun `tasks added in Google Tasks are imported, finished ones are not`() {
        val ops = TasksSyncPlanner.plan(
            emptyList(), emptyList(),
            listOf(RemoteTask("x", "Buy stamps", false, null), RemoteTask("y", "Done thing", true, null)),
            due,
        )
        assertEquals(listOf("x"), ops.filterIsInstance<TasksSyncOp.ImportTask>().map { it.task.taskId })
    }

    @Test
    fun `a synced pair with no changes needs nothing`() {
        val ops = TasksSyncPlanner.plan(
            listOf(item("a", "Dentist friday")),
            listOf(link("a", "t1", "Dentist friday")),
            listOf(RemoteTask("t1", "Dentist friday", false, "2026-12-25")),
            due,
        )
        assertTrue(ops.isEmpty())
    }

    @Test
    fun `due dates come from the item's text in local time`() {
        val tz = TimeZone.getTimeZone("America/Los_Angeles")
        val now = Calendar.getInstance(tz).apply { set(2026, Calendar.DECEMBER, 19, 10, 0, 0) }.timeInMillis
        assertEquals("2026-12-24", TasksSyncPlanner.dueDateFromText("Renew passport dec 24", now, tz))
        assertNull(TasksSyncPlanner.dueDateFromText("Milk", now, tz))
        assertEquals("2026-12-24", TasksSyncPlanner.fromRfc3339(TasksSyncPlanner.toRfc3339("2026-12-24")))
    }

    // ---------- Google Tasks sync against a fake API and a real database ----------

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        repository = NotesRepository(db.dao())
    }

    @After
    fun tearDown() = db.close()

    private class FakeTasksApi : GoogleTasksApi {
        val lists = mutableListOf<TaskListDto>()
        val tasks = linkedMapOf<String, TaskDto>()
        private var next = 0
        override suspend fun listTaskLists(bearer: String, maxResults: Int, pageToken: String?) =
            Response.success(TaskListsPage(lists.toList()))
        override suspend fun createTaskList(bearer: String, list: TaskListDto): Response<TaskListDto> {
            val created = list.copy(id = "list${lists.size}")
            lists += created
            return Response.success(created)
        }
        override suspend fun listTasks(
            bearer: String, listId: String, showCompleted: Boolean, showHidden: Boolean,
            showDeleted: Boolean, maxResults: Int, pageToken: String?,
        ) = Response.success(TasksPage(tasks.values.toList()))
        override suspend fun insertTask(bearer: String, listId: String, task: TaskDto): Response<TaskDto> {
            val created = task.copy(id = "t${next++}")
            tasks[created.id!!] = created
            return Response.success(created)
        }
        override suspend fun patchTask(bearer: String, listId: String, taskId: String, task: TaskDto): Response<TaskDto> {
            val old = tasks.getValue(taskId)
            val updated = old.copy(title = task.title ?: old.title, status = task.status ?: old.status, due = task.due ?: old.due)
            tasks[taskId] = updated
            return Response.success(updated)
        }
        override suspend fun deleteTask(bearer: String, listId: String, taskId: String): Response<Unit> {
            tasks.remove(taskId)
            return Response.success(Unit)
        }
    }

    @Test
    fun `sync sends dated items, pulls ticks back, and imports new tasks`() = runBlocking {
        val settings = GoogleAppsSettings(context)
        settings.setTasksListId(null)
        settings.setTasksInboxNoteId(null)
        val api = FakeTasksApi()
        val noteId = repository.createNote(
            title = "Errands",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Pay rent tomorrow", false), ChecklistSnapshotItem("Bread", false)),
        )
        val sync = GoogleTasksSync(db.dao(), repository, settings, api)

        val first = sync.sync("token").getOrThrow()
        assertEquals(1, first.created)
        assertEquals("MyKeep", api.lists.single().title)
        val task = api.tasks.values.single()
        assertEquals("Pay rent tomorrow", task.title)
        assertEquals("needsAction", task.status)

        // Tick it in Google Tasks and add a task there.
        api.tasks[task.id!!] = task.copy(status = "completed")
        api.tasks["new"] = TaskDto(id = "new", title = "Buy stamps", status = "needsAction")
        val second = sync.sync("token").getOrThrow()
        assertEquals(1, second.updatedLocal)
        assertEquals(1, second.imported)
        val items = repository.getNoteOnce(noteId)!!.sortedChecklist
        assertTrue(items.first { it.text == "Pay rent tomorrow" }.isChecked)
        val inbox = repository.getAllNotesOnce().single { it.note.title == GoogleTasksSync.INBOX_TITLE }
        assertEquals(listOf("Buy stamps"), inbox.sortedChecklist.map { it.text })

        // Deleting the note's items deletes the task.
        repository.saveNoteEdits(repository.getNoteOnce(noteId)!!.note, emptyList(), recordVersion = false)
        sync.sync("token").getOrThrow()
        assertFalse(api.tasks.containsKey(task.id))
        assertTrue(api.tasks.containsKey("new"))
    }

    // ---------- Hey Google ----------

    private fun note(title: String, type: String = NoteType.CHECKLIST, locked: Boolean = false, updated: Long = 1L) =
        NoteEntity(title = title, noteType = type, isLocked = locked, updatedAt = updated)

    @Test
    fun `spoken list names match note titles`() {
        val notes = listOf(note("Groceries"), note("Grocery ideas", NoteType.TEXT), note("Packing list"), note("Secret plan", locked = true))
        assertEquals("Groceries", AssistantActions.findNote(notes, "my grocery list", preferChecklist = true)?.title)
        assertEquals("Packing list", AssistantActions.findNote(notes, "packing", preferChecklist = true)?.title)
        assertNull(AssistantActions.findNote(notes, "secret plan", preferChecklist = false))
        assertNull(AssistantActions.findNote(notes, "taxes", preferChecklist = false))
        assertEquals(listOf("Milk", "Eggs", "Bread"), AssistantActions.splitItems("milk, eggs and bread"))
        assertEquals("Packing list", AssistantActions.titleFor("packing"))
    }

    @Test
    fun `adding by voice appends to the matching list or creates one`() = runBlocking {
        val id = repository.createNote(title = "Groceries", noteType = NoteType.CHECKLIST)
        val added = AssistantActions.addToList(repository, "grocery list", "milk and eggs")
        assertEquals(id, added.noteId)
        assertEquals(listOf("Milk", "Eggs"), repository.getNoteOnce(id)!!.sortedChecklist.map { it.text })

        val created = AssistantActions.addToList(repository, "hardware store", "screws")
        val note = repository.getNoteOnce(created.noteId!!)!!
        assertEquals("Hardware store list", note.note.title)
        assertEquals(listOf("Screws"), note.sortedChecklist.map { it.text })
    }

    // ---------- Contacts ----------

    @Test
    fun `typed mentions of known people are found, first names only when unique`() {
        val known = listOf(
            NoteContactEntity("n1", "k1", "Shehnaz Dastoor", "+91 98200 00000"),
            NoteContactEntity("n2", "k2", "Sam Lee", ""),
            NoteContactEntity("n3", "k3", "Sam Ortiz", ""),
        )
        assertEquals(listOf("k1"), ContactMentions.findKnownMentions("Lunch with @Shehnaz on sunday", known).map { it.contactKey })
        assertTrue(ContactMentions.findKnownMentions("Ask @Sam", known).isEmpty())
        assertEquals(listOf("k3"), ContactMentions.findKnownMentions("Ask @sam ortiz.", known).map { it.contactKey })
        assertEquals("919820000000", ContactMentions.whatsAppDigits("+91 98200 00000"))
        assertEquals("Hi @Sam Lee", ContactMentions.appendMention("Hi", "Sam Lee"))
        assertEquals("Hi @Sam Lee", ContactMentions.appendMention("Hi @Sam Lee", "Sam Lee"))
    }

    @Test
    fun `saving a note links people already known by @name`() = runBlocking {
        val first = repository.createNote(title = "Trip")
        db.dao().upsertNoteContact(NoteContactEntity(first, "k1", "Shehnaz Dastoor", "+15550100"))
        val second = repository.createNote(title = "Gift ideas")
        val note = repository.getNoteOnce(second)!!.note
        repository.saveNoteEdits(note.copy(body = "Ask @Shehnaz Dastoor"), emptyList(), recordVersion = false)
        val linked = db.dao().observeContactsForNote(second).first()
        assertEquals(listOf("k1"), linked.map { it.contactKey })
        assertEquals("+15550100", linked.single().phone)
    }

    // ---------- Docs, Gmail, deep links ----------

    @Test
    fun `notes become formatted HTML with a link back`() {
        val html = NoteHtml.markdownToHtml("# Plan\n- [x] Book flights\n- Pack **light**\n1. One\n> Quote <b>")
        assertTrue(html.contains("<h2>Plan</h2>"))
        assertTrue(html.contains("&#9745; <s>Book flights</s>"))
        assertTrue(html.contains("<li>Pack <b>light</b></li>"))
        assertTrue(html.contains("<ol><li>One</li></ol>"))
        assertTrue(html.contains("<blockquote>Quote &lt;b&gt;</blockquote>"))
        assertEquals("<a href=\"https://x.y/?a=1&amp;b=2\">site</a>", NoteHtml.inline("[site](https://x.y/?a=1&b=2)"))
    }

    @Test
    fun `gmail captures link to a search for the email`() {
        assertEquals("subject:\"Flight confirmation\"", GmailCapture.searchQuery("Fwd: Flight confirmation", "x"))
        assertEquals("\"Your booking ABC123 is confirmed for Friday the\"", GmailCapture.searchQuery(null, "Your booking ABC123 is confirmed for Friday the 25th"))
        assertNull(GmailCapture.searchQuery(null, "hi"))
        assertTrue(GmailCapture.isFromGmail("com.google.android.gm", null))
        assertFalse(GmailCapture.isFromGmail("com.android.chrome", null))
    }

    @Test
    fun `mykeep note links round-trip`() {
        val uri = NoteDeepLink.uriFor("abc-123")
        assertEquals("mykeep://note/abc-123", uri)
        assertEquals("abc-123", NoteDeepLink.noteIdFrom(Uri.parse(uri)))
        assertNull(NoteDeepLink.noteIdFrom(Uri.parse("https://example.com/note/abc")))
    }
}
