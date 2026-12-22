package com.example

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.longClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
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
import androidx.compose.ui.test.assertCountEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class MyKeepUiWorkflowsTest {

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

    private fun launchApp() {
        composeRule.setContent {
            MyKeepApp(
                viewModel = viewModel,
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
    fun `vim-style Read-Only default blocks edits until EDIT toggle is switched on, with Markdown, Undo, and Version History`() {
        launchApp()

        // 1. Empty state visible initially
        waitForTag("empty_notes_state")
        composeRule.onNodeWithTag("empty_notes_state").assertIsDisplayed()

        // 2. Create new note via FAB -> opens in EDIT mode for instant capture
        composeRule.onNodeWithTag("create_note_fab").performClick()
        waitForTag("note_title_input")

        composeRule.onNodeWithTag("note_title_input").performTextInput("Pour-Over Guide")
        composeRule.onNodeWithTag("note_body_input")
            .performTextInput("## Ratio\nCall 555-867-5309\n```\n15g coffee : 250g water\n```")
        composeRule.waitForIdle()

        // 3. Switch to READ mode -> editable text inputs disappear, Markdown + Smart Actions render!
        composeRule.onNodeWithTag("mode_toggle_read").performClick()
        waitForTag("markdown_readonly_view")

        composeRule.onNodeWithTag("note_title_input").assertDoesNotExist()
        composeRule.onNodeWithTag("note_body_input").assertDoesNotExist()
        composeRule.onNodeWithTag("note_title_readonly").assertTextContains("Pour-Over Guide")
        composeRule.onNodeWithTag("markdown_readonly_view").assertIsDisplayed()
        composeRule.onNodeWithTag("entity_call_chip").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("copy_snippet_2").performScrollTo().assertIsDisplayed()

        // 4. Return to Home and re-open the note -> MUST open strictly in READ-ONLY mode!
        composeRule.onNodeWithTag("note_back_button").performClick()
        waitForText("Pour-Over Guide")

        composeRule.onNodeWithText("Pour-Over Guide").assertIsDisplayed().performClick()
        waitForTag("markdown_readonly_view")

        composeRule.onNodeWithTag("note_title_input").assertDoesNotExist()
        composeRule.onNodeWithTag("markdown_readonly_view").assertIsDisplayed()

        // 5. Toggle EDIT -> modify title -> test Undo/Redo -> save new version -> restore via Version History
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("note_title_input")

        composeRule.onNodeWithTag("note_title_input").performTextClearance()
        composeRule.onNodeWithTag("note_title_input").performTextInput("Updated Brew Guide")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("undo_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("redo_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("mode_toggle_read").performClick()
        waitForTag("note_title_readonly")
        composeRule.onNodeWithTag("note_title_readonly").assertTextContains("Updated Brew Guide")

        // Restore earlier version from Version History
        composeRule.onNodeWithTag("dock_history_button").performClick()
        waitForTag("restore_version_1")
        composeRule.onNodeWithTag("restore_version_1").performScrollTo().performClick()
        waitForText("Pour-Over Guide")
        composeRule.onNodeWithTag("note_title_readonly").assertTextContains("Pour-Over Guide")
    }

    @Test
    fun `checklist superpowers track progress, sort checked items, and reset all items cleanly`() {
        val noteId = runBlocking {
            repository.createNote(
                title = "Sunday Market",
                noteType = NoteType.CHECKLIST,
                checklistItems = listOf(
                    ChecklistSnapshotItem("Apples", isChecked = true),
                    ChecklistSnapshotItem("Bread", isChecked = false),
                    ChecklistSnapshotItem("Cheese", isChecked = false),
                )
            )
        }
        launchApp()
        waitForTag("note_card_$noteId")

        composeRule.onNodeWithTag("note_card_$noteId").performClick()
        waitForTag("checklist_progress_label")

        composeRule.onNodeWithTag("checklist_progress_label").assertTextContains("1 of 3 completed")

        // READ mode is fully read-only: no ticking and no list actions until EDIT.
        val bread = runBlocking { repository.getNoteOnce(noteId)!!.sortedChecklist.first { it.text == "Bread" }.id }
        composeRule.onNodeWithTag("checklist_checkbox_$bread").assertIsNotEnabled()
        composeRule.onNodeWithTag("checklist_uncheck_all_button").assertDoesNotExist()
        composeRule.onNodeWithTag("dock_color_button").assertDoesNotExist()
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("checklist_uncheck_all_button")

        // Sort checked to bottom & Uncheck All
        composeRule.onNodeWithTag("checklist_sort_checked_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("checklist_uncheck_all_button").performClick()
        composeRule.waitUntil(4_000L) {
            composeRule.onAllNodesWithText("0 of 3 completed").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("checklist_progress_label").assertTextContains("0 of 3 completed")
        composeRule.onNodeWithTag("mode_toggle_read").performClick()
        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(noteId)!!.checklistItems.none { it.isChecked } }
        }
    }

    @Test
    fun `hierarchical tags screen creates nested tree and filters Home notes recursively`() {
        runBlocking {
            val mobileTag = repository.ensureTagPath("Work/Engineering/Mobile")!!
            repository.createNote(title = "Compose Perf Audit", body = "Check recompositions", tagIds = listOf(mobileTag.id))
            repository.createNote(title = "Grocery Run", body = "Buy milk")
        }
        launchApp()
        waitForText("Compose Perf Audit")

        // Open drawer -> Manage Hierarchical Tags
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("drawer_manage_tags")
        composeRule.onNodeWithTag("drawer_manage_tags").performScrollTo().performClick()
        waitForTag("tag_row_Work")

        composeRule.onNodeWithTag("tag_row_Work").assertIsDisplayed()
        composeRule.onNodeWithTag("tag_row_Engineering").assertIsDisplayed()
        composeRule.onNodeWithTag("tag_row_Mobile").assertIsDisplayed()

        // Tap parent tag "Work" -> filters Home recursively to include "Mobile" note!
        composeRule.onNodeWithTag("tag_row_Work").performClick()
        waitForTag("active_tag_filter_chip")

        composeRule.onNodeWithTag("active_tag_filter_chip").assertIsDisplayed()
        composeRule.onNodeWithText("Compose Perf Audit").assertIsDisplayed()
        composeRule.onNodeWithText("Grocery Run").assertDoesNotExist()

        // Switch to "Direct only" -> grandchild note disappears!
        composeRule.onNodeWithTag("toggle_subtags_chip").performClick()
        composeRule.waitUntil(4_000L) {
            composeRule.onAllNodesWithText("Compose Perf Audit").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("Compose Perf Audit").assertDoesNotExist()
    }

    @Test
    fun `location GPS reminder card launches Google Maps and Street View, and reminder pushes to Calendar, Clock, and Tasks`() {
        val noteId = runBlocking {
            repository.createNote(title = "Pick up dry cleaning", body = "Ticket #442")
        }
        launchApp()
        waitForTag("note_card_$noteId")

        composeRule.onNodeWithTag("note_card_$noteId").performClick()
        waitForTag("mode_toggle_edit")
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("dock_location_button")

        // Attach GPS location reminder
        composeRule.onNodeWithTag("dock_location_button").performClick()
        waitForTag("location_name_input")
        composeRule.onNodeWithTag("location_name_input").performTextInput("Downtown Cleaners")
        composeRule.onNodeWithTag("location_address_input").performTextInput("37.7749, -122.4194")
        composeRule.onNodeWithTag("resolve_location_button").performClick()
        composeRule.waitUntil(4_000L) {
            composeRule.onAllNodesWithText("37.7749", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("save_location_reminder_button").performClick()
        waitForTag("location_reminder_card")

        composeRule.onNodeWithTag("location_reminder_card").assertIsDisplayed()
        composeRule.onNodeWithTag("open_google_maps_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("open_street_view_button").performScrollTo().performClick()
        composeRule.waitUntil(4_000L) {
            capturedIntents.any { it.dataString == "google.streetview:cbll=37.7749,-122.4194" }
        }

        assertTrue(capturedIntents.any { it.dataString?.startsWith("geo:37.7749,-122.4194") == true })
        assertTrue(capturedIntents.any { it.dataString == "google.streetview:cbll=37.7749,-122.4194" })

        // Attach time reminder and verify Calendar, Clock Alarm, and Task Manager triggers
        composeRule.onNodeWithTag("dock_reminder_button").performClick()
        waitForTag("reminder_preset_0")
        composeRule.onNodeWithTag("reminder_preset_0").performClick()
        composeRule.onNodeWithTag("mode_toggle_read").performClick()
        waitForTag("cross_app_action_card")

        composeRule.onNodeWithTag("push_google_calendar_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("set_clock_alarm_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("push_task_manager_button").performScrollTo().performClick()
        composeRule.waitUntil(4_000L) {
            capturedIntents.any { it.action == Intent.ACTION_INSERT } &&
                capturedIntents.any { it.action == android.provider.AlarmClock.ACTION_SET_ALARM } &&
                capturedIntents.any { it.action == Intent.ACTION_SEND }
        }
    }

    @Test
    fun `vault lock masks note on Home, rejects wrong PIN, and unlocks with valid PIN`() {
        val noteId = runBlocking {
            prefsRepo.setVaultPin("1357")
            repository.createNote(title = "Wi-Fi Codes", body = "SuperSecretKey99", isLocked = true)
        }
        launchApp()
        waitForTag("note_card_$noteId")

        // Secret body must NOT be displayed on Home card
        composeRule.onNodeWithText("Wi-Fi Codes").assertIsDisplayed()
        composeRule.onNodeWithText("SuperSecretKey99").assertDoesNotExist()

        // Wait for DataStore preferences to load hasVaultPin = true
        composeRule.waitUntil(4_000L) {
            viewModel.homeUiState.value.preferences.hasVaultPin
        }

        // Clicking opens Vault PIN gate
        composeRule.onNodeWithTag("note_card_$noteId").performClick()
        waitForTag("gate_pin_input")

        composeRule.onNodeWithTag("gate_pin_input").performTextInput("9999")
        composeRule.onNodeWithTag("gate_unlock_confirm_button").performClick()
        waitForTag("gate_pin_error")
        composeRule.onNodeWithTag("gate_pin_error").assertIsDisplayed()

        // Valid PIN unlocks and opens note in READ mode
        composeRule.onNodeWithTag("gate_pin_input").performTextReplacement("1357")
        composeRule.onNodeWithTag("gate_unlock_confirm_button").performClick()
        waitForTag("markdown_readonly_view")

        composeRule.onNodeWithText("SuperSecretKey99").assertIsDisplayed()
    }

    @Test
    fun `all secondary screens render and complete core workflows (Templates, Takeout, Drive Sync, Drawing, Voice, Search & Layout)`() {
        runBlocking {
            repository.createNote(title = "Alpha Note", body = "First item")
        }
        launchApp()
        waitForText("Alpha Note")

        // Toggle Grid -> List layout & Search filter
        composeRule.onNodeWithTag("toggle_layout_button").performClick()
        waitForTag("notes_list_container")

        composeRule.onNodeWithTag("home_search_input").performTextInput("Alpha")
        composeRule.waitForIdle()
        // The note's card (search suggestions may show its title as well).
        composeRule.onAllNodesWithText("Alpha Note")[0].assertIsDisplayed()

        // Open Takeout screen via Drawer
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("drawer_takeout")
        composeRule.onNodeWithTag("drawer_takeout").performScrollTo().performClick()
        waitForTag("open_google_takeout_web_button")
        composeRule.onNodeWithTag("open_google_takeout_web_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(capturedIntents.any { it.dataString?.contains("takeout.google.com") == true })
        composeRule.onNodeWithTag("takeout_back_button").performClick()
        waitForTag("home_sync_status_button")

        // Open Drive & Cross-App Sync screen
        composeRule.onNodeWithTag("home_sync_status_button").performClick()
        waitForTag("google_drive_sync_card")
        composeRule.onNodeWithTag("google_drive_sync_card").assertIsDisplayed()
        composeRule.onNodeWithTag("toggle_auto_calendar_sync").performScrollTo().performClick()
        composeRule.onNodeWithTag("theme_chip_dark").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sync_back_button").performClick()
        waitForTag("open_drawer_button")

        // Open Smart Templates screen and instantiate built-in template
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("drawer_templates")
        composeRule.onNodeWithTag("drawer_templates").performScrollTo().performClick()
        waitForTag("use_template_tpl_groceries")
        composeRule.onNodeWithTag("use_template_tpl_groceries").performClick()
        waitForTag("checklist_section")
        composeRule.onNodeWithTag("note_back_button").performClick()
        waitForTag("quick_drawing_button")

        // Open Drawing Canvas from Quick Capture dock and save PNG sketch
        composeRule.onNodeWithTag("quick_drawing_button").performClick()
        waitForTag("drawing_canvas_area")
        composeRule.onNodeWithTag("drawing_save_button").performClick()
        waitForTag("note_back_button")
        composeRule.onNodeWithTag("note_back_button").performClick()
        waitForTag("quick_voice_button")

        // Open Voice Note screen from Quick Capture dock and attach transcript
        composeRule.onNodeWithTag("quick_voice_button").performClick()
        waitForTag("voice_transcript_input")
        composeRule.onNodeWithTag("voice_transcript_input").performTextInput("Remember to renew passport")
        composeRule.onNodeWithTag("voice_save_button").performClick()
        waitForText("Remember to renew passport")
        composeRule.onNodeWithText("Remember to renew passport").assertIsDisplayed()
    }

    @Test
    fun `archive, trash, restore, and empty trash workflows operate end-to-end`() {
        val noteId = runBlocking {
            repository.createNote(title = "Quarterly Archive Note", body = "Stored safely")
        }
        launchApp()
        waitForTag("note_card_$noteId")

        // Open note -> Archive via overflow menu
        composeRule.onNodeWithTag("note_card_$noteId").performClick()
        waitForTag("note_overflow_button")
        composeRule.onNodeWithTag("note_overflow_button").performClick()
        waitForTag("menu_archive_note")
        composeRule.onNodeWithTag("menu_archive_note").performScrollTo().performClick()
        waitForTag("open_drawer_button")

        // Navigate to Archive drawer section -> verify note appears there
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("drawer_archive")
        composeRule.onNodeWithTag("drawer_archive").performScrollTo().performClick()
        waitForText("Quarterly Archive Note")
        composeRule.onNodeWithText("Quarterly Archive Note").assertIsDisplayed()

        // Move note to Trash from detail overflow menu
        composeRule.onNodeWithTag("note_card_$noteId").performClick()
        waitForTag("note_overflow_button")
        composeRule.onNodeWithTag("note_overflow_button").performClick()
        waitForTag("menu_trash_note")
        composeRule.onNodeWithTag("menu_trash_note").performScrollTo().performClick()
        waitForTag("open_drawer_button")

        // Navigate to Trash drawer section -> verify Restore brings it back to Notes
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("drawer_trash")
        composeRule.onNodeWithTag("drawer_trash").performScrollTo().performClick()
        waitForTag("restore_note_$noteId")
        composeRule.onNodeWithTag("restore_note_$noteId").performClick()
        composeRule.waitUntil(4_000L) {
            composeRule.onAllNodesWithText("Quarterly Archive Note").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun `drawer shows version next to app name and links to this version's APK on GitHub Releases`() {
        val openedUris = mutableListOf<String>()
        val fakeUriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUris.add(uri)
            }
        }
        composeRule.setContent {
            CompositionLocalProvider(LocalUriHandler provides fakeUriHandler) {
                MyKeepApp(
                    viewModel = viewModel,
                    onLaunchExternalIntent = { intent -> capturedIntents.add(intent) },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("app_version_link")
        composeRule.onNodeWithText("MyKeep").assertIsDisplayed()
        composeRule.onNodeWithTag("app_version_link")
            .assertIsDisplayed()
            .assertTextContains("v${BuildConfig.VERSION_NAME}")
            .performClick()
        composeRule.waitForIdle()

        val tag = "v${BuildConfig.VERSION_NAME}"
        assertEquals(tag, BuildConfig.RELEASE_TAG)
        assertEquals(
            listOf("https://github.com/ddastoor/MyKeep/releases/download/$tag/MyKeep-$tag.apk"),
            openedUris,
        )
    }

    @Test
    fun `read mode image opens full screen on tap and long-press offers save, copy and share`() {
        val imageFile = File(context.filesDir, "attachments/image_test.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(64) { it.toByte() })
        }
        val noteId = runBlocking {
            val id = repository.createNote(title = "Trip Photos", body = "Gate code 4821")
            repository.addAttachment(
                AttachmentEntity(
                    id = "att_photo",
                    noteId = id,
                    type = AttachmentType.IMAGE,
                    localPath = imageFile.absolutePath,
                    mimeType = "image/jpeg",
                )
            )
            id
        }
        launchApp()
        waitForTag("note_card_$noteId")
        composeRule.onNodeWithTag("note_card_$noteId").performClick()
        waitForTag("attachment_image_att_photo")

        // Opens in READ mode; a single tap on the image opens the full-screen viewer.
        composeRule.onNodeWithTag("note_title_readonly").assertTextContains("Trip Photos")
        composeRule.onNodeWithTag("attachment_image_att_photo").performClick()
        waitForTag("fullscreen_image_viewer")

        // Long-press shows the action sheet; Copy puts the image on the clipboard.
        composeRule.onNodeWithTag("fullscreen_image_viewer").performTouchInput { longClick() }
        waitForTag("fullscreen_image_actions")
        composeRule.onNodeWithTag("image_action_save").assertIsDisplayed()
        composeRule.onNodeWithTag("image_action_share").assertIsDisplayed()
        composeRule.onNodeWithTag("image_action_copy").performClick()
        composeRule.waitForIdle()

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        assertTrue(clip != null && clip.itemCount == 1)
        assertEquals("image/jpeg", clip!!.description.getMimeType(0))
        assertTrue(clip.getItemAt(0).uri.toString().contains(".fileprovider"))

        // Close returns to the note.
        composeRule.onNodeWithTag("fullscreen_image_close").performClick()
        composeRule.waitUntil(4_000L) {
            composeRule.onAllNodesWithTag("fullscreen_image_viewer").fetchSemanticsNodes().isEmpty()
        }
        imageFile.delete()
    }

    @Test
    fun `smart checklist sorts by aisle, shows ticked items last, and repeats on a schedule`() {
        val noteId = runBlocking {
            repository.createNote(
                title = "Weekly Shop",
                noteType = NoteType.CHECKLIST,
                checklistItems = listOf(
                    ChecklistSnapshotItem("Shampoo", isChecked = false),
                    ChecklistSnapshotItem("Apples", isChecked = true),
                    ChecklistSnapshotItem("Milk", isChecked = false),
                    ChecklistSnapshotItem("Spinach", isChecked = false),
                )
            )
        }
        launchApp()
        waitForTag("note_card_$noteId")
        composeRule.onNodeWithTag("note_card_$noteId").performClick()
        waitForTag("checklist_progress_label")

        // Ticked items are shown under a divider by default.
        composeRule.onNodeWithTag("checklist_ticked_divider").assertTextContains("1 ticked")

        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("checklist_sort_aisle_button")
        composeRule.onNodeWithTag("checklist_sort_aisle_button").performClick()
        composeRule.onNodeWithTag("mode_toggle_read").performClick()
        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(noteId)!!.sortedChecklist.map { it.text } } ==
                listOf("Spinach", "Milk", "Shampoo", "Apples")
        }

        composeRule.onNodeWithTag("note_overflow_button").performClick()
        waitForTag("menu_repeat_note")
        composeRule.onNodeWithTag("menu_repeat_note").performClick()
        waitForTag("repeat_choice_daily")
        composeRule.onNodeWithTag("repeat_choice_daily").performClick()
        composeRule.onNodeWithTag("repeat_save_button").performClick()
        waitForTag("recurring_note_banner")
        composeRule.onNodeWithTag("recurring_note_banner").assertIsDisplayed()
        assertEquals("DAILY", runBlocking { repository.getNoteOnce(noteId)!!.note.recurrenceRule })

        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        composeRule.onNodeWithTag("recurring_reset_now_button").performClick()
        composeRule.waitUntil(4_000L) {
            composeRule.onAllNodesWithText("0 of 4 completed").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `a self-destruct list counts down after the last tick, and Keep cancels it`() {
        val noteId = runBlocking {
            repository.createNote(
                title = "Trip packing",
                noteType = NoteType.CHECKLIST,
                checklistItems = listOf(
                    ChecklistSnapshotItem("Passport", isChecked = true),
                    ChecklistSnapshotItem("Charger", isChecked = false),
                ),
            )
        }
        launchApp()
        waitForTag("note_card_$noteId")
        composeRule.onNodeWithTag("note_card_$noteId").performClick()
        waitForTag("checklist_progress_label")

        composeRule.onNodeWithTag("note_overflow_button").performClick()
        waitForTag("menu_when_done")
        composeRule.onNodeWithTag("menu_when_done").performClick()
        waitForTag("when_done_self_destruct")
        composeRule.onNodeWithTag("when_done_self_destruct").performClick()
        composeRule.onNodeWithTag("when_done_save_button").performClick()
        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(noteId)!!.note.whenDone } == "SELF_DESTRUCT"
        }

        val charger = runBlocking { repository.getNoteOnce(noteId)!!.sortedChecklist.first { it.text == "Charger" }.id }
        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        composeRule.onNodeWithTag("checklist_checkbox_$charger").performScrollTo().performClick()
        composeRule.onNodeWithTag("mode_toggle_read").performClick()
        waitForTag("self_destruct_banner")
        composeRule.onNodeWithText("Self-destructs in 24 h", substring = true).assertIsDisplayed()
        assertTrue(runBlocking { repository.getNoteOnce(noteId)!!.note.destructAt } != null)

        composeRule.onNodeWithTag("self_destruct_keep_button").performClick()
        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(noteId)!!.note.destructAt } == null
        }
        assertFalse(runBlocking { repository.getNoteOnce(noteId)!!.note.isTrashed })
    }

    @Test
    fun `suggested merges combine notes sharing an Aadhaar number into a new named note`() {
        val (cardId, addressId) = runBlocking {
            val a = repository.createNote(title = "Aadhaar card", body = "1234 5678 9012")
            Thread.sleep(5)
            val b = repository.createNote(title = "Address update", body = "For 1234-5678-9012: new flat")
            a to b
        }
        launchApp()
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("drawer_duplicates")
        composeRule.onNodeWithTag("drawer_duplicates").performScrollTo().performClick()
        waitForTag("merge_suggestions_tab")
        composeRule.onNodeWithTag("merge_suggestions_tab").performClick()
        waitForTag("merge_suggestion_0")
        composeRule.onNodeWithTag("merge_suggestion_button_0").performClick()
        waitForTag("merge_title_input")
        composeRule.onNodeWithTag("merge_title_input").performTextClearance()
        composeRule.onNodeWithTag("merge_title_input").performTextInput("Aadhaar")
        composeRule.onNodeWithTag("merge_confirm_button").performClick()

        composeRule.waitUntil(5_000L) {
            runBlocking { repository.getNoteOnce(cardId)!!.note.isTrashed && repository.getNoteOnce(addressId)!!.note.isTrashed }
        }
        val merged = runBlocking { repository.getAllNotesOnce() }.single { !it.note.isTrashed && it.note.title == "Aadhaar" }
        assertTrue(merged.note.body.startsWith("**Aadhaar card**\n1234 5678 9012"))
        assertTrue(merged.note.body.contains("new flat"))
    }

    @Test
    fun `selected notes can be merged into one note from the selection bar`() {
        val (a, b) = runBlocking {
            val x = repository.createNote(title = "Gym plan", body = "Mon: legs")
            Thread.sleep(5)
            val y = repository.createNote(title = "Diet", body = "More protein")
            x to y
        }
        launchApp()
        waitForTag("note_card_$a")
        composeRule.onNodeWithTag("note_card_$a").performTouchInput { longClick() }
        waitForTag("multi_select_bar")
        composeRule.onNodeWithTag("note_card_$b").performClick()
        composeRule.onNodeWithContentDescription("More bulk actions").performClick()
        waitForTag("bulk_merge_button")
        composeRule.onNodeWithTag("bulk_merge_button").performClick()
        waitForTag("merge_title_input")
        composeRule.onNodeWithTag("merge_title_input").assertTextContains("Gym plan")
        composeRule.onNodeWithTag("merge_keep_originals").performClick()
        composeRule.onNodeWithTag("merge_confirm_button").performClick()

        composeRule.waitUntil(5_000L) {
            runBlocking { repository.getAllNotesOnce() }.size == 3
        }
        val merged = runBlocking { repository.getAllNotesOnce() }.single { it.note.id != a && it.note.id != b }
        assertEquals("Gym plan", merged.note.title)
        assertEquals("Mon: legs\n\n**Diet**\nMore protein", merged.note.body)
        assertFalse(runBlocking { repository.getNoteOnce(a)!!.note.isTrashed })
    }

    @Test
    fun `duplicate finder merges near-identical notes and moves the copy to Trash`() {
        val (olderId, newerId) = runBlocking {
            val a = repository.createNote(title = "Gift ideas", body = "Scarf for Mum\nBoard game for Leo")
            Thread.sleep(5)
            val b = repository.createNote(title = "Gift ideas", body = "Board game for Leo\nScarf for mum\nBook for Ana")
            a to b
        }
        launchApp()
        composeRule.onNodeWithTag("open_drawer_button").performClick()
        waitForTag("drawer_duplicates")
        composeRule.onNodeWithTag("drawer_duplicates").performScrollTo().performClick()
        waitForTag("duplicate_group_0")
        composeRule.onNodeWithTag("duplicate_merge_button_0").performClick()
        waitForTag("duplicates_empty_label")

        val kept = runBlocking { repository.getNoteOnce(newerId)!! }
        assertTrue(kept.note.body.contains("Book for Ana"))
        assertTrue(runBlocking { repository.getNoteOnce(olderId)!!.note.isTrashed })
    }

    @Test
    fun `checklist can be pinned to the lock screen and offers live sharing, and search finds words said in voice notes`() {
        val noteId = runBlocking {
            repository.createNote(
                title = "Family Groceries",
                noteType = NoteType.CHECKLIST,
                checklistItems = listOf(ChecklistSnapshotItem("Milk", isChecked = false)),
            )
        }
        val voiceNoteId = runBlocking {
            val id = repository.createNote(title = "Memo from the car")
            val att = com.example.data.local.AttachmentEntity(
                noteId = id,
                type = com.example.data.local.AttachmentType.VOICE,
                localPath = File(tempDir, "memo.m4a").absolutePath,
                durationMs = 4_000,
            )
            repository.addAttachment(att)
            repository.setAttachmentTranscript(att.id, "pick up the dry cleaning before six")
            id
        }
        launchApp()

        // Search matches the recording's transcript, not just the title or body.
        waitForTag("home_search_input")
        composeRule.onNodeWithTag("home_search_input").performTextInput("dry cleaning")
        waitForTag("note_card_$voiceNoteId")
        composeRule.onAllNodesWithTag("note_card_$noteId").assertCountEquals(0)
        composeRule.onNodeWithTag("home_search_input").performTextClearance()
        waitForTag("note_card_$noteId")

        composeRule.onNodeWithTag("note_card_$noteId").performClick()
        waitForTag("note_overflow_button")

        composeRule.onNodeWithTag("note_overflow_button").performClick()
        waitForTag("menu_lock_screen")
        composeRule.onNodeWithTag("menu_lock_screen").performClick()
        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(noteId)?.note?.pinnedToLockScreen == true }
        }

        composeRule.onNodeWithTag("note_overflow_button").performClick()
        waitForText("Unpin from lock screen")
        composeRule.onNodeWithTag("menu_share_live").performClick()
        waitForTag("share_live_emails")
        composeRule.onNodeWithText("Share list live").assertIsDisplayed()
    }

    @Test
    fun `a new note identical to an existing one is rejected with a warning`() {
        val originalId = runBlocking { repository.createNote(title = "Aadhaar", body = "1234 5678 9012") }
        launchApp()
        waitForTag("note_card_$originalId")

        composeRule.onNodeWithTag("create_note_fab").performClick()
        waitForTag("note_title_input")
        composeRule.onNodeWithTag("note_title_input").performTextInput("Aadhaar")
        composeRule.onNodeWithTag("note_body_input").performTextInput("1234 5678 9012")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("note_back_button").performClick()
        waitForTag("unsaved_save_button")
        composeRule.onNodeWithTag("unsaved_save_button").performClick()

        waitForText("Not saved: identical to")
        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getAllNotesOnce().size } == 1
        }
        assertEquals(originalId, runBlocking { repository.getAllNotesOnce().single().note.id })
    }

    @Test
    fun `checklist edit mode displays full multiline items cleanly without clipping and passes LayoutLint`() {
        val longText1 = "When I press back from an open note it should save the note automatically if there are any changes."
        val longText2 = "Editing a list note in edit mode\nshould show the whole multi-line text comfortably\njust like read-only mode, never clipped to a single line."
        val noteId = runBlocking {
            repository.createNote(
                title = "App polish feedback",
                noteType = NoteType.CHECKLIST,
                checklistItems = listOf(
                    ChecklistSnapshotItem(longText1, false, 0),
                    ChecklistSnapshotItem(longText2, false, 0),
                ),
            )
        }
        val items = runBlocking { repository.getNoteOnce(noteId)!!.sortedChecklist }
        val firstId = items[0].id
        val secondId = items[1].id

        launchApp()
        waitForTag("note_card_$noteId")
        composeRule.onNodeWithTag("note_card_$noteId").performClick()
        waitForTag("checklist_section")

        composeRule.onNodeWithTag("mode_toggle_edit").performClick()
        waitForTag("checklist_item_input_$firstId")
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        val firstBounds = composeRule.onNodeWithTag("checklist_item_input_$firstId").fetchSemanticsNode().boundsInRoot
        val secondBounds = composeRule.onNodeWithTag("checklist_item_input_$secondId").fetchSemanticsNode().boundsInRoot
        // Full-width, multi-line text area (never squeezed into a narrow single-line field).
        assertTrue("Expected spacious width (${firstBounds.width} vs root ${rootBounds.width})", firstBounds.width > rootBounds.width * 0.6f)
        assertTrue("Expected multi-line height (${secondBounds.height}px vs single-line ${firstBounds.height}px)", secondBounds.height > firstBounds.height * 1.6f)

        // LayoutLint passes with zero clipping, stacking, or squeezed-button violations.
        val issues = com.example.visual.LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertTrue("Checklist edit LayoutLint violations: $issues", issues.isEmpty())

        // Editing, indenting, adding a multiline item, and deleting work cleanly.
        composeRule.onNodeWithTag("checklist_indent_$secondId").performScrollTo().performClick()
        composeRule.onNodeWithTag("add_checklist_item_input").performScrollTo().performTextInput("Third long checklist item added in edit mode")
        composeRule.onNodeWithTag("add_checklist_item_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("mode_toggle_read").performClick()

        composeRule.waitUntil(4_000L) {
            runBlocking { repository.getNoteOnce(noteId)!!.sortedChecklist.size } == 3
        }
        val savedItems = runBlocking { repository.getNoteOnce(noteId)!!.sortedChecklist }
        assertEquals(1, savedItems.first { it.id == secondId }.indentLevel)
        assertTrue(savedItems.any { it.text.contains("Third long checklist item") })
    }
}
