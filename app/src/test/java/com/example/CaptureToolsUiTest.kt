package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.domain.CaptureTools
import com.example.domain.TakeoutImportEngine
import com.example.integrations.LocationReminderManager
import com.example.ui.MyKeepApp
import com.example.ui.MyKeepViewModel
import com.example.ui.capturePlace
import com.example.ui.captureToolsPrefs
import com.example.ui.components.OnThisDayCard
import com.example.ui.components.TapToActRow
import com.example.ui.components.qrBitmap
import com.example.ui.importWhatsAppChat
import com.example.ui.setExpiry
import com.example.ui.startExpiryWatcher
import com.example.ui.tickItems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.util.Calendar
import java.util.UUID

/** Messaging and capture on Android: the same features the web app's capture.spec.ts checks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CaptureToolsUiTest {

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
        captureToolsPrefs(context).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        repository = NotesRepository(db.dao())
        tempDir = File(context.cacheDir, "ct_${UUID.randomUUID()}").apply { mkdirs() }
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

    private fun waitUntil(check: () -> Boolean) {
        composeRule.waitUntil(5_000) { shadowOf(android.os.Looper.getMainLooper()).idle(); check() }
    }

    @Test
    fun ticksItemsFromAWhatsAppReply() = runBlocking {
        val id = repository.createNote(
            title = "Groceries", noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Milk", false), ChecklistSnapshotItem("Eggs", false), ChecklistSnapshotItem("Brown bread", false)),
        )
        val d = repository.getNoteOnce(id)!!
        assertEquals("*Groceries*\n☐ Milk\n☐ Eggs\n☐ Brown bread", CaptureTools.noteToWhatsApp(d))
        val items = d.sortedChecklist.map { CaptureTools.Item(it.id, it.text, it.isChecked) }
        val ids = CaptureTools.matchReply("☑ Milk\ngot brown bread", items).map { it.itemId }.toSet()
        viewModel.tickItems(id, ids)
        waitUntil { runBlocking { repository.getNoteOnce(id)!!.checklistItems.count { it.isChecked } == 2 } }
        assertEquals(setOf("Milk", "Brown bread"), repository.getNoteOnce(id)!!.checklistItems.filter { it.isChecked }.map { it.text }.toSet())
    }

    @Test
    fun sendAndCaptureMenuOffersQrTickExpiryAndShortcut() {
        val id = runBlocking {
            repository.createNote(title = "Groceries", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Milk", false)))
        }
        launchApp()
        composeRule.onNodeWithText("Groceries").performClick()
        waitForTag("note_overflow_button")
        composeRule.onNodeWithTag("note_overflow_button").performClick()
        composeRule.onNodeWithTag("menu_capture_tools").performClick()
        waitForTag("capture_tools_dialog")
        composeRule.onNodeWithTag("capture_qr").performClick()
        waitForTag("qr_code")
        composeRule.onNodeWithText("Done").performClick()
        composeRule.onNodeWithTag("note_overflow_button").performClick()
        composeRule.onNodeWithTag("menu_capture_tools").performClick()
        // The reply dialog's text field never idles under Robolectric, so only check it's offered;
        // the ticking itself is covered by ticksItemsFromAWhatsAppReply.
        composeRule.onNodeWithTag("capture_tick_reply").assertExists()
        composeRule.onNodeWithTag("capture_expiry").assertExists()
        composeRule.onNodeWithTag("capture_shortcut").assertExists()
        assertTrue(id.isNotEmpty())
    }

    @Test
    fun tapToActChipsForPhoneAddressAndUpi() {
        val d = runBlocking {
            val id = repository.createNote(title = "Plumber", body = "Raju +91 98765 43210\nAddress: 12, 5th Cross Road, Indiranagar, Bengaluru 560038\nUPI raju@okicici")
            repository.getNoteOnce(id)!!
        }
        composeRule.setContent { TapToActRow(details = d) }
        composeRule.onNodeWithTag("act_call_0").assertExists()
        composeRule.onNodeWithTag("act_whatsapp_0").assertExists()
        composeRule.onNodeWithTag("act_map_1").assertExists()
        composeRule.onNodeWithTag("act_upi_2").assertExists()
        composeRule.onNodeWithTag("act_whatsapp_0").performClick()
        val started = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
        assertEquals("https://wa.me/919876543210", started.dataString)
    }

    @Test
    fun mapsPlaceBecomesANoteWithLocation() = runBlocking {
        val place = CaptureTools.parseMapsShare("Toit\n298, 100 Feet Rd, Indiranagar, Bengaluru 560038\nhttps://maps.app.goo.gl/AbC123")!!
        val id = viewModel.capturePlace(place)
        val n = repository.getNoteOnce(id)!!.note
        assertEquals("Toit", n.title)
        assertEquals("Toit", n.locationName)
        assertEquals("298, 100 Feet Rd, Indiranagar, Bengaluru 560038", n.locationAddress)
        assertEquals("https://maps.app.goo.gl/AbC123", n.sourceUrl)
    }

    @Test
    fun whatsAppChatImportsAsAChecklist() = runBlocking {
        val messages = CaptureTools.parseWhatsAppChat("19/12/2026, 10:15 - Mum: Milk\nEggs\n20/12/2026, 08:01 - Dad: Rice")
        val id = viewModel.importWhatsAppChat("Family", messages, asChecklist = true)
        val d = repository.getNoteOnce(id)!!
        assertEquals("Family (WhatsApp)", d.note.title)
        assertEquals(listOf("Milk", "Eggs", "Rice"), d.sortedChecklist.map { it.text })
    }

    @Test
    fun expiryDateSetsLineAndReminderAndShowsOnTheTracker() {
        val id = runBlocking { repository.createNote(title = "Passport", body = "Z1234567") }
        val expiry = System.currentTimeMillis() + 100 * 86_400_000L
        viewModel.setExpiry(context, id, expiry, remind = true)
        waitUntil { runBlocking { repository.getNoteOnce(id)!!.note.reminderTimeMillis != null } }
        val n = runBlocking { repository.getNoteOnce(id)!!.note }
        assertTrue(n.body.startsWith("Expires: "))
        assertEquals(expiry - 30 * 86_400_000L, n.reminderTimeMillis)
        launchApp()
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("drawer_capture")
        composeRule.onNodeWithTag("drawer_capture").performScrollTo().performClick()
        waitForTag("expiry_row")
        composeRule.onNodeWithText("Passport").assertExists()
    }

    @Test
    fun notesWithAnExpiresLineGetAReminderAutomatically() {
        val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, 90) }
        val id = runBlocking {
            repository.createNote(title = "Car insurance", body = "Expires: %04d-%02d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)))
        }
        viewModel.startExpiryWatcher(context)
        composeRule.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
            runBlocking { repository.getNoteOnce(id)!!.note.reminderTimeMillis != null }
        }
    }

    @Test
    fun onThisDayShowsNotesFromEarlierYearsAndHides() {
        val lastYear = Calendar.getInstance().apply { add(Calendar.YEAR, -1) }.timeInMillis
        val notes = listOf(com.example.data.local.NoteWithDetails(note = NoteEntity(title = "Trip to Goa plans", createdAt = lastYear)))
        composeRule.setContent { OnThisDayCard(notes = notes, onOpen = {}) }
        composeRule.onNodeWithText("1 year ago").assertExists()
        composeRule.onNodeWithTag("on_this_day_hide").performClick()
        composeRule.onAllNodesWithTag("on_this_day").assertCountEquals0()
    }

    @Test
    fun qrCodeBitmapIsSquare() {
        val link = CaptureTools.qrLink("Wifi", "Password: hunter2", NoteType.TEXT, emptyList())
        val bmp = qrBitmap(link.url, 300)
        assertEquals(bmp.width, bmp.height)
        assertNotNull(CaptureTools.decodeQrPayload(link.url.substringAfter("d=")))
    }

    @Test
    fun slashMenuInsertsAChecklistItem() {
        val id = runBlocking { repository.createNote(title = "Shop") }
        launchApp()
        composeRule.onNodeWithText("Shop").performClick()
        waitForTag("mode_toggle_edit")
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("note_body_input")
        composeRule.onNodeWithTag("note_body_input").performTextInput("/to")
        waitForTag("slash_menu")
        composeRule.onNodeWithTag("slash_checklist").performClick()
        composeRule.onNodeWithTag("note_body_input").performTextInput("Milk")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rich_task_check_0").assertExists()
        composeRule.onNodeWithText("Milk", substring = true).assertExists()
        composeRule.onNodeWithTag("mode_toggle_read").performClick()
        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(id)?.note?.body }?.contains("- [ ] Milk") == true
        }
        assertTrue(id.isNotEmpty())
    }

    @Test
    fun anEmptyNoteIsDiscardedOnBack() {
        val empty = runBlocking { repository.createNote(title = "", body = "") }
        val kept = runBlocking { repository.createNote(title = "", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Milk", false))) }
        runBlocking { prefsRepo.setSignInPromptDone() }
        composeRule.setContent { MyKeepApp(viewModel = viewModel, initialOpenNoteId = empty) }
        waitForTag("note_back_button")
        composeRule.onNodeWithTag("note_back_button").performClick()
        waitUntil { runBlocking { repository.getNoteOnce(empty) == null } }
        assertNotNull(runBlocking { repository.getNoteOnce(kept) })
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCountEquals0() {
        assertEquals(0, fetchSemanticsNodes().size)
    }
}
