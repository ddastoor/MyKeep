package com.example

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.capture.CaptureOptions
import com.example.capture.ImageTextRecognizer
import com.example.capture.LinkPreview
import com.example.capture.LinkPreviewFetcher
import com.example.capture.QuickCaptureController
import com.example.data.local.AttachmentType
import com.example.data.local.MyKeepDatabase
import com.example.data.repository.NotesRepository
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

private class FakeLinkPreviewFetcher(private val preview: LinkPreview?) : LinkPreviewFetcher {
    val fetchedUrls = mutableListOf<String>()

    override suspend fun fetch(url: String): LinkPreview? {
        fetchedUrls += url
        return preview
    }

    override suspend fun downloadImage(imageUrl: String, dest: File): Boolean {
        dest.writeBytes(byteArrayOf(9, 9, 9))
        return true
    }
}

private class FakeTextRecognizer(private val text: String?) : ImageTextRecognizer {
    override suspend fun recognize(file: File): String? = if (file.exists()) text else null
}

@RunWith(RobolectricTestRunner::class)
class QuickCaptureControllerTest {
    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository
    private lateinit var tempDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NotesRepository(db.dao())
        tempDir = File(context.cacheDir, "qc_${UUID.randomUUID()}").apply { mkdirs() }
    }

    @After
    fun teardown() {
        db.close()
        tempDir.deleteRecursively()
    }

    private fun controller(fetcher: LinkPreviewFetcher, recognizer: ImageTextRecognizer) =
        QuickCaptureController(
            repository = repository,
            appContext = context,
            linkPreviewFetcher = fetcher,
            textRecognizer = recognizer,
            attachmentsDir = File(tempDir, "attachments"),
        )

    @Test
    fun `shared link gets the page title, description, link card and preview image`() = runTest {
        val fetcher = FakeLinkPreviewFetcher(
            LinkPreview(
                url = "https://example.com/post",
                title = "How to bake bread",
                description = "A step-by-step guide",
                imageUrl = "https://example.com/bread.jpg",
            )
        )
        val id = controller(fetcher, FakeTextRecognizer(null)).captureShared(
            sharedTitle = null,
            sharedText = "https://example.com/post",
            sharedImageUris = emptyList(),
            options = CaptureOptions(),
        )
        val details = repository.getNoteOnce(id)
        assertNotNull(details)
        details!!
        assertEquals("How to bake bread", details.note.title)
        assertEquals("https://example.com/post\n\nA step-by-step guide", details.note.body)
        val link = details.attachments.single { it.type == AttachmentType.LINK_PREVIEW }
        assertEquals("https://example.com/post", link.localPath)
        assertEquals("How to bake bread", link.caption)
        val image = details.attachments.single { it.type == AttachmentType.IMAGE }
        assertTrue(File(image.localPath).exists())
    }

    @Test
    fun `link previews can be turned off`() = runTest {
        val fetcher = FakeLinkPreviewFetcher(LinkPreview(url = "https://example.com", title = "Nope"))
        val id = controller(fetcher, FakeTextRecognizer(null)).captureShared(
            sharedTitle = null,
            sharedText = "https://www.example.com/a",
            sharedImageUris = emptyList(),
            options = CaptureOptions(fetchLinkPreviews = false),
        )
        assertTrue(fetcher.fetchedUrls.isEmpty())
        val details = repository.getNoteOnce(id)!!
        assertEquals("example.com", details.note.title)
        assertEquals(1, details.attachments.count { it.type == AttachmentType.LINK_PREVIEW })
    }

    @Test
    fun `shared image is copied in and its text added to the body`() = runTest {
        val source = File(tempDir, "receipt.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val id = controller(FakeLinkPreviewFetcher(null), FakeTextRecognizer("TOTAL 42.00")).captureShared(
            sharedTitle = null,
            sharedText = null,
            sharedImageUris = listOf(Uri.fromFile(source)),
            options = CaptureOptions(),
        )
        val details = repository.getNoteOnce(id)!!
        assertEquals("Shared image", details.note.title)
        assertEquals("Text from image:\nTOTAL 42.00", details.note.body)
        assertEquals(1, details.attachments.count { it.type == AttachmentType.IMAGE })
    }

    @Test
    fun `text from photo makes a note titled by its first line`() = runTest {
        val source = File(tempDir, "board.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val (id, found) = controller(FakeLinkPreviewFetcher(null), FakeTextRecognizer("Sprint goals\nShip widget"))
            .captureTextFromPhoto(Uri.fromFile(source))
        assertTrue(found)
        val details = repository.getNoteOnce(id)!!
        assertEquals("Sprint goals", details.note.title)
        assertEquals("Sprint goals\nShip widget", details.note.body)
    }

    @Test
    fun `copied plain text becomes a note`() = runTest {
        val fetcher = FakeLinkPreviewFetcher(null)
        val id = controller(fetcher, FakeTextRecognizer(null))
            .captureClipboardText("Call the plumber about the sink", CaptureOptions())
        val details = repository.getNoteOnce(id)!!
        assertEquals("Copied text", details.note.title)
        assertEquals("Call the plumber about the sink", details.note.body)
        assertFalse(details.attachments.any())
        assertTrue(fetcher.fetchedUrls.isEmpty())
    }

    @Test
    fun `grabbed image text is appended to an existing note`() = runTest {
        val id = repository.createNote(title = "Receipt", body = "Lunch")
        val qc = controller(FakeLinkPreviewFetcher(null), FakeTextRecognizer(null))
        qc.appendImageTextToNote(id, "TOTAL 9.99")
        qc.appendImageTextToNote(id, "TOTAL 9.99")
        assertEquals("Lunch\n\nText from image:\nTOTAL 9.99", repository.getNoteOnce(id)!!.note.body)
    }
}
