package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertEquals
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
class CaptureAndDeepLinkTest {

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

    private fun launchApp(initialNote: String? = null) {
        composeRule.setContent {
            MyKeepApp(
                viewModel = viewModel,
                initialOpenNoteId = initialNote,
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
    fun `opening a note from a reminder notification on cold start does not crash`() {
        val id = runBlocking { repository.createNote(title = "Dentist", body = "Bring insurance card") }
        launchApp(initialNote = id)
        waitForTag("note_back_button")
        waitForText("Bring insurance card")
    }

    @Test
    fun `backing out of an untouched sketch from Home leaves no empty note behind`() {
        launchApp()
        waitForTag("quick_drawing_button")
        composeRule.onNodeWithTag("quick_drawing_button").performClick()
        waitForTag("drawing_canvas_area")
        composeRule.onNodeWithTag("drawing_back_button").performClick()
        waitForTag("quick_take_note_bar")
        composeRule.waitUntil(4_000) { runBlocking { repository.getAllNotesOnce() }.isEmpty() }
        assertTrue(runBlocking { repository.getAllNotesOnce() }.isEmpty())
    }

    @Test
    fun `backing out of an untouched voice note from Home leaves no empty note behind`() {
        launchApp()
        waitForTag("quick_voice_button")
        composeRule.onNodeWithTag("quick_voice_button").performClick()
        waitForTag("voice_back_button")
        composeRule.onNodeWithTag("voice_back_button").performClick()
        waitForTag("quick_take_note_bar")
        composeRule.waitUntil(4_000) { runBlocking { repository.getAllNotesOnce() }.isEmpty() }
        assertTrue(runBlocking { repository.getAllNotesOnce() }.isEmpty())
    }

    @Test
    fun `saving a sketch keeps the note`() {
        launchApp()
        waitForTag("quick_drawing_button")
        composeRule.onNodeWithTag("quick_drawing_button").performClick()
        waitForTag("drawing_save_button")
        composeRule.onNodeWithTag("drawing_save_button").performClick()
        waitForTag("note_back_button")
        assertEquals(1, runBlocking { repository.getAllNotesOnce() }.size)
    }
}
