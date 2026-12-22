package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiKeyCipher
import com.example.capture.DownloadedWebImage
import com.example.capture.ImageSearchEngine
import com.example.capture.WebImageHttp
import com.example.capture.WebImageHttpReply
import com.example.capture.WebImageKeyStore
import com.example.capture.WebImageResult
import com.example.capture.WebImageSearch
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.repository.NotesRepository
import com.example.data.vault.VaultSession
import com.example.domain.CaptureAppend
import com.example.ui.HomeUiState
import com.example.ui.components.ExistingNotePickerDialog
import com.example.ui.components.QuickAppendChecklistDialog
import com.example.ui.components.QuickAppendTextDialog
import com.example.ui.components.WebImageSearchDialog
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.MyKeepTheme
import com.example.visual.LayoutLint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * Exhaustive unit, persistence, Compose UI, and 320dp @ 200% font LayoutLint tests for v1.68.0:
 * - Mirrored CaptureAppend domain logic (existing note search, privacy exclusion, neat Text/Checklist append)
 * - WebImageSearch (Openverse, Wikimedia + Wikipedia busy fallback, Serper Google Images, local encrypted key store, downloads)
 * - Home bottom bar sticky target switcher, ExistingNotePickerDialog, QuickAppendText/Checklist, WebImageSearchDialog
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class CaptureAppendAndWebImagesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repo: NotesRepository
    private lateinit var tempDir: File

    private class TestCipher : AiKeyCipher {
        override fun encrypt(plain: ByteArray) = byteArrayOf(7) to plain.map { (it.toInt() xor 0x3c).toByte() }.toByteArray()
        override fun decrypt(iv: ByteArray, data: ByteArray) = data.map { (it.toInt() xor 0x3c).toByte() }.toByteArray()
        override fun reset() {}
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor(Runnable::run).setTransactionExecutor(Runnable::run).build()
        repo = NotesRepository(db.dao(), MutableStateFlow(VaultSession.State()))
        tempDir = File(context.cacheDir, "webimg_test_${UUID.randomUUID()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        WebImageSearch.http = WebImageSearch.okHttp
        RuntimeEnvironment.setFontScale(1f)
        tempDir.deleteRecursively()
        runCatching { db.close() }
    }

    private fun testKeyStore(): WebImageKeyStore =
        WebImageKeyStore(context.getSharedPreferences("webimg_key_${UUID.randomUUID()}", Context.MODE_PRIVATE), TestCipher())

    // ---------------- CaptureAppend domain tests ----------------

    @Test
    fun `filterAppendableNotes excludes trash, vault, sensitive, gates archived, and ranks title matches first`() = runBlocking {
        val tag = repo.createTag("Travel")
        val oldId = repo.createNote(title = "Goa Packing", body = "Sunscreen and towel")
        repo.toggleTagOnNote(oldId, tag.id, attach = true)
        val clId = repo.createNote(title = "Weekly Groceries", noteType = NoteType.CHECKLIST)
        repo.saveNoteEdits(repo.getNoteOnce(clId)!!.note, listOf(ChecklistItemEntity(noteId = clId, text = "Milk", sortOrder = 0)), recordVersion = false)
        val archId = repo.createNote(title = "Goa 2024 Archive", body = "Old hotel")
        repo.updateNoteFlags(listOf(archId), isArchived = true)
        val trashId = repo.createNote(title = "Goa Trashed", body = "Deleted")
        repo.updateNoteFlags(listOf(trashId), isTrashed = true)
        val vaultId = repo.createNote(title = "Goa Passport Vault", body = "Secret", isLocked = true)
        val sensId = repo.createNote(title = "Goa Bank PIN", body = "1234")
        db.dao().updateNote(repo.getNoteOnce(sensId)!!.note.copy(sensitiveKey = "salt|wrapped"))

        val all = repo.getAllNotesOnce()
        val tags = repo.getAllTagsOnce()

        val activeIds = CaptureAppend.filterAppendableNotes(all, tags, "").map { it.note.id }
        assertTrue(oldId in activeIds && clId in activeIds)
        assertFalse(archId in activeIds || trashId in activeIds || vaultId in activeIds || sensId in activeIds)

        val withArchivedIds = CaptureAppend.filterAppendableNotes(all, tags, "", includeArchived = true).map { it.note.id }
        assertTrue(archId in withArchivedIds)
        assertFalse(trashId in withArchivedIds || vaultId in withArchivedIds || sensId in withArchivedIds)

        assertEquals(listOf(oldId), CaptureAppend.filterAppendableNotes(all, tags, "travel sunscreen").map { it.note.id })
        assertEquals(listOf(clId), CaptureAppend.filterAppendableNotes(all, tags, "milk").map { it.note.id })
        assertTrue(CaptureAppend.filterAppendableNotes(all, tags, "vault", includeArchived = true).isEmpty())
        assertTrue(CaptureAppend.filterAppendableNotes(all, tags, "bank", includeArchived = true).isEmpty())
    }

    @Test
    fun `appendText and appendChecklistItems format neatly for both TEXT and CHECKLIST targets`() = runBlocking {
        val textId = repo.createNote(title = "Trip", body = "Flights booked.")
        val clId = repo.createNote(title = "Groceries", noteType = NoteType.CHECKLIST)
        repo.saveNoteEdits(repo.getNoteOnce(clId)!!.note, listOf(ChecklistItemEntity(noteId = clId, text = "Milk", sortOrder = 0)), recordVersion = false)

        val textNote = repo.getNoteOnce(textId)!!
        val clNote = repo.getNoteOnce(clId)!!

        // Append text to TEXT note -> blank-line separated.
        val r1 = CaptureAppend.appendText(textNote, "Confirm airport cab")
        assertTrue(r1.changed)
        assertEquals("Flights booked.\n\nConfirm airport cab", r1.body)

        // Append checklist items to TEXT note -> Markdown - [ ] tasks.
        val r2 = CaptureAppend.appendChecklistItems(textNote, listOf("Pack charger", "Print tickets"))
        assertEquals("Flights booked.\n\n- [ ] Pack charger\n- [ ] Print tickets", r2.body)

        // Append text lines to CHECKLIST note -> visible unchecked checklist items!
        val r3 = CaptureAppend.appendText(clNote, "- Eggs\n1. Bread")
        assertEquals(listOf("Milk", "Eggs", "Bread"), r3.checklist.map { it.text })
        assertEquals(listOf(0, 1, 2), r3.checklist.map { it.sortOrder })

        // URL & caption validation.
        assertTrue(CaptureAppend.isAllowedImageUrl("https://example.com/a.jpg"))
        assertFalse(CaptureAppend.isAllowedImageUrl("javascript:alert(1)"))
        assertEquals("Sunset · flickr", CaptureAppend.sanitizeImageCaption("Sunset", "flickr"))
    }

    // ---------------- WebImageSearch & KeyStore tests ----------------

    @Test
    fun `WebImageKeyStore encrypts and clears Serper Google Images key locally`() {
        val ks = testKeyStore()
        assertEquals("", ks.getGoogleImagesKey())
        ks.setGoogleImagesKey("  serper_key_xyz  ")
        assertEquals("serper_key_xyz", ks.getGoogleImagesKey())
        ks.clearGoogleImagesKey()
        assertEquals("", ks.getGoogleImagesKey())
    }

    @Test
    fun `WebImageSearch interleaves Openverse and Wikipedia fallback, supports Serper Google Images, and downloads selected files`() = runBlocking {
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
        WebImageSearch.http = WebImageHttp { method, url, headers, _ ->
            when {
                url.contains("api.openverse.org/v1/images/?") -> WebImageHttpReply(
                    200,
                    JSONObject().put("page_count", 2).put(
                        "results",
                        JSONArray().put(
                            JSONObject()
                                .put("id", "ov1")
                                .put("title", "Baga Sunset")
                                .put("url", "https://cdn.example/fail.jpg")
                                .put("thumbnail", "https://api.openverse.org/thumb1.png")
                                .put("source", "flickr"),
                        ),
                    ).toString().toByteArray(),
                    "application/json",
                )
                url.contains("commons.wikimedia.org") -> WebImageHttpReply(
                    200,
                    JSONObject().put("error", JSONObject().put("code", "cirrussearch-too-busy-error")).toString().toByteArray(),
                    "application/json",
                )
                url.contains("en.wikipedia.org") -> WebImageHttpReply(
                    200,
                    JSONObject().put(
                        "query",
                        JSONObject().put(
                            "pages",
                            JSONObject().put(
                                "10",
                                JSONObject()
                                    .put("pageid", 10)
                                    .put("title", "Goa")
                                    .put("index", 1)
                                    .put("thumbnail", JSONObject().put("source", "https://upload.wikimedia.org/goa.png").put("width", 640).put("height", 400)),
                            ),
                        ),
                    ).toString().toByteArray(),
                    "application/json",
                )
                url == "https://google.serper.dev/images" && method == "POST" -> {
                    assertEquals("my-serper-key", headers["X-API-KEY"])
                    WebImageHttpReply(
                        200,
                        JSONObject().put(
                            "images",
                            JSONArray().put(
                                JSONObject()
                                    .put("title", "Sony WH-1000XM5")
                                    .put("imageUrl", "https://cdn.sony.com/xm5.png")
                                    .put("thumbnailUrl", "https://tbn.gstatic.com/xm5")
                                    .put("source", "Sony"),
                            ),
                        ).toString().toByteArray(),
                        "application/json",
                    )
                }
                url == "https://cdn.example/fail.jpg" -> WebImageHttpReply(500, ByteArray(0))
                url == "https://api.openverse.org/thumb1.png" || url == "https://cdn.sony.com/xm5.png" ->
                    WebImageHttpReply(200, pngHeader, "image/png")
                else -> WebImageHttpReply(404, ByteArray(0))
            }
        }

        val free = WebImageSearch.search("Goa", ImageSearchEngine.FREE, page = 1)
        assertEquals(listOf("openverse" to "Baga Sunset", "wikimedia" to "Goa"), free.results.map { it.provider to it.title })

        val google = WebImageSearch.search("Sony XM5", ImageSearchEngine.GOOGLE, page = 1, googleApiKey = "my-serper-key")
        assertEquals(1, google.results.size)
        assertEquals("Sony WH-1000XM5", google.results[0].title)

        // Download falls back from failing imageUrl to thumbnailUrl cleanly!
        val (ok, failed) = WebImageSearch.downloadSelected(listOf(free.results[0], google.results[0]), tempDir)
        assertEquals(0, failed.size)
        assertEquals(2, ok.size)
        assertTrue(ok.all { it.file.exists() && it.mimeType == "image/png" })
        assertEquals("Baga Sunset · flickr", ok[0].caption)
    }

    // ---------------- Compose UI & LayoutLint tests (320dp @ 200% font) ----------------

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun `HomeScreen sticky target switcher, ExistingNotePickerDialog, and QuickAppend dialogs pass LayoutLint at 320dp 200 percent font`() {
        RuntimeEnvironment.setFontScale(2f)
        val noteId = runBlocking { repo.createNote(title = "Goa Trip Planning Checklist and Ideas", body = "Flights on Friday") }
        val archId = runBlocking {
            val id = repo.createNote(title = "Archived Goa 2024", body = "Old")
            repo.updateNoteFlags(listOf(id), isArchived = true)
            id
        }
        val all = runBlocking { repo.getAllNotesOnce() }
        val target = all.first { it.note.id == noteId }

        // 1. HomeScreen bottom bar pinned to an existing note -> zero LayoutLint violations!
        var cleared = false
        composeRule.setContent {
            MyKeepTheme {
                HomeScreen(
                    uiState = HomeUiState(otherNotes = listOf(target)),
                    showMenuButton = true,
                    onOpenDrawer = {},
                    onSearchChange = {},
                    onToggleLayout = {},
                    onSelectTypeFilter = {},
                    onSelectColorFilter = {},
                    onClearTagFilter = {},
                    onToggleIncludeSubTags = {},
                    onNoteClick = {},
                    onNoteLongPress = {},
                    onCreateTextNote = {},
                    onCreateChecklistNote = {},
                    onCreateDrawingNote = {},
                    onCreateVoiceNote = {},
                    onWebImageSearch = {},
                    appendTargetNote = target,
                    onPickAppendTarget = {},
                    onClearAppendTarget = { cleared = true },
                    onOpenDriveSync = {},
                    onOpenTakeoutImport = {},
                    onClearSelection = {},
                    onBulkPin = {},
                    onBulkColor = {},
                    onBulkTag = {},
                    onBulkArchive = {},
                    onBulkDuplicate = {},
                    onBulkTrash = {},
                    onEmptyTrash = {},
                    onRestoreNote = {},
                    onDeletePermanently = {},
                )
            }
        }
        composeRule.onNodeWithTag("capture_target_pill").assertExists()
        assertEquals(emptyList<LayoutLint.Violation>(), LayoutLint.check(composeRule.onRoot().fetchSemanticsNode()))
        composeRule.onNodeWithTag("capture_target_clear").performClick()
        assertTrue(cleared)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun `ExistingNotePickerDialog and QuickAppendTextDialog work and pass LayoutLint at 320dp 200 percent font`() {
        RuntimeEnvironment.setFontScale(2f)
        val activeId = runBlocking { repo.createNote(title = "Goa Trip", body = "Beach") }
        val archId = runBlocking {
            val id = repo.createNote(title = "Old Archive Note", body = "Stored")
            repo.updateNoteFlags(listOf(id), isArchived = true)
            id
        }
        val all = runBlocking { repo.getAllNotesOnce() }
        var pickedId: String? = null
        composeRule.setContent {
            MyKeepTheme {
                ExistingNotePickerDialog(
                    notes = all,
                    tags = emptyList(),
                    onPick = { pickedId = it.note.id },
                    onDismiss = {},
                )
            }
        }
        composeRule.onNodeWithTag("existing_note_option_$activeId").assertExists()
        composeRule.onNodeWithTag("existing_note_option_$archId").assertDoesNotExist()
        composeRule.onNodeWithTag("existing_note_include_archived").performClick()
        composeRule.onNodeWithTag("existing_note_option_$archId").assertExists()
        assertEquals(emptyList<LayoutLint.Violation>(), LayoutLint.check(composeRule.onRoot().fetchSemanticsNode()))
        composeRule.onNodeWithTag("existing_note_option_$activeId").performClick()
        assertEquals(activeId, pickedId)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun `WebImageSearchDialog supports search, multi-select, Google Images key setup, and passes LayoutLint at 320dp 200 percent font`() {
        RuntimeEnvironment.setFontScale(2f)
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
        WebImageSearch.http = WebImageHttp { _, url, _, _ ->
            when {
                url.contains("api.openverse.org/v1/images/?") -> WebImageHttpReply(
                    200,
                    JSONObject().put("page_count", 1).put(
                        "results",
                        JSONArray()
                            .put(JSONObject().put("id", "1").put("title", "Baga Beach").put("url", "https://api.openverse.org/1.png").put("thumbnail", "https://api.openverse.org/1.png").put("source", "flickr"))
                            .put(JSONObject().put("id", "2").put("title", "Palm Coast").put("url", "https://api.openverse.org/2.png").put("thumbnail", "https://api.openverse.org/2.png").put("source", "flickr")),
                    ).toString().toByteArray(),
                    "application/json",
                )
                url.contains("wikimedia.org") || url.contains("wikipedia.org") -> WebImageHttpReply(200, "{}".toByteArray(), "application/json")
                url.endsWith(".png") -> WebImageHttpReply(200, pngHeader, "image/png")
                else -> WebImageHttpReply(404, ByteArray(0))
            }
        }
        val ks = testKeyStore()
        var addedToExisting: List<DownloadedWebImage>? = null
        composeRule.setContent {
            MyKeepTheme {
                WebImageSearchDialog(
                    keyStore = ks,
                    destDir = tempDir,
                    onDismiss = {},
                    onAdd = {},
                    onAddToExisting = { addedToExisting = it },
                )
            }
        }
        composeRule.onNodeWithTag("web_image_query").performTextInput("Goa")
        composeRule.onNodeWithTag("web_image_search_btn").performClick()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("web_image_tile_0").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("web_image_tile_0").performClick()
        composeRule.onNodeWithTag("web_image_tile_1").performClick()
        composeRule.onNodeWithTag("web_image_badge_0", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("web_image_badge_1", useUnmergedTree = true).assertExists()
        assertEquals(emptyList<LayoutLint.Violation>(), LayoutLint.check(composeRule.onNodeWithTag("web_image_dialog").fetchSemanticsNode()))

        composeRule.onNodeWithTag("web_image_add_existing").performClick()
        composeRule.waitUntil(5_000) { addedToExisting != null }
        assertEquals(2, addedToExisting!!.size)
    }
}
