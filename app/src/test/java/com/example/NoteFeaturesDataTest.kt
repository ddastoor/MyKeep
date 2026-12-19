package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.domain.AutoArchive
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NoteFeaturesDataTest {

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NotesRepository(db.dao())
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `renaming a note updates links in other notes`() = runTest {
        val target = repository.createNote(title = "Groceries")
        val linker = repository.createNote(title = "Plan", body = "Buy from [[groceries]] today")
        val checklist = repository.createNote(
            title = "Errands",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("See [[Groceries]]", false)),
        )
        val linkerUpdatedAt = repository.getNoteOnce(linker)!!.note.updatedAt

        val before = repository.getNoteOnce(target)!!
        repository.saveNoteEdits(before.note.copy(title = "Weekly shop"), before.sortedChecklist, recordVersion = true)

        val linkerAfter = repository.getNoteOnce(linker)!!
        assertEquals("Buy from [[Weekly shop]] today", linkerAfter.note.body)
        assertEquals(linkerUpdatedAt, linkerAfter.note.updatedAt)
        assertEquals("See [[Weekly shop]]", repository.getNoteOnce(checklist)!!.sortedChecklist.single().text)
    }

    @Test
    fun `version history is capped per note`() = runTest {
        val id = repository.createNote(title = "Draft")
        repeat(NotesRepository.MAX_VERSIONS_PER_NOTE + 5) { i ->
            val current = repository.getNoteOnce(id)!!
            repository.saveNoteEdits(current.note.copy(body = "edit $i"), emptyList(), recordVersion = true)
        }
        val versions = repository.getNoteOnce(id)!!.sortedVersions
        assertEquals(NotesRepository.MAX_VERSIONS_PER_NOTE, versions.size)
        assertEquals("edit ${NotesRepository.MAX_VERSIONS_PER_NOTE + 4}", versions.first().bodySnapshot)
    }

    @Test
    fun `auto-archive archives stale notes, keeps edit dates and can be undone`() = runTest {
        val stale = repository.createNote(title = "Old idea")
        val opened = repository.createNote(title = "Read often")
        val now = System.currentTimeMillis() + 400 * AutoArchive.DAY_MILLIS
        repository.markNoteOpened(opened, openedAt = now - AutoArchive.DAY_MILLIS)
        val updatedAtBefore = repository.getNoteOnce(stale)!!.note.updatedAt

        val archived = repository.autoArchiveStaleNotes(afterMonths = 6, nowMillis = now)
        assertEquals(listOf(stale), archived)
        val staleAfter = repository.getNoteOnce(stale)!!.note
        assertTrue(staleAfter.isArchived)
        assertEquals(updatedAtBefore, staleAfter.updatedAt)
        assertFalse(repository.getNoteOnce(opened)!!.note.isArchived)

        repository.undoAutoArchive(archived)
        assertFalse(repository.getNoteOnce(stale)!!.note.isArchived)
    }
}
