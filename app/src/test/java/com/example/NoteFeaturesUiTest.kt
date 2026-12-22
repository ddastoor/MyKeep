package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.domain.TakeoutImportEngine
import com.example.integrations.LocationReminderManager
import com.example.ui.MyKeepApp
import com.example.ui.MyKeepViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class NoteFeaturesUiTest {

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
    private val capturedIntents = mutableListOf<Intent>()

    @Before
    fun setup() {
        capturedIntents.clear()
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        repository = NotesRepository(db.dao())
        tempDir = File(context.cacheDir, "ui_test_${UUID.randomUUID()}").apply { mkdirs() }
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempDir, "ui_prefs.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(dataStore)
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
            )
        )[MyKeepViewModel::class.java]
    }

    @After
    fun teardown() {
        composeRule.waitForIdle()
        viewModelStore.clear()
        dataStoreScope.cancel()
        runCatching { db.close() }
        tempDir.deleteRecursively()
    }

    private fun launchApp(openNoteId: String? = null) {
        composeRule.setContent {
            MyKeepApp(
                viewModel = viewModel,
                initialOpenNoteId = openNoteId,
                onLaunchExternalIntent = { intent -> capturedIntents.add(intent) },
            )
        }
        composeRule.waitForIdle()
    }

    private fun waitForTag(tag: String, timeoutMs: Long = 4_000L) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
    }

    private fun waitForText(text: String, timeoutMs: Long = 4_000L) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `typing double brackets links a note, and the linked note shows the backlink`() {
        runBlocking { repository.createNote(title = "Grocery List", body = "Milk") }
        val planId = runBlocking { repository.createNote(title = "Weekend plan") }
        launchApp(openNoteId = planId)
        waitForTag("mode_toggle_edit")
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("note_body_input")

        composeRule.onNodeWithTag("note_body_input").performTextInput("Shop from [[gro")
        waitForTag("link_suggestion_0")
        composeRule.onNodeWithTag("link_suggestion_0").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("note_body_input").assertTextContains("Shop from Grocery List")
        composeRule.onNodeWithTag("link_suggestions").assertDoesNotExist()

        composeRule.onNodeWithTag("mode_toggle_read").performClick()
        waitForTag("outgoing_link_Grocery List")
        composeRule.onNodeWithTag("outgoing_link_Grocery List").performScrollTo().performClick()

        waitForTag("backlink_Weekend plan")
        composeRule.onNodeWithTag("note_title_readonly").assertTextContains("Grocery List")
        composeRule.onNodeWithTag("backlink_Weekend plan").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `already-linked notes cannot be linked twice from Insights or autocomplete`() {
        val hotelId = runBlocking {
            repository.createNote(title = "Goa hotel", body = "Beach hotel booking confirmation for Goa flights")
        }
        val tripId = runBlocking {
            repository.createNote(title = "Goa trip", body = "Flights to Goa and beach hotel booking")
        }
        runBlocking { repository.createNote(title = "Garden plan", body = "Tomatoes and herbs") }

        launchApp(openNoteId = tripId)
        waitForTag("note_insights_toggle")
        composeRule.onNodeWithTag("note_insights_toggle").performScrollTo().performClick()
        waitForTag("related_$hotelId")

        // First tap links the related note once, removes it from Related notes, and adds it to Links.
        composeRule.onNodeWithText("Link it").performScrollTo().performClick()
        waitForTag("outgoing_link_Goa hotel")
        composeRule.waitUntil(4_000L) {
            composeRule.onAllNodesWithTag("related_$hotelId").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onAllNodesWithText("Link it").fetchSemanticsNodes().let { assertEquals(0, it.size) }

        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(tripId)?.note?.body }?.contains("[[Goa hotel]]") == true
        }
        val savedAfterFirst = runBlocking { repository.getNoteOnce(tripId)!!.note.body }
        assertEquals(1, Regex("""\[\[Goa hotel]]""").findAll(savedAfterFirst).count())

        // In EDIT mode, typing [[Goa hotel shows "Already linked" and hides it from suggestions.
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("note_body_input")
        composeRule.onNodeWithTag("note_body_input").performTextReplacement("$savedAfterFirst\n[[Goa hotel")
        waitForTag("link_already_linked")
        composeRule.onNodeWithTag("link_already_linked").assertTextContains("Already linked to “Goa hotel”")
        composeRule.onNodeWithTag("link_suggestion_new").assertDoesNotExist()
        composeRule.onAllNodesWithTag("link_suggestion_0").fetchSemanticsNodes().let { assertEquals(0, it.size) }

        // Typing the current note's own title prevents self-linking.
        composeRule.onNodeWithTag("note_body_input").performTextReplacement("$savedAfterFirst\n[[Goa trip")
        waitForTag("link_already_linked")
        composeRule.onNodeWithTag("link_already_linked").assertTextContains("This is the current note")
        composeRule.onNodeWithTag("link_suggestion_new").assertDoesNotExist()

        // Unlinked notes are still suggested normally.
        composeRule.onNodeWithTag("note_body_input").performTextReplacement("$savedAfterFirst\n[[Gar")
        waitForTag("link_suggestion_0")
        composeRule.onNodeWithTag("link_suggestion_0").assertTextContains("Garden plan")
    }

    @Test
    fun `focus mode edits the note full screen with a live word count`() {
        val id = runBlocking { repository.createNote(title = "", body = "") }
        launchApp(openNoteId = id)
        waitForTag("mode_toggle_edit")
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("dock_focus_button")
        composeRule.onNodeWithTag("dock_focus_button").performScrollTo().performClick()
        waitForTag("focus_mode")

        composeRule.onNodeWithTag("focus_body_input").performTextInput("one two three")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("focus_word_count").assertTextContains("3 words", substring = true)

        composeRule.onNodeWithTag("focus_mode_exit").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("focus_mode").assertDoesNotExist()
        composeRule.onNodeWithTag("note_body_input").assertTextContains("one two three")
    }

    @Test
    fun `smart dates offer a reminder that can be set in one tap`() {
        val id = runBlocking { repository.createNote(title = "") }
        launchApp(openNoteId = id)
        waitForTag("mode_toggle_edit")
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("note_title_input")

        composeRule.onNodeWithTag("note_title_input").performTextInput("Call mom tomorrow 6pm")
        waitForTag("smart_date_suggestion")
        composeRule.onNodeWithTag("smart_date_set").performClick()

        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(id)?.note?.reminderTimeMillis } != null
        }
        val reminder = runBlocking { repository.getNoteOnce(id)!!.note.reminderTimeMillis!! }
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = reminder }
        assertEquals(18, cal.get(java.util.Calendar.HOUR_OF_DAY))
        assertTrue(reminder > System.currentTimeMillis())
        composeRule.waitUntil(4_000L) {
            composeRule.onAllNodesWithTag("smart_date_suggestion").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun `timeline lists notes by day and opens them`() {
        val id = runBlocking { repository.createNote(title = "Journal entry", body = "Walked by the river") }
        launchApp()
        waitForTag("open_drawer_button")
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("drawer_timeline")
        composeRule.onNodeWithTag("drawer_timeline").performClick()

        waitForTag("timeline_entry_$id")
        composeRule.onNodeWithText("Today · ", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("timeline_entry_$id").performClick()
        waitForTag("note_title_readonly")
        composeRule.onNodeWithTag("note_title_readonly").assertTextContains("Journal entry")
    }

    @Test
    fun `version history compares a version before restoring it`() {
        val id = runBlocking { repository.createNote(title = "Recipe", body = "flour") }
        runBlocking {
            val n = repository.getNoteOnce(id)!!
            repository.saveNoteEdits(n.note.copy(body = "flour\nsugar"), n.sortedChecklist, recordVersion = true, versionLabel = "First")
            repository.saveNoteEdits(n.note.copy(body = "flour\nhoney"), n.sortedChecklist, recordVersion = true, versionLabel = "Second")
        }
        launchApp(openNoteId = id)
        waitForTag("dock_history_button")
        composeRule.onNodeWithTag("dock_history_button").performClick()
        waitForTag("preview_version_1")
        composeRule.onNodeWithTag("preview_version_1").performScrollTo().performClick()
        waitForTag("version_diff")
        composeRule.onNodeWithText("+ sugar").assertExists()
        composeRule.onNodeWithText("− honey").assertExists()
        composeRule.onNodeWithTag("confirm_restore_version").performClick()

        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(id)?.note?.body } == "flour\nsugar"
        }
    }

    @Test
    fun `auto-archive setting can be chosen from the drawer`() {
        launchApp()
        waitForTag("open_drawer_button")
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("drawer_auto_archive")
        composeRule.onNodeWithTag("drawer_auto_archive").performClick()
        waitForTag("auto_archive_option_6")
        composeRule.onNodeWithTag("auto_archive_option_6").performClick()
        // The drawer badge reflects the saved setting.
        waitForText("Auto 6mo")
        // The DataStore write can land just after the UI updates on a busy CI runner.
        composeRule.waitUntil(5_000L) { runBlocking { prefsRepo.preferencesFlow.first().autoArchiveMonths } == 6 }
        assertEquals(6, runBlocking { prefsRepo.preferencesFlow.first().autoArchiveMonths })
    }

    @Test
    fun `leaving EDIT mode with unsaved changes prompts Save, Discard, or Keep editing and passes LayoutLint`() {
        val id = runBlocking { repository.createNote(title = "Draft note", body = "original text") }
        runBlocking { db.dao().markNotesClean(listOf(id)) }
        launchApp(openNoteId = id)
        waitForTag("mode_toggle_edit")
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("note_body_input")

        // Typing in EDIT mode holds edits unsaved (does NOT prematurely overwrite Room or mark dirty).
        composeRule.onNodeWithTag("note_body_input").performTextReplacement("edited unsaved text")
        composeRule.waitForIdle()
        assertEquals("original text", runBlocking { repository.getNoteOnce(id)!!.note.body })
        assertFalse(runBlocking { repository.getNoteOnce(id)!!.note.isDirty })

        // Back arrow opens the Unsaved changes dialog -> LayoutLint passes with 0 violations.
        composeRule.onNodeWithTag("note_back_button").performClick()
        waitForTag("unsaved_changes_dialog")
        val issues = com.example.visual.LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertTrue("Unsaved changes dialog LayoutLint: $issues", issues.isEmpty())

        // Keep editing dismisses the prompt and preserves the in-progress draft.
        composeRule.onNodeWithTag("unsaved_cancel_button").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("unsaved_changes_dialog").assertCountEquals(0)
        composeRule.onNodeWithTag("note_body_input").assertTextContains("edited unsaved text")

        // Back arrow -> Discard exits without saving and keeps Room & isDirty completely untouched!
        composeRule.onNodeWithTag("note_back_button").performClick()
        waitForTag("unsaved_changes_dialog")
        composeRule.onNodeWithTag("unsaved_discard_button").performClick()
        waitForTag("note_card_$id")
        val afterDiscard = runBlocking { repository.getNoteOnce(id)!! }
        assertEquals("original text", afterDiscard.note.body)
        assertFalse("Discard must not mark note dirty for Drive sync", afterDiscard.note.isDirty)

        // Re-open, edit again, Back -> Save persists edits, marks dirty, records a version, and exits!
        composeRule.onNodeWithTag("note_card_$id").performClick()
        waitForTag("mode_toggle_edit")
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("note_body_input")
        composeRule.onNodeWithTag("note_body_input").performTextReplacement("saved on exit")
        composeRule.onNodeWithTag("note_back_button").performClick()
        waitForTag("unsaved_changes_dialog")
        composeRule.onNodeWithTag("unsaved_save_button").performClick()
        waitForTag("note_card_$id")
        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(id)?.note?.body } == "saved on exit"
        }
        val afterSave = runBlocking { repository.getNoteOnce(id)!! }
        assertTrue(afterSave.note.isDirty)
        assertEquals(1, afterSave.versions.size)
        assertEquals("saved on exit", afterSave.versions.first().bodySnapshot)
    }

    @Test
    fun `tapping READ saves immediately without prompting on Back, and discarding a brand-new note removes it`() {
        val id = runBlocking { repository.createNote(title = "Clean exit", body = "v1") }
        launchApp(openNoteId = id)
        waitForTag("mode_toggle_edit")
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("note_body_input")
        composeRule.onNodeWithTag("note_body_input").performTextReplacement("v2 via READ")

        // Tapping READ saves immediately and subsequent Back exits with NO prompt.
        composeRule.onNodeWithTag("mode_toggle_read").performClick()
        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(id)?.note?.body } == "v2 via READ"
        }
        composeRule.onNodeWithTag("note_back_button").performClick()
        waitForTag("note_card_$id")
        composeRule.onAllNodesWithTag("unsaved_changes_dialog").assertCountEquals(0)

        // Brand-new note: type text, press Back -> Discard removes the empty brand-new note cleanly.
        composeRule.onNodeWithTag("create_note_fab").performClick()
        waitForTag("note_title_input")
        composeRule.onNodeWithTag("note_title_input").performTextInput("Throwaway draft")
        composeRule.onNodeWithTag("note_back_button").performClick()
        waitForTag("unsaved_changes_dialog")
        composeRule.onNodeWithTag("unsaved_discard_button").performClick()
        waitForTag("note_card_$id")
        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getAllNotesOnce().size } == 1
        }
        assertEquals(1, runBlocking { repository.getAllNotesOnce().size })
    }
}
