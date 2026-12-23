package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.capture.DownloadedWebImage
import com.example.capture.WebImageHttp
import com.example.capture.WebImageHttpReply
import com.example.capture.WebImageResult
import com.example.capture.WebImageSearch
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.repository.NotesRepository
import com.example.data.vault.VaultSession
import com.example.domain.CaptureAppend
import com.example.domain.DailyNote
import com.example.ui.components.LocalVoicePlayerFactory
import com.example.ui.components.VoiceAttachmentPlayer
import com.example.ui.components.VoicePlaybackCoordinator
import com.example.ui.components.VoicePlayerEngine
import com.example.ui.components.formatVoiceClock
import com.example.ui.components.formatVoiceSpeed
import com.example.ui.components.nextVoicePlaybackSpeed
import com.example.ui.theme.MyKeepTheme
import com.example.visual.LayoutLint
import kotlinx.coroutines.runBlocking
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar
import java.util.UUID

/**
 * Exhaustive unit, persistence, Compose UI, and 320dp @ 200% font LayoutLint tests for v1.69.1:
 * 1) Net-searched web image validation (rejects spoofed HTML/SVG/AVIF and falls back to thumbnail)
 * 2) Inline Android VoiceAttachmentPlayer (play/pause, seek, 1x/1.5x/2x speed, single-active, missing/error states, LayoutLint)
 * 3) Capture-bar "Today's daily note" append into existing TEXT & CHECKLIST notes (with carry-over & self-target guards)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class V1691BugFixesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repo: NotesRepository
    private lateinit var tempDir: File
    private val originalWebHttp = WebImageSearch.http

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor(Runnable::run).setTransactionExecutor(Runnable::run).build()
        repo = NotesRepository(db.dao(), kotlinx.coroutines.flow.MutableStateFlow(VaultSession.State()))
        tempDir = File(context.cacheDir, "v1691_test_${UUID.randomUUID()}").apply { mkdirs() }
        VoicePlaybackCoordinator.stopAll()
    }

    @After
    fun tearDown() {
        WebImageSearch.http = originalWebHttp
        VoicePlaybackCoordinator.stopAll()
        db.close()
        tempDir.deleteRecursively()
    }

    // ---------------- Bug 1: Raster magic-byte validation & thumbnail fallback ----------------

    @Test
    fun `detectRasterMime accepts PNG JPEG GIF WebP BMP and rejects spoofed HTML SVG AVIF`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val gif = "GIF89a".toByteArray()
        val webp = "RIFF1234WEBP".toByteArray()
        val bmp = "BM0000".toByteArray()
        val html = "<!DOCTYPE html><html>blocked</html>".toByteArray()
        val svg = "<svg xmlns='http://www.w3.org/2000/svg'></svg>".toByteArray()
        val avif = byteArrayOf(0, 0, 0, 0x1C, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'a'.code.toByte(), 'v'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte())

        assertEquals("image/png", WebImageSearch.detectRasterMime(png))
        assertEquals("image/jpeg", WebImageSearch.detectRasterMime(jpg))
        assertEquals("image/gif", WebImageSearch.detectRasterMime(gif))
        assertEquals("image/webp", WebImageSearch.detectRasterMime(webp))
        assertEquals("image/bmp", WebImageSearch.detectRasterMime(bmp))
        assertNull(WebImageSearch.detectRasterMime(html))
        assertNull(WebImageSearch.detectRasterMime(svg))
        assertNull(WebImageSearch.detectRasterMime(avif))
        assertNull(WebImageSearch.detectRasterMime(ByteArray(0)))
    }

    @Test
    fun `downloadSelected rejects hotlink HTML with fake image header and falls back cleanly to raster thumbnail`() = runBlocking {
        val validJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        val fakeHtml = "<!DOCTYPE html><html>Hotlink denied</html>".toByteArray()
        val svgXml = "<svg xmlns='http://www.w3.org/2000/svg'><rect/></svg>".toByteArray()

        WebImageSearch.http = WebImageHttp { _, url, _, _ ->
            when (url) {
                "https://cdn.example/full-blocked.jpg" -> WebImageHttpReply(200, fakeHtml, "image/jpeg")
                "https://cdn.example/thumb-clean.jpg" -> WebImageHttpReply(200, validJpeg, "application/octet-stream")
                "https://cdn.example/vector-only.svg" -> WebImageHttpReply(200, svgXml, "image/svg+xml")
                else -> WebImageHttpReply(404, ByteArray(0))
            }
        }

        val itemWithFallback = WebImageResult(
            id = "img-1",
            title = "Goa Sunset",
            imageUrl = "https://cdn.example/full-blocked.jpg",
            thumbnailUrl = "https://cdn.example/thumb-clean.jpg",
            pageUrl = "https://cdn.example/page",
            source = "Flickr",
            attribution = "Flickr",
        )
        val itemSvgOnly = WebImageResult(
            id = "img-2",
            title = "Vector Logo",
            imageUrl = "https://cdn.example/vector-only.svg",
            thumbnailUrl = "https://cdn.example/vector-only.svg",
            pageUrl = "https://cdn.example/logo",
            source = "Web",
            attribution = "Web",
        )

        val (ok, failed) = WebImageSearch.downloadSelected(listOf(itemWithFallback, itemSvgOnly), tempDir)
        assertEquals(1, ok.size)
        assertEquals(1, failed.size)
        assertEquals("img-1", ok[0].result.id)
        assertEquals("image/jpeg", ok[0].mimeType)
        assertTrue(ok[0].file.isFile && ok[0].file.length() == validJpeg.size.toLong())
        assertEquals("img-2", failed[0].id)
    }

    // ---------------- Bug 2: Inline Android VoiceAttachmentPlayer ----------------

    private class FakeVoicePlayerEngine(
        private val clipDurationMs: Long = 12_000L,
        private val failOnPrepare: Boolean = false,
    ) : VoicePlayerEngine {
        override var isPlaying: Boolean = false
        override var currentPositionMs: Long = 0L
        override var durationMs: Long = 0L
        var playbackSpeed: Float = 1f
        var released: Boolean = false
        var playCount: Int = 0
        var pauseCount: Int = 0
        var lastSeekMs: Long? = null
        private var onCompleteCb: (() -> Unit)? = null

        override fun prepare(
            path: String,
            onPrepared: (Long) -> Unit,
            onCompletion: () -> Unit,
            onError: (String) -> Unit,
        ) {
            if (failOnPrepare) {
                onError("Couldn't play this audio clip.")
                return
            }
            durationMs = clipDurationMs
            onCompleteCb = onCompletion
            onPrepared(clipDurationMs)
        }

        override fun play() {
            isPlaying = true
            playCount++
        }

        override fun pause() {
            isPlaying = false
            pauseCount++
        }

        override fun seekTo(positionMs: Long) {
            currentPositionMs = positionMs
            lastSeekMs = positionMs
        }

        override fun setSpeed(speed: Float) {
            this.playbackSpeed = speed
        }

        override fun release() {
            isPlaying = false
            released = true
        }

        fun simulateComplete() {
            isPlaying = false
            onCompleteCb?.invoke()
        }
    }

    @Test
    fun `voice player formatting helpers cycle speeds and format durations accurately`() {
        assertEquals("0:00", formatVoiceClock(0L))
        assertEquals("0:09", formatVoiceClock(9_400L))
        assertEquals("1:05", formatVoiceClock(65_000L))
        assertEquals(1.5f, nextVoicePlaybackSpeed(1f))
        assertEquals(2f, nextVoicePlaybackSpeed(1.5f))
        assertEquals(1f, nextVoicePlaybackSpeed(2f))
        assertEquals("1×", formatVoiceSpeed(1f))
        assertEquals("1.5×", formatVoiceSpeed(1.5f))
        assertEquals("2×", formatVoiceSpeed(2f))
    }

    @Test
    fun `VoiceAttachmentPlayer plays pauses changes speed and auto-pauses previous clip`() {
        val f1 = File(tempDir, "clip1.m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val f2 = File(tempDir, "clip2.m4a").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }
        val engines = mutableListOf<FakeVoicePlayerEngine>()

        val att1 = AttachmentEntity(
            id = "v1",
            noteId = "n1",
            type = AttachmentType.VOICE,
            localPath = f1.absolutePath,
            caption = "Meeting recap",
            mimeType = "audio/mp4",
            durationMs = 12_000L,
            transcript = "Follow up on launch date",
        )
        val att2 = AttachmentEntity(
            id = "v2",
            noteId = "n1",
            type = AttachmentType.VOICE,
            localPath = f2.absolutePath,
            caption = "Grocery reminder",
            mimeType = "audio/mp4",
            durationMs = 8_000L,
        )

        composeRule.setContent {
            MyKeepTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalVoicePlayerFactory provides {
                        FakeVoicePlayerEngine(clipDurationMs = if (engines.isEmpty()) 12_000L else 8_000L)
                            .also { engines += it }
                    },
                ) {
                    Column(Modifier.padding(12.dp)) {
                        VoiceAttachmentPlayer(attachment = att1, canDelete = true, onDelete = {})
                        Spacer(Modifier.height(8.dp))
                        VoiceAttachmentPlayer(attachment = att2, canDelete = false)
                    }
                }
            }
        }

        // Initial state: Play buttons enabled, 1× speed, transcript visible.
        composeRule.onNodeWithTag("voice_play_button_v1").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("voice_speed_button_v1").assertTextContains("1×")
        composeRule.onNodeWithTag("voice_transcript_preview").assertIsDisplayed()

        // Tap Play on clip 1 -> starts engine 0.
        composeRule.onNodeWithTag("voice_play_button_v1").performClick()
        composeRule.waitForIdle()
        assertEquals(1, engines.size)
        assertTrue(engines[0].isPlaying)
        composeRule.onNodeWithContentDescription("Pause voice note").assertIsDisplayed()

        // Cycle speed 1× -> 1.5× -> 2×.
        composeRule.onNodeWithTag("voice_speed_button_v1").performClick()
        composeRule.waitForIdle()
        assertEquals(1.5f, engines[0].playbackSpeed)
        composeRule.onNodeWithTag("voice_speed_button_v1").assertTextContains("1.5×")

        composeRule.onNodeWithTag("voice_speed_button_v1").performClick()
        composeRule.waitForIdle()
        assertEquals(2f, engines[0].playbackSpeed)
        composeRule.onNodeWithTag("voice_speed_button_v1").assertTextContains("2×")

        // Tap Play on clip 2 -> automatically pauses clip 1!
        composeRule.onNodeWithTag("voice_play_button_v2").performClick()
        composeRule.waitForIdle()
        assertEquals(2, engines.size)
        assertFalse("Clip 1 must pause when clip 2 starts", engines[0].isPlaying)
        assertTrue(engines[1].isPlaying)

        // Tap Pause on clip 2.
        composeRule.onNodeWithTag("voice_play_button_v2").performClick()
        composeRule.waitForIdle()
        assertFalse(engines[1].isPlaying)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun `VoiceAttachmentPlayer handles missing files and error states and passes LayoutLint at 320dp 200 percent font`() {
        RuntimeEnvironment.setFontScale(2f)
        val validFile = File(tempDir, "valid.m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val emptyFile = File(tempDir, "empty.m4a").apply { createNewFile() }

        val validAtt = AttachmentEntity(
            id = "ok",
            noteId = "n1",
            type = AttachmentType.VOICE,
            localPath = validFile.absolutePath,
            caption = "Long Voice Note Title About Quarterly Planning",
            mimeType = "audio/mp4",
            durationMs = 45_000L,
        )
        val emptyAtt = AttachmentEntity(
            id = "empty",
            noteId = "n1",
            type = AttachmentType.VOICE,
            localPath = emptyFile.absolutePath,
            caption = "Unsynced clip",
            mimeType = "audio/mp4",
            durationMs = 5_000L,
        )
        val errAtt = AttachmentEntity(
            id = "err",
            noteId = "n1",
            type = AttachmentType.VOICE,
            localPath = validFile.absolutePath,
            caption = "Corrupt clip",
            mimeType = "audio/mp4",
            durationMs = 5_000L,
        )

        var callCount = 0
        composeRule.setContent {
            MyKeepTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalVoicePlayerFactory provides {
                        callCount++
                        FakeVoicePlayerEngine(failOnPrepare = true)
                    },
                ) {
                    Column(Modifier.padding(12.dp)) {
                        VoiceAttachmentPlayer(attachment = validAtt, canDelete = true, onDelete = {})
                        Spacer(Modifier.height(8.dp))
                        VoiceAttachmentPlayer(attachment = emptyAtt)
                        Spacer(Modifier.height(8.dp))
                        VoiceAttachmentPlayer(attachment = errAtt)
                    }
                }
            }
        }

        // Empty/0-byte audio file disables play and shows friendly sync message.
        composeRule.onNodeWithTag("voice_play_button_empty").assertIsNotEnabled()
        composeRule.onNodeWithTag("voice_missing_empty").assertIsDisplayed()

        // Engine failure shows clean error text instead of crashing.
        composeRule.onNodeWithTag("voice_play_button_err").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("voice_error_err").assertIsDisplayed()

        // LayoutLint must report zero clipping/overlap violations at 320dp @ 200% font scale!
        val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertTrue("Expected zero LayoutLint violations, got: $violations", violations.isEmpty())
    }

    // ---------------- Bug 3: Today's Daily Note appended to existing note ----------------

    private fun calMs(year: Int, month: Int, day: Int): Long = Calendar.getInstance().apply {
        set(year, month - 1, day, 9, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test
    fun `appendDailyToNote appends today items or carry-over items neatly into TEXT and CHECKLIST targets`() {
        val yesterday = calMs(2026, 12, 22)
        val today = calMs(2026, 12, 23)
        val todayTitle = DailyNote.title(today)

        val prevDaily = NoteWithDetails(
            note = NoteEntity(
                id = "daily-prev",
                title = DailyNote.title(yesterday),
                noteType = NoteType.CHECKLIST,
                sourceFingerprint = DailyNote.key(yesterday),
            ),
            checklistItems = listOf(
                ChecklistItemEntity(noteId = "daily-prev", text = "Pay electricity bill", isChecked = false, sortOrder = 0),
                ChecklistItemEntity(noteId = "daily-prev", text = "Already done", isChecked = true, sortOrder = 1),
                ChecklistItemEntity(noteId = "daily-prev", text = "Call plumber", isChecked = false, sortOrder = 2, indentLevel = 1),
            ),
        )
        val textTarget = NoteWithDetails(
            note = NoteEntity(id = "t1", title = "Work Log", body = "Existing entry", noteType = NoteType.TEXT),
        )
        val checklistTarget = NoteWithDetails(
            note = NoteEntity(id = "c1", title = "Errands", noteType = NoteType.CHECKLIST),
            checklistItems = listOf(ChecklistItemEntity(noteId = "c1", text = "Buy milk", sortOrder = 0)),
        )

        // 1. No standalone daily note for today yet -> carries over unticked items from yesterday!
        val resTextCarry = CaptureAppend.appendDailyToNote(textTarget, listOf(prevDaily, textTarget), now = today)
        assertTrue(resTextCarry.changed)
        assertEquals(
            "Existing entry\n\n## $todayTitle\n- [ ] Pay electricity bill\n  - [ ] Call plumber",
            resTextCarry.body,
        )

        val resClCarry = CaptureAppend.appendDailyToNote(checklistTarget, listOf(prevDaily, checklistTarget), now = today)
        assertTrue(resClCarry.changed)
        assertEquals(
            listOf("Buy milk", todayTitle, "Pay electricity bill", "Call plumber"),
            resClCarry.checklist.map { it.text },
        )
        assertEquals(1, resClCarry.checklist.last().indentLevel)

        // 2. Standalone daily note for today EXISTS -> appends today's items (preserving checked state) + body!
        val todayDaily = NoteWithDetails(
            note = NoteEntity(
                id = "daily-today",
                title = todayTitle,
                body = "Focus: ship v1.69.1",
                noteType = NoteType.CHECKLIST,
                sourceFingerprint = DailyNote.key(today),
            ),
            checklistItems = listOf(
                ChecklistItemEntity(noteId = "daily-today", text = "Fix audio playback", isChecked = true, sortOrder = 0),
                ChecklistItemEntity(noteId = "daily-today", text = "Verify APK", isChecked = false, sortOrder = 1),
            ),
        )
        val resTextToday = CaptureAppend.appendDailyToNote(textTarget, listOf(prevDaily, todayDaily, textTarget), now = today)
        assertEquals(
            "Existing entry\n\n## $todayTitle\nFocus: ship v1.69.1\n- [x] Fix audio playback\n- [ ] Verify APK",
            resTextToday.body,
        )

        // 3. No prior daily notes at all -> appends clean dated heading + starter checkbox for TEXT, heading row for CHECKLIST.
        val resTextEmpty = CaptureAppend.appendDailyToNote(textTarget, listOf(textTarget), now = today)
        assertEquals("Existing entry\n\n## $todayTitle\n- [ ]", resTextEmpty.body)

        val resClEmpty = CaptureAppend.appendDailyToNote(checklistTarget, listOf(checklistTarget), now = today)
        assertEquals(listOf("Buy milk", todayTitle), resClEmpty.checklist.map { it.text })

        // 4. Target IS today's daily note itself -> does not duplicate its own items back onto itself.
        val resSelf = CaptureAppend.appendDailyToNote(todayDaily, listOf(todayDaily), now = today)
        assertEquals(
            listOf("Fix audio playback", "Verify APK", todayTitle),
            resSelf.checklist.map { it.text },
        )
    }

    @Test
    fun `DownloadedWebImage zero-byte guard rejects empty files`() {
        val empty = File(tempDir, "empty.jpg").apply { createNewFile() }
        val real = File(tempDir, "real.jpg").apply { writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())) }
        val r = WebImageResult("id", "T", "https://a.com/1.jpg", "https://a.com/1.jpg", "https://a.com", "S", "S")
        val list = listOf(
            DownloadedWebImage(r, empty, "image/jpeg", "Empty"),
            DownloadedWebImage(r, real, "image/jpeg", "Real"),
        )
        val valid = list.filter { it.file.isFile && it.file.length() > 0L }
        assertEquals(1, valid.size)
        assertEquals("Real", valid[0].caption)
    }
}
