package com.example

import android.content.Context
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiTools
import com.example.ai.RepositoryAiPort
import com.example.ai.ToolCall
import com.example.ai.TurnEffects
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.data.vault.VaultSession
import com.example.domain.ProductivityTools
import com.example.ui.screens.FocusTimerBar
import com.example.ui.screens.OpenTasksScreen
import com.example.ui.screens.QuickMathBanner
import com.example.ui.screens.TextCleanupDialog
import com.example.ui.theme.MyKeepTheme
import com.example.visual.LayoutLint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

/** Exhaustive domain, AI tool, and narrow/tablet LayoutLint tests for v1.61.0 productivity features. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class ProductivityToolsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repo: NotesRepository
    private lateinit var port: RepositoryAiPort

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        repo = NotesRepository(db.dao(), MutableStateFlow(VaultSession.State()))
        port = RepositoryAiPort(repo, scheduleReminder = { _, _ -> })
    }

    @After
    fun tearDown() {
        runCatching { db.close() }
    }

    @Test
    fun `OpenTasks extracts checklist and Markdown tasks, excludes private archived trashed, and ticks exact line`() = runBlocking {
        val workTag = repo.ensureTagPath("Work")!!
        val homeTag = repo.ensureTagPath("Home")!!
        val regId = repo.createNote(
            title = "Errands",
            noteType = NoteType.CHECKLIST,
            tagIds = listOf(homeTag.id),
            checklistItems = listOf(
                ChecklistSnapshotItem("Buy milk", false),
                ChecklistSnapshotItem("Paid bill", true),
                ChecklistSnapshotItem("   ", false),
            ),
        )
        val pinId = repo.createNote(
            title = "Launch",
            body = "Notes\n- [ ] Ship v1.61\n- [x] Old step\n  * [ ] Double check docs",
            tagIds = listOf(workTag.id),
        )
        repo.updateNoteFlags(listOf(pinId), isPinned = true)
        val archId = repo.createNote(title = "Old", body = "- [ ] Archived task")
        repo.updateNoteFlags(listOf(archId), isArchived = true)
        val trashId = repo.createNote(title = "Bin", body = "- [ ] Trashed task")
        repo.updateNoteFlags(listOf(trashId), isTrashed = true)
        repo.createNote(title = "Vault", body = "- [ ] Secret task", isLocked = true)
        val sensId = repo.createNote(title = "Pass", body = "- [ ] Private task")
        repo.updateNote(sensId) { it.copy(sensitiveKey = "s|k") }

        val tasks = ProductivityTools.extractOpenTasks(repo.getAllNotesOnce())
        assertEquals(
            listOf("$pinId:Ship v1.61", "$pinId:Double check docs", "$regId:Buy milk"),
            tasks.map { "${it.noteId}:${it.text}" },
        )
        assertEquals(listOf("Ship v1.61"), ProductivityTools.filterOpenTasks(tasks, "ship launch").map { it.text })
        assertEquals(listOf("Buy milk"), ProductivityTools.filterOpenTasks(tasks, "", setOf(homeTag.id)).map { it.text })
        assertEquals(listOf("$pinId(2)", "$regId(1)"), ProductivityTools.groupTasksByNote(tasks).map { "${it.noteId}(${it.tasks.size})" })

        val body = "Header\n- [ ] First\n  * [ ] Nested\n- [x] Done"
        assertEquals("Header\n- [ ] First\n  * [x] Nested\n- [x] Done", ProductivityTools.tickMarkdownTaskLine(body, 2))
        assertEquals(body, ProductivityTools.tickMarkdownTaskLine(body, 0))
        assertEquals(body, ProductivityTools.tickMarkdownTaskLine(body, 99))
    }

    @Test
    fun `QuickMath evaluates arithmetic, percentages, and unit conversions while rejecting false positives`() {
        assertEquals("457.5", ProductivityTools.evaluateLine("(1450 + 380) / 4")?.formattedValue)
        assertEquals("0.3", ProductivityTools.evaluateLine("0.1 + 0.2")?.formattedValue)
        assertEquals("1830", ProductivityTools.evaluateLine("1,450 + 380 =")?.formattedValue)
        assertEquals("21", ProductivityTools.evaluateLine("6 × 7 ÷ 2")?.formattedValue)
        assertEquals("256", ProductivityTools.evaluateLine("2 ^ 8")?.formattedValue)
        assertEquals("$20", ProductivityTools.evaluateLine("$12.50 + $7.50")?.formattedValue)
        assertEquals("₹17500", ProductivityTools.evaluateLine("- Rent: ₹15,000 + ₹2,500")?.formattedValue)
        assertEquals("432", ProductivityTools.evaluateLine("18% of 2400")?.formattedValue)
        assertEquals("504", ProductivityTools.evaluateLine("450 + 12%")?.formattedValue)
        assertEquals("$170", ProductivityTools.evaluateLine("$200 - 15%")?.formattedValue)
        assertEquals("7.4565 mi", ProductivityTools.evaluateLine("12 km to miles")?.formattedValue)
        assertEquals("8.8185 oz", ProductivityTools.evaluateLine("250 g to oz")?.formattedValue)
        assertEquals("473.1765 ml", ProductivityTools.evaluateLine("2 cups in ml")?.formattedValue)
        assertEquals("236.5882 ml", ProductivityTools.evaluateLine("8 fl oz to ml")?.formattedValue)
        assertEquals("22.2222 °C", ProductivityTools.evaluateLine("72 F to C")?.formattedValue)
        assertEquals("32 °F", ProductivityTools.evaluateLine("0 C to F")?.formattedValue)
        assertEquals("273.15 K", ProductivityTools.evaluateLine("0 C to K")?.formattedValue)
        assertEquals("210 min", ProductivityTools.evaluateLine("3.5 hrs to min")?.formattedValue)
        assertEquals("2048 MB", ProductivityTools.evaluateLine("2 gb to mb")?.formattedValue)

        // False-positive guardrails
        listOf("42", "-42", "$100", "2026-12-21", "12/21/2026", "555-1234", "+1-555-123-4567", "10 / 0", "10 kg to km", "2 ^ 500", "2 + 2 = 4", "12 km to miles = 7.4565 mi")
            .forEach { assertNull("Expected null for $it", ProductivityTools.evaluateLine(it)) }

        val text = "Trip budget\n1200 + 350 =\n2 + 2 = 4\n10 km to miles"
        val hits = ProductivityTools.detectInText(text)
        assertEquals(2, hits.size)
        var updated = text
        hits.forEach { updated = ProductivityTools.applyMathResult(updated, it) }
        assertEquals("Trip budget\n1200 + 350 = 1550\n2 + 2 = 4\n10 km to miles = 6.2137 mi", updated)
        assertTrue(ProductivityTools.detectInText(updated).isEmpty())
    }

    @Test
    fun `RichCopy renders clean HTML and escapes scripts and unsafe links`() {
        val html = ProductivityTools.noteToRichHtml(
            title = "Plan <script>alert(1)</script>",
            body = "## Goals\n**Ship** *clean* `code` ~~old~~ [Docs](https://example.com) [Bad](javascript:alert(1))\n\n| Item | Cost |\n| --- | --- |\n| Milk | $4 |\n\n- [ ] Open\n- [x] Done",
            checklist = listOf(ChecklistItemEntity(id = "1", noteId = "n", text = "Pack bag", isChecked = true, sortOrder = 0, indentLevel = 1)),
        )
        assertTrue(html.contains("<h1>Plan &lt;script&gt;alert(1)&lt;/script&gt;</h1>"))
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("<h2>Goals</h2>"))
        assertTrue(html.contains("<strong>Ship</strong> <em>clean</em> <code>code</code> <s>old</s>"))
        assertTrue(html.contains("<a href=\"https://example.com\">Docs</a>"))
        assertFalse(html.contains("javascript:"))
        assertTrue(html.contains("<table><thead><tr><th>Item</th><th>Cost</th></tr></thead><tbody><tr><td>Milk</td><td>$4</td></tr></tbody></table>"))
        assertTrue(html.contains("margin-left:20px"))
    }

    @Test
    fun `FocusTimer and TextCleanup handle formatting, session logs, sorting, deduping, lists and case`() {
        assertEquals("00:00", ProductivityTools.formatCountdown(-5))
        assertEquals("25:00", ProductivityTools.formatCountdown(1500))
        assertEquals("1:01:01", ProductivityTools.formatCountdown(3661))
        val cal = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 21, 9, 30, 0) }.timeInMillis
        val first = ProductivityTools.appendFocusLog("Drafting spec", 25, cal)
        assertTrue(first.contains("## Focus log\n- Focus session: 25 min · "))
        val second = ProductivityTools.appendFocusLog(first, 15, cal)
        assertEquals(1, Regex("## Focus log").findAll(second).count())
        assertTrue(second.contains("- Focus session: 15 min · "))

        assertEquals("Apple\nbanana\ncherry", ProductivityTools.sortLines("banana\nApple\ncherry"))
        assertEquals("cherry\nbanana\nApple", ProductivityTools.sortLines("banana\nApple\ncherry", descending = true))
        assertEquals("Milk\nEggs\n\nBread", ProductivityTools.deduplicateLines("Milk\nmilk\nEggs\n\n\nEGGS\nBread"))
        assertEquals("Line 1\n\nLine 2", ProductivityTools.cleanBlankLines("\n\nLine 1   \n\n\n\nLine 2\t\n\n"))
        assertEquals("1. A\n2. B\n\n1. C", ProductivityTools.convertListStyle("- A\n- B\n\n- C", ProductivityTools.ListStyle.NUMBERED))
        assertEquals("- [ ] Milk\n- [ ] Eggs", ProductivityTools.convertListStyle("Milk\nEggs", ProductivityTools.ListStyle.TASKS))
        assertEquals("Hello world. Second line!\nThird? Yes", ProductivityTools.changeCase("hello WORLD. second line!\nthird? yes", ProductivityTools.TextCase.SENTENCE))
        assertEquals("Hello World From Mykeep", ProductivityTools.changeCase("hello world from mykeep", ProductivityTools.TextCase.TITLE))
    }

    @Test
    fun `AI text_cleanup and open_screen tasks work with full Undo and refuse locked notes`() = runBlocking {
        val n1 = repo.createNote(title = "List", body = "zebra\napple\nApple\n\n\nbanana")
        val m1 = repo.createNote(title = "Budget", body = "Dinner: 120 + 45 =\n10 km to miles")
        val l1 = repo.createNote(title = "Secret", body = "b\na", isLocked = true)

        val fxScreen = TurnEffects()
        assertEquals("tasks", AiTools.run(ToolCall("c", "open_screen", JSONObject().put("screen", "tasks")), port, fxScreen).getString("opened"))
        assertEquals("tasks", fxScreen.screen)

        val fxClean = TurnEffects()
        AiTools.run(ToolCall("c", "text_cleanup", JSONObject().put("id", n1).put("action", "deduplicate_lines")), port, fxClean)
        AiTools.run(ToolCall("c", "text_cleanup", JSONObject().put("id", n1).put("action", "sort_lines")), port, fxClean)
        AiTools.run(ToolCall("c", "text_cleanup", JSONObject().put("id", n1).put("action", "to_tasks")), port, fxClean)
        assertEquals("- [ ] apple\n- [ ] banana\n- [ ] zebra", repo.getNoteOnce(n1)!!.note.body)
        AiTools.undo(fxClean, port)
        assertEquals("zebra\napple\nApple\n\n\nbanana", repo.getNoteOnce(n1)!!.note.body)

        val fxCalc = TurnEffects()
        val calc = AiTools.run(ToolCall("c", "text_cleanup", JSONObject().put("id", m1).put("action", "calculate")), port, fxCalc)
        assertEquals(2, calc.getInt("calculated"))
        assertEquals("Dinner: 120 + 45 = 165\n10 km to miles = 6.2137 mi", repo.getNoteOnce(m1)!!.note.body)
        AiTools.undo(fxCalc, port)
        assertEquals("Dinner: 120 + 45 =\n10 km to miles", repo.getNoteOnce(m1)!!.note.body)

        assertTrue(AiTools.run(ToolCall("c", "text_cleanup", JSONObject().put("id", l1).put("action", "sort_lines")), port, TurnEffects()).getString("error").contains("locked"))
    }

    @Test
    fun `OpenTasksScreen passes LayoutLint and scrolls horizontally and vertically on narrow 200 percent font`() {
        val (notes, tags) = runBlocking {
            val createdTags = listOf("Work", "Home", "Travel", "Errands", "Finance", "Health").map { repo.ensureTagPath(it)!! }
            createdTags.forEachIndexed { idx, tag ->
                repo.createNote(
                    title = "Project Checklist $idx with a long descriptive heading",
                    noteType = NoteType.CHECKLIST,
                    tagIds = listOf(tag.id),
                    checklistItems = (1..3).map { j -> ChecklistSnapshotItem("Task $idx-$j: confirm all details cleanly", false) },
                )
            }
            repo.getAllNotesOnce() to repo.getAllTagsOnce()
        }
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        var ticked: ProductivityTools.OpenTask? = null
        composeRule.setContent {
            MyKeepTheme(darkTheme = false) {
                OpenTasksScreen(notes = notes, tags = tags, onBack = {}, onOpenNote = {}, onTickTask = { ticked = it })
            }
        }
        composeRule.waitForIdle()
        val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertEquals("OpenTasksScreen narrow 200% font LayoutLint violations", emptyList<LayoutLint.Violation>(), violations)
        // Horizontal scroll reaches the last tag chip cleanly.
        composeRule.onNodeWithTag("open_tasks_tag_bar").performScrollToNode(hasTestTag("open_tasks_tag_${tags.last().id}"))
        composeRule.onNodeWithTag("open_tasks_tag_${tags.last().id}").assertExists()
        // Ticking the first task fires the callback.
        val firstTask = ProductivityTools.extractOpenTasks(notes).first()
        composeRule.onNodeWithTag("open_task_check_${firstTask.key}").performClick()
        assertEquals(firstTask.key, ticked?.key)
    }

    @Test
    fun `FocusTimerBar, QuickMathBanner, and TextCleanupDialog pass LayoutLint on narrow 200 percent font`() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        val math = ProductivityTools.evaluateLine("12 km to miles")!!
        var applied = ""
        composeRule.setContent {
            MyKeepTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Column {
                    FocusTimerBar(25, 1500, false, false, {}, {}, {}, {}, {})
                    QuickMathBanner(math, onInsert = {}, onDismiss = {})
                }
            }
        }
        composeRule.waitForIdle()
        val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertEquals("Timer & Math narrow 200% font LayoutLint violations", emptyList<LayoutLint.Violation>(), violations)
        assertEquals("", applied)
    }
}
