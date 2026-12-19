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
import com.example.domain.MergeSuggestions
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SmartMergeTest {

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

    private suspend fun note(title: String, body: String = "", items: List<String> = emptyList()): String {
        val id = repository.createNote(
            title = title,
            body = body,
            noteType = if (items.isEmpty()) NoteType.TEXT else NoteType.CHECKLIST,
            checklistItems = items.map { ChecklistSnapshotItem(it, false) },
        )
        Thread.sleep(3) // distinct creation times, so date order is defined
        return id
    }

    @Test
    fun `identifiers are found in text`() {
        val found = MergeSuggestions.identifiers("Aadhaar 1234 5678 9012, PAN ABCDE1234F, acct 001234567890123, me@example.com")
        assertTrue(found.toString(), found.containsValue("num:123456789012"))
        assertTrue(found.toString(), found.containsValue("pan:ABCDE1234F"))
        assertTrue(found.toString(), found.containsValue("num:001234567890123"))
        assertTrue(found.toString(), found.containsValue("mail:me@example.com"))
        // Dates and short numbers are not identifiers.
        assertTrue(MergeSuggestions.identifiers("Meet on 2026-12-19 at 10:30, room 42").isEmpty())
    }

    @Test
    fun `notes sharing an Aadhaar number or a title word are suggested together`(): Unit = runBlocking {
        val card = note("Aadhaar card", "Number 1234 5678 9012")
        val address = note("Address change", "Update address on 123456789012 at the centre")
        val photo = note("Aadhaar photo", "New photo needed")
        note("Groceries", items = listOf("Milk"))

        val suggestions = repository.suggestMerges()

        val byNumber = suggestions.first { it.kind == MergeSuggestions.Kind.IDENTIFIER }
        assertEquals(listOf(card, address), byNumber.notes.map { it.note.id })
        assertEquals("Aadhaar card", byNumber.defaultTitle)
        val byWord = suggestions.first { it.kind == MergeSuggestions.Kind.TITLE_WORD }
        assertEquals("Aadhaar", byWord.label)
        assertEquals(listOf(card, photo), byWord.notes.map { it.note.id })
        assertFalse(suggestions.any { s -> s.notes.any { it.note.title == "Groceries" } })
    }

    @Test
    fun `locked notes are never suggested or merged`(): Unit = runBlocking {
        note("Passport renewal", "Book slot")
        val locked = repository.createNote(title = "Passport number", body = "Z1234567", isLocked = true)
        val open = note("Passport photos")

        assertTrue(repository.suggestMerges().none { s -> s.notes.any { it.note.id == locked } })
        assertNull(repository.mergeIntoNewNote(listOf(open, locked), "Passport", keepOriginals = true))
    }

    @Test
    fun `merging makes one new note in date order with attachments and tags, and undo restores everything`(): Unit = runBlocking {
        val tag = repository.createTag("Docs").id
        val first = note("Aadhaar card", "Number 1234 5678 9012")
        val second = note("Aadhaar address", "Flat 4, MG Road", items = emptyList())
        repository.toggleTagOnNote(second, tag, attach = true)
        db.dao().upsertAttachment(AttachmentEntity(noteId = second, type = AttachmentType.IMAGE, localPath = "/tmp/front.jpg"))

        val undo = repository.mergeIntoNewNote(listOf(second, first), "Aadhaar", keepOriginals = false)!!

        val merged = repository.getNoteOnce(undo.mergedNoteId)!!
        assertEquals("Aadhaar", merged.note.title)
        assertEquals(
            "**Aadhaar card**\nNumber 1234 5678 9012\n\n**Aadhaar address**\nFlat 4, MG Road",
            merged.note.body,
        )
        assertEquals(listOf("/tmp/front.jpg"), merged.attachments.map { it.localPath })
        assertEquals(listOf(tag), merged.tags.map { it.id })
        assertTrue(repository.getNoteOnce(first)!!.note.isTrashed)
        assertTrue(repository.getNoteOnce(second)!!.note.isTrashed)

        repository.undoSmartMerge(undo)
        assertNull(repository.getNoteOnce(undo.mergedNoteId))
        assertFalse(repository.getNoteOnce(first)!!.note.isTrashed)
        assertEquals(listOf("/tmp/front.jpg"), repository.getNoteOnce(second)!!.attachments.map { it.localPath })
    }

    @Test
    fun `checklists merge into one checklist without repeated items, and originals can be kept`(): Unit = runBlocking {
        val a = note("Trip packing", items = listOf("Passport", "Charger"))
        val b = note("Trip extras", items = listOf("charger", "Snacks"))

        val undo = repository.mergeIntoNewNote(listOf(a, b), "Trip", keepOriginals = true)!!

        val merged = repository.getNoteOnce(undo.mergedNoteId)!!
        assertEquals(NoteType.CHECKLIST, merged.note.noteType)
        assertEquals(listOf("Passport", "Charger", "Snacks"), merged.sortedChecklist.map { it.text })
        assertFalse(repository.getNoteOnce(a)!!.note.isTrashed)
        assertTrue(undo.trashedNoteIds.isEmpty())
    }
}
