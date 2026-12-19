package com.example

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.capture.CaptureShortVideo
import com.example.data.local.AttachmentType
import com.example.data.local.MyKeepDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.NotesRepository
import com.example.domain.TakeoutImportEngine
import com.example.domain.VideoLimits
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/** "New note with camera": photo, short video and image picks from the Home capture bar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class CameraNoteTest {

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

    @Before
    fun setup() {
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

    @Test
    fun `the camera button offers a photo, a short video and images`() {
        launchApp()
        waitForTag("quick_camera_button")
        composeRule.onNodeWithTag("quick_camera_button").performClick()
        waitForTag("quick_camera_photo")
        composeRule.onNodeWithTag("quick_camera_photo").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_camera_video").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_image_pick").assertIsDisplayed()
    }

    @Test
    fun `the video camera is asked to stop after a minute`() {
        val intent = CaptureShortVideo().createIntent(context, Uri.parse("content://com.example.fileprovider/v.mp4"))
        assertEquals(MediaStore.ACTION_VIDEO_CAPTURE, intent.action)
        assertEquals(60, intent.getIntExtra(MediaStore.EXTRA_DURATION_LIMIT, 0))
        assertEquals(VideoLimits.CAMERA_SIZE_LIMIT_BYTES, intent.getLongExtra(MediaStore.EXTRA_SIZE_LIMIT, 0))
    }

    @Test
    fun `videos are compressed when sharper, bigger or longer than the caps`() {
        assertTrue(VideoLimits.needsCompression(1920, 1080, 3_000_000, 10_000))
        assertTrue(VideoLimits.needsCompression(1080, 1920, 3_000_000, 10_000))
        assertTrue(VideoLimits.needsCompression(1280, 720, 12_000_000, 10_000))
        assertTrue(VideoLimits.needsCompression(1280, 720, 2_000_000, 90_000))
        assertFalse(VideoLimits.needsCompression(1280, 720, 2_000_000, 59_000))
        assertFalse(VideoLimits.needsCompression(640, 480, 1_000_000, 5_000))
        assertFalse(VideoLimits.needsCompression(0, 0, 0, 0))
        assertEquals("0:42", VideoLimits.formatDuration(42_400))
        assertEquals("1:00", VideoLimits.formatDuration(60_000))
    }

    @Test
    fun `a recorded video becomes a new note with a video attachment`() {
        val file = viewModel.newCameraVideoFile()
        file.writeBytes(ByteArray(2048) { it.toByte() })
        val id = runBlocking(Dispatchers.Default) { viewModel.attachCameraVideo(null, file) }
        val note = runBlocking { repository.getNoteOnce(id!!) }!!
        assertEquals(1, note.attachments.size)
        val att = note.attachments.single()
        assertEquals(AttachmentType.VIDEO, att.type)
        assertEquals("video/mp4", att.mimeType)
        assertTrue(File(att.localPath).isFile)
        File(att.localPath).delete()
    }

    @Test
    fun `cancelling the camera leaves no note and no file behind`() {
        val video = viewModel.newCameraVideoFile()
        video.writeBytes(ByteArray(0))
        assertNull(runBlocking(Dispatchers.Default) { viewModel.attachCameraVideo(null, video) })
        assertFalse(video.exists())
        val photo = viewModel.newCameraPhotoFile()
        photo.writeBytes(ByteArray(10))
        assertNull(runBlocking { viewModel.newNoteFromCameraPhoto(photo, saved = false) })
        assertFalse(photo.exists())
        assertTrue(runBlocking { repository.getAllNotesOnce() }.isEmpty())
    }

    @Test
    fun `a photo from the camera becomes a new note`() {
        val photo = viewModel.newCameraPhotoFile()
        photo.writeBytes(ByteArray(64))
        val id = runBlocking { viewModel.newNoteFromCameraPhoto(photo, saved = true) }
        val note = runBlocking { repository.getNoteOnce(id!!) }!!
        assertEquals(AttachmentType.IMAGE, note.attachments.single().type)
        photo.delete()
    }
}
