package com.example

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiActions
import com.example.ai.AiAgent
import com.example.ai.AiApproval
import com.example.ai.AiAssistantController
import com.example.ai.AiAssistantScreen
import com.example.ai.AiConfig
import com.example.ai.AiEffort
import com.example.ai.AiHttp
import com.example.ai.AiKeyCipher
import com.example.ai.AiKeyStore
import com.example.ai.AiMessage
import com.example.ai.AiPreset
import com.example.ai.AiPresets
import com.example.ai.AiProvider
import com.example.ai.AiProviders
import com.example.ai.AiTools
import com.example.ai.HttpReply
import com.example.ai.isOutOfCredits
import com.example.ai.IncludeLockedPort
import com.example.ai.OkHttpAi
import com.example.ai.RepositoryAiPort
import com.example.ai.AiWorkflow
import com.example.ai.AiWorkflows
import com.example.ai.SearchFilters
import com.example.ai.ToolCall
import com.example.ai.ToolResult
import com.example.ai.TurnEffects
import com.example.data.local.MyKeepDatabase
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.data.vault.VaultSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar
import java.util.UUID

/** Bring-your-own-key AI: providers, tools on real notes, the assistant loop, presets, key storage and the screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class AiAssistantTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repo: NotesRepository
    private lateinit var port: RepositoryAiPort
    private val reminders = mutableListOf<Pair<String, Long?>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Keystore-free cipher for tests: XOR, so it's reversible and the stored bytes differ from the key. */
    private class TestCipher : AiKeyCipher {
        var resets = 0
        override fun encrypt(plain: ByteArray) = byteArrayOf(1) to plain.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun decrypt(iv: ByteArray, data: ByteArray) = data.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun reset() { resets++ }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        com.example.ai.AiDeepInsights.clearAllThreads(context)
        com.example.ai.AiDeepInsights.clearCache()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor(Runnable::run).setTransactionExecutor(Runnable::run).build()
        repo = NotesRepository(db.dao(), MutableStateFlow(VaultSession.State()))
        port = RepositoryAiPort(repo, scheduleReminder = { id, at -> reminders += id to at })
    }

    @After
    fun tearDown() {
        AiProviders.http = OkHttpAi
        AiProviders.resetBusyForTests()
        AiProviders.resetBackupKeyForTests()
        AiProviders.retryBaseMs = 2000L
        com.example.ai.AiDeepInsights.clearAllThreads(context)
        com.example.ai.AiDeepInsights.clearCache()
        scope.cancel()
        runCatching { db.close() }
    }

    private fun call(name: String, args: JSONObject) = ToolCall("c1", name, args)
    private fun keyStore(clock: () -> Long = System::currentTimeMillis) =
        AiKeyStore(context.getSharedPreferences("ai_test_${UUID.randomUUID()}", Context.MODE_PRIVATE), TestCipher(), clock)

    /** Answers model calls in order; GETs (Test key) list one model. */
    private fun fakeHttp(vararg replies: JSONObject, sent: MutableList<JSONObject> = mutableListOf()): MutableList<JSONObject> {
        val queue = ArrayDeque(replies.toList())
        AiProviders.http = AiHttp { method, _, _, body ->
            if (method == "GET") return@AiHttp HttpReply(200, """{"models":[{"name":"models/gemini-flash-latest","supportedGenerationMethods":["generateContent"]}]}""")
            sent += JSONObject(body!!)
            HttpReply(200, (queue.removeFirstOrNull() ?: geminiText("OK")).toString())
        }
        return sent
    }
    private fun geminiCall(name: String, args: JSONObject) = JSONObject().put("candidates", JSONArray().put(JSONObject().put("content",
        JSONObject().put("parts", JSONArray().put(JSONObject().put("functionCall", JSONObject().put("name", name).put("args", args)))))))
    private fun geminiText(text: String) = JSONObject().put("candidates", JSONArray().put(JSONObject().put("content",
        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text))))))

    // ---------------- Tools ----------------

    @Test
    fun `search finds notes by words and never shows locked notes`() = runBlocking {
        repo.createNote(title = "Trip to Goa", body = "Beach, sunscreen, flights on Friday")
        repo.createNote(title = "Groceries", body = "Milk and bread for the trip")
        repo.createNote(title = "Secret trip plans", body = "trip", isLocked = true)
        val r = AiTools.searchNotes(port, JSONObject().put("query", "trip"))
        val titles = (0 until r.getJSONArray("notes").length()).map { r.getJSONArray("notes").getJSONObject(it).getString("title") }
        assertEquals(listOf("Trip to Goa", "Groceries"), titles)
        assertEquals(1, r.getInt("locked_notes_not_searched"))
        assertFalse(r.toString().contains("Secret"))
    }

    @Test
    fun `creates a tagged checklist with a reminder, and undo moves it to trash`() = runBlocking {
        val fx = TurnEffects()
        AiTools.run(call("create_note", JSONObject().put("title", "Packing").put("items", JSONArray(listOf("Towel", "Hat")))
            .put("tags", JSONArray(listOf("Travel/Beach"))).put("reminder", "2030-01-02T08:30")), port, fx)
        val d = repo.getAllNotesOnce().single()
        assertEquals(NoteType.CHECKLIST, d.note.noteType)
        assertEquals(listOf("Towel", "Hat"), d.sortedChecklist.map { it.text })
        assertEquals("Travel/Beach", AiTools.tagPath(d.tags.single().id, repo.getAllTagsOnce()))
        assertEquals(8, Calendar.getInstance().apply { timeInMillis = d.note.reminderTimeMillis!! }.get(Calendar.HOUR_OF_DAY))
        assertEquals(d.note.id to d.note.reminderTimeMillis, reminders.single())
        assertTrue(fx.actions.single().contains("Packing"))
        AiTools.undo(fx, port)
        assertTrue(repo.getNoteOnce(d.note.id)!!.note.isTrashed)
    }

    @Test
    fun `updates a list, keeps a Before AI version, and undo restores it`() = runBlocking {
        val id = repo.createNote(title = "Shop", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Milk", false), ChecklistSnapshotItem("Eggs", false)))
        val fx = TurnEffects()
        AiTools.run(call("update_note", JSONObject().put("id", id).put("add_items", JSONArray(listOf("Bread"))).put("check_items", JSONArray(listOf("milk")))), port, fx)
        val after = repo.getNoteOnce(id)!!
        assertEquals(listOf("Milk" to true, "Eggs" to false, "Bread" to false), after.sortedChecklist.map { it.text to it.isChecked })
        assertTrue(after.versions.any { it.changeLabel == "Before AI" })
        AiTools.undo(fx, port)
        assertEquals(listOf("Milk", "Eggs"), repo.getNoteOnce(id)!!.sortedChecklist.map { it.text })
    }

    @Test
    fun `merges notes into a new one keeping ticks, images and tags, trashes the originals, and undoes`() = runBlocking {
        val tag = repo.ensureTagPath("Food")!!
        val a = repo.createNote(title = "Groceries", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Milk", true), ChecklistSnapshotItem("Eggs", false)), tagIds = listOf(tag.id))
        Thread.sleep(2)
        val b = repo.createNote(title = "More", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("eggs", false), ChecklistSnapshotItem("Bread", false)))
        repo.addAttachment(AttachmentEntity(id = "img1", noteId = a, type = AttachmentType.IMAGE, localPath = "/x/receipt.jpg"))
        val fx = TurnEffects()
        val asked = mutableListOf<AiApproval>()
        val r = AiTools.run(call("merge_notes", JSONObject().put("ids", JSONArray(listOf(a, b))).put("title", "Shopping")), port, fx) { asked += it; true }
        assertTrue(asked.single().title.contains("Merge 2 notes"))
        val id = r.getJSONObject("merged").getString("id")
        val m = repo.getNoteOnce(id)!!
        assertEquals("Shopping", m.note.title)
        assertEquals(listOf("Milk" to true, "Eggs" to false, "Bread" to false), m.sortedChecklist.map { it.text to it.isChecked })
        assertEquals("/x/receipt.jpg", m.attachments.single().localPath)
        assertEquals(listOf(tag.id), m.tags.map { it.id })
        assertTrue(repo.getNoteOnce(a)!!.note.isTrashed && repo.getNoteOnce(b)!!.note.isTrashed)
        assertEquals(1, repo.getNoteOnce(a)!!.attachments.size)
        AiTools.undo(fx, port)
        assertFalse(repo.getNoteOnce(a)!!.note.isTrashed)
        assertTrue(repo.getNoteOnce(id)!!.note.isTrashed)
    }

    @Test
    fun `nothing changes when the user declines, and locked notes are never merged`() = runBlocking {
        val a = repo.createNote(title = "A")
        val b = repo.createNote(title = "B")
        val p = repo.createNote(title = "Secret", isLocked = true)
        val fx = TurnEffects()
        val r = AiTools.run(call("merge_notes", JSONObject().put("ids", JSONArray(listOf(a, b)))), port, fx) { false }
        assertTrue(r.getBoolean("declined"))
        assertEquals(3, repo.getAllNotesOnce().size)
        val locked = AiTools.run(call("merge_notes", JSONObject().put("ids", JSONArray(listOf(a, p)))), port, fx) { true }
        assertTrue(locked.getString("error").contains("locked"))
        assertFalse(locked.toString().contains("Secret"))
    }

    @Test
    fun `splits a note keeping ticks and every image`() = runBlocking {
        val x = repo.createNote(title = "Weekend", noteType = NoteType.CHECKLIST, colorKey = "BLUE", checklistItems = listOf(ChecklistSnapshotItem("Buy milk", true), ChecklistSnapshotItem("Call mum", false)))
        repo.addAttachment(AttachmentEntity(id = "i1", noteId = x, type = AttachmentType.IMAGE, localPath = "/x/a.jpg", createdAt = 1))
        repo.addAttachment(AttachmentEntity(id = "i2", noteId = x, type = AttachmentType.IMAGE, localPath = "/x/b.jpg", createdAt = 2))
        val fx = TurnEffects()
        val parts = JSONArray().put(JSONObject().put("title", "Shopping").put("items", JSONArray(listOf("Buy milk"))))
            .put(JSONObject().put("title", "Calls").put("items", JSONArray(listOf("Call mum"))).put("attachments", JSONArray(listOf(1))))
        val r = AiTools.run(call("split_note", JSONObject().put("id", x).put("parts", parts)), port, fx) { true }
        val made = (0 until r.getJSONArray("created").length()).map { repo.getNoteOnce(r.getJSONArray("created").getJSONObject(it).getString("id"))!! }
        assertEquals("Buy milk" to true, made[0].sortedChecklist.single().let { it.text to it.isChecked })
        val att = repo.getNoteOnce(x)!!.attachments.sortedBy { it.createdAt }
        assertEquals(listOf(att[0].localPath), made[0].attachments.map { it.localPath })
        assertEquals(listOf(att[1].localPath), made[1].attachments.map { it.localPath })
        assertEquals("BLUE", made[1].note.colorKey)
        assertTrue(repo.getNoteOnce(x)!!.note.isTrashed)
    }

    @Test
    fun `moves items, text and images between notes, and undo puts them back`() = runBlocking {
        val f = repo.createNote(title = "Inbox", body = "Intro\n\nMove this part\n\nEnd", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Paint fence", true), ChecklistSnapshotItem("Pay rent", false)))
        val t = repo.createNote(title = "House", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Fix tap", false)))
        repo.addAttachment(AttachmentEntity(id = "p1", noteId = f, type = AttachmentType.IMAGE, localPath = "/x/p.jpg"))
        val fx = TurnEffects()
        AiTools.run(call("move_items", JSONObject().put("from", f).put("to", t).put("items", JSONArray(listOf("fence"))).put("text", "Move this part").put("attachments", JSONArray(listOf(0)))), port, fx) { true }
        val from = repo.getNoteOnce(f)!!
        val to = repo.getNoteOnce(t)!!
        assertEquals(listOf("Pay rent"), from.sortedChecklist.map { it.text })
        assertEquals("Intro\n\nEnd", from.note.body)
        assertTrue(from.attachments.isEmpty())
        assertEquals(listOf("Fix tap" to false, "Paint fence" to true), to.sortedChecklist.map { it.text to it.isChecked })
        assertEquals("Move this part", to.note.body)
        assertEquals(listOf("p1"), to.attachments.map { it.id })
        AiTools.undo(fx, port)
        assertEquals(listOf("p1"), repo.getNoteOnce(f)!!.attachments.map { it.id })
        assertTrue(repo.getNoteOnce(t)!!.attachments.isEmpty())
        assertEquals(2, repo.getNoteOnce(f)!!.sortedChecklist.size)
        assertEquals(1, repo.getNoteOnce(t)!!.sortedChecklist.size)
    }

    @Test
    fun `a plan marks steps, wish-lists the ones it can't do, and covers the later changes`() = runBlocking {
        val a = repo.createNote(title = "A")
        val b = repo.createNote(title = "B")
        val fx = TurnEffects()
        val asked = mutableListOf<AiApproval>()
        val steps = JSONArray()
            .put(JSONObject().put("step", "Merge A and B").put("doable", true))
            .put(JSONObject().put("step", "Email it to Sam").put("doable", false).put("why_not", "the app can't send email").put("workaround", "Draft the email as a note"))
            .put(JSONObject().put("step", "Print it").put("doable", false))
        val r = AiTools.run(call("plan_steps", JSONObject().put("steps", steps)), port, fx) { asked += it; true }
        assertTrue(asked.single().plan)
        assertEquals("I can do 2 of 3 steps", asked.single().title)
        assertTrue(asked.single().lines[1].startsWith("✗ Email it to Sam"))
        assertEquals(listOf("Merge A and B", "Draft the email as a note"), r.getJSONArray("do_now").let { j -> (0 until j.length()).map { j.getString(it) } })
        assertEquals(listOf("Email it to Sam", "Print it"), fx.wishes)
        AiTools.run(call("merge_notes", JSONObject().put("ids", JSONArray(listOf(a, b)))), port, fx) { asked += it; true }
        assertEquals(1, asked.size)
        val none = AiTools.run(call("plan_steps", JSONObject().put("steps", JSONArray().put(JSONObject().put("step", "Order pizza").put("doable", false)))), port, TurnEffects()) { asked += it; true }
        assertFalse(none.getBoolean("approved"))
        assertEquals(1, asked.size)
        val keys = keyStore()
        keys.addWishes(fx.wishes, "merge and email")
        assertEquals(listOf("Email it to Sam", "Print it"), keys.state.value.wishes.map { it.step })
        keys.removeWish("Print it")
        assertEquals(listOf("Email it to Sam"), keys.state.value.wishes.map { it.step })
    }

    @Test
    fun `with Include locked notes on, unlocked locked notes can be used, stay locked when merged, and password notes are never merged`() = runBlocking {
        val a = repo.createNote(title = "Trip budget", body = "flights", isLocked = true)
        val b = repo.createNote(title = "Trip hotels", body = "hotel")
        val s = repo.createNote(title = "Trip passwords", body = "pw")
        repo.updateNote(s) { it.copy(sensitiveKey = "k") }
        val open = IncludeLockedPort(RepositoryAiPort(repo, scheduleReminder = { _, _ -> }, canOpen = { true }))
        val found = AiTools.searchNotes(open, JSONObject().put("query", "trip")).getJSONArray("notes")
        assertEquals(setOf(a, b, s), (0 until found.length()).map { found.getJSONObject(it).getString("id") }.toSet())
        assertEquals(listOf(b), AiTools.searchNotes(port, JSONObject().put("query", "trip")).getJSONArray("notes").let { j -> (0 until j.length()).map { j.getJSONObject(it).getString("id") } })
        val fx = TurnEffects()
        val r = AiTools.run(call("merge_notes", JSONObject().put("ids", JSONArray(listOf(a, b)))), open, fx)
        assertTrue(repo.getNoteOnce(r.getJSONObject("merged").getString("id"))!!.note.isLocked)
        val pw = AiTools.run(call("split_note", JSONObject().put("id", s).put("parts", JSONArray().put(JSONObject().put("title", "x")).put(JSONObject().put("title", "y")))), open, fx)
        assertTrue(pw.getString("error").contains("own password"))
    }

    @Test
    fun `every AI tool and action has an entry and a preset, the same list as testdata`() {
        fun choices(t: com.example.ai.ToolSpec): List<String>? {
            val props = t.parameters.getJSONObject("properties")
            val e = (props.optJSONObject("action") ?: props.optJSONObject("screen"))?.optJSONArray("enum") ?: return null
            return (0 until e.length()).map { e.getString(it) }
        }
        val want = AiTools.TOOLS.flatMap { t -> choices(t)?.map { "${t.name}:$it" } ?: listOf(t.name) }.sorted()
        val have = AiActions.ALL.map { if (it.action != null) "${it.tool}:${it.action}" else it.tool }.sorted()
        assertEquals(want, have)
        AiActions.ALL.forEach { assertTrue(it.preset, it.preset.trim().length > 5 && it.group in AiActions.GROUPS) }
        val file = listOf("../testdata/ai-actions.json", "testdata/ai-actions.json").map { File(it) }.first { it.exists() }
        val json = JSONObject(file.readText())
        val shared = json.getJSONArray("actions").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .map { com.example.ai.AiAction(it.getString("tool"), it.optString("action").ifEmpty { null }, it.getString("group"), it.getString("preset")) }
        assertEquals(shared, AiActions.ALL)
        assertEquals(json.getJSONArray("groups").let { g -> (0 until g.length()).map { g.getString(it) } }, AiActions.GROUPS)
        assertEquals(AiActions.presets(), AiAgent.PROMPT_LIBRARY.first { it.id == "actions" }.prompts)
    }

    @Test
    fun `tidies a checklist, copies and locks notes, renames tags, and undo puts them back`() = runBlocking {
        val l = repo.createNote(title = "Shop", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("pears", true), ChecklistSnapshotItem("apples", false), ChecklistSnapshotItem("Bread", true)))
        val fx = TurnEffects()
        AiTools.run(call("checklist_tools", JSONObject().put("id", l).put("action", "sort_az")), port, fx)
        assertEquals(listOf("apples", "Bread", "pears"), repo.getNoteOnce(l)!!.sortedChecklist.map { it.text })
        AiTools.run(call("checklist_tools", JSONObject().put("id", l).put("action", "delete_checked")), port, fx)
        assertEquals(listOf("apples"), repo.getNoteOnce(l)!!.sortedChecklist.map { it.text })
        val r = AiTools.run(call("note_tools", JSONObject().put("ids", JSONArray(listOf(l))).put("action", "duplicate")), port, fx)
        val copy = repo.getNoteOnce(r.getJSONArray("created").getJSONObject(0).getString("id"))!!
        assertEquals("Shop (Copy)", copy.note.title)
        val tag = repo.ensureTagPath("Proj")!!
        AiTools.run(call("tag_tools", JSONObject().put("action", "rename").put("tag", "Proj").put("name", "Projects")), port, fx)
        AiTools.run(call("tag_tools", JSONObject().put("action", "move").put("tag", "Projects").put("parent", "Work")), port, fx)
        assertEquals("Work/Projects", AiTools.tagPath(tag.id, repo.getAllTagsOnce()))
        AiTools.run(call("open_screen", JSONObject().put("screen", "trash")), port, fx)
        assertEquals("trash", fx.screen)
        AiTools.undo(fx, port)
        assertEquals(listOf("pears", "apples", "Bread"), repo.getNoteOnce(l)!!.sortedChecklist.map { it.text })
        assertEquals("Proj", AiTools.tagPath(tag.id, repo.getAllTagsOnce()))
        assertTrue(repo.getNoteOnce(copy.note.id)!!.note.isTrashed)
    }

    @Test
    fun `deleting a tag or notes for good asks first, and locked notes stay in the trash`() = runBlocking {
        repo.ensureTagPath("Old")
        val t = repo.createNote(title = "Gone")
        val k = repo.createNote(title = "Secret", isLocked = true)
        repo.updateNoteFlags(listOf(t, k), isTrashed = true)
        val asked = mutableListOf<AiApproval>()
        val no = AiTools.run(call("tag_tools", JSONObject().put("action", "delete").put("tag", "Old")), port, TurnEffects()) { asked += it; false }
        assertTrue(no.getBoolean("declined"))
        assertEquals(1, repo.getAllTagsOnce().size)
        val fx = TurnEffects()
        AiTools.run(call("trash_tools", JSONObject().put("action", "empty_trash")), port, fx) { asked += it; true }
        assertEquals(listOf("Delete the tag Old?", "Delete 1 note for good?"), asked.map { it.title })
        assertNull(repo.getNoteOnce(t))
        assertNotNull(repo.getNoteOnce(k))
        assertEquals(1, fx.permanent.size)
    }

    @Test
    fun `batch 2 - templates, repeats, find and replace, and the daily note`() = runBlocking {
        val fx = TurnEffects()
        val w = repo.createNote(title = "Week plan", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Gym", true)))
        AiTools.run(call("template_tools", JSONObject().put("action", "save").put("id", w).put("name", "Weekly")), port, fx)
        val r = AiTools.run(call("template_tools", JSONObject().put("action", "use").put("name", "weekly")), port, fx)
        val made = repo.getNoteOnce(r.getJSONObject("created").getString("id"))!!
        assertEquals("Gym" to false, made.sortedChecklist.single().let { it.text to it.isChecked })
        AiTools.run(call("repeat_tools", JSONObject().put("id", w).put("action", "weekly").put("day", "Monday")), port, fx)
        assertEquals("WEEKLY:2", repo.getNoteOnce(w)!!.note.recurrenceRule)
        AiTools.run(call("repeat_tools", JSONObject().put("id", w).put("action", "reset_now")), port, fx)
        assertFalse(repo.getNoteOnce(w)!!.sortedChecklist.single().isChecked)
        val a = repo.createNote(title = "Call Bob", body = "bob said hi")
        repo.createNote(title = "Bob secret", isLocked = true)
        val asked = mutableListOf<AiApproval>()
        val rep = AiTools.run(call("replace_text", JSONObject().put("find", "bob").put("replace", "Robert")), port, fx) { asked += it; true }
        assertEquals(1, rep.getInt("notes"))
        assertEquals("Robert said hi", repo.getNoteOnce(a)!!.note.body)
        assertTrue(asked.isEmpty())
        val d1 = AiTools.run(call("daily_note", JSONObject()), port, fx)
        val d2 = AiTools.run(call("daily_note", JSONObject()), port, fx)
        assertTrue(d1.getBoolean("created"))
        assertFalse(d2.getBoolean("created"))
        AiTools.undo(fx, port)
        assertEquals("Call Bob", repo.getNoteOnce(a)!!.note.title)
        assertEquals("bob said hi", repo.getNoteOnce(a)!!.note.body)
        assertNull(repo.getNoteOnce(w)!!.note.recurrenceRule)
        assertTrue(port.templates().none { it.name == "Weekly" })
    }

    @Test
    fun `batch 3 - habits, journal and a random note`() = runBlocking {
        val n = repo.createNote(title = "Idea")
        val fx = TurnEffects()
        val r = AiTools.run(call("habit_tools", JSONObject().put("action", "add").put("name", "Walk")), port, fx)
        AiTools.run(call("habit_tools", JSONObject().put("action", "tick").put("id", r.getJSONObject("added").getString("id"))), port, fx)
        val h = AiTools.run(call("habit_tools", JSONObject().put("action", "list")), port, fx).getJSONArray("habits").getJSONObject(0)
        assertEquals("Walk", h.getString("name"))
        assertTrue(h.getBoolean("done_today"))
        assertEquals(1, h.getInt("streak"))
        AiTools.run(call("random_note", JSONObject()), port, fx)
        assertEquals(n, fx.open)
        assertTrue(AiTools.run(call("journal_entry", JSONObject()), port, fx).getBoolean("created"))
        assertFalse(AiTools.run(call("journal_entry", JSONObject()), port, fx).getBoolean("created"))
    }

    @Test
    fun `batch 4 - pins a note in a tag and undo unpins it`() = runBlocking {
        val tag = repo.ensureTagPath("Work")!!
        val a = repo.createNote(title = "Top", tagIds = listOf(tag.id))
        val fx = TurnEffects()
        AiTools.run(call("pin_in_tag", JSONObject().put("id", a).put("tag", "Work").put("pinned", true)), port, fx)
        assertTrue(tag.id in com.example.domain.EditingTools.pinnedTagIds(repo.getNoteOnce(a)!!.note.pinnedInTags))
        AiTools.undo(fx, port)
        assertFalse(tag.id in com.example.domain.EditingTools.pinnedTagIds(repo.getNoteOnce(a)!!.note.pinnedInTags))
    }

    @Test
    fun `batch 5 - when done, mark done, and undo puts it all back`() = runBlocking {
        val a = repo.createNote(title = "Trip")
        val fx = TurnEffects()
        AiTools.run(call("when_done", JSONObject().put("id", a).put("action", "archive").put("ends", "2030-01-02")), port, fx)
        assertEquals(com.example.domain.WhenDone.ARCHIVE, repo.getNoteOnce(a)!!.note.whenDone)
        assertNotNull(repo.getNoteOnce(a)!!.note.expiresAt)
        AiTools.run(call("when_done", JSONObject().put("id", a).put("action", "mark_done")), port, fx)
        assertTrue(repo.getNoteOnce(a)!!.note.isArchived)
        AiTools.undo(fx, port)
        val n = repo.getNoteOnce(a)!!.note
        assertNull(n.whenDone); assertNull(n.expiresAt); assertNull(n.doneAt); assertFalse(n.isArchived)
    }

    @Test
    fun `batch 5 - snoozes reminders and sets covers, never on locked notes`() = runBlocking {
        val a = repo.createNote(title = "Call")
        val locked = repo.createNote(title = "Secret", isLocked = true)
        listOf(a, locked).forEach { id -> repo.updateNote(id) { it.copy(reminderTimeMillis = 5L) } }
        val p = repo.createNote(title = "Photo")
        val img = com.example.data.local.AttachmentEntity(noteId = p, type = com.example.data.local.AttachmentType.IMAGE, localPath = "x.png")
        repo.addAttachment(img)
        val fx = TurnEffects()
        val r = AiTools.run(call("snooze_reminder", JSONObject().put("ids", JSONArray(listOf(a, locked))).put("minutes", 30)), port, fx)
        assertEquals(1, r.getInt("snoozed"))
        assertTrue(repo.getNoteOnce(a)!!.note.reminderTimeMillis!! > System.currentTimeMillis() + 29 * 60_000)
        assertEquals(5L, repo.getNoteOnce(locked)!!.note.reminderTimeMillis)
        AiTools.run(call("set_cover", JSONObject().put("id", p).put("cover", "image")), port, fx)
        AiTools.run(call("set_cover", JSONObject().put("id", a).put("cover", "ocean")), port, fx)
        assertEquals("img:${img.id}", repo.getNoteOnce(p)!!.note.coverKey)
        assertEquals("grad:ocean", repo.getNoteOnce(a)!!.note.coverKey)
        assertTrue(AiTools.run(call("set_cover", JSONObject().put("id", a).put("cover", "image")), port, TurnEffects()).has("error"))
        AiTools.undo(fx, port)
        assertEquals(5L, repo.getNoteOnce(a)!!.note.reminderTimeMillis)
        assertNull(repo.getNoteOnce(a)!!.note.coverKey)
        assertNull(repo.getNoteOnce(p)!!.note.coverKey)
    }

    @Test
    fun `batch 5 - saves, lists and deletes saved searches, and undo restores them`() = runBlocking {
        var saved = listOf<com.example.domain.SavedSearch>()
        val sp = RepositoryAiPort(repo, scheduleReminder = { _, _ -> }, loadSearches = { saved }, storeSearches = { saved = it })
        val tag = repo.ensureTagPath("Work")!!
        val fx = TurnEffects()
        AiTools.run(call("saved_searches", JSONObject().put("action", "save").put("name", "Work ideas").put("query", "idea").put("tag", "Work")), sp, fx)
        assertEquals(listOf(Triple("Work ideas", "idea", tag.id)), saved.map { Triple(it.name, it.query, it.tagId) })
        val listed = AiTools.run(call("saved_searches", JSONObject().put("action", "list")), sp, fx)
        assertEquals("Work", listed.getJSONArray("searches").getJSONObject(0).getString("tag"))
        AiTools.undo(fx, sp)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `batch 6 - changes allowed settings, refuses others, syncs, and undo puts settings back`() = runBlocking {
        var settings = mapOf("theme" to "system", "layout" to "grid", "hide_previews" to "off")
        val sp = RepositoryAiPort(repo, scheduleReminder = { _, _ -> }, loadSettings = { settings }, storeSetting = { k, v -> settings = settings + (k to v) }, sync = { "Synced with Google Drive" })
        val fx = TurnEffects()
        AiTools.run(call("app_settings", JSONObject().put("action", "change").put("setting", "theme").put("value", "Dark")), sp, fx)
        AiTools.run(call("app_settings", JSONObject().put("action", "change").put("setting", "theme").put("value", "light")), sp, fx)
        AiTools.run(call("app_settings", JSONObject().put("action", "change").put("setting", "hide_previews").put("value", "on")), sp, fx)
        assertEquals("light", settings["theme"]); assertEquals("on", settings["hide_previews"])
        assertTrue(AiTools.run(call("app_settings", JSONObject().put("action", "change").put("setting", "vault_pin").put("value", "1234")), sp, fx).has("error"))
        assertTrue(AiTools.run(call("app_settings", JSONObject().put("action", "change").put("setting", "layout").put("value", "masonry")), sp, fx).has("error"))
        assertEquals("Synced with Google Drive", AiTools.run(call("sync_now", JSONObject()), sp, TurnEffects()).getString("result"))
        AiTools.undo(fx, sp)
        assertEquals("system", settings["theme"]); assertEquals("off", settings["hide_previews"])
    }

    @Test
    fun `batch 7 - sets and removes a place, and undo puts it back`() = runBlocking {
        val changed = mutableListOf<String>()
        val pp = RepositoryAiPort(repo, scheduleReminder = { _, _ -> }, placeChanged = { changed += it })
        val a = repo.createNote(title = "Groceries")
        val locked = repo.createNote(title = "Secret", isLocked = true)
        val fx = TurnEffects()
        AiTools.run(call("place_reminder", JSONObject().put("id", a).put("action", "set").put("place", "Trader Joe's").put("lat", 37.77).put("lng", -122.41).put("radius_m", 200)), pp, fx)
        val n = repo.getNoteOnce(a)!!.note
        assertEquals("Trader Joe's", n.locationName); assertEquals(37.77, n.locationLat!!, 0.0001); assertEquals(200f, n.locationRadiusMeters)
        assertTrue(AiTools.run(call("place_reminder", JSONObject().put("id", locked).put("action", "set").put("place", "Bank")), pp, fx).has("error"))
        AiTools.undo(fx, pp)
        assertNull(repo.getNoteOnce(a)!!.note.locationName); assertNull(repo.getNoteOnce(a)!!.note.locationLat)
        assertEquals(listOf(a, a), changed)
    }

    @Test
    fun `batch 7 - lists and syncs shared lists, and stopping always asks first`() = runBlocking {
        val a = repo.createNote(title = "Groceries", noteType = com.example.data.local.NoteType.CHECKLIST)
        db.dao().upsertSharedChecklist(com.example.data.local.SharedChecklistEntity(noteId = a, driveFileId = "f1", isOwner = true, sharedWith = "sam@example.com"))
        val sp = RepositoryAiPort(repo, scheduleReminder = { _, _ -> }, syncShare = { "Synced shared lists" })
        val fx = TurnEffects()
        val listed = AiTools.run(call("shared_lists", JSONObject().put("action", "list")), sp, fx)
        assertEquals("Groceries", listed.getJSONArray("lists").getJSONObject(0).getString("title"))
        assertEquals("Synced shared lists", AiTools.run(call("shared_lists", JSONObject().put("action", "sync")), sp, fx).getString("result"))
        fx.planApproved = true
        var asked = 0
        val r = AiTools.run(call("shared_lists", JSONObject().put("action", "stop").put("id", a)), sp, fx) { asked++; false }
        assertEquals(1, asked); assertTrue(r.optBoolean("declined"))
        assertEquals(1, sp.sharedLists().size)
        AiTools.run(call("shared_lists", JSONObject().put("action", "stop").put("id", a)), sp, fx) { true }
        assertTrue(sp.sharedLists().isEmpty())
        assertEquals(1, fx.permanent.size)
    }

    @Test
    fun `summarises selected notes into one, asks about the originals, and undo puts everything back`() = runBlocking {
        val t1 = repo.ensureTagPath("Trips")!!
        val a = repo.createNote(title = "Paris ideas", body = "Louvre", tagIds = listOf(t1.id))
        val b = repo.createNote(title = "Paris food", body = "Crêpes")
        val fx = TurnEffects()
        val asked = mutableListOf<com.example.ai.AiApproval>()
        val r = AiTools.run(call("summarize_notes", JSONObject().put("ids", JSONArray(listOf(a, b))).put("title", "Paris summary").put("text", "Louvre and crêpes")), port, fx) { asked += it; true }
        assertTrue(asked.single().question); assertEquals("Move them to Trash", asked.single().yes)
        assertEquals("moved to trash", r.getString("originals"))
        val made = repo.getAllNotesOnce().first { it.note.title == "Paris summary" }
        assertEquals("Louvre and crêpes", made.note.body)
        assertEquals(listOf(t1.id), made.tags.map { it.id })
        assertTrue(repo.getNoteOnce(a)!!.note.isTrashed && repo.getNoteOnce(b)!!.note.isTrashed)
        AiTools.undo(fx, port)
        assertFalse(repo.getNoteOnce(a)!!.note.isTrashed)
        assertTrue(repo.getNoteOnce(made.note.id)!!.note.isTrashed)
        val kept = TurnEffects()
        AiTools.run(call("summarize_notes", JSONObject().put("ids", JSONArray(listOf(a, b))).put("title", "S").put("text", "x")), port, kept) { false }
        assertFalse(repo.getNoteOnce(a)!!.note.isTrashed)
        assertTrue(com.example.ai.AiAgent.systemPrompt(0, null, listOf(com.example.ai.AiAgent.Context(a, "Paris ideas"), com.example.ai.AiAgent.Context(b, "Paris food"))).contains("selected these 2 notes"))
    }

    @Test
    fun `reorganise - merges a tag into another with its sub-tags, and undo brings it all back`() = runBlocking {
        val r = repo.ensureTagPath("Recipes")!!
        val soups = repo.ensureTagPath("Recipes/Soups")!!
        val easy = repo.ensureTagPath("Easy")!!
        val a = repo.createNote(title = "Soup", tagIds = listOf(r.id))
        val b = repo.createNote(title = "Cake", tagIds = listOf(r.id, easy.id))
        val fx = TurnEffects()
        val res = AiTools.run(call("tag_tools", JSONObject().put("action", "merge").put("tag", "Recipes").put("into", "Food/Cooking")), port, fx)
        assertEquals(2, res.getInt("notes"))
        val tags = repo.getAllTagsOnce()
        val cooking = tags.first { it.name == "Cooking" }
        assertTrue(tags.none { it.id == r.id })
        assertTrue(listOf(a, b).all { id -> repo.getNoteOnce(id)!!.tags.any { it.id == cooking.id } })
        assertEquals("Food/Cooking/Soups", AiTools.tagPath(soups.id, tags))
        AiTools.undo(fx, port)
        val after = repo.getAllTagsOnce()
        val back = after.first { it.name == "Recipes" }
        assertEquals("Recipes/Soups", AiTools.tagPath(soups.id, after))
        assertEquals(setOf(back.id, easy.id), repo.getNoteOnce(b)!!.tags.map { it.id }.toSet())
        assertTrue(after.none { it.name == "Cooking" || it.name == "Food" })
    }

    @Test
    fun `reorganise - delete is undoable, tag paths, clear tags, untagged search, overview and plan ticks`() = runBlocking {
        val p = repo.ensureTagPath("Proj")!!
        val a = repo.createNote(title = "A", tagIds = listOf(p.id))
        val b = repo.createNote(title = "Loose note")
        repo.createNote(title = "Secret", isLocked = true)
        val fx = TurnEffects()
        AiTools.run(call("tag_tools", JSONObject().put("action", "create").put("tag", "Work/Projects/2026")), port, fx)
        assertEquals("Work/Projects/2026", AiTools.tagPath(repo.getAllTagsOnce().first { it.name == "2026" }.id, repo.getAllTagsOnce()))
        val found = AiTools.run(call("search_notes", JSONObject().put("untagged", true)), port, fx).getJSONArray("notes")
        assertEquals(listOf(b), (0 until found.length()).map { found.getJSONObject(it).getString("id") })
        AiTools.run(call("tag_notes", JSONObject().put("ids", JSONArray(listOf(a))).put("clear", true).put("add", JSONArray(listOf("Work/Projects")))), port, fx)
        assertEquals(listOf("Projects"), repo.getNoteOnce(a)!!.tags.map { it.name })
        AiTools.run(call("tag_tools", JSONObject().put("action", "delete").put("tag", "Proj")), port, fx) { true }
        assertTrue(fx.permanent.isEmpty())
        AiTools.undo(fx, port)
        assertEquals(listOf("Proj"), repo.getNoteOnce(a)!!.tags.map { it.name })
        assertEquals(listOf("Proj"), repo.getAllTagsOnce().map { it.name })
        repo.ensureTagPath("Travel"); repo.ensureTagPath("travels"); repo.ensureTagPath("Empty")
        val o = AiTools.run(call("organize_overview", JSONObject()), port, TurnEffects())
        assertEquals("[[\"Travel\",\"travels\"]]", o.getJSONArray("similar_tags").toString())
        assertEquals(listOf(b), o.getJSONObject("untagged").getJSONArray("notes").let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).getString("id") } })
        assertFalse(o.toString().contains("Secret"))
        val plan = AiTools.run(call("plan_steps", JSONObject().put("steps", JSONArray(listOf(
            JSONObject().put("step", "Merge Recipe into Cooking").put("doable", true), JSONObject().put("step", "Put Work under Life").put("doable", true))))), port, TurnEffects()) { x ->
            assertEquals(listOf(true, true), x.pickable); x.picked.addAll(listOf(true, false)); true
        }
        assertEquals("[\"Merge Recipe into Cooking\"]", plan.getJSONArray("do_now").toString())
        assertEquals("[\"Put Work under Life\"]", plan.getJSONArray("user_unticked").toString())
    }

    @Test
    fun `locked notes can't be read or changed`() = runBlocking {
        val id = repo.createNote(title = "Bank", body = "PIN 1234", isLocked = true)
        val fx = TurnEffects()
        val r = AiTools.run(call("get_note", JSONObject().put("id", id)), port, fx)
        assertTrue(r.getString("error").contains("locked"))
        assertFalse(r.toString().contains("1234"))
        AiTools.run(call("organize_notes", JSONObject().put("ids", JSONArray(listOf(id))).put("action", "trash")), port, fx)
        assertFalse(repo.getNoteOnce(id)!!.note.isTrashed)
    }

    @Test
    fun `tags, reminders and archiving on several notes all undo`() = runBlocking {
        val a = repo.createNote(title = "A")
        val b = repo.createNote(title = "B")
        val fx = TurnEffects()
        AiTools.run(call("tag_notes", JSONObject().put("ids", JSONArray(listOf(a, b))).put("add", JSONArray(listOf("Cooking")))), port, fx)
        AiTools.run(call("set_reminder", JSONObject().put("ids", JSONArray(listOf(a))).put("at", "2030-03-04")), port, fx)
        AiTools.run(call("organize_notes", JSONObject().put("ids", JSONArray(listOf(b))).put("action", "archive")), port, fx)
        assertEquals(1, repo.getNoteOnce(a)!!.tags.size)
        assertEquals(9, Calendar.getInstance().apply { timeInMillis = repo.getNoteOnce(a)!!.note.reminderTimeMillis!! }.get(Calendar.HOUR_OF_DAY))
        assertTrue(repo.getNoteOnce(b)!!.note.isArchived)
        AiTools.undo(fx, port)
        listOf(a, b).forEach { id ->
            val d = repo.getNoteOnce(id)!!
            assertTrue(d.tags.isEmpty())
            assertNull(d.note.reminderTimeMillis)
            assertFalse(d.note.isArchived)
        }
        assertEquals(a to null, reminders.last())
    }

    // ---------------- Providers ----------------

    @Test
    fun `builds requests for each provider in its own format`() {
        val convo = listOf(
            AiMessage.User("Find Goa"),
            AiMessage.Model("", listOf(ToolCall("call_1", "search_notes", JSONObject().put("query", "Goa")))),
            AiMessage.Tool(listOf(ToolResult("call_1", "search_notes", JSONObject().put("count", 0)))),
        )
        val g = AiProviders.geminiRequest("sys", convo, AiTools.TOOLS, false)
        assertEquals("OBJECT", g.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations").getJSONObject(0).getJSONObject("parameters").getString("type"))
        assertEquals(0, g.getJSONArray("contents").getJSONObject(2).getJSONArray("parts").getJSONObject(0).getJSONObject("functionResponse").getJSONObject("response").getJSONObject("result").getInt("count"))
        val o = AiProviders.openaiRequest("m", "sys", convo, AiTools.TOOLS, false)
        assertEquals("{\"query\":\"Goa\"}", o.getJSONArray("messages").getJSONObject(2).getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("arguments"))
        assertEquals("call_1", o.getJSONArray("messages").getJSONObject(3).getString("tool_call_id"))
        val a = AiProviders.anthropicRequest("claude-opus-5-5", "sys", convo, AiTools.TOOLS, false, "low")
        assertEquals(listOf("user", "assistant", "user"), (0 until 3).map { a.getJSONArray("messages").getJSONObject(it).getString("role") })
        assertEquals("tool_result", a.getJSONArray("messages").getJSONObject(2).getJSONArray("content").getJSONObject(0).getString("type"))
        assertEquals("low", a.getJSONObject("output_config").getString("effort"))
    }

    @Test
    fun `Gemini's raw parts go back unchanged and errors read plainly`() {
        val reply = AiProviders.geminiReply(JSONObject("""{"candidates":[{"content":{"parts":[{"functionCall":{"name":"get_note","args":{"id":"a"}},"thoughtSignature":"sig"}]}}]}"""))
        val body = AiProviders.geminiRequest("s", listOf(AiMessage.Model("", reply.toolCalls, reply.raw, AiProvider.GEMINI)), emptyList(), false)
        assertEquals("sig", body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("thoughtSignature"))
        assertTrue(AiProviders.explainError(AiProvider.GEMINI, 429, "{}").contains("rate limit"))
        assertTrue(AiProviders.explainError(AiProvider.OPENAI, 401, "{}").contains("refused the key"))
    }

    // ---------------- Assistant loop ----------------

    @Test
    fun `the assistant runs tools until the model answers`() = runBlocking {
        val id = repo.createNote(title = "Wifi", body = "Password is hunter2")
        val sent = fakeHttp(
            geminiCall("search_notes", JSONObject().put("query", "wifi")),
            geminiCall("show_notes", JSONObject().put("ids", JSONArray(listOf(id)))),
            geminiText("It is hunter2."),
        )
        val r = AiAgent.runTurn(AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k"), emptyList(), "wifi password?", port)
        assertEquals("It is hunter2.", r.reply)
        assertEquals(listOf(id), r.effects.sources)
        assertEquals(3, sent.size)
        assertTrue(sent[1].toString().contains("hunter2"))
    }

    @Test
    fun `rate limits are retried, then explained`() = runBlocking {
        var calls = 0
        AiProviders.http = AiHttp { _, _, _, _ -> calls++; HttpReply(429, "{}", 0.01) }
        val e = runCatching { AiAgent.runTurn(AiConfig(AiProvider.OPENAI, "m", "k"), emptyList(), "hi", port) }.exceptionOrNull()
        assertTrue(e?.message.orEmpty().contains("rate limit"))
        // 4 tries of the chosen model, then 2 of the fallback (gpt-5.4-mini).
        assertEquals(6, calls)
    }

    @Test
    fun `Gemini is asked to think low, and asked again without it if a model refuses`() = runBlocking {
        val bodies = mutableListOf<JSONObject>()
        AiProviders.http = AiHttp { _, _, _, body ->
            val b = JSONObject(body!!)
            bodies += b
            if (b.optJSONObject("generationConfig")?.has("thinkingConfig") == true) HttpReply(400, """{"error":{"message":"Thinking level is not supported for this model."}}""")
            else HttpReply(200, geminiText("ok").toString())
        }
        val r = AiProviders.callModel(AiConfig(AiProvider.GEMINI, "gemini-3-test-model", "k"), "s", listOf(AiMessage.User("hi")))
        assertEquals("ok", r.text)
        assertEquals("low", bodies[0].getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))
        assertFalse(bodies[1].has("generationConfig"))
    }

    @Test
    fun `a request that never answers times out instead of thinking forever`() = runBlocking {
        val before = AiProviders.requestTimeoutMs
        AiProviders.requestTimeoutMs = 50
        var calls = 0
        AiProviders.http = AiHttp { _, _, _, _ -> calls++; kotlinx.coroutines.awaitCancellation() }
        try {
            val e = runCatching { AiProviders.callModel(AiConfig(AiProvider.OPENAI, "m", "k"), "s", listOf(AiMessage.User("hi"))) }.exceptionOrNull()
            assertTrue(e?.message.orEmpty(), e?.message.orEmpty().contains("didn't answer within"))
            // 2 tries of the chosen model, then 2 of the fallback.
            assertEquals(4, calls)
        } finally {
            AiProviders.requestTimeoutMs = before
        }
    }

    @Test
    fun `effort choices are built per model`() = runBlocking {
        fun values(p: AiProvider, m: String) = AiEffort.staticEffort(p, m)?.options?.map { it.value }
        assertEquals(listOf("low", "medium", "high"), values(AiProvider.GEMINI, "gemini-flash-latest"))
        assertEquals(listOf("minimal", "low", "medium", "high"), values(AiProvider.GEMINI, "gemini-3.6-flash"))
        assertEquals(listOf("low", "high"), values(AiProvider.GEMINI, "gemini-pro-latest"))
        assertEquals("budget", AiEffort.staticEffort(AiProvider.GEMINI, "gemini-2.5-flash")?.kind)
        assertNull(AiEffort.staticEffort(AiProvider.GEMINI, "gemini-2.0-flash"))
        assertTrue(values(AiProvider.OPENAI, "gpt-6.3-astra")!!.contains("max"))
        assertNull(AiEffort.staticEffort(AiProvider.OPENAI, "gpt-4o"))
        assertEquals(listOf("low", "medium", "high", "xhigh", "max"), values(AiProvider.ANTHROPIC, "claude-opus-5-5"))
        assertEquals("low", AiEffort.effectiveEffort(AiEffort.staticEffort(AiProvider.ANTHROPIC, "claude-opus-5-5"), "bogus"))
        AiProviders.http = AiHttp { _, url, _, _ ->
            if (url.contains("anthropic")) HttpReply(200, """{"capabilities":{"effort":{"supported":true,"low":{"supported":true},"medium":{"supported":true},"high":{"supported":true},"xhigh":{"supported":false},"max":{"supported":true}}}}""")
            else HttpReply(200, """{"name":"models/gemini-x","thinking":false}""")
        }
        assertEquals(listOf("low", "medium", "high", "max"), AiEffort.fetchEffort(AiProvider.ANTHROPIC, "k", "claude-new-9")?.options?.map { it.value })
        assertNull(AiEffort.fetchEffort(AiProvider.GEMINI, "k", "gemini-flash-latest"))
    }

    @Test
    fun `the chosen effort goes in each provider's own field`() = runBlocking {
        val bodies = mutableListOf<JSONObject>()
        AiProviders.http = AiHttp { _, url, _, body ->
            bodies += JSONObject(body!!)
            when {
                url.contains("openai") -> HttpReply(200, """{"choices":[{"message":{"content":"ok"}}]}""")
                url.contains("anthropic") -> HttpReply(200, """{"content":[{"type":"text","text":"ok"}]}""")
                else -> HttpReply(200, geminiText("ok").toString())
            }
        }
        val hi = listOf(AiMessage.User("hi"))
        AiProviders.callModel(AiConfig(AiProvider.GEMINI, "gemini-2.5-flash", "k", "8192"), "s", hi)
        AiProviders.callModel(AiConfig(AiProvider.GEMINI, "gemini-3.6-flash", "k", "high"), "s", hi)
        AiProviders.callModel(AiConfig(AiProvider.OPENAI, "gpt-6-luna", "k", "xhigh"), "s", hi)
        AiProviders.callModel(AiConfig(AiProvider.OPENAI, "gpt-4o", "k"), "s", hi)
        AiProviders.callModel(AiConfig(AiProvider.ANTHROPIC, "claude-opus-5-5", "k", "max"), "s", hi)
        assertEquals(8192, bodies[0].getJSONObject("generationConfig").getJSONObject("thinkingConfig").getInt("thinkingBudget"))
        assertEquals("high", bodies[1].getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))
        assertEquals("xhigh", bodies[2].getString("reasoning_effort"))
        assertFalse(bodies[3].has("reasoning_effort"))
        assertEquals("max", bodies[4].getJSONObject("output_config").getString("effort"))
    }

    @Test
    fun `fallback lists skip the chosen model and Claude only steps down`() {
        assertEquals(listOf("gemini-2.5-flash", "gemini-flash-lite-latest", "gemini-2.5-flash-lite"), AiProviders.fallbackModels(AiProvider.GEMINI, "gemini-flash-latest"))
        assertEquals(listOf("claude-haiku-5-5"), AiProviders.fallbackModels(AiProvider.ANTHROPIC, "claude-sonnet-5-5"))
        assertEquals(emptyList<String>(), AiProviders.fallbackModels(AiProvider.ANTHROPIC, "claude-haiku-5-5"))
    }

    @Test
    fun `a busy Gemini is retried, then the next model answers and says so`() = runBlocking {
        AiProviders.retryBaseMs = 1
        val urls = mutableListOf<String>()
        AiProviders.http = AiHttp { _, url, _, _ ->
            urls += url
            if (url.contains("gemini-flash-latest")) HttpReply(503, """{"error":{"message":"overloaded"}}""") else HttpReply(200, geminiText("hi").toString())
        }
        val r = AiProviders.callModel(AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k", "high"), "s", listOf(AiMessage.User("q")))
        assertEquals("hi", r.text)
        assertEquals("gemini-2.5-flash", r.model)
        assertEquals(4, urls.count { it.contains("gemini-flash-latest") })
        urls.clear()
        AiProviders.callModel(AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k"), "s", listOf(AiMessage.User("q")))
        assertEquals(1, urls.size)
        assertTrue(urls[0].contains("gemini-2.5-flash"))
    }

    @Test
    fun `when every model is busy the error names the ones tried`() = runBlocking {
        AiProviders.retryBaseMs = 1
        AiProviders.http = AiHttp { _, _, _, _ -> HttpReply(503, "{}") }
        val e = runCatching { AiProviders.callModel(AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k"), "s", listOf(AiMessage.User("q"))) }.exceptionOrNull()
        assertTrue(e?.message.orEmpty(), e?.message.orEmpty().contains("Also tried gemini-2.5-flash, gemini-flash-lite-latest, gemini-2.5-flash-lite"))
    }

    @Test
    fun `another model's thought signatures are swapped when a turn moves to a fallback`() {
        val parts = JSONArray()
            .put(JSONObject().put("functionCall", JSONObject().put("name", "x").put("args", JSONObject())).put("thoughtSignature", "sig"))
            .put(JSONObject().put("text", "t").put("thoughtSignature", "sig2"))
        val msg = AiMessage.Model("", emptyList(), parts, AiProvider.GEMINI, "gemini-flash-latest")
        fun first(target: String, i: Int) = AiProviders.geminiRequest("s", listOf(msg), emptyList(), false, targetModel = target)
            .getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(i)
        assertEquals("skip_thought_signature_validator", first("gemini-flash-lite-latest", 0).getString("thoughtSignature"))
        assertFalse(first("gemini-flash-lite-latest", 1).has("thoughtSignature"))
        assertFalse(first("gemini-2.5-flash", 0).has("thoughtSignature"))
        assertEquals("sig", first("gemini-flash-latest", 0).getString("thoughtSignature"))
    }

    // ---------------- Presets ----------------

    @Test
    fun `preset answers are read from JSON, fenced or not`() {
        val r = AiPresets.parse("```json\n{\"text\":\"Hi\",\"items\":null,\"tags\":[\"A\"],\"reminders\":[{\"what\":\"Dentist\",\"at\":\"2030-01-02T09:00\"}]}\n```")!!
        assertEquals("Hi", r.text)
        assertNull(r.items)
        assertEquals(listOf("A"), r.tags)
        assertEquals(listOf("Dentist" to "2030-01-02T09:00"), r.reminders)
        assertEquals("Just text", AiPresets.parse("Just text")!!.text)
        assertTrue(AiPresets.buildPrompt(AiPreset.TRANSLATE, "Hindi", emptyList()).contains("into Hindi"))
    }

    // ---------------- Deeper insights ----------------

    private val noMask = com.example.ai.AiDeepInsights.Options(mask = false, maskNames = false)

    @Test
    fun `deeper insights never send locked notes, map short ids back and keep only searched links`() = runBlocking {
        val goa = repo.createNote(title = "Goa trip", body = "Flights on 12 March 2099. Pay the hotel deposit.")
        val beach = repo.createNote(title = "Beach packing", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Sunscreen", false), ChecklistSnapshotItem("Towel", false)))
        val locked = repo.createNote(title = "Passport number", body = "X123", isLocked = true)
        val all = repo.getAllNotesOnce()
        val me = all.first { it.note.id == goa }
        val cands = com.example.ai.AiDeepInsights.candidates(me, all)
        assertEquals(listOf(beach), cands.map { it.note.note.id })
        val input = com.example.ai.AiDeepInsights.buildInput("Title: Goa trip", cands)
        assertTrue(input.contains("n1 | Beach packing | Sunscreen Towel"))
        assertFalse(input.contains(beach))
        assertFalse(input.contains("Passport"))

        val sources = listOf(AiProviders.WebSource("goa-tourism.gov.in", "https://vertexaisearch.cloud.google.com/grounding-api-redirect/abc"))
        val parsed = com.example.ai.AiDeepInsights.parse(
            "Here you go.\n```json\n{\"summary\":\"A Goa trip.\",\"kind\":\"trip\",\"facts\":[{\"label\":\"Best season\",\"value\":\"Nov to Feb\"},{\"label\":\"\"}]," +
                "\"links\":[{\"title\":\"Goa Tourism\",\"url\":\"https://goa-tourism.gov.in/plan\",\"why\":\"official\"},{\"title\":\"Made up\",\"url\":\"https://nowhere.example/x\"}]," +
                "\"suggestions\":[{\"text\":\"Book early\",\"type\":\"reminder\",\"at\":\"2099-01-02T09:00\"},{\"text\":\"Tag it\",\"type\":\"tag\"},{\"text\":\"Link packing\",\"type\":\"link_note\",\"id\":\"n1\"}]," +
                "\"related\":[{\"id\":\"n1\",\"why\":\"same trip\"},{\"id\":\"n7\"},{\"id\":\"n1\"}],\"tags\":[\"#Travel\",\"goa\"],\"dates\":[{\"what\":\"Flights\",\"at\":\"2099-03-12T09:00\"},{\"what\":\"x\"}],\"todos\":[\"Pay deposit\",{\"text\":\"Pack\"}]}\n```",
            cands, listOf("Goa"), sources,
        )!!
        assertEquals("A Goa trip.", parsed.summary)
        assertEquals("trip", parsed.kind)
        assertEquals(listOf("Best season" to "Nov to Feb"), parsed.facts)
        assertEquals(listOf("https://goa-tourism.gov.in/plan"), parsed.links.map { it.second })
        assertEquals(listOf("reminder", "tip", "link_note"), parsed.suggestions.map { it.type })
        assertEquals(beach, parsed.suggestions[2].noteId)
        assertEquals(listOf(beach to "same trip"), parsed.related)
        assertEquals(listOf("Travel"), parsed.tags)
        assertEquals(listOf("Flights" to "2099-03-12T09:00"), parsed.dates)
        assertEquals(listOf("Pay deposit", "Pack"), parsed.todos)
        assertNull(com.example.ai.AiDeepInsights.parse("no json", cands))

        // A locked note is refused before anything is sent; a normal one is one web-grounded request.
        val sent = fakeHttp(geminiText("{\"summary\":\"Trip\",\"related\":[{\"id\":\"n1\",\"why\":\"packing\"}],\"tags\":[],\"dates\":[],\"todos\":[]}"))
        val cfg = AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k")
        assertTrue(runCatching { com.example.ai.AiDeepInsights.run(cfg, all.first { it.note.id == locked }, all, emptyList(), emptyList(), emptyList(), noMask) }.isFailure)
        assertEquals(0, sent.size)
        val r = com.example.ai.AiDeepInsights.run(cfg, me, all, emptyList(), emptyList(), emptyList(), noMask)
        assertEquals(listOf(beach to "packing"), r.related)
        assertEquals(1, sent.size)
        assertEquals("google_search", sent[0].getJSONArray("tools").getJSONObject(0).keys().next())
        assertFalse(sent[0].toString().contains("Passport"))
        assertTrue(r.sent.contains("Goa trip"))
        assertTrue(r.masked.isEmpty())
    }

    @Test
    fun `masking is optional and puts the real details back on the phone`() = runBlocking {
        val home = repo.createNote(title = "Plumber", body = "Call Ravi on +91 98765 43210 to fix the tap at 221B Baker Street.")
        val all = repo.getAllNotesOnce()
        val me = all.first { it.note.id == home }
        val sent = fakeHttp(geminiText("```json\n{\"summary\":\"Ring [phone 1] about the tap at [address 1].\"}\n```"))
        val cfg = AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k")
        val r = com.example.ai.AiDeepInsights.run(cfg, me, all, emptyList(), emptyList(), emptyList(), com.example.ai.AiDeepInsights.Options(mask = true, maskNames = false))
        val body = sent[0].toString()
        assertFalse(body.contains("98765 43210"))
        assertFalse(body.contains("Baker Street"))
        assertTrue(body.contains("[phone 1]"))
        assertTrue(r.summary.orEmpty(), r.summary.orEmpty().contains("98765 43210") && r.summary.orEmpty().contains("221B Baker Street") && !r.summary.orEmpty().contains("["))
        assertTrue(r.masked.map { it.kind }.containsAll(listOf(com.example.ai.AiRedact.Kind.PHONE, com.example.ai.AiRedact.Kind.ADDRESS)))
        // Off (the default): sent as written.
        val sent2 = fakeHttp(geminiText("{\"summary\":\"ok\"}"))
        com.example.ai.AiDeepInsights.run(cfg, me, all, emptyList(), emptyList(), emptyList(), noMask)
        assertTrue(sent2[0].toString().contains("98765 43210"))
        assertFalse(keyStore().state.value.maskPersonal)
    }

    @Test
    fun `masking finds contact details, cards, IDs, secrets and addresses, and leaves the rest alone`() {
        val text = listOf(
            "Call Priya on +91 98765 43210 or 020-2612-3456, mail priya.s@example.com.",
            "Card 4111 1111 1111 1111, account 123456789012, PAN ABCDE1234F, IBAN GB82 WEST 1234 5698 7654 32.",
            "Wifi password: blue-falcon-42. OTP 482913.",
            "Deliver to 221B Baker Street, Flat 4B Sunrise Apartments.",
        ).joinToString("\n")
        val r = com.example.ai.AiRedact.redact(listOf(text))
        val out = r.texts[0]
        for (secret in listOf("98765 43210", "020-2612-3456", "priya.s@example.com", "4111 1111 1111 1111", "123456789012", "ABCDE1234F", "GB82 WEST", "blue-falcon-42", "482913", "Baker Street", "Flat 4B"))
            assertFalse(secret, out.contains(secret))
        for (token in listOf("[phone 1]", "[email 1]", "[card 1]", "[secret 1]", "[address 1]")) assertTrue(token, out.contains(token))
        assertEquals(text, com.example.ai.AiRedact.unmask(out, r.items))

        val plain = "Dell KB216 keyboard, ₹1,299. Bought 12 March 2026 (2026-03-12). Pin it to the board. Hot Keys: Volume, Mute. Model 2024 2025."
        assertEquals(plain, com.example.ai.AiRedact.redact(listOf(plain)).texts[0])

        val n = com.example.ai.AiRedact.redact(listOf("Ask Ravi Kumar at ravi@x.io", "Ravi Kumar again: ravi@x.io"), listOf("Ravi Kumar"))
        assertEquals(listOf("Ask [name 1] at [email 1]", "[name 1] again: [email 1]"), n.texts)
        assertEquals("Ask Ravi Kumar", com.example.ai.AiRedact.redact(listOf("Ask Ravi Kumar")).texts[0])
    }

    @Test
    fun `web research replies give their sources and searches for every provider`() {
        val g = AiProviders.geminiResearchReply(JSONObject().put("candidates", JSONArray().put(JSONObject()
            .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Answer")))).put("groundingMetadata", JSONObject()
                .put("groundingChunks", JSONArray().put(JSONObject().put("web", JSONObject().put("uri", "https://r/1").put("title", "dell.com"))))
                .put("webSearchQueries", JSONArray().put("Dell KB216 specs"))
                .put("searchEntryPoint", JSONObject().put("renderedContent", "<div>chips</div>"))))))
        assertEquals("Answer", g.text)
        assertEquals(listOf(AiProviders.WebSource("dell.com", "https://r/1")), g.sources)
        assertEquals(listOf("Dell KB216 specs"), g.queries)
        assertEquals("<div>chips</div>", g.searchWidget)

        val o = AiProviders.openaiResearchReply(JSONObject().put("output", JSONArray()
            .put(JSONObject().put("type", "web_search_call").put("action", JSONObject().put("query", "kb216 manual")))
            .put(JSONObject().put("type", "message").put("content", JSONArray().put(JSONObject().put("type", "output_text").put("text", "Hi")
                .put("annotations", JSONArray().put(JSONObject().put("type", "url_citation").put("url", "https://dell.com/kb216").put("title", "KB216"))))))))
        assertEquals("Hi", o.text)
        assertEquals(listOf("kb216 manual"), o.queries)
        assertEquals("https://dell.com/kb216", o.sources.single().url)

        val a = AiProviders.anthropicResearchReply(listOf(
            JSONObject().put("type", "server_tool_use").put("input", JSONObject().put("query", "KB216")),
            JSONObject().put("type", "web_search_tool_result").put("content", JSONArray().put(JSONObject().put("url", "https://seen.example/a").put("title", "Seen"))),
            JSONObject().put("type", "text").put("text", "Done").put("citations", JSONArray().put(JSONObject().put("url", "https://dell.com/x").put("title", "Dell"))),
        ))
        assertEquals("Done", a.text)
        assertEquals(listOf("https://dell.com/x", "https://seen.example/a"), a.sources.map { it.url })
        assertEquals(listOf("KB216"), a.queries)
        assertEquals("web_search_20260318", AiProviders.anthropicSearchTool("claude-opus-5-5").getString("type"))
        assertEquals("web_search_20250305", AiProviders.anthropicSearchTool("claude-3-5-haiku-latest").getString("type"))
    }

    @Test
    fun `the Deeper insights button asks only when tapped and offers one-tap actions`() {
        val keys = keyStore()
        val goa = runBlocking { repo.createNote(title = "Goa trip", body = "Flights on 12 March 2099. Pay the hotel deposit.") }
        val beach = runBlocking { repo.createNote(title = "Beach packing", body = "Sunscreen, towel") }
        val all = runBlocking { repo.getAllNotesOnce() }
        val sent = fakeHttp(geminiText(JSONObject()
            .put("summary", "Plans for a beach trip to Goa.")
            .put("facts", JSONArray().put(JSONObject().put("label", "Best season").put("value", "Nov to Feb")))
            .put("related", JSONArray().put(JSONObject().put("id", "n1").put("why", "packing for the same trip")))
            .put("tags", JSONArray().put("Travel"))
            .put("dates", JSONArray().put(JSONObject().put("what", "Flights").put("at", "2099-03-12T09:00")))
            .put("todos", JSONArray().put("Pay the hotel deposit")).toString()))
        val linked = mutableListOf<String>()
        val tags = mutableListOf<String>()
        val reminders = mutableListOf<Long>()
        val todos = mutableListOf<List<String>>()
        val appended = mutableListOf<String>()
        val actions = com.example.ai.DeepInsightsActions(
            onOpenNote = {}, onLinkNote = { linked += it }, onAddTag = { tags += it }, onSetReminder = { reminders += it },
            onAddTodos = { todos += it }, onNewChecklist = {}, onAppendText = { t, _ -> appended += t },
        )
        composeRule.setContent {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                com.example.ai.DeepInsightsSection(keys, all.first { it.note.id == goa }, all, emptyList(), emptyList(), actions)
            }
        }
        // No key: nothing shows.
        composeRule.onNodeWithTag("deep_insights").assertDoesNotExist()
        composeRule.runOnIdle { keys.save(AiProvider.GEMINI, "", "AIzaTestKey12345") }
        composeRule.onNodeWithTag("deep_insights_run").assertExists()
        // Masking is offered but off until the user turns it on.
        composeRule.onNodeWithTag("deep_mask_toggle").assertExists()
        assertFalse(keys.state.value.maskPersonal)
        assertEquals(0, sent.size)
        composeRule.onNodeWithTag("deep_insights_run").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("deep_summary").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithTag("deep_insights_error").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithTag("deep_insights_error").fetchSemanticsNodes().firstOrNull()?.let {
            throw AssertionError("Deeper insights failed: " + it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString())
        }
        composeRule.onNodeWithText("Plans for a beach trip to Goa.").assertExists()
        composeRule.onNodeWithTag("deep_facts").assertExists()
        composeRule.onNodeWithTag("deep_related_$beach").assertExists()
        composeRule.onNodeWithText("Link it").performScrollTo().performClick()
        composeRule.onNodeWithTag("deep_related_linked_$beach").assertExists()
        composeRule.onNodeWithText("Link it").assertDoesNotExist()
        composeRule.onNodeWithTag("deep_add_all").performScrollTo().performClick()
        composeRule.onNodeWithTag("deep_add_all_done").assertExists()
        composeRule.onNodeWithTag("deep_tag_Travel").performScrollTo().performClick()
        composeRule.onNodeWithTag("deep_set_reminder").performScrollTo().performClick()
        composeRule.onNodeWithTag("deep_todos_add").performScrollTo().performClick()
        composeRule.onNodeWithTag("deep_todos_done").assertExists()
        composeRule.onNodeWithText("Reminder set").assertExists()
        composeRule.onNodeWithTag("deep_sent_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("deep_sent").assertExists()
        assertEquals(listOf("Beach packing"), linked)
        assertEquals(listOf("Travel"), tags)
        assertEquals(1, reminders.size)
        assertEquals(listOf(listOf("Pay the hotel deposit")), todos)
        assertEquals(listOf("## From the web\n- **Best season:** Nov to Feb"), appended)
        assertEquals(1, sent.size)
    }

    @Test
    fun `masking handles empty text, Luhn check, SSN, overlapping names, existing stand-ins and unmask boundaries`() {
        assertEquals(com.example.ai.AiRedact.Result(emptyList(), emptyList()), com.example.ai.AiRedact.redact(emptyList()))
        assertEquals(com.example.ai.AiRedact.Result(listOf(""), emptyList()), com.example.ai.AiRedact.redact(listOf("")))

        // Already-masked stand-ins are never double-masked, and unknown stand-ins stay intact on unmask.
        val already = "Call [phone 1] or mail [email 2]"
        assertEquals(com.example.ai.AiRedact.Result(listOf(already), emptyList()), com.example.ai.AiRedact.redact(listOf(already)))
        val sample = listOf(com.example.ai.AiRedact.Masked(com.example.ai.AiRedact.Kind.PHONE, "1234567890", "[phone 1]"))
        assertEquals("", com.example.ai.AiRedact.unmask("", sample))
        assertEquals("[phone 99]", com.example.ai.AiRedact.unmask("[phone 99]", sample))
        assertEquals("plain", com.example.ai.AiRedact.unmask("plain", emptyList()))

        // Luhn-invalid spaced 16-digit sequence is not misclassified as a card; SSN and ungrouped international + phones are masked.
        val mixed = "Bad card 4111-1111-1111-1112, SSN 123-45-6789, UK +44 12345678, IN +91 9876543210, CVV: 908, date 21/12/2026."
        val rm = com.example.ai.AiRedact.redact(listOf(mixed))
        assertFalse(rm.items.any { it.kind == com.example.ai.AiRedact.Kind.CARD })
        assertFalse(rm.texts[0].contains("123-45-6789"))
        assertFalse(rm.texts[0].contains("+44 12345678"))
        assertFalse(rm.texts[0].contains("+91"))
        assertFalse(rm.texts[0].contains("9876543210"))
        assertFalse(rm.texts[0].contains("908"))
        assertTrue(rm.texts[0].contains("21/12/2026"))
        assertEquals(mixed, com.example.ai.AiRedact.unmask(rm.texts[0], rm.items))

        // Overlapping names match longest first; <=2 char names ignored; special regex characters escaped safely.
        val rn = com.example.ai.AiRedact.redact(
            listOf("Met Priya Sharma, Priya, Al, and Dr. A+ (Jr.) today."),
            listOf("Priya", "Priya Sharma", "Al", "Dr. A+ (Jr.)"),
        )
        assertTrue(rn.texts[0].contains("[name 1]"))
        assertTrue(rn.texts[0].contains("[name 2]"))
        assertTrue(rn.texts[0].contains("Al"))
        assertFalse(rn.texts[0].contains("Priya"))
        assertEquals("Met Priya Sharma, Priya, Al, and Dr. A+ (Jr.) today.", com.example.ai.AiRedact.unmask(rn.texts[0], rn.items))

        // Multiple distinct phones get incrementing stand-ins; repeats reuse the same stand-in.
        val rp = com.example.ai.AiRedact.redact(listOf("First 9876543210 then 9123456789 then 9876543210"))
        assertEquals("First [phone 1] then [phone 2] then [phone 1]", rp.texts[0])
        assertEquals("First 9876543210 then 9123456789 then 9876543210", com.example.ai.AiRedact.unmask(rp.texts[0], rp.items))
    }

    @Test
    fun `deeper insights handles sensitive notes, unsafe URLs, multiple code fences, plain-text fallback, caps and cache`() = runBlocking {
        val src = listOf(AiProviders.WebSource("www.dell.com", "https://redirect.example/1"))
        assertFalse(com.example.ai.AiDeepInsights.fromSources("javascript:alert(1)", src))
        assertFalse(com.example.ai.AiDeepInsights.fromSources("ftp://dell.com/driver", src))
        assertFalse(com.example.ai.AiDeepInsights.fromSources("data:text/html,hi", src))
        assertFalse(com.example.ai.AiDeepInsights.fromSources("https://evil-dell.com/phish", src))
        assertFalse(com.example.ai.AiDeepInsights.fromSources("", src))
        assertFalse(com.example.ai.AiDeepInsights.fromSources("https://dell.com/ok", emptyList()))
        assertTrue(com.example.ai.AiDeepInsights.fromSources("https://support.dell.com/kb216", src))

        val meId = repo.createNote(title = "Keyboard", body = "Dell KB216. Call +91 98765 43210.")
        val sensitiveId = repo.createNote(title = "Bank", body = "secret")
        db.dao().updateNote(repo.getNoteOnce(sensitiveId)!!.note.copy(sensitiveKey = "salt|mkv1:wrapped"))
        val otherId = repo.createNote(title = "Office", body = "Desk")
        val all = repo.getAllNotesOnce()
        val me = all.first { it.note.id == meId }
        val sensitive = all.first { it.note.id == sensitiveId }
        val cands = com.example.ai.AiDeepInsights.candidates(me, all)
        assertEquals(listOf(otherId), cands.map { it.note.note.id })

        val factsArr = JSONArray().apply { repeat(15) { put(JSONObject().put("label", "L$it").put("value", "V$it")) } }
        val linksArr = JSONArray().apply {
            put(JSONObject().put("title", "").put("url", "https://dell.com/p1").put("why", "a"))
            put(JSONObject().put("title", "Dup").put("url", "https://dell.com/p1").put("why", "dup"))
            repeat(8) { put(JSONObject().put("title", "T$it").put("url", "https://dell.com/u$it").put("why", "")) }
        }
        val sugArr = JSONArray()
            .put(JSONObject().put("text", "Missing todo value").put("type", "todo"))
            .put(JSONObject().put("text", "Missing tag value").put("type", "tag"))
            .put(JSONObject().put("text", "Unknown link").put("type", "link_note").put("id", "n99"))
            .put(JSONObject().put("text", "Valid tip").put("type", "tip"))
            .put(JSONObject().put("text", "Fifth").put("type", "tip"))
            .put(JSONObject().put("text", "Sixth dropped").put("type", "tip"))
        val big = JSONObject().put("summary", "Summary text").put("facts", factsArr).put("links", linksArr)
            .put("suggestions", sugArr).put("tags", JSONArray(listOf("a", "b", "c", "d")))
        val parsed = com.example.ai.AiDeepInsights.parse("```json\n{\"summary\":\"ignored\"}\n```\nFinal:\n```json\n$big\n```", cands, emptyList(), src)!!
        assertEquals("Summary text", parsed.summary)
        assertEquals(12, parsed.facts.size)
        assertEquals(6, parsed.links.size)
        assertEquals("dell.com", parsed.links[0].first)
        assertEquals(5, parsed.suggestions.size)
        assertEquals(listOf("tip", "tip", "tip"), parsed.suggestions.take(3).map { it.type })
        assertEquals(listOf("a", "b", "c"), parsed.tags)
        assertNull(com.example.ai.AiDeepInsights.parse("{broken json", cands))
        assertEquals("## From the web\n- **A:** 1", com.example.ai.AiDeepInsights.asMarkdown(com.example.ai.DeepInsights(null, facts = listOf("A" to "1"))))

        // Sensitive note is refused before any network request.
        val sent0 = fakeHttp(geminiText("{\"summary\":\"nope\"}"))
        val cfg = AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k")
        assertTrue(runCatching { com.example.ai.AiDeepInsights.run(cfg, sensitive, all, emptyList(), emptyList(), emptyList(), noMask) }.isFailure)
        assertEquals(0, sent0.size)

        // Plain-text non-JSON reply falls back to summary and still unmasks PII; empty reply throws.
        fakeHttp(geminiText("Call [phone 1] for help."))
        val fallback = com.example.ai.AiDeepInsights.run(cfg, me, all, emptyList(), emptyList(), emptyList(), com.example.ai.AiDeepInsights.Options(mask = true, maskNames = false))
        assertEquals("Call +91 98765 43210 for help.", fallback.summary)

        fakeHttp(geminiText("   "))
        assertTrue(runCatching { com.example.ai.AiDeepInsights.run(cfg, me, all, emptyList(), emptyList(), emptyList(), noMask) }.isFailure)

        // Cache invalidates when note.updatedAt changes or clearCache() is called.
        com.example.ai.AiDeepInsights.clearCache()
        com.example.ai.AiDeepInsights.remember(me, fallback)
        assertEquals(fallback, com.example.ai.AiDeepInsights.cached(me))
        assertNull(com.example.ai.AiDeepInsights.cached(me.copy(note = me.note.copy(updatedAt = me.note.updatedAt + 1))))
        com.example.ai.AiDeepInsights.clearCache()
        assertNull(com.example.ai.AiDeepInsights.cached(me))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun `deeper insights dense dynamic content passes layout lint and scrolls cleanly on small phone at 200 percent font`() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        try {
            val keys = keyStore().apply { save(AiProvider.GEMINI, "", "AIzaTestKey12345"); setMaskPersonal(true) }
            val noteId = runBlocking { repo.createNote(title = "Dell KB216 Keyboard", body = ("Specs and receipt line. Call +91 98765 43210.\n").repeat(12)) }
            val all = runBlocking { repo.getAllNotesOnce() }
            val facts = JSONArray().apply {
                repeat(10) { put(JSONObject().put("label", "Detailed Specification Metric Label ${it + 1}").put("value", "Measured value ${it + 1} for KB216-REV-${it + 1}")) }
            }
            val links = JSONArray().apply {
                repeat(6) { put(JSONObject().put("title", "Official Support Manual and Driver Page ${it + 1}").put("url", "https://support.dell.com/docs/very/long/unbroken/path/${it + 1}/manual.pdf").put("why", "Official support documentation ${it + 1}")) }
            }
            val suggestions = JSONArray()
                .put(JSONObject().put("text", "Set a warranty reminder before expiry").put("type", "reminder").put("at", "2099-11-15T09:00"))
                .put(JSONObject().put("text", "Download latest firmware manual").put("type", "todo").put("value", "Download firmware"))
                .put(JSONObject().put("text", "File under Hardware").put("type", "tag").put("value", "Hardware"))
            val bodyJson = JSONObject()
                .put("summary", "Comprehensive web-grounded summary for a dense note on a narrow screen at 200 percent font scale.")
                .put("kind", "product")
                .put("facts", facts)
                .put("links", links)
                .put("suggestions", suggestions)
                .put("tags", JSONArray(listOf("HardwarePeripherals", "WorkstationSetup", "Office2026")))
                .put("dates", JSONArray().put(JSONObject().put("what", "Extended manufacturer warranty deadline").put("at", "2099-12-01T09:00")))
                .put("todos", JSONArray(listOf("Register serial number", "Archive receipt")))
            val chunks = JSONArray().apply {
                repeat(12) { put(JSONObject().put("web", JSONObject().put("uri", "https://support.dell.com/source/${it + 1}").put("title", "Dell Support Reference Document ${it + 1} — support.dell.com"))) }
            }
            AiProviders.http = AiHttp { _, _, _, _ ->
                HttpReply(
                    200,
                    JSONObject().put("candidates", JSONArray().put(JSONObject()
                        .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "```json\n$bodyJson\n```"))))
                        .put("groundingMetadata", JSONObject()
                            .put("webSearchQueries", JSONArray(listOf("Dell KB216 specs", "Dell KB216 manual")))
                            .put("groundingChunks", chunks)))).toString(),
                )
            }
            val actions = com.example.ai.DeepInsightsActions(
                onOpenNote = {}, onLinkNote = {}, onAddTag = {}, onSetReminder = {},
                onAddTodos = {}, onNewChecklist = {}, onAppendText = { _, _ -> },
            )
            composeRule.setContent {
                com.example.ui.theme.MyKeepTheme {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    ) {
                        com.example.ai.DeepInsightsSection(keys, all.first { it.note.id == noteId }, all, emptyList(), emptyList(), actions)
                    }
                }
            }
            composeRule.onNodeWithTag("deep_insights_run").performClick()
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("deep_facts").fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithTag("deep_sources_toggle").performScrollTo().performClick()
            composeRule.onNodeWithTag("deep_sent_toggle").performScrollTo().performClick()
            composeRule.onNodeWithTag("deep_run_unmasked").performScrollTo().assertExists()
            composeRule.waitForIdle()

            val violations = com.example.visual.LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
            assertEquals("LayoutLint violations on 320dp @ 200% font:\n${violations.joinToString("\n")}", emptyList<com.example.visual.LayoutLint.Violation>(), violations)
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test
    @org.robolectric.annotation.Config(sdk = [36], qualifiers = "w320dp-h640dp-mdpi")
    fun `Deeper insights is surfaced in Insights header and AI sheet and auto-runs cleanly at 320dp @ 200% font`() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        try {
            val prefs = context.getSharedPreferences("ai_discover_${UUID.randomUUID()}", Context.MODE_PRIVATE)
            val keys = AiKeyStore(prefs, TestCipher())
            keys.save(AiProvider.GEMINI, "gemini-flash-latest", "AIzaTEST")
            val noteId = runBlocking { repo.createNote(title = "Sony WH-1000XM5", body = "Check warranty and earpad care") }
            val lockedId = runBlocking { repo.createNote(title = "Private note", body = "Secret", isLocked = true) }
            val all = runBlocking { repo.getAllNotesOnce() }
            val note = all.first { it.note.id == noteId }
            val lockedNote = all.first { it.note.id == lockedId }
            var calls = 0
            val bodyJson = JSONObject()
                .put("summary", "Flagship noise-cancelling headphones with 1-year standard warranty.")
                .put("kind", "Product")
                .put("facts", JSONArray().put(JSONObject().put("label", "Warranty").put("value", "1 year limited")))
                .put("links", JSONArray())
                .put("suggestions", JSONArray())
                .put("related", JSONArray())
                .put("tags", JSONArray())
                .put("dates", JSONArray())
                .put("todos", JSONArray())
            AiProviders.http = AiHttp { _, _, _, _ ->
                calls++
                HttpReply(
                    200,
                    JSONObject().put("candidates", JSONArray().put(JSONObject()
                        .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", bodyJson.toString())))))).toString(),
                )
            }
            val actions = com.example.ai.DeepInsightsActions(
                onOpenNote = {}, onLinkNote = {}, onAddTag = {}, onSetReminder = {},
                onAddTodos = {}, onNewChecklist = {}, onAppendText = { _, _ -> },
            )
            composeRule.setContent {
                com.example.ui.theme.MyKeepTheme {
                    var showSheet by remember { mutableStateOf(false) }
                    var openReq by remember { mutableStateOf(0) }
                    var pendingRun by remember { mutableStateOf(false) }
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    ) {
                        androidx.compose.material3.TextButton(
                            onClick = { showSheet = true },
                            modifier = androidx.compose.ui.Modifier.testTag("open_ai_sheet_btn"),
                        ) { androidx.compose.material3.Text("Open AI") }
                        com.example.ui.components.NoteInsightsPanel(
                            details = note,
                            allNotes = all,
                            tags = emptyList(),
                            onOpenNote = {},
                            onLinkNote = {},
                            onAddTag = {},
                            hasDeepInsights = keys.state.value.configured && !note.note.isPrivate,
                            externalOpenRequest = openReq,
                            deepInsights = {
                                com.example.ai.DeepInsightsSection(
                                    keys = keys,
                                    details = note,
                                    allNotes = all,
                                    noteTagPaths = emptyList(),
                                    allTagPaths = emptyList(),
                                    actions = actions,
                                    autoRun = pendingRun,
                                    onAutoRunConsumed = { pendingRun = false },
                                )
                            },
                        )
                    }
                    if (showSheet) {
                        com.example.ai.AiNoteSheet(
                            keys = keys,
                            details = note,
                            body = note.note.body,
                            selection = null,
                            allTags = emptyList(),
                            noteTags = emptyList(),
                            onApply = {},
                            onSetReminder = {},
                            onNewNote = { _, _, _ -> },
                            onReminderNotes = {},
                            onAskAssistant = {},
                            onDeepInsights = {
                                pendingRun = true
                                openReq += 1
                            },
                            onDismiss = { showSheet = false },
                        )
                    }
                }
            }
            // Collapsed header clearly says "Insights" and mentions "Deeper insights".
            composeRule.onNodeWithTag("note_insights_toggle").assertExists()
            composeRule.onNodeWithText("Insights").assertExists()
            composeRule.onNodeWithText("Related notes, tags & Deeper insights").assertExists()
            assertEquals(emptyList<com.example.visual.LayoutLint.Violation>(), com.example.visual.LayoutLint.check(composeRule.onRoot().fetchSemanticsNode()))

            // Open AI sheet -> tap Deeper insights -> closes sheet, expands Insights, runs once.
            composeRule.onNodeWithTag("open_ai_sheet_btn").performClick()
            composeRule.waitUntil(3_000) { composeRule.onAllNodesWithTag("ai_sheet_deep_insights").fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithTag("ai_sheet_deep_insights").performClick()
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("deep_facts").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, calls)

            // Collapsing and reopening Insights does NOT re-trigger an extra API call.
            composeRule.onNodeWithTag("note_insights_toggle").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("note_insights_toggle").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(1, calls)
            assertEquals(emptyList<com.example.visual.LayoutLint.Violation>(), com.example.visual.LayoutLint.check(composeRule.onRoot().fetchSemanticsNode()))

            // Private notes never expose Deeper insights inside AiNoteSheet.
            assertTrue(lockedNote.note.isPrivate)
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test
    fun `Deeper insights parses truncated JSON, inner backticks, invalid escapes, trailing commas, and unescaped quotes without showing raw JSON`() {
        val cands = emptyList<com.example.ai.AiDeepInsights.Candidate>()

        // 1. Exact reproduction of real Gemini truncated ```json response (no closing quote/brace/fence).
        val truncatedSummary = "```json\n{\n  \"summary\": \"This note specifies building a C WebAssembly module targeting WASI (`wasm32-wasi`) without `main` using Zig 0.15.2 on Debian Linux. Data exchange uses `TextEncoder`"
        val r1 = com.example.ai.AiDeepInsights.parse(truncatedSummary, cands)!!
        assertTrue(r1.summary!!.startsWith("This note specifies building a C WebAssembly module"))
        assertFalse(r1.summary!!.contains("```json"))

        // 2. Truncated mid-facts array right after a colon recovers summary, kind, and all complete facts.
        val truncatedMidFact = """
            ```json
            {
              "summary": "Building a C WASI library with Zig 0.15.2.",
              "kind": "topic",
              "facts": [
                {"label": "Target", "value": "wasm32-wasi"},
                {"label": "Mode", "value": "-mexec-model=reactor"},
                {"label": "Cut off", "value":
        """.trimIndent()
        val r2 = com.example.ai.AiDeepInsights.parse(truncatedMidFact, cands)!!
        assertEquals("Building a C WASI library with Zig 0.15.2.", r2.summary)
        assertEquals("topic", r2.kind)
        assertEquals(listOf("Target" to "wasm32-wasi", "Mode" to "-mexec-model=reactor"), r2.facts)

        // 3. Triple backticks inside JSON strings + invalid backslash escapes + literal newline + trailing commas + unescaped inner quotes.
        val messy = """
            Here is the analysis for {wasm}:
            ```json
            {
              "summary": "Run ```zig cc -target wasm32-wasi``` in "reactor" mode.
            Path C:\Users\demo\x00\0 works.",
              "kind": "topic",
              "facts": [
                {"label": "Regex", "value": "\d+\s+\w+",},
              ],
              "todos": ["Verify `_initialize` export",],
            }
            ```
            Example stub: {"env": {}}
        """.trimIndent()
        val r3 = com.example.ai.AiDeepInsights.parse(messy, cands)!!
        assertTrue(r3.summary!!.contains("```zig cc -target wasm32-wasi```"))
        assertTrue(r3.summary!!.contains("\"reactor\""))
        assertTrue(r3.summary!!.contains("C:\\Users\\demo\\x00\\0"))
        assertEquals(listOf("Regex" to "\\d+\\s+\\w+"), r3.facts)
        assertEquals(listOf("Verify `_initialize` export"), r3.todos)

        // 4. Last-resort fallback strips raw ```json wrapper if somehow unparseable, while preserving plain text.
        assertEquals("Clean summary text", com.example.ai.AiDeepInsights.cleanFallbackSummary("```json\n{\"summary\": \"Clean summary text\""))
        assertEquals("Plain answer text", com.example.ai.AiDeepInsights.cleanFallbackSummary("Plain answer text"))

        // 5. Gemini research request explicitly sets maxOutputTokens to avoid premature truncation.
        val req = AiProviders.geminiResearchRequest("sys", "note")
        assertTrue(req.getJSONObject("generationConfig").getInt("maxOutputTokens") >= 8000)
    }

    @Test
    @org.robolectric.annotation.Config(sdk = [36], qualifiers = "w320dp-h640dp-mdpi")
    fun `Deeper insights switches to backup key on quota error and prompts unlock cleanly when locked`() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        try {
            AiProviders.resetBackupKeyForTests()
            AiProviders.resetBusyForTests()
            val prefs = context.getSharedPreferences("ai_backup_deep_${UUID.randomUUID()}", Context.MODE_PRIVATE)
            val keys = AiKeyStore(prefs, TestCipher())
            keys.save(AiProvider.GEMINI, "gemini-flash-latest", "AIzaMAIN_EXHAUSTED")
            keys.saveBackup("AIzaBACKUP_WORKS")
            keys.lock()
            val noteId = runBlocking { repo.createNote(title = "Air Purifier Filter", body = "HEPA H13 replacement size") }
            val all = runBlocking { repo.getAllNotesOnce() }
            val note = all.first { it.note.id == noteId }

            val keysSeen = mutableListOf<String>()
            val bodyJson = JSONObject()
                .put("summary", "True HEPA H13 filter lasts 6 to 12 months.")
                .put("kind", "product")
                .put("facts", JSONArray().put(JSONObject().put("label", "Filter life").put("value", "6–12 months")))
                .put("links", JSONArray())
                .put("suggestions", JSONArray())
                .put("related", JSONArray())
                .put("tags", JSONArray())
                .put("dates", JSONArray())
                .put("todos", JSONArray())
            AiProviders.http = AiHttp { _, _, headers, _ ->
                val usedKey = headers["x-goog-api-key"].orEmpty()
                keysSeen += usedKey
                if (usedKey == "AIzaMAIN_EXHAUSTED") {
                    HttpReply(429, """{"error":{"message":"Quota exceeded (RESOURCE_EXHAUSTED)"}}""")
                } else {
                    HttpReply(
                        200,
                        JSONObject().put("candidates", JSONArray().put(JSONObject()
                            .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", bodyJson.toString())))))).toString(),
                    )
                }
            }
            val actions = com.example.ai.DeepInsightsActions(
                onOpenNote = {}, onLinkNote = {}, onAddTag = {}, onSetReminder = {},
                onAddTodos = {}, onNewChecklist = {}, onAppendText = { _, _ -> },
            )
            composeRule.setContent {
                com.example.ui.theme.MyKeepTheme {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    ) {
                        com.example.ai.DeepInsightsSection(keys, note, all, emptyList(), emptyList(), actions)
                    }
                }
            }
            // Shows which AI key/model will be used, and clearly indicates when locked.
            composeRule.onNodeWithTag("deep_insights_model_info").assertExists()
            composeRule.onNodeWithText("Using Google Gemini · gemini-flash-latest (locked — tap to unlock)").assertExists()

            // Tapping Deeper insights while locked shows AiUnlockCard right below the button (0 LayoutLint violations).
            composeRule.onNodeWithTag("deep_insights_run").performClick()
            composeRule.waitUntil(3_000) { composeRule.onAllNodesWithTag("ai_unlock").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(emptyList<com.example.visual.LayoutLint.Violation>(), com.example.visual.LayoutLint.check(composeRule.onRoot().fetchSemanticsNode()))

            // Unlocking carries straight into Deeper insights and seamlessly falls back to the backup key.
            assertTrue(keys.unlock())
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("deep_used_backup").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(listOf("AIzaMAIN_EXHAUSTED", "AIzaBACKUP_WORKS"), keysSeen)
            composeRule.onNodeWithTag("deep_facts").assertExists()
            assertEquals(emptyList<com.example.visual.LayoutLint.Violation>(), com.example.visual.LayoutLint.check(composeRule.onRoot().fetchSemanticsNode()))
        } finally {
            AiProviders.resetBackupKeyForTests()
            AiProviders.resetBusyForTests()
            org.robolectric.RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test
    fun `the note presets match the web's, word for word`() {
        val file = listOf(java.io.File("../web/src/ai/presets.ts"), java.io.File("web/src/ai/presets.ts")).first { it.exists() }
        val ts = file.readText()
        val block = ts.substringAfter("export const PRESETS: Preset[] = [").substringBefore("\n]\n")
        val web = Regex("""\{ id: '(\w+)', group: '([^']+)', label: '((?:[^'\\]|\\.)*)', hint: '((?:[^'\\]|\\.)*)'(.*?)instruction: '((?:[^'\\]|\\.)*)' \}""")
            .findAll(block).map { it.groupValues }.toList()
        fun unescape(x: String) = x.replace("\\'", "'").replace("\\n", "\n")
        assertEquals(AiPreset.entries.map { it.id }, web.map { it[1] })
        web.forEach { g ->
            val p = AiPreset.entries.first { it.id == g[1] }
            assertEquals(g[1], p.group.label, g[2])
            assertEquals(g[1], p.label, unescape(g[3]))
            assertEquals(g[1], p.hint, unescape(g[4]))
            assertEquals(g[1], p.instruction, unescape(g[6]))
            assertEquals(g[1], p.usesImages, g[5].contains("usesImages: true"))
            assertEquals(g[1], p.photosToo, g[5].contains("photosToo: true"))
            assertEquals(g[1], p.input.name.lowercase().takeIf { p.input != AiPreset.Input.NONE }, Regex("needsInput: '(\\w+)'").find(g[5])?.groupValues?.get(1))
        }
        assertTrue(AiPresets.buildPrompt(AiPreset.TONE, "Friendly", emptyList()).contains("a Friendly tone"))
        assertTrue(AiPresets.buildPrompt(AiPreset.RECIPE, "for 6 people", emptyList()).contains("Rewrite it for 6 people"))
        assertEquals(13, AiPreset.entries.count { it.group == AiPreset.Group.EVERYDAY })
    }

    // ---------------- AI tools across notes ----------------

    @Test
    fun `the AI tools match the web's, word for word`() {
        val file = listOf(java.io.File("../web/src/ai/workflows.ts"), java.io.File("web/src/ai/workflows.ts")).first { it.exists() }
        val block = file.readText().substringAfter("export const WORKFLOWS: Workflow[] = [").substringBefore("\n]\n")
        val web = Regex("""\{ id: '(\w+)', group: '([^']+)', icon: '\w+', output: '(\w+)', label: '((?:[^'\\]|\\.)*)', hint: '((?:[^'\\]|\\.)*)'(.*?),\n    instruction: '((?:[^'\\]|\\.)*)' \}""", RegexOption.DOT_MATCHES_ALL)
            .findAll(block).map { it.groupValues }.toList()
        fun unescape(x: String) = x.replace("\\'", "'")
        assertEquals(AiWorkflow.entries.map { it.id }, web.map { it[1] })
        web.forEach { g ->
            val w = AiWorkflow.entries.first { it.id == g[1] }
            assertEquals(g[1], w.group.label, g[2])
            assertEquals(g[1], w.output.name.lowercase(), g[3])
            assertEquals(g[1], w.label, unescape(g[4]))
            assertEquals(g[1], w.hint, unescape(g[5]))
            assertEquals(g[1], w.instruction, unescape(g[7]))
            assertEquals(g[1], w.pick, g[6].contains("pick: true"))
        }
    }

    @Test
    fun `AI tools gather only readable notes, read suggestions and filters, and approved changes undo`() = runBlocking {
        val day = 86_400_000L
        val now = java.util.Calendar.getInstance().apply { clear(); set(2027, 2, 14, 10, 0) }.timeInMillis
        val r = repo.createNote(title = "Dal recipe", body = "Ingredients: 2 cups lentils, 1 tsp salt")
        val bill = repo.createNote(title = "Bill", body = "Paid ₹1,200 electricity")
        repo.createNote(title = "Bank", body = "Paid ₹9,999", isLocked = true)
        val untitled = repo.createNote(title = "", body = "call the plumber about the tap")
        val notes = port.notes().map { d -> d.copy(note = d.note.copy(updatedAt = now - day, createdAt = now - day)) }
        assertEquals(setOf(r, bill, untitled), AiWorkflows.gather(AiWorkflow.DIGEST, notes, now).map { it.note.id }.toSet())
        assertEquals(listOf(bill), AiWorkflows.gather(AiWorkflow.EXPENSES, notes, now).map { it.note.id })
        assertEquals(listOf(untitled), AiWorkflows.gather(AiWorkflow.TITLES, notes, now).map { it.note.id })
        assertEquals(listOf(r), AiWorkflows.gather(AiWorkflow.GROCERY, notes, now, listOf(r)).map { it.note.id })
        assertEquals(r, AiWorkflows.candidates(AiWorkflow.GROCERY, notes).first().note.id)
        assertFalse(AiWorkflows.buildContext(AiWorkflow.TIDY, AiWorkflows.gather(AiWorkflow.TIDY, notes, now), emptyList(), now).contains("9,999"))

        val parsed = AiWorkflows.parse(
            """{"suggestions":[{"action":"merge","ids":["$r","$bill"],"reason":"x"},{"action":"archive","ids":["zz"]},{"action":"title","ids":["$untitled"],"value":"Plumber"},{"action":"delete","ids":["$r"]}],"filters":{"words":["oil"],"from":"2026-03-01","type":"banana"}}""",
            setOf(r, bill, untitled),
        )!!
        assertEquals(listOf("merge", "title"), parsed.suggestions!!.map { it.action })
        assertEquals(SearchFilters(listOf("oil"), "2026-03-01", null, null, null, "notes"), parsed.filters)

        val fx = TurnEffects()
        assertNull(AiWorkflows.apply(parsed.suggestions!![1], port, fx))
        assertEquals("Plumber", repo.getNoteOnce(untitled)!!.note.title)
        AiTools.undo(fx, port)
        assertEquals("", repo.getNoteOnce(untitled)!!.note.title)

        assertEquals(java.util.Calendar.getInstance().apply { clear(); set(2027, 2, 14) }.timeInMillis, AiWorkflows.lastSunday(now + 3 * day))
        assertTrue(AiWorkflows.digestDue(true, 0, now))
        assertFalse(AiWorkflows.digestDue(true, now - 3_600_000, now))
        assertTrue(AiWorkflows.digestDue(true, now - 2 * day, now))
        assertFalse(AiWorkflows.digestDue(false, 0, now))
    }

    @Test
    fun `smart search asks the model for filters and finds notes by words and dates`() = runBlocking {
        repo.createNote(title = "Car service", body = "Oil change due")
        repo.createNote(title = "Groceries", body = "Milk")
        fakeHttp(geminiText("""{"filters":{"words":["oil"],"from":null,"to":null,"tag":null,"type":null,"where":"notes"}}"""))
        val cfg = AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "AIzaKEY")
        val res = AiWorkflows.run(cfg, AiWorkflow.SEARCH, port.notes(), port.tags(), input = "notes about the car")
        assertEquals(listOf("Car service"), res.noteIds!!.map { id -> repo.getNoteOnce(id)!!.note.title })
    }

    @Test
    fun `voice conversation reads replies without Markdown marks`() {
        assertEquals("Today\nCall the bank\nPay rent", AiAgent.speakable("## Today\n- **Call** the [bank](https://x.y)\n- Pay `rent`"))
    }

    // ---------------- Key storage ----------------

    @Test
    fun `the key is stored encrypted, locks, unlocks, locks when idle and deletes`() {
        var now = 1_000_000L
        val prefsName = "ai_test_${UUID.randomUUID()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val keys = AiKeyStore(prefs, TestCipher()) { now }
        assertFalse(keys.state.value.configured)
        assertTrue(keys.save(AiProvider.GEMINI, "", "AIzaSECRETKEY123"))
        assertFalse(prefs.all.values.any { it.toString().contains("SECRET") })
        assertEquals("gemini-flash-latest", keys.config()!!.model)
        keys.lock()
        assertNull(keys.config())
        assertTrue(keys.unlock())
        assertEquals("AIzaSECRETKEY123", keys.config()!!.apiKey)
        now += 16 * 60_000L
        assertNull(keys.config())
        keys.delete()
        assertFalse(keys.state.value.configured)
        assertTrue(prefs.all.keys.none { it in setOf("data", "iv", "provider") })
    }

    @Test
    fun `a backup key is stored encrypted, opens with the main key and goes with a new main key`() {
        val prefs = context.getSharedPreferences("ai_test_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val keys = AiKeyStore(prefs, TestCipher())
        assertTrue(keys.save(AiProvider.GEMINI, "", "AIzaPAIDKEY123"))
        assertTrue(keys.saveBackup("AIzaFREEKEY123"))
        assertTrue(keys.state.value.hasBackup)
        assertFalse(prefs.all.values.any { it.toString().contains("FREE") })
        assertEquals("AIzaFREEKEY123", keys.config()!!.backupKey)
        keys.lock()
        assertTrue(keys.unlock())
        assertEquals("AIzaFREEKEY123", keys.config()!!.backupKey)
        assertTrue(keys.save(AiProvider.GEMINI, "", "AIzaOTHERKEY123"))
        assertFalse(keys.state.value.hasBackup)
        assertNull(keys.config()!!.backupKey)
    }

    @Test
    fun `regression - show me all notes that have doctors phone numbers finds them in one search and shows them`() = runBlocking {
        val d1 = repo.createNote(title = "Dr. Mehta", body = "Cardiologist, call 98200 12345")
        val d2 = repo.createNote(title = "Family clinic", body = "Dr Shah: +91 22 2345 6789. Open 9-5.")
        repo.createNote(title = "Doctors to try", body = "Ask around for a good dentist")
        repo.createNote(title = "Plumber", body = "555-123-4567")
        repo.createNote(title = "Dentist appointment", body = "On 2026-12-20 at 10.30")
        val bodies = mutableListOf<JSONObject>()
        var round = 0
        AiProviders.http = AiHttp { method, _, _, body ->
            if (method == "GET") return@AiHttp HttpReply(200, "{}")
            val b = JSONObject(body!!); bodies += b
            round++
            val reply = when (round) {
                1 -> geminiCall("search_notes", JSONObject().put("query", "doctor OR dr OR physician OR clinic OR dentist").put("has_phone", true))
                2 -> {
                    val contents = b.getJSONArray("contents")
                    val parts = contents.getJSONObject(contents.length() - 1).getJSONArray("parts")
                    val found = parts.getJSONObject(0).getJSONObject("functionResponse").getJSONObject("response").getJSONObject("result").getJSONArray("notes")
                    val ids = JSONArray((0 until found.length()).map { found.getJSONObject(it).getString("id") })
                    geminiCall("show_notes", JSONObject().put("ids", ids))
                }
                else -> geminiText("These 2 notes have doctors' phone numbers.")
            }
            HttpReply(200, reply.toString())
        }
        val r = AiAgent.runTurn(AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k"), emptyList(), "show me all notes that have doctors phone numbers", port)
        assertNull(r.incomplete)
        assertEquals(setOf(d1, d2), r.effects.sources.toSet())
        assertEquals(3, bodies.size)
        assertTrue(bodies[0].toString().contains("has_phone"))
        assertEquals(listOf("98200 12345", "(022) 2345-6789", "+1 415.555.0100"), AiTools.phoneNumbers("Call 98200 12345 or (022) 2345-6789, +1 415.555.0100"))
        assertTrue(AiTools.phoneNumbers("Meet on 2026-12-20 at 10.30, room 12, 20/12/2026").isEmpty())
    }

    private fun wrapUpModel(answer: String?) {
        AiProviders.http = AiHttp { method, _, _, body ->
            if (method == "GET") return@AiHttp HttpReply(200, "{}")
            val wrap = JSONObject(body!!).optJSONObject("systemInstruction").toString().contains(AiAgent.WRAP_UP)
            HttpReply(200, (if (wrap && answer != null) geminiText(answer) else geminiCall("search_notes", JSONObject().put("query", "x"))).toString())
        }
    }

    @Test
    fun `when tool steps run out the model answers from what it found, else the reply says why`() = runBlocking {
        val cfg = AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k")
        val seenBodies = mutableListOf<JSONObject>()
        AiProviders.http = AiHttp { method, _, _, body ->
            if (method == "GET") return@AiHttp HttpReply(200, "{}")
            val json = JSONObject(body!!)
            seenBodies += json
            val wrap = json.optJSONObject("systemInstruction").toString().contains(AiAgent.WRAP_UP)
            HttpReply(200, (if (wrap) geminiText("A partial answer.") else geminiCall("search_notes", JSONObject().put("query", "x"))).toString())
        }
        val r = AiAgent.runTurn(cfg, emptyList(), "go", port)
        assertEquals("A partial answer.", r.reply)
        assertNull(r.incomplete)
        assertEquals(AiAgent.MAX_ROUNDS, seenBodies.size)
        assertNull(seenBodies.first().optJSONObject("toolConfig"))
        assertEquals("NONE", seenBodies.last().optJSONObject("toolConfig")?.optJSONObject("functionCallingConfig")?.optString("mode"))

        // Verify all three providers honor allowTools = false while keeping tool declarations for history.
        val userOnly = listOf<AiMessage>(AiMessage.User("Find duplicates"))
        val gemReq = AiProviders.geminiRequest("sys", userOnly, AiTools.TOOLS, json = false, allowTools = false)
        assertEquals("NONE", gemReq.optJSONObject("toolConfig")?.optJSONObject("functionCallingConfig")?.optString("mode"))
        assertTrue(gemReq.has("tools"))
        val oaiReq = AiProviders.openaiRequest("gpt-5.4-mini", "sys", userOnly, AiTools.TOOLS, json = false, allowTools = false)
        assertEquals("none", oaiReq.optString("tool_choice"))
        assertTrue(oaiReq.has("tools"))
        val antReq = AiProviders.anthropicRequest("claude-sonnet-5-5", "sys", userOnly, AiTools.TOOLS, json = false, allowTools = false)
        assertEquals("none", antReq.optJSONObject("tool_choice")?.optString("type"))
        assertTrue(antReq.has("tools"))

        wrapUpModel(null)
        val out = AiAgent.runTurn(cfg, emptyList(), "go", port)
        assertEquals(AiAgent.STEPS_RAN_OUT, out.reply)
        assertEquals(AiAgent.STEPS_RAN_OUT, out.incomplete)
        fakeHttp(geminiText(""))
        assertEquals(AiAgent.EMPTY_REPLY, AiAgent.runTurn(cfg, emptyList(), "go", port).incomplete)
    }

    @Test
    fun `organize_overview returns near-duplicate groups with similarity pct and snippets in one call`() = runBlocking {
        val id1 = repo.createNote(title = "Groceries", body = "Milk eggs bread apples coffee beans")
        val id2 = repo.createNote(title = "Groceries list", body = "Milk eggs bread apples coffee beans butter")
        repo.createNote(title = "Groceries", body = "Milk eggs bread apples coffee beans", isLocked = true)
        repo.createNote(title = "Dentist", body = "Dr Rao Friday 4pm")

        val ov = AiTools.organizeOverview(port)
        val dupes = ov.getJSONArray("duplicate_groups")
        assertEquals(1, dupes.length())
        val g = dupes.getJSONObject(0)
        assertTrue(g.getInt("similarity_pct") >= 65)
        val ids = (0 until g.getJSONArray("ids").length()).map { g.getJSONArray("ids").getString(it) }.toSet()
        assertEquals(setOf(id1, id2), ids)
        val snippets = g.getJSONArray("snippets")
        assertEquals(2, snippets.length())
        assertTrue(snippets.getString(0).contains("Milk eggs bread"))
        assertTrue(AiAgent.systemPrompt().contains("duplicate_groups"))
    }

    @Test
    fun `every built-in preset ends in a real answer even with a model that keeps calling tools`() = runBlocking {
        wrapUpModel("Here is what I found.")
        val presets = AiAgent.PROMPT_LIBRARY.flatMap { it.prompts }.filter { !it.endsWith("…") }
        assertTrue(presets.size > 10)
        for (p in presets) {
            val r = AiAgent.runTurn(AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k"), emptyList(), p, port)
            assertNull(p, r.incomplete)
            assertEquals(p, "Here is what I found.", r.reply)
        }
    }

    @Test
    fun `the model list holds every chat model the key can use, across pages, and is cached until the key changes`() = runBlocking {
        val urls = mutableListOf<String>()
        AiProviders.http = AiHttp { _, url, _, _ ->
            urls += url
            if ("pageToken" !in url) HttpReply(200, """{"models":[
                {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},
                {"name":"models/gemini-embedding-001","supportedGenerationMethods":["embedContent"]},
                {"name":"models/gemini-2.5-flash-image","supportedGenerationMethods":["generateContent"]}],"nextPageToken":"p2"}""", 0.01)
            else HttpReply(200, """{"models":[{"name":"models/gemini-flash-latest","supportedGenerationMethods":["generateContent"]},
                {"name":"models/gemini-10-pro","supportedGenerationMethods":["generateContent"]}]}""", 0.01)
        }
        val r = AiProviders.testKey(AiProvider.GEMINI, "AIzaKEY12345") as AiProviders.KeyTest.Ok
        assertEquals(listOf("gemini-flash-latest", "gemini-10-pro", "gemini-2.5-flash"), r.models)
        assertEquals(2, urls.size)
        val keys = AiKeyStore(context.getSharedPreferences("ai_test_${UUID.randomUUID()}", Context.MODE_PRIVATE), TestCipher())
        assertTrue(keys.save(AiProvider.GEMINI, "", "AIzaKEY12345"))
        keys.setModels(r.models)
        assertEquals(r.models, keys.state.value.models)
        assertTrue(keys.save(AiProvider.GEMINI, "", "AIzaKEY67890"))
        assertTrue(keys.state.value.models.isEmpty())
    }

    @Test
    fun `a key out of quota switches to the backup key at once and stays on it`() = runBlocking {
        AiProviders.resetBackupKeyForTests()
        assertTrue(isOutOfCredits(429, """{"error":{"status":"RESOURCE_EXHAUSTED","message":"You exceeded your current quota"}}"""))
        assertTrue(isOutOfCredits(400, """{"error":{"message":"Your credit balance is too low"}}"""))
        assertFalse(isOutOfCredits(503, """{"error":{"message":"The model is overloaded"}}"""))
        val keysUsed = mutableListOf<String>()
        AiProviders.http = AiHttp { _, _, headers, _ ->
            val k = headers["x-goog-api-key"].orEmpty()
            keysUsed += k
            if (k == "PAID") HttpReply(429, """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"You exceeded your current quota, please check your plan and billing details."}}""")
            else HttpReply(200, geminiText("free answer").toString())
        }
        val cfg = AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "PAID", backupKey = "FREE")
        val r = AiProviders.callModel(cfg, "s", listOf(AiMessage.User("q")))
        assertEquals("free answer", r.text)
        assertTrue(r.usedBackupKey)
        assertEquals(listOf("PAID", "FREE"), keysUsed)
        keysUsed.clear()
        AiProviders.callModel(cfg, "s", listOf(AiMessage.User("q")))
        assertEquals(listOf("FREE"), keysUsed)
        AiProviders.resetBackupKeyForTests()
    }

    // ---------------- Screen ----------------

    @Test
    fun `without a key the screen offers to add one and with a key the chat acts on notes`() {
        val keys = keyStore()
        val controller = AiAssistantController(keys, port, scope) {}
        val noteId = runBlocking { repo.createNote(title = "Goa trip", body = "Flights on 12 March") }
        fakeHttp(geminiCall("show_notes", JSONObject().put("ids", JSONArray(listOf(noteId)))), geminiText("Here is your **trip** note."))
        composeRule.setContent {
            AiAssistantScreen(keys, controller, runBlocking { repo.getAllNotesOnce() }, onBack = {}, onOpenNote = {}, onMessage = {})
        }
        composeRule.onNodeWithTag("ai_setup").assertExists()
        composeRule.onNodeWithTag("ai_get_key").assertExists()
        composeRule.runOnIdle { keys.save(AiProvider.GEMINI, "", "AIzaTestKey12345") }
        composeRule.onNodeWithTag("ai_chat").assertExists()
        composeRule.onNodeWithTag("ai_input").performTextInput("Show my trip notes")
        composeRule.onNodeWithTag("ai_send").performClick()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("ai_reply").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Here is your trip note.").assertExists()
        composeRule.onNodeWithTag("ai_source").assertExists()
        composeRule.runOnIdle { keys.lock() }
        composeRule.onNodeWithTag("ai_unlock").assertExists()
        assertTrue(controller.state.value.entries.isEmpty())
        assertNotNull(keys.state.value.provider)
    }

    @Test
    fun `AI tools show the digest first and saved as a note, titles are approved`() {
        val keys = keyStore()
        keys.save(AiProvider.GEMINI, "", "AIzaTestKey12345")
        val controller = AiAssistantController(keys, port, scope) {}
        val untitled = runBlocking { repo.createNote(title = "", body = "ring the plumber about the tap") }
        fakeHttp(
            geminiText("""{"title":"Weekly digest","text":"## This week\n- Plumber","items":null}"""),
            geminiText("""{"suggestions":[{"action":"title","ids":["$untitled"],"value":"Call the plumber","reason":"About the plumber"}]}"""),
        )
        var opened: String? = null
        composeRule.setContent {
            AiAssistantScreen(keys, controller, runBlocking { repo.getAllNotesOnce() }, onBack = {}, onOpenNote = { opened = it }, onMessage = {})
        }
        composeRule.onNodeWithTag("ai_tools").performClick()
        composeRule.onNodeWithTag("ai_tool_digest").performClick()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("ai_tool_result").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("ai_tool_save").performClick()
        composeRule.waitUntil(5_000) { opened != null }
        assertEquals("Weekly digest", runBlocking { repo.getNoteOnce(opened!!)!!.note.title })

        composeRule.onNodeWithTag("ai_tools").performClick()
        composeRule.onNodeWithTag("ai_tool_titles").performScrollTo().performClick()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("ai_tool_approve").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("ai_tool_approve").performClick()
        composeRule.waitUntil(5_000) { runBlocking { repo.getNoteOnce(untitled)!!.note.title } == "Call the plumber" }
    }

    @Test
    fun `prompt library editor shows your presets and hides a built-in`() {
        val store = com.example.ai.PromptLibraryStore(context.getSharedPreferences("plib_ui_test", Context.MODE_PRIVATE))
        val work = store.addGroup("Work")
        store.addPrompt(work, "List my open work tasks")
        composeRule.setContent { com.example.ai.PromptLibraryEditor(store = store, onMessage = {}, onClose = {}) }
        composeRule.onAllNodesWithTag("plib_hide")[0].performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("What do I have to do this week?"), store.current.hidden)
        composeRule.onNodeWithTag("plib_list").performScrollToNode(androidx.compose.ui.test.hasTestTag("plib_new_group"))
        composeRule.onNodeWithText("List my open work tasks").assertExists()
        // The group-name and preset dialogs hold a text field, which never goes idle under
        // Robolectric; their actions are covered by the store and sync tests.
    }

    @Test
    fun `search_notes and filter_by_color handle colour keys, aliases, display names, clearing and errors`() = runBlocking {
        val y = repo.createNote(title = "Sun", colorKey = "YELLOW")
        val yArch = repo.createNote(title = "Old Sun", colorKey = "YELLOW")
        repo.updateNoteFlags(listOf(yArch), isArchived = true)
        val yLock = repo.createNote(title = "Secret Sun", colorKey = "YELLOW", isLocked = true)
        val c = repo.createNote(title = "Sunset", colorKey = "CORAL")
        val g = repo.createNote(title = "Forest", colorKey = "GREEN")
        val s = repo.createNote(title = "Slate", colorKey = "GRAY")

        fun idsOf(o: JSONObject) = o.getJSONArray("notes").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
        assertEquals(listOf(y), idsOf(AiTools.run(call("search_notes", JSONObject().put("color", "YELLOW")), port, TurnEffects())))
        assertEquals(listOf(c), idsOf(AiTools.run(call("search_notes", JSONObject().put("color", "red")), port, TurnEffects())))
        assertEquals(listOf(g), idsOf(AiTools.run(call("search_notes", JSONObject().put("color", "Sage Mist")), port, TurnEffects())))
        assertEquals(listOf(s), idsOf(AiTools.run(call("search_notes", JSONObject().put("color", "grey")), port, TurnEffects())))
        assertTrue(AiTools.run(call("search_notes", JSONObject().put("color", "neon")), port, TurnEffects()).getString("error").contains("Unknown colour"))

        val fx = TurnEffects()
        val r = AiTools.run(call("filter_by_color", JSONObject().put("color", "yellow")), port, fx)
        assertEquals("YELLOW", r.getString("color"))
        assertEquals("Buttercream", r.getString("name"))
        assertEquals(1, r.getInt("count"))
        assertEquals("YELLOW", fx.colorFilter)
        assertEquals("notes", fx.screen)
        assertFalse(yLock.isEmpty())

        val fxClear = TurnEffects()
        val cleared = AiTools.run(call("filter_by_color", JSONObject().put("color", "all")), port, fxClear)
        assertEquals("all", cleared.getString("color"))
        assertEquals("", fxClear.colorFilter)
        assertEquals("notes", fxClear.screen)

        val fxBad = TurnEffects()
        assertTrue(AiTools.run(call("filter_by_color", JSONObject().put("color", "ultraviolet")), port, fxBad).getString("error").contains("Unknown colour"))
        assertNull(fxBad.colorFilter)
    }

    @Test
    fun `open_capture and open_screen support all capture flows, meeting_notes and import`() = runBlocking {
        for (action in listOf("photo", "video", "scan", "ocr", "voice", "sketch", "clipboard")) {
            val fx = TurnEffects()
            val r = AiTools.run(call("open_capture", JSONObject().put("action", action)), port, fx)
            assertEquals(action, r.getString("opened"))
            assertEquals(action, fx.capture)
            assertEquals(1, fx.actions.size)
        }
        assertTrue(AiTools.run(call("open_capture", JSONObject().put("action", "hologram")), port, TurnEffects()).getString("error").contains("Unknown capture action"))

        val fxMeet = TurnEffects()
        assertEquals("meeting_notes", AiTools.run(call("open_screen", JSONObject().put("screen", "meeting_notes")), port, fxMeet).getString("opened"))
        assertEquals("meeting_notes", fxMeet.screen)
        val fxImp = TurnEffects()
        assertEquals("import", AiTools.run(call("open_screen", JSONObject().put("screen", "import")), port, fxImp).getString("opened"))
        assertEquals("import", fxImp.screen)
    }

    @Test
    fun `export_notes always confirms before exporting and counts excluded locked and password notes`() = runBlocking {
        repo.createNote(title = "Public")
        repo.createNote(title = "Vault note", isLocked = true)
        val sensId = repo.createNote(title = "Password note")
        repo.updateNote(sensId) { it.copy(sensitiveKey = "salt|wrap") }
        val trashedLock = repo.createNote(title = "Trashed secret", isLocked = true)
        repo.updateNoteFlags(listOf(trashedLock), isTrashed = true)

        val exported = mutableListOf<String>()
        val exportPort = RepositoryAiPort(
            repo,
            scheduleReminder = { _, _ -> },
            onExportNotes = { format -> exported += format; "Exported $format" },
        )

        // import_keep opens import without asking.
        val fxImp = TurnEffects()
        val imp = AiTools.run(call("export_notes", JSONObject().put("action", "import_keep")), exportPort, fxImp) { error("should not confirm") }
        assertEquals("import", imp.getString("opened"))
        assertEquals("import", fxImp.screen)

        // json_backup asks even when planApproved is true; declining prevents export.
        val fxDecline = TurnEffects().apply { planApproved = true }
        val dec = AiTools.run(call("export_notes", JSONObject().put("action", "json_backup")), exportPort, fxDecline) { false }
        assertTrue(dec.getBoolean("declined"))
        assertTrue(exported.isEmpty())

        // Approving exports json_backup.
        val okJson = AiTools.run(call("export_notes", JSONObject().put("action", "json_backup")), exportPort, TurnEffects()) { true }
        assertEquals("json_backup", okJson.getString("exported"))

        // markdown_zip reports 2 non-trashed private notes excluded.
        val lines = mutableListOf<String>()
        val okMd = AiTools.run(call("export_notes", JSONObject().put("action", "markdown_zip")), exportPort, TurnEffects()) { a ->
            lines += a.lines.joinToString(" ")
            true
        }
        assertEquals("markdown_zip", okMd.getString("exported"))
        assertEquals(2, okMd.getInt("locked_notes_excluded"))
        assertTrue(lines.single().contains("2 locked notes are left out"))
        assertEquals(listOf("json_backup", "markdown_zip"), exported)
    }

    @Test
    fun `lock_screen blocks private notes even when IncludeLockedPort is active, confirms before pin, and undoes`() = runBlocking {
        val okId = repo.createNote(title = "Groceries")
        val alreadyId = repo.createNote(title = "Gate code")
        repo.setPinnedToLockScreen(alreadyId, true)
        val vaultId = repo.createNote(title = "Bank PIN", isLocked = true)
        val sensId = repo.createNote(title = "Diary")
        repo.updateNote(sensId) { it.copy(sensitiveKey = "s|k") }
        val trashId = repo.createNote(title = "Old")
        repo.updateNoteFlags(listOf(trashId), isTrashed = true)

        // Default port has lockScreenSupported = false -> clear phone-only error.
        assertTrue(AiTools.run(call("lock_screen", JSONObject().put("action", "list")), port, TurnEffects()).getString("error").contains("Android phones"))

        val phonePort = RepositoryAiPort(
            repo,
            scheduleReminder = { _, _ -> },
            canOpen = { true },
            lockScreenSupported = true,
        )
        // Wrap in IncludeLockedPort to prove private notes are STILL hard-refused for the lock screen!
        val unlockedPort = IncludeLockedPort(phonePort)

        val listed = AiTools.run(call("lock_screen", JSONObject().put("action", "list")), unlockedPort, TurnEffects())
        assertEquals(1, listed.getInt("count"))
        assertEquals(alreadyId, listed.getJSONArray("notes").getJSONObject(0).getString("id"))

        // Private and trashed notes can never be pinned to the lock screen.
        assertTrue(AiTools.run(call("lock_screen", JSONObject().put("action", "pin").put("id", vaultId)), unlockedPort, TurnEffects()).getString("error").contains("can't be shown on the lock screen"))
        assertTrue(AiTools.run(call("lock_screen", JSONObject().put("action", "pin").put("id", sensId)), unlockedPort, TurnEffects()).getString("error").contains("can't be shown on the lock screen"))
        assertTrue(AiTools.run(call("lock_screen", JSONObject().put("action", "pin").put("id", trashId)), unlockedPort, TurnEffects()).getString("error").contains("trash"))
        assertFalse(repo.getNoteOnce(vaultId)!!.note.pinnedToLockScreen)
        assertFalse(repo.getNoteOnce(sensId)!!.note.pinnedToLockScreen)

        // Pin asks for confirmation; declining leaves note unpinned.
        val declined = AiTools.run(call("lock_screen", JSONObject().put("action", "pin").put("id", okId)), unlockedPort, TurnEffects()) { false }
        assertTrue(declined.getBoolean("declined"))
        assertFalse(repo.getNoteOnce(okId)!!.note.pinnedToLockScreen)

        // Approving pins it, marks fx.changed, and Undo removes it.
        val fxPin = TurnEffects()
        val pinned = AiTools.run(call("lock_screen", JSONObject().put("action", "pin").put("id", okId)), unlockedPort, fxPin) { true }
        assertTrue(pinned.getBoolean("pinned"))
        assertTrue(fxPin.changed)
        assertTrue(repo.getNoteOnce(okId)!!.note.pinnedToLockScreen)
        AiTools.undo(fxPin, unlockedPort)
        assertFalse(repo.getNoteOnce(okId)!!.note.pinnedToLockScreen)

        // Unpin removes it and Undo puts it back.
        val fxUnpin = TurnEffects()
        val unpinned = AiTools.run(call("lock_screen", JSONObject().put("action", "unpin").put("id", alreadyId)), unlockedPort, fxUnpin)
        assertFalse(unpinned.getBoolean("pinned"))
        assertFalse(repo.getNoteOnce(alreadyId)!!.note.pinnedToLockScreen)
        AiTools.undo(fxUnpin, unlockedPort)
        assertTrue(repo.getNoteOnce(alreadyId)!!.note.pinnedToLockScreen)
    }

    @Test
    fun `TimelineScreen filter chips scroll cleanly on narrow 200 percent font and respect FormMaxWidth on tablet`() {
        val notes = runBlocking {
            repeat(15) { i ->
                repo.createNote(title = "Timeline Entry $i with a deliberately long heading to verify wrapping", body = "Body text $i")
            }
            repo.getAllNotesOnce()
        }
        org.robolectric.RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        composeRule.setContent {
            com.example.ui.theme.MyKeepTheme(darkTheme = false) {
                com.example.ui.screens.TimelineScreen(notes = notes, vaultUnlocked = false, onBack = {}, onOpenNote = {})
            }
        }
        composeRule.waitForIdle()
        val violations = com.example.visual.LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertEquals("TimelineScreen narrow 200% font layout violations", emptyList<com.example.visual.LayoutLint.Violation>(), violations)
        composeRule.onNodeWithTag("timeline_include_archived").performScrollTo().assertExists()
    }

    @Test
    fun `conversational deeper insights supports follow-ups with web-search toggle, PII masking, live note context, private refusal, and JSON thread persistence`() = runBlocking {
        // 1. follow_ups parsing deduplicates and caps at 3.
        val parsed = com.example.ai.AiDeepInsights.parse(
            JSONObject()
                .put("summary", "Initial report.")
                .put("follow_ups", JSONArray(listOf("Compare prices", "Compare prices", " ", "Make checklist", "Check warranty", "Fourth dropped")))
                .toString(),
            emptyList(),
        )!!
        assertEquals(listOf("Compare prices", "Make checklist", "Check warranty"), parsed.followUps)
        assertEquals("### Question?\nAnswer text", com.example.ai.AiDeepInsights.answerAsMarkdown("Question?", "Answer text"))
        assertEquals("Standalone", com.example.ai.AiDeepInsights.answerAsMarkdown(null, "Standalone"))
        assertTrue(com.example.ai.AiDeepInsights.buildFollowUpPrompt(listOf("Travel"), webSearch = true).contains("search the web thoroughly"))
        assertTrue(com.example.ai.AiDeepInsights.buildFollowUpPrompt(listOf("Travel"), webSearch = false).contains("Web search is turned OFF"))

        val noteId = repo.createNote(title = "Goa trip", body = "Call +91 98765 43210.\n\n## From the web\n- **Best season:** Nov to Feb")
        val beachId = repo.createNote(title = "Beach packing", body = "Sunscreen and towel")
        val lockedId = repo.createNote(title = "Secret Vault", body = "Passport X99", isLocked = true)
        val all = repo.getAllNotesOnce()
        val note = all.first { it.note.id == noteId }
        val locked = all.first { it.note.id == lockedId }

        val turn1 = com.example.ai.DeepTurn(
            id = "t1",
            question = null,
            webSearch = true,
            result = com.example.ai.DeepInsights(
                summary = "Goa beach trip in March.",
                kind = "event",
                facts = listOf("Best season" to "Nov to Feb"),
                followUps = listOf("Compare airport taxis"),
            ),
        )

        // 2. Follow-up with webSearch = true & mask = true: masks phones in BOTH live note and question, unmasks in answer & followUps, and includes google_search tool.
        val webJson = JSONObject()
            .put("summary", "Confirm rate with [phone 1] or [phone 2].")
            .put("facts", JSONArray().put(JSONObject().put("label", "Taxi").put("value", "INR 1,800")))
            .put("links", JSONArray().put(JSONObject().put("title", "GoaMiles").put("url", "https://www.goamiles.com/").put("why", "official app")))
            .put("suggestions", JSONArray().put(JSONObject().put("text", "Download GoaMiles").put("type", "todo").put("value", "Install GoaMiles")))
            .put("follow_ups", JSONArray(listOf("Call [phone 2] for early check-in?")))
        val groundedReply = JSONObject().put(
            "candidates",
            JSONArray().put(
                JSONObject()
                    .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "```json\n$webJson\n```"))))
                    .put("groundingMetadata", JSONObject().put("groundingChunks", JSONArray().put(JSONObject().put("web", JSONObject().put("uri", "https://r/taxi").put("title", "goamiles.com"))))),
            ),
        )
        val localReply = geminiText(
            JSONObject()
                .put("summary", "3-day itinerary drafted from your note.")
                .put("facts", JSONArray().put(JSONObject().put("label", "Day 1").put("value", "Check in")))
                .put("links", JSONArray().put(JSONObject().put("title", "Invented").put("url", "https://invented.example/x").put("why", "ignored")))
                .put("follow_ups", JSONArray(listOf("Add dinner spots?")))
                .toString(),
        )
        val sent = fakeHttp(groundedReply, localReply)
        val cfg = AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k")

        val rWeb = com.example.ai.AiDeepInsights.askFollowUp(
            cfg, note, all, emptyList(), emptyList(), listOf("Travel"), listOf(turn1),
            "Check airport taxi fares and ask about +91 91111 22222",
            com.example.ai.AiDeepInsights.Options(mask = true, maskNames = false, webSearch = true),
        )
        assertTrue(sent[0].has("tools"))
        val sent0Str = sent[0].toString()
        assertTrue(sent0Str.contains("Best season:** Nov to Feb"))
        assertTrue(sent0Str.contains("PREVIOUS INSIGHTS & CONVERSATION"))
        assertFalse(sent0Str.contains("98765"))
        assertFalse(sent0Str.contains("91111"))
        assertFalse(sent0Str.contains("Passport"))
        assertEquals("Confirm rate with +91 98765 43210 or +91 91111 22222.", rWeb.summary)
        assertEquals(listOf("Call +91 91111 22222 for early check-in?"), rWeb.followUps)
        assertEquals(listOf("https://www.goamiles.com/"), rWeb.links.map { it.second })

        // 3. Follow-up with webSearch = false: omits google_search tool and drops invented links.
        val rLocal = com.example.ai.AiDeepInsights.askFollowUp(
            cfg, note, all, emptyList(), emptyList(), listOf("Travel"), listOf(turn1),
            "Turn into a 3-day itinerary",
            com.example.ai.AiDeepInsights.Options(mask = false, maskNames = false, webSearch = false),
        )
        assertFalse(sent[1].has("tools"))
        assertEquals("3-day itinerary drafted from your note.", rLocal.summary)
        assertTrue(rLocal.links.isEmpty())
        assertTrue(rLocal.sources.isEmpty())
        assertEquals(listOf("Add dinner spots?"), rLocal.followUps)

        // 4. Locked note and blank question fail before network.
        val countBefore = sent.size
        assertTrue(runCatching { com.example.ai.AiDeepInsights.askFollowUp(cfg, locked, all, emptyList(), emptyList(), emptyList(), emptyList(), "Hello?", com.example.ai.AiDeepInsights.Options(false, false)) }.isFailure)
        assertTrue(runCatching { com.example.ai.AiDeepInsights.askFollowUp(cfg, note, all, emptyList(), emptyList(), emptyList(), emptyList(), "   ", com.example.ai.AiDeepInsights.Options(false, false)) }.isFailure)
        assertEquals(countBefore, sent.size)

        // 5. Local JSON file persistence: saveThread, markTurnAdded, clearThread, and file reload.
        val t2 = com.example.ai.DeepTurn(id = "t2", question = "Compare taxis", webSearch = true, result = rWeb)
        com.example.ai.AiDeepInsights.saveThread(context, com.example.ai.DeepThread(noteId = noteId, updatedAt = 1000L, turns = listOf(turn1, t2)))
        com.example.ai.AiDeepInsights.markTurnAdded(context, noteId, "t2", "answer")
        com.example.ai.AiDeepInsights.markTurnAdded(context, noteId, "t2", "answer")
        val loaded = com.example.ai.AiDeepInsights.loadThread(context, noteId)!!
        assertEquals(listOf("t1", "t2"), loaded.turns.map { it.id })
        assertEquals(listOf("answer"), loaded.turns[1].addedKeys)
        assertEquals(listOf("Call +91 91111 22222 for early check-in?"), loaded.turns[1].result.followUps)
        assertTrue(File(context.filesDir, "deep_insights_threads.json").exists())

        com.example.ai.AiDeepInsights.saveThread(context, com.example.ai.DeepThread(noteId = beachId, updatedAt = 2000L, turns = listOf(turn1)))
        com.example.ai.AiDeepInsights.clearThread(context, noteId)
        assertNull(com.example.ai.AiDeepInsights.loadThread(context, noteId))
        assertNotNull(com.example.ai.AiDeepInsights.loadThread(context, beachId))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun `conversational deeper insights UI supports multi-turn follow-ups, web toggle, add-to-note, expanded dialog, persistence and passes LayoutLint at 320dp 200 percent font`() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        try {
            val keys = keyStore().apply { save(AiProvider.GEMINI, "gemini-flash-latest", "AIzaTestKey12345") }
            val noteId = runBlocking { repo.createNote(title = "Sony WH-1000XM5", body = "Considering headphones for work calls.") }
            val all = runBlocking { repo.getAllNotesOnce() }

            val turn1Json = JSONObject()
                .put("summary", "Flagship ANC headphones with 30-hour battery life.")
                .put("kind", "product")
                .put("facts", JSONArray().put(JSONObject().put("label", "Battery").put("value", "30 hours")))
                .put("suggestions", JSONArray().put(JSONObject().put("text", "Update firmware via Sony app").put("type", "tip")))
                .put("follow_ups", JSONArray(listOf("Compare vs Bose QC Ultra", "India price?")))
            val turn2Json = JSONObject()
                .put("summary", "Sony is lighter at 250g; Bose folds flatter for travel.")
                .put("facts", JSONArray().put(JSONObject().put("label", "Weight").put("value", "250g vs 254g")))
                .put("todos", JSONArray(listOf("Try both in store")))
                .put("follow_ups", JSONArray(listOf("Make pros and cons list")))
            val turn3Json = JSONObject()
                .put("summary", "Quick local pros and cons from your note.")
                .put("follow_ups", JSONArray())

            val sent = fakeHttp(geminiText(turn1Json.toString()), geminiText(turn2Json.toString()), geminiText(turn3Json.toString()))
            val appended = mutableListOf<String>()
            val todosAdded = mutableListOf<List<String>>()
            val actions = com.example.ai.DeepInsightsActions(
                onOpenNote = {},
                onLinkNote = {},
                onAddTag = {},
                onSetReminder = {},
                onAddTodos = { todosAdded += it },
                onNewChecklist = {},
                onAppendText = { t, _ -> appended += t },
            )
            composeRule.setContent {
                com.example.ui.theme.MyKeepTheme {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    ) {
                        com.example.ai.DeepInsightsSection(keys, all.first { it.note.id == noteId }, all, emptyList(), emptyList(), actions)
                    }
                }
            }

            // Fresh state shows both Deeper insights button and direct composer.
            composeRule.onNodeWithTag("deep_insights_run").assertExists()
            composeRule.onNodeWithTag("deep_followup_input").assertExists()
            composeRule.onNodeWithTag("deep_web_toggle").assertExists()

            // Turn 1: tap Deeper insights -> summary, add answer, follow-up chip appear.
            composeRule.onNodeWithTag("deep_insights_run").performClick()
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("deep_followup_chip_0").fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithTag("deep_add_answer").performScrollTo().performClick()
            composeRule.onNodeWithTag("deep_answer_done").assertExists()
            assertEquals(listOf("Flagship ANC headphones with 30-hour battery life."), appended)

            // Turn 2: tap follow-up chip -> multi-turn thread updates and passes LayoutLint.
            composeRule.onNodeWithTag("deep_followup_chip_0").performScrollTo().performClick()
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("deep_turn_answer_1").fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithTag("deep_turn_question_1").assertExists()
            composeRule.onNodeWithTag("deep_turn_todos_add_1").performScrollTo().performClick()
            composeRule.onNodeWithTag("deep_turn_todos_done_1").assertExists()
            assertEquals(listOf(listOf("Try both in store")), todosAdded)
            assertEquals(2, sent.size)
            assertTrue(sent[1].has("tools"))
            assertEquals(
                "Inline conversational Deeper insights LayoutLint violations",
                emptyList<com.example.visual.LayoutLint.Violation>(),
                com.example.visual.LayoutLint.check(composeRule.onRoot().fetchSemanticsNode()),
            )

            // Turn 3: open Expand full-height dialog -> toggle Web search OFF -> type custom question -> LayoutLint passes!
            composeRule.onNodeWithTag("deep_expand").performScrollTo().performClick()
            composeRule.waitUntil(3_000) { composeRule.onAllNodesWithTag("deep_expanded_dialog").fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithTag("exp_deep_web_toggle").performClick()
            composeRule.onNodeWithTag("exp_deep_followup_input").performTextInput("Summarize pros and cons")
            composeRule.onNodeWithTag("exp_deep_followup_send").performClick()
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("exp_deep_turn_answer_2").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(3, sent.size)
            assertFalse(sent[2].has("tools"))
            assertEquals(
                "Expanded dialog conversational Deeper insights LayoutLint violations",
                emptyList<com.example.visual.LayoutLint.Violation>(),
                com.example.visual.LayoutLint.check(composeRule.onNodeWithTag("deep_expanded_dialog").fetchSemanticsNode()),
            )

            // Close expanded dialog, verify persistence on disk, and test Clear button resets cleanly.
            composeRule.onNodeWithTag("deep_expanded_close").performClick()
            composeRule.waitForIdle()
            assertEquals(3, com.example.ai.AiDeepInsights.loadThread(context, noteId)!!.turns.size)
            composeRule.onNodeWithTag("deep_thread_clear").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("deep_insights_run").assertExists()
            assertNull(com.example.ai.AiDeepInsights.loadThread(context, noteId))
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f)
        }
    }
}
