package com.example.visual

import com.example.data.local.NoteContactEntity
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.printToLog
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import com.example.data.local.MyKeepDatabase
import com.example.ai.AiHttp
import com.example.ai.AiKeyCipher
import com.example.ai.AiKeyStore
import com.example.ai.AiProvider
import com.example.ai.AiProviders
import com.example.ai.HttpReply
import com.example.ai.OkHttpAi
import androidx.compose.ui.test.onNodeWithContentDescription
import org.json.JSONArray
import org.json.JSONObject
import com.example.data.local.NoteType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.data.vault.SensitiveNotes
import com.example.domain.TakeoutImportEngine
import com.example.integrations.LocationReminderManager
import com.example.ui.MyKeepApp
import com.example.ui.MyKeepViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID

/**
 * Headless visual tour: renders every screen of the app with realistic data on several
 * device sizes, in light and dark themes and at large font scale, and writes PNGs with
 * Roborazzi. Run `./gradlew recordRoborazziDebug` to record, `verifyRoborazziDebug` to diff.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ScreenshotTourTest(private val device: DeviceConfig) {

    data class DeviceConfig(
        val name: String,
        val qualifiers: String,
        val dark: Boolean = false,
        val fontScale: Float = 1f,
    ) {
        override fun toString() = name
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun devices() = listOf(
            DeviceConfig("phone", "w411dp-h891dp-xhdpi"),
            DeviceConfig("phone_dark", "w411dp-h891dp-xhdpi", dark = true),
            DeviceConfig("small_phone", "w320dp-h640dp-xhdpi"),
            DeviceConfig("phone_font150", "w411dp-h891dp-xhdpi", fontScale = 1.5f),
            DeviceConfig("small_phone_font200", "w320dp-h640dp-xhdpi", fontScale = 2f),
            DeviceConfig("phone_landscape", "w891dp-h411dp-land-xhdpi"),
            DeviceConfig("tablet", "w1280dp-h800dp-land-mdpi"),
        ).map { arrayOf<Any>(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var viewModel: MyKeepViewModel
    private lateinit var tempDir: File
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var longNoteId: String
    private lateinit var checklistNoteId: String
    private lateinit var sensitiveNoteId: String

    private lateinit var aiKeys: AiKeyStore

    /** Stands in for the Android keystore, which Robolectric does not have. */
    private class TourCipher : AiKeyCipher {
        override fun encrypt(plain: ByteArray) = byteArrayOf(1) to plain.reversedArray()
        override fun decrypt(iv: ByteArray, data: ByteArray) = data.reversedArray()
        override fun reset() {}
    }

    @Before
    fun setup() {
        RuntimeEnvironment.setQualifiers(device.qualifiers)
        RuntimeEnvironment.setFontScale(device.fontScale)
        context = ApplicationProvider.getApplicationContext()
        aiKeys = AiKeyStore(context.getSharedPreferences("ai_tour_${UUID.randomUUID()}", Context.MODE_PRIVATE), TourCipher())
        AiKeyStore.setForTests(aiKeys)
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        repository = NotesRepository(db.dao())
        tempDir = File(context.cacheDir, "shots_${UUID.randomUUID()}").apply { mkdirs() }
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempDir, "prefs.preferences_pb") },
        )
        prefsRepo = UserPreferencesRepository(dataStore)
        runBlocking {
            prefsRepo.setThemeMode(if (device.dark) "DARK" else "LIGHT")
            seed()
        }
        viewModelStore = ViewModelStore()
        viewModel = ViewModelProvider(
            viewModelStore,
            MyKeepViewModel.Factory(
                repository = repository,
                preferencesRepository = prefsRepo,
                driveSyncManager = GoogleDriveSyncManager(repository, prefsRepo),
                takeoutEngine = TakeoutImportEngine(repository, File(tempDir, "attachments")),
                locationManager = LocationReminderManager(context),
                appContext = context,
            ),
        )[MyKeepViewModel::class.java]
    }

    @After
    fun teardown() {
        composeRule.waitForIdle()
        AiKeyStore.setForTests(null)
        AiProviders.http = OkHttpAi
        viewModelStore.clear()
        dataStoreScope.cancel()
        runCatching { db.close() }
        tempDir.deleteRecursively()
    }

    private suspend fun seed() {
        val work = repository.ensureTagPath("Work/Projects/Q4 Launch")!!
        val home = repository.ensureTagPath("Home/Renovation")!!
        val ideas = repository.ensureTagPath("Ideas")!!
        repository.createNote(
            title = "Groceries",
            noteType = NoteType.CHECKLIST,
            colorKey = "GREEN",
            checklistItems = listOf(
                ChecklistSnapshotItem("Sourdough bread", false),
                ChecklistSnapshotItem("Oat milk", true),
                ChecklistSnapshotItem("Lemons", false),
                ChecklistSnapshotItem("Parmigiano-Reggiano (the real one, not the shaker kind)", false),
                ChecklistSnapshotItem("Coffee beans", true),
            ),
            tagIds = listOf(home.id),
        ).also { checklistNoteId = it }
        longNoteId = repository.createNote(
            title = "A very long note title that should wrap gracefully across several lines without clipping",
            body = buildString {
                appendLine("# Meeting notes")
                appendLine()
                appendLine("**Attendees:** Priya, Marco, Sam, Lee")
                appendLine()
                appendLine("- Ship the editorial redesign before the holidays")
                appendLine("- Review https://example.com/a/really/long/url/that/has/no/spaces/at/all/and/keeps/going/forever")
                appendLine()
                appendLine("`inline code` and a > quote")
                repeat(30) { appendLine("Paragraph ${it + 1}: Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor.") }
            },
            colorKey = "YELLOW",
            tagIds = listOf(work.id),
        )
        repository.createNote(title = "Gift ideas", body = "Ceramic mug\nFilm camera\nBook: The Overstory", colorKey = "PINK", tagIds = listOf(ideas.id))
        repository.createNote(title = "", body = "Untitled quick thought with no title at all.")
        repository.createNote(title = "Wi-Fi password", body = "hunter2", isLocked = true)
        sensitiveNoteId = repository.createNote(title = "Medical record", body = "Blood type and allergies", colorKey = "PURPLE")
        repository.setSensitivePassword(sensitiveNoteId, SensitiveNotes.protect("tour-pass"))
        repository.createNote(title = "Supercalifragilisticexpialidocious_unbroken_identifier_without_spaces", body = "Unbreakable_word_test_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", colorKey = "BLUE")
        repeat(14) { i ->
            repository.createNote(
                title = "Note ${i + 1}",
                body = "Body text for note ${i + 1}. " + "More words here. ".repeat(i % 5),
                colorKey = listOf("DEFAULT", "TEAL", "PURPLE", "ORANGE", "GRAY")[i % 5],
                tagIds = if (i % 3 == 0) listOf(work.id, ideas.id) else emptyList(),
            )
        }
        val pinned = repository.createNote(title = "Pinned: Travel checklist", body = "Passport, charger, adapters", colorKey = "TEAL")
        repository.updateNoteFlags(listOf(pinned), isPinned = true)
    }

    private fun shot(name: String) {
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onRoot().captureRoboImage("build/screenshots/${device.name}/$name.png")
        val violations = LayoutLint.check(composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode())
        if (violations.isNotEmpty()) {
            val report = File("build/screenshots/layout-lint.txt").apply { parentFile?.mkdirs() }
            report.appendText(violations.joinToString("") { "${device.name}/$name  $it\n" })
            lintFailures += violations.map { "$name: $it" }
        }
    }

    /** Like [shot], but for a dialog: captures the whole screen and lints every window. */
    private fun dialogShot(name: String) {
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(1_000)
        captureScreenRoboImage("build/screenshots/${device.name}/$name.png")
        val violations = composeRule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { LayoutLint.check(it) }
        if (violations.isNotEmpty()) {
            val report = File("build/screenshots/layout-lint.txt").apply { parentFile?.mkdirs() }
            report.appendText(violations.joinToString("") { "${device.name}/$name  $it\n" })
            lintFailures += violations.map { "$name: $it" }
        }
    }

    private val lintFailures = mutableListOf<String>()

    /** Fail the test on layout-lint violations when -PlayoutLintStrict (or the system property) is set. */
    @After
    fun assertLayoutLint() {
        if (System.getProperty("layoutLint.strict") == "true" && lintFailures.isNotEmpty()) {
            throw AssertionError("Layout lint (${device.name}):\n" + lintFailures.joinToString("\n"))
        }
    }

    private fun waitForTag(tag: String) {
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        composeRule.waitForIdle()
    }

    private fun clickTag(tag: String) {
        waitForTag(tag)
        runCatching { composeRule.onNodeWithTag(tag).performScrollTo() }
        composeRule.onNodeWithTag(tag).performClick()
        composeRule.waitForIdle()
    }

    private val railLabels = mapOf(
        "drawer_manage_tags" to "Tags", "drawer_templates" to "Templates", "drawer_takeout" to "Import Keep",
        "drawer_sync" to "Sync", "drawer_vault" to "Vault", "drawer_duplicates" to "Duplicates", "drawer_reminders" to "Alerts",
        "drawer_gemini" to "Gemini", "drawer_ai" to "AI key", "drawer_organise" to "Organise", "drawer_tools" to "Tools",
    )

    /** Phones use the modal drawer; wide layouts (>= 840dp) use a navigation rail instead. */
    private fun openDrawerItem(tag: String): Boolean {
        if (composeRule.onAllNodesWithTag("open_drawer_button").fetchSemanticsNodes().isNotEmpty()) {
            clickTag("open_drawer_button")
            clickTag(tag)
            return true
        }
        val label = railLabels[tag] ?: return false
        runCatching { composeRule.onNodeWithText(label, useUnmergedTree = true).performScrollTo() }
        composeRule.onNodeWithText(label, useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        return true
    }

    private fun backTo(tag: String) {
        clickTag(tag)
        waitForTag("quick_take_note_bar")
    }

    private fun openNote(noteId: String, query: String) {
        composeRule.onNodeWithTag("home_search_input").performTextInput(query)
        clickTag("note_card_$noteId")
        waitForTag("note_back_button")
    }

    private fun launch() {
        composeRule.setContent { MyKeepApp(viewModel = viewModel) }
        try {
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("quick_take_note_bar").fetchSemanticsNodes().isNotEmpty()
            }
        } catch (t: Throwable) {
            shot("00_launch_failure")
            composeRule.onRoot().printToLog("LAUNCH")
            throw t
        }
        composeRule.waitForIdle()
    }

    @Test
    fun homeAndSecondaryScreens() {
        launch()
        shot("01_home_grid")
        clickTag("toggle_layout_button")
        shot("02_home_list")
        clickTag("toggle_layout_button")
        if (composeRule.onAllNodesWithTag("open_drawer_button").fetchSemanticsNodes().isNotEmpty()) {
            clickTag("open_drawer_button")
            shot("03_drawer")
            clickTag("drawer_notes")
        }
        openDrawerItem("drawer_manage_tags"); shot("04_tags"); backTo("tags_back_button")
        openDrawerItem("drawer_templates"); shot("05_templates"); backTo("templates_back_button")
        openDrawerItem("drawer_takeout"); shot("06_takeout"); backTo("takeout_back_button")
        openDrawerItem("drawer_sync"); shot("07_sync"); backTo("sync_back_button")
        openDrawerItem("drawer_vault"); shot("08_vault"); backTo("vault_back_button")
        if (openDrawerItem("drawer_archive")) shot("09_archive")
        if (openDrawerItem("drawer_trash")) shot("10_trash")
        if (openDrawerItem("drawer_reminders")) shot("11_reminders")
    }

    @Test
    fun organiseAndLists() {
        runBlocking {
            repository.createNote(
                title = "Market run",
                noteType = NoteType.CHECKLIST,
                checklistItems = listOf(
                    ChecklistSnapshotItem("Fruit", false, 0),
                    ChecklistSnapshotItem("2 x Mangoes @ ₹60", true, 1),
                    ChecklistSnapshotItem("Bananas ₹40", false, 1),
                    ChecklistSnapshotItem("Pay rent on friday", false, 0),
                ),
            )
            val prefs = com.example.power.PowerPrefs.get(ApplicationProvider.getApplicationContext())
            prefs.saveFolders(listOf(com.example.domain.SmartFolder(name = "Open lists", hasOpenItems = true, noteType = NoteType.CHECKLIST)))
            prefs.saveRules(listOf(com.example.domain.ColorRule(kind = com.example.domain.ColorRule.TEXT, value = "urgent", colorKey = "CORAL")))
        }
        launch()
        openDrawerItem("drawer_organise")
        waitForTag("organise_back")
        shot("60_organise_folders")
        listOf("board", "week", "packing", "capture", "cleanup", "colors").forEachIndexed { i, tab ->
            val tag = "organise_tab_" + com.example.power.OrganiseTab.entries[i + 1].name.lowercase()
            clickTag(tag)
            shot("6${i + 1}_organise_$tab")
        }
    }

    @Test
    fun editingPrivacyAndReliability() {
        runBlocking {
            val note = repository.getNoteOnce(longNoteId)!!.note
            repository.saveNoteEdits(
                note.copy(body = "## Costs\n\n| Item | Price |\n| --- | --- |\n| Paint | 40 |\n| Brushes | 12 |\n\n```kotlin\nval total = 52\n```\n\n" + note.body),
                emptyList(), recordVersion = false,
            )
            repository.setSyncConflict(
                longNoteId,
                com.example.domain.SyncConflict.toJson(
                    com.example.domain.SyncConflict.Snapshot(note.title, "## Costs\n\nPaint 45, brushes 12 (laptop edit)", "TEXT", emptyList(), 1_700_000_000_000, "Pixel Tablet"),
                ),
                System.currentTimeMillis(),
            )
        }
        launch()
        openNote(longNoteId, "very long note")
        shot("70_note_table_conflict_banner")
        clickTag("conflict_compare")
        shot("71_conflict_side_by_side")
        clickTag("conflict_merge")
        clickTag("note_overflow_button")
        clickTag("menu_editing_tools")
        shot("72_editing_tools")
        clickTag("tools_find")
        composeRule.onNodeWithTag("find_input").performTextInput("paint")
        shot("73_find_replace_bar")
        clickTag("find_close")
        clickTag("mode_toggle_edit")
        // Let the "Merged both versions" snackbar go; it sits over the format bar.
        composeRule.mainClock.advanceTimeBy(6_000)
        clickTag("format_table")
        shot("74_table_editor")
        clickTag("table_cancel")
        clickTag("note_back_button")
        waitForTag("quick_take_note_bar")
        openDrawerItem("drawer_tools")
        waitForTag("tools_back")
        listOf("recent", "replace", "activity", "today", "settings").forEachIndexed { i, tab ->
            clickTag("tools_tab_$tab")
            shot("7${i + 5}_tools_$tab")
        }
    }

    @Test
    fun sensitiveNoteGate() {
        composeRule.setContent { MyKeepApp(viewModel = viewModel, initialOpenNoteId = sensitiveNoteId) }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("sensitive_note_gate").fetchSemanticsNodes().isNotEmpty()
        }
        shot("60_sensitive_gate")
    }

    @Test
    fun longNoteReadAndEdit() {
        launch()
        openNote(longNoteId, "very long note")
        shot("20_long_note_read")
        clickTag("mode_toggle_edit")
        shot("21_long_note_edit")
    }

    @Test
    fun checklistNote() {
        launch()
        openNote(checklistNoteId, "Groceries")
        waitForTag("checklist_section")
        shot("30_checklist_read")
        clickTag("mode_toggle_edit")
        shot("31_checklist_edit")
    }

    @Test
    fun drawingAndVoice() {
        launch()
        clickTag("quick_drawing_button")
        waitForTag("drawing_canvas_area")
        shot("40_drawing")
        clickTag("drawing_back_button")
        // Leaving the canvas opens the (new) drawing note; go back home from there.
        if (composeRule.onAllNodesWithTag("note_back_button").fetchSemanticsNodes().isNotEmpty()) {
            shot("40b_after_drawing_back")
            clickTag("note_back_button")
        }
        waitForTag("quick_voice_button")
        clickTag("quick_voice_button")
        waitForTag("voice_transcript_input")
        shot("41_voice")
    }

    @Test
    fun geminiBridge() {
        launch()
        openDrawerItem("drawer_gemini")
        waitForTag("gemini_list")
        clickTag("gemini_task_CUSTOM")
        shot("70_gemini_send")
        viewModel.receiveGeminiReply(
            "```mykeep\n{\"mykeep\":1,\"summary\":\"Tidied the launch plan and pulled out the to-dos\"," +
                "\"update\":[{\"id\":\"${longNoteId.take(8)}\",\"title\":\"Q4 launch plan (tidied)\"," +
                "\"body\":\"Supercalifragilisticexpialidocious-launch-checklist-item: finalize the press kit.\\nShip on 14 Nov.\"," +
                "\"addTags\":[\"Work/Projects/Launch readiness review\"]}]," +
                "\"create\":[{\"title\":\"To-dos from my notes\",\"items\":[\"Book the venue\",\"Send invites to the whole extended family\"],\"tags\":[\"Errands\"]}]," +
                "\"archive\":[\"${checklistNoteId.take(8)}\"]}\n```"
        )
        waitForTag("gemini_review_list")
        shot("71_gemini_review")
    }

    @Test
    fun aiAssistant() {
        fun gemini(part: JSONObject) = JSONObject().put("candidates", JSONArray().put(
            JSONObject().put("content", JSONObject().put("parts", JSONArray().put(part)))))
        val replies = ArrayDeque(listOf(
            gemini(JSONObject().put("functionCall", JSONObject().put("name", "search_notes").put("args", JSONObject().put("query", "groceries")))),
            gemini(JSONObject().put("text", "Your **Groceries** list still needs sourdough bread, lemons and Parmigiano-Reggiano. Oat milk and coffee beans are ticked off.")),
        ))
        AiProviders.http = AiHttp { _, _, _, _ -> HttpReply(200, (replies.removeFirstOrNull() ?: JSONObject()).toString()) }
        launch()
        openDrawerItem("drawer_ai")
        waitForTag("ai_setup")
        shot("80_ai_setup")
        composeRule.runOnIdle { aiKeys.save(AiProvider.GEMINI, "", "test-key") }
        waitForTag("ai_input")
        shot("81_ai_empty_chat")
        composeRule.onNodeWithTag("ai_input").performTextInput("What's left on my grocery list?")
        clickTag("ai_send")
        waitForTag("ai_reply")
        shot("82_ai_chat")
        composeRule.onNodeWithContentDescription("Back").performClick()
        waitForTag("quick_take_note_bar")
        openNote(checklistNoteId, "Groceries")
        clickTag("note_ai_button")
        waitForTag("ai_note_sheet")
        dialogShot("83_ai_note_sheet")
    }

    @Test
    fun multiSelectBar() {
        launch()
        composeRule.onNodeWithText("Pinned: Travel checklist", useUnmergedTree = true)
            .performTouchInput { longClick() }
        waitForTag("multi_select_bar")
        shot("12_multi_select")
    }

    @Test
    fun googleApps() {
        runBlocking {
            val dao = db.dao()
            dao.setAttachedEvent(checklistNoteId, 7L, "Weekly planning with the whole team", 1_800_000_000_000L)
            dao.setGoogleDocId(checklistNoteId, "doc123")
            dao.setNoteSource(checklistNoteId, "https://mail.google.com/mail/u/0/#search/x", "Gmail: Your order has shipped")
            repository.linkContact(NoteContactEntity(checklistNoteId, "k1", "Shehnaz Dastoor", "+91 98200 00000"))
            repository.linkContact(NoteContactEntity(longNoteId, "k1", "Shehnaz Dastoor", "+91 98200 00000"))
        }
        launch()
        openNote(checklistNoteId, "Groceries")
        waitForTag("google_links_strip")
        shot("50_google_links")
        clickTag("note_overflow_button")
        clickTag("menu_google_apps")
        waitForTag("google_action_send_docs")
        shot("51_google_apps_menu")
    }

    @Test
    fun connectedAppsWithGoogle() {
        runBlocking {
            repository.linkContact(NoteContactEntity(checklistNoteId, "k1", "Shehnaz Dastoor", "+91 98200 00000"))
        }
        launch()
        if (!openDrawerItem("drawer_connect")) return
        waitForTag("google_apps_card")
        shot("52_connected_apps_google")
    }
}
