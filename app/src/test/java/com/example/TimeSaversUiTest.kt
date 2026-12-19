package com.example

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.connect.export.NoteImageExporter
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.domain.DailyNote
import com.example.domain.DateRange
import com.example.domain.Snooze
import com.example.domain.TakeoutImportEngine
import com.example.integrations.LocationReminderManager
import com.example.integrations.NotificationChannels
import com.example.integrations.SnoozeReceiver
import com.example.ui.MyKeepApp
import com.example.ui.MyKeepViewModel
import com.example.ui.NoteTypeFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimeSaversUiTest {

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
        tempDir = File(context.cacheDir, "ts_${UUID.randomUUID()}").apply { mkdirs() }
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

    private fun launchApp() {
        runBlocking { prefsRepo.setSignInPromptDone() }
        composeRule.setContent { MyKeepApp(viewModel = viewModel, onLaunchExternalIntent = { intents += it }) }
        composeRule.waitForIdle()
    }

    private fun waitForTag(tag: String) {
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        composeRule.waitForIdle()
    }

    private fun waitForText(text: String) {
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        composeRule.waitForIdle()
    }

    @Test
    fun dailyNoteCarriesOverUntickedItemsAndIsReused() = runBlocking {
        val yesterday = System.currentTimeMillis() - 86_400_000L
        repository.createNote(
            title = "Yesterday",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Call the bank", false), ChecklistSnapshotItem("Done thing", true), ChecklistSnapshotItem("Pay rent", false, 1)),
            sourceFingerprint = DailyNote.key(yesterday),
        )
        val id = viewModel.openOrCreateDailyNote()
        val today = repository.getNoteOnce(id)!!
        assertEquals(DailyNote.title(), today.note.title)
        assertEquals(DailyNote.key(), today.note.sourceFingerprint)
        assertEquals(listOf("Call the bank" to 0, "Pay rent" to 1), today.sortedChecklist.map { it.text to it.indentLevel })
        assertEquals(id, viewModel.openOrCreateDailyNote())
    }

    @Test
    fun savedSearchesSaveAndReapplyTheFilters() {
        viewModel.setSearchQuery("receipt")
        viewModel.setTypeFilter(NoteTypeFilter.IMAGES)
        viewModel.setDateRange(DateRange.MONTH)
        assertEquals("“receipt” · Images · This month", viewModel.suggestSearchName())
        viewModel.saveCurrentSearch("Receipts this month")
        val saved = runBlocking {
            var list = prefsRepo.preferencesFlow.first().savedSearches
            repeat(100) {
                if (list.isEmpty()) {
                    shadowOf(android.os.Looper.getMainLooper()).idle()
                    Thread.sleep(20)
                    list = prefsRepo.preferencesFlow.first().savedSearches
                }
            }
            list
        }
        assertEquals("Receipts this month", saved.single().name)
        viewModel.clearFilters()
        assertTrue(!viewModel.filterState.value.hasFilters)
        viewModel.applySavedSearch(saved.single())
        val f = viewModel.filterState.value
        assertEquals("receipt", f.searchQuery)
        assertEquals(NoteTypeFilter.IMAGES, f.typeFilter)
        assertEquals(DateRange.MONTH, f.dateRange)
        assertTrue(f.matches(saved.single()))
    }

    @Test
    fun snoozeButtonMovesTheReminderLater() = runBlocking {
        val shared = MyKeepDatabase.getInstance(context)
        val id = NotesRepository(shared.dao()).createNote(title = "Call mum")
        val now = System.currentTimeMillis()
        val at = SnoozeReceiver.snooze(context, id, Snooze.Option.HOUR, now)
        assertEquals(now + 3_600_000L, at)
        assertEquals(at, shared.dao().getNoteByIdOnce(id)!!.note.reminderTimeMillis)
        assertNotNull(shadowOf(context.getSystemService(android.app.AlarmManager::class.java)).nextScheduledAlarm)
        shared.dao().deleteNotePermanently(id)
    }

    @Test
    fun reminderNotificationHasSnoozeButtons() {
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.postReminderNotification(context, "n1", "Call mum", "Tap to read", isLocationArrival = false)
        val manager = context.getSystemService(NotificationManager::class.java)
        val n = shadowOf(manager).allNotifications.single()
        val labels = n.actions.map { it.title.toString() }
        assertEquals(SnoozeReceiver.buttonLabels(false).map(SnoozeReceiver::shortLabel), labels)
        assertTrue("1 hour" in labels && "Tomorrow" in labels)
    }

    @Test
    fun noteExportsAsPicture() = runBlocking {
        val id = repository.createNote(
            title = "Trip", noteType = NoteType.CHECKLIST, colorKey = "TEAL",
            checklistItems = listOf(ChecklistSnapshotItem("Passport", false), ChecklistSnapshotItem("Tickets", true)),
        )
        val details = repository.getNoteOnce(id)!!
        val png = NoteImageExporter.writePng(context, details)
        val bmp = BitmapFactory.decodeFile(png.path)
        assertEquals(1080, bmp.width)
        assertTrue(bmp.height >= 360)
        // Robolectric has no native PdfDocument, so the PDF path is only exercised on devices.
        val share = NoteImageExporter.shareIntent(context, details, pdf = false)
        assertEquals(Intent.ACTION_CHOOSER, share.action)
    }

    @Test
    fun bulkReminderAndSelectAllFromTheSelectionMenu() {
        runBlocking {
            repository.createNote(title = "Alpha")
            repository.createNote(title = "Beta")
        }
        launchApp()
        waitForText("Alpha")
        viewModel.toggleNoteSelection(runBlocking { repository.getAllNotesOnce() }.first { it.note.title == "Alpha" }.note.id)
        waitForTag("multi_select_bar")
        composeRule.onNodeWithTag("bulk_more_button").performClick()
        composeRule.onNodeWithTag("bulk_select_all_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, viewModel.homeUiState.value.selectedNoteIds.size)
        composeRule.onNodeWithTag("bulk_more_button").performClick()
        composeRule.onNodeWithTag("bulk_reminder_button").performClick()
        waitForTag("bulk_reminder_option_0")
        composeRule.onNodeWithTag("bulk_reminder_option_0").performClick()
        composeRule.waitUntil(5_000) { runBlocking { repository.getAllNotesOnce() }.all { it.note.reminderTimeMillis != null } }
    }

    @Test
    fun swipeDownOnTheSearchBarOpensTheQuickSwitcher() {
        runBlocking {
            repository.createNote(title = "Groceries")
            repository.createNote(title = "Packing list", body = "passport")
        }
        launchApp()
        waitForText("Packing list")
        composeRule.onNodeWithTag("home_top_bar").performTouchInput { swipeDown(startY = top, endY = top + 400f) }
        waitForTag("switcher_input")
        composeRule.onNodeWithTag("switcher_input").performTextInput("pkl")
        composeRule.waitForIdle()
        assertEquals(1, composeRule.onAllNodesWithTag("switcher_row").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("switcher_row").performClick()
        waitForTag("note_title_readonly")
    }

    @Test
    fun pastingSeveralLinesIntoAChecklistMakesSeparateItems() {
        val id = runBlocking { repository.createNote(title = "Shopping", noteType = NoteType.CHECKLIST) }
        launchApp()
        waitForText("Shopping")
        composeRule.onNodeWithText("Shopping").performClick()
        waitForTag("mode_toggle_edit")
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("add_checklist_item_input")
        composeRule.onNodeWithTag("add_checklist_item_input").performTextReplacement("- milk\n- [x] eggs\n• bread")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mode_toggle_read").performClick()
        composeRule.waitUntil(5_000) { runBlocking { repository.getNoteOnce(id) }!!.checklistItems.size == 3 }
        val items = runBlocking { repository.getNoteOnce(id) }!!.sortedChecklist
        assertEquals(listOf("milk" to false, "eggs" to true, "bread" to false), items.map { it.text to it.isChecked })
    }

    @Test
    fun noteMenuOffersShareAsImagePdfAndReadAloud() {
        // FileProvider caches its roots statically; each Robolectric test has a new data dir.
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
        runBlocking { repository.createNote(title = "Recipe", body = "Mix the flour.") }
        launchApp()
        waitForText("Recipe")
        composeRule.onNodeWithText("Recipe").performClick()
        waitForTag("note_overflow_button")
        composeRule.onNodeWithTag("note_overflow_button").performClick()
        waitForTag("menu_share_image")
        composeRule.onNodeWithTag("menu_share_pdf").assertExists()
        composeRule.onNodeWithTag("menu_read_aloud").assertExists()
        composeRule.onNodeWithTag("menu_share_image").performScrollTo().performClick()
        composeRule.waitUntil(20_000) { intents.any { it.action == Intent.ACTION_CHOOSER } }
    }
}
