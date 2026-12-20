package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiAgent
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
import com.example.ai.OkHttpAi
import com.example.ai.RepositoryAiPort
import com.example.ai.ToolCall
import com.example.ai.ToolResult
import com.example.ai.TurnEffects
import com.example.data.local.MyKeepDatabase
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
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor(Runnable::run).setTransactionExecutor(Runnable::run).build()
        repo = NotesRepository(db.dao(), MutableStateFlow(VaultSession.State()))
        port = RepositoryAiPort(repo) { id, at -> reminders += id to at }
    }

    @After
    fun tearDown() {
        AiProviders.http = OkHttpAi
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
        assertEquals(3, calls)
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
            assertEquals(2, calls)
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

    @Test
    fun `deeper insights never send locked notes, map short ids back and drop unknown ones`() = runBlocking {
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

        val parsed = com.example.ai.AiDeepInsights.parse(
            "```json\n{\"summary\":\"A Goa trip.\",\"related\":[{\"id\":\"n1\",\"why\":\"same trip\"},{\"id\":\"n7\"},{\"id\":\"n1\"}],\"tags\":[\"#Travel\",\"goa\"],\"dates\":[{\"what\":\"Flights\",\"at\":\"2099-03-12T09:00\"},{\"what\":\"x\"}],\"todos\":[\"Pay deposit\",{\"text\":\"Pack\"}]}\n```",
            cands, listOf("Goa"),
        )!!
        assertEquals("A Goa trip.", parsed.summary)
        assertEquals(listOf(beach to "same trip"), parsed.related)
        assertEquals(listOf("Travel"), parsed.tags)
        assertEquals(listOf("Flights" to "2099-03-12T09:00"), parsed.dates)
        assertEquals(listOf("Pay deposit", "Pack"), parsed.todos)
        assertNull(com.example.ai.AiDeepInsights.parse("no json", cands))

        // A locked note is refused before anything is sent; a normal one is one JSON request.
        val sent = fakeHttp(geminiText("{\"summary\":\"Trip\",\"related\":[{\"id\":\"n1\",\"why\":\"packing\"}],\"tags\":[],\"dates\":[],\"todos\":[]}"))
        val cfg = AiConfig(AiProvider.GEMINI, "gemini-flash-latest", "k")
        assertTrue(runCatching { com.example.ai.AiDeepInsights.run(cfg, all.first { it.note.id == locked }, all, emptyList(), emptyList()) }.isFailure)
        assertEquals(0, sent.size)
        val r = com.example.ai.AiDeepInsights.run(cfg, me, all, emptyList(), emptyList())
        assertEquals(listOf(beach to "packing"), r.related)
        assertEquals(1, sent.size)
        assertEquals("application/json", sent[0].getJSONObject("generationConfig").getString("responseMimeType"))
        assertFalse(sent[0].toString().contains("Passport"))
    }

    @Test
    fun `the Deeper insights button asks only when tapped and offers one-tap actions`() {
        val keys = keyStore()
        val goa = runBlocking { repo.createNote(title = "Goa trip", body = "Flights on 12 March 2099. Pay the hotel deposit.") }
        val beach = runBlocking { repo.createNote(title = "Beach packing", body = "Sunscreen, towel") }
        val all = runBlocking { repo.getAllNotesOnce() }
        val sent = fakeHttp(geminiText(JSONObject()
            .put("summary", "Plans for a beach trip to Goa.")
            .put("related", JSONArray().put(JSONObject().put("id", "n1").put("why", "packing for the same trip")))
            .put("tags", JSONArray().put("Travel"))
            .put("dates", JSONArray().put(JSONObject().put("what", "Flights").put("at", "2099-03-12T09:00")))
            .put("todos", JSONArray().put("Pay the hotel deposit")).toString()))
        val tags = mutableListOf<String>()
        val reminders = mutableListOf<Long>()
        val todos = mutableListOf<List<String>>()
        val actions = com.example.ai.DeepInsightsActions(
            onOpenNote = {}, onLinkNote = {}, onAddTag = { tags += it }, onSetReminder = { reminders += it },
            onAddTodos = { todos += it }, onNewChecklist = {},
        )
        composeRule.setContent {
            com.example.ai.DeepInsightsSection(keys, all.first { it.note.id == goa }, all, emptyList(), emptyList(), actions)
        }
        // No key: nothing shows.
        composeRule.onNodeWithTag("deep_insights").assertDoesNotExist()
        composeRule.runOnIdle { keys.save(AiProvider.GEMINI, "", "AIzaTestKey12345") }
        composeRule.onNodeWithTag("deep_insights_run").assertExists()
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
        composeRule.onNodeWithTag("deep_related_$beach").assertExists()
        composeRule.onNodeWithTag("deep_tag_Travel").performClick()
        composeRule.onNodeWithTag("deep_set_reminder").performClick()
        composeRule.onNodeWithTag("deep_todos_add").performClick()
        composeRule.onNodeWithTag("deep_todos_done").assertExists()
        composeRule.onNodeWithText("Reminder set").assertExists()
        assertEquals(listOf("Travel"), tags)
        assertEquals(1, reminders.size)
        assertEquals(listOf(listOf("Pay the hotel deposit")), todos)
        assertEquals(1, sent.size)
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
            assertEquals(g[1], p.input.name.lowercase().takeIf { p.input != AiPreset.Input.NONE }, Regex("needsInput: '(\\w+)'").find(g[5])?.groupValues?.get(1))
        }
        assertTrue(AiPresets.buildPrompt(AiPreset.TONE, "Friendly", emptyList()).contains("a Friendly tone"))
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
}
