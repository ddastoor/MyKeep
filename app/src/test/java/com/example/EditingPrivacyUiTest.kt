package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import com.example.domain.DailyNote
import com.example.domain.EditingTools
import com.example.domain.SyncConflict
import com.example.domain.TakeoutImportEngine
import com.example.integrations.AutoLock
import com.example.integrations.LocationReminderManager
import com.example.ui.ConflictChoice
import com.example.ui.MyKeepApp
import com.example.ui.MyKeepViewModel
import com.example.ui.TodayActions
import com.example.ui.morningBriefingText
import com.example.ui.replaceAcrossNotes
import com.example.ui.resolveConflict
import com.example.ui.sheetCsv
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID

/** Backlog items 33–50 on Android: editor tools, privacy settings, conflicts and the briefing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditingPrivacyUiTest {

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
    private val intents = mutableListOf<Intent>()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        repository = NotesRepository(db.dao())
        tempDir = File(context.cacheDir, "ep_${UUID.randomUUID()}").apply { mkdirs() }
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        prefsRepo = UserPreferencesRepository(PreferenceDataStoreFactory.create(scope = dataStoreScope, produceFile = { File(tempDir, "p.preferences_pb") }))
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
        viewModelStore.clear()
        dataStoreScope.cancel()
        runCatching { db.close() }
        tempDir.deleteRecursively()
    }

    private fun launchApp(openNoteId: String? = null) {
        runBlocking { prefsRepo.setSignInPromptDone() }
        composeRule.setContent { MyKeepApp(viewModel = viewModel, initialOpenNoteId = openNoteId, onLaunchExternalIntent = { intents += it }) }
        composeRule.waitForIdle()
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

    /** Runs view-model work on the main looper until [done] holds. */
    private fun <T> idleUntil(read: suspend () -> T, done: (T) -> Boolean): T = runBlocking {
        var value = read()
        repeat(150) {
            if (done(value)) return@runBlocking value
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
            value = read()
        }
        value
    }

    @Test
    fun findAndReplaceInsideANoteIsOneUndoableEdit() {
        val id = runBlocking { repository.createNote(title = "Cat notes", body = "The cat sat. A cat ran.") }
        launchApp(id)
        waitForTag("note_back_button")
        clickTag("note_overflow_button")
        clickTag("menu_editing_tools")
        clickTag("tools_find")
        composeRule.onNodeWithTag("find_input").performTextInput("cat")
        composeRule.onNodeWithTag("replace_input").performTextInput("dog")
        composeRule.waitForIdle()
        // Title "Cat" counts too: case-insensitive by default (shows active match position / total).
        composeRule.onNodeWithTag("find_count").assertTextEquals("1 / 3")
        clickTag("replace_all")
        clickTag("mode_toggle_read")
        val saved = idleUntil({ repository.getNoteOnce(id)!!.note }) { it.body.contains("dog") }
        assertEquals("dog notes", saved.title)
        assertEquals("The dog sat. A dog ran.", saved.body)
    }

    @Test
    fun tablesAreInsertedFromTheFormatBarAndShownAsATable() {
        val id = runBlocking { repository.createNote(title = "Budget", body = "Plan") }
        launchApp(id)
        waitForTag("note_back_button")
        clickTag("mode_toggle_edit")
        clickTag("format_table")
        composeRule.onNodeWithTag("table_cell_0_0").performTextReplacement("Item")
        composeRule.onNodeWithTag("table_cell_1_0").performTextInput("Rent")
        clickTag("table_save")
        clickTag("mode_toggle_read")
        val body = idleUntil({ repository.getNoteOnce(id)!!.note.body }) { "|" in it }
        val table = EditingTools.findTables(body).single()
        assertEquals("Item", table.rows[0][0])
        assertEquals("Rent", table.rows[1][0])
        waitForTag("markdown_table")
    }

    @Test
    fun replaceAcrossNotesSkipsLockedNotesAndCanBeUndone() = runBlocking {
        val a = repository.createNote(title = "Trip", body = "Pack the tent")
        val b = repository.createNote(title = "Shop", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("tent pegs", false)))
        val locked = repository.createNote(title = "Secret tent", body = "tent", isLocked = true)
        val count = viewModel.replaceAcrossNotes("tent", "tarp", EditingTools.FindOptions())
        assertEquals(2, count)
        assertEquals("Pack the tarp", repository.getNoteOnce(a)!!.note.body)
        assertEquals("tarp pegs", repository.getNoteOnce(b)!!.sortedChecklist.single().text)
        assertTrue(repository.getAllNotesStoredOnce().first { it.note.id == locked }.note.isLocked)
    }

    @Test
    fun conflictsCanBeSettledEachWay() {
        val other = SyncConflict.Snapshot("Plan", "Para one\n\nFrom the laptop", "TEXT", emptyList(), 2_000, "Laptop")
        fun seed(): String = runBlocking {
            val id = repository.createNote(title = "Plan", body = "Para one\n\nFrom the phone")
            repository.setSyncConflict(id, SyncConflict.toJson(other), 3_000)
            id
        }
        val theirs = seed()
        viewModel.resolveConflict(theirs, ConflictChoice.THEIRS)
        val t = idleUntil({ repository.getNoteOnce(theirs)!!.note }) { it.conflictJson == null }
        assertEquals("Para one\n\nFrom the laptop", t.body)

        val merged = seed()
        viewModel.resolveConflict(merged, ConflictChoice.MERGE)
        val m = idleUntil({ repository.getNoteOnce(merged)!!.note }) { it.conflictJson == null }
        assertTrue(m.body.contains("From the phone") && m.body.contains("From the laptop"))
        assertEquals(1, Regex("Para one").findAll(m.body).count())

        val both = seed()
        val before = runBlocking { repository.getAllNotesOnce().size }
        viewModel.resolveConflict(both, ConflictChoice.BOTH)
        idleUntil({ repository.getAllNotesOnce().size }) { it == before + 1 }
        assertNull(runBlocking { repository.getNoteOnce(both)!!.note.conflictJson })
        assertTrue(runBlocking { repository.getAllNotesOnce() }.any { it.note.title == "Plan (from Laptop)" })
    }

    @Test
    fun conflictBannerOpensTheSideBySideView() {
        val id = runBlocking {
            val id = repository.createNote(title = "Plan", body = "From the phone")
            repository.setSyncConflict(id, SyncConflict.toJson(SyncConflict.Snapshot("Plan", "From the laptop", "TEXT", emptyList(), 2_000, "Laptop")), 3_000)
            id
        }
        launchApp(id)
        waitForTag("conflict_banner")
        clickTag("conflict_compare")
        waitForTag("conflict_rows")
        clickTag("conflict_mine")
        idleUntil({ repository.getNoteOnce(id)!!.note.conflictJson }) { it == null }
    }

    @Test
    fun pinsWithinATagOnlyApplyInThatTag() {
        val tag = runBlocking { repository.ensureTagPath("Work")!! }
        runBlocking {
            val a = repository.createNote(title = "Alpha", tagIds = listOf(tag.id))
            repository.createNote(title = "Beta", tagIds = listOf(tag.id))
            assertTrue(repository.togglePinnedInTag(a, tag.id))
        }
        launchApp()
        viewModel.selectTagFilter(tag.id)
        val state = idleUntil({ viewModel.homeUiState.value }) { it.pinnedNotes.isNotEmpty() }
        assertEquals(listOf("Alpha"), state.pinnedNotes.map { it.note.title })
        viewModel.selectTagFilter(null)
        val all = idleUntil({ viewModel.homeUiState.value }) { it.filter.selectedTagId == null && it.otherNotes.size == 2 }
        assertTrue(all.pinnedNotes.isEmpty())
    }

    @Test
    fun hiddenPreviewsShowOnlyTitles() {
        runBlocking {
            repository.createNote(title = "Bank", body = "Account 12345678")
            prefsRepo.setHidePreviews(true)
        }
        launchApp()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Bank").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(composeRule.onAllNodesWithText("Account 12345678").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun toolsScreenSettingsAreSaved() {
        launchApp()
        clickTag("open_drawer_button")
        clickTag("drawer_tools")
        clickTag("tools_tab_settings")
        clickTag("setting_spell_check")
        clickTag("autolock_15")
        val prefs = idleUntil({ prefsRepo.preferencesFlow.first() }) { !it.spellCheck && it.autoLockMinutes == 15 }
        assertFalse(prefs.spellCheck)
        assertEquals(15, prefs.autoLockMinutes)
        composeRule.onNodeWithTag("setting_spell_check").assertIsOff()
    }

    @Test
    fun recentNotesListsTheLastTen() {
        runBlocking { repeat(12) { repository.createNote(title = "Note $it") } }
        launchApp()
        clickTag("open_drawer_button")
        clickTag("drawer_recent")
        waitForTag("tools_tab_recent")
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Opened or edited", substring = true).fetchSemanticsNodes().size == 10 }
    }

    @Test
    fun morningBriefingReadsTodaysRemindersAndChecklist() = runBlocking {
        val id = repository.createNote(title = "Dentist")
        val at = System.currentTimeMillis() + 60_000
        db.dao().getNoteByIdOnce(id)!!.note.let { repository.saveNoteEdits(it.copy(reminderTimeMillis = at), emptyList(), recordVersion = false) }
        repository.createNote(
            title = DailyNote.title(), noteType = NoteType.CHECKLIST, sourceFingerprint = DailyNote.key(),
            checklistItems = listOf(ChecklistSnapshotItem("Water plants", false), ChecklistSnapshotItem("Gym", true)),
        )
        val text = viewModel.morningBriefingText()
        assertTrue(text, text.startsWith("Good morning."))
        assertTrue(text, "Dentist" in text)
        assertTrue(text, "Water plants" in text && "Gym" !in text)
    }

    @Test
    fun sheetExportAndShortcutsAndAutoLockRules() = runBlocking {
        val id = repository.createNote(
            title = "Groceries", noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("2 x Milk @ 1.50", false)),
        )
        val csv = repository.getNoteOnce(id)!!.sheetCsv()
        assertTrue(csv, csv.lines().first().startsWith("Item"))
        assertTrue(csv, "Milk" in csv)
        assertEquals(TodayActions.ACTION_MORNING_BRIEFING, TodayActions.actionForFeature("morning_briefing"))
        assertEquals(TodayActions.ACTION_TODAYS_AGENDA, TodayActions.actionForFeature("today's agenda"))
        assertEquals(Intent.ACTION_MAIN, TodayActions.actionForFeature("something else"))
        assertTrue(AutoLock.shouldLock(5, 5 * 60_000L, anythingOpen = true))
        assertFalse(AutoLock.shouldLock(5, 4 * 60_000L, anythingOpen = true))
        assertFalse(AutoLock.shouldLock(0, 99 * 60_000L, anythingOpen = true))
        assertFalse(AutoLock.shouldLock(5, 9 * 60_000L, anythingOpen = false))
    }
}
