package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.domain.NoteContentHash
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ExactDuplicateGuardTest {

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java).allowMainThreadQueries().build()
        repository = NotesRepository(db.dao())
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `identical new note is rejected and the original kept`(): Unit = runBlocking {
        val original = repository.createNote(title = "Aadhaar", body = "1234 5678 9012\r\nIssued 2019  ")
        val copy = repository.createNote(title = "Aadhaar", body = "1234 5678 9012\nIssued 2019", colorKey = "TEAL")

        val kept = repository.rejectIfExactDuplicate(copy)

        assertEquals(original, kept!!.note.id)
        assertNull(repository.getNoteOnce(copy))
        assertTrue(repository.getNoteOnce(original) != null)
    }

    @Test
    fun `any real difference keeps the new note`(): Unit = runBlocking {
        repository.createNote(title = "Aadhaar", body = "1234 5678 9012")
        val other = repository.createNote(title = "Aadhaar", body = "1234 5678 9013")
        assertNull(repository.rejectIfExactDuplicate(other))
        assertTrue(repository.getNoteOnce(other) != null)
    }

    @Test
    fun `empty notes and notes in Trash never count as duplicates`(): Unit = runBlocking {
        repository.createNote()
        assertNull(repository.rejectIfExactDuplicate(repository.createNote()))

        val trashed = repository.createNote(title = "Old", body = "same")
        repository.updateNoteFlags(listOf(trashed), isTrashed = true)
        assertNull(repository.rejectIfExactDuplicate(repository.createNote(title = "Old", body = "same")))
    }

    @Test
    fun `checklists compare items and ticks, attachments compare file content`(): Unit = runBlocking {
        val a = repository.createNote(title = "Shop", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Milk", false)))
        val b = repository.createNote(title = "Shop", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Milk", true)))
        assertNotEquals(
            NoteContentHash.of(repository.getNoteOnce(a)!!),
            NoteContentHash.of(repository.getNoteOnce(b)!!),
        )

        val dir = File(context.filesDir, "attachments").apply { mkdirs() }
        val photo1 = File(dir, "p1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val photo2 = File(dir, "p2.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val n1 = repository.createNote(title = "Receipt")
        repository.addAttachment(AttachmentEntity(noteId = n1, type = AttachmentType.IMAGE, localPath = photo1.absolutePath))
        val n2 = repository.createNote(title = "Receipt")
        repository.addAttachment(AttachmentEntity(noteId = n2, type = AttachmentType.IMAGE, localPath = photo2.absolutePath))

        // Same photo bytes under a different file name is still the same note.
        assertEquals(n1, repository.rejectIfExactDuplicate(n2)!!.note.id)
        assertFalse(photo2.exists())
        assertTrue(photo1.exists())
    }
}
