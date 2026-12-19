package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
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
    fun `upgrading a version 1 database keeps every note`() = runTest {
        val name = "migration_test.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { v1 ->
            V1_SCHEMA.forEach { v1.execSQL(it) }
            v1.execSQL(
                "INSERT INTO notes (id, title, body, noteType, colorKey, isPinned, isArchived, isTrashed, isLocked, " +
                    "locationRadiusMeters, isGeofenceActive, autoSyncCalendar, createdAt, updatedAt, isDirty) " +
                    "VALUES ('n1', 'Kept title', 'Kept body', 'TEXT', 'DEFAULT', 0, 0, 0, 0, 150.0, 0, 0, 1000, 5000, 1)"
            )
            v1.execSQL("INSERT INTO checklist_items (id, noteId, text, isChecked, sortOrder, indentLevel) VALUES ('c1', 'n1', 'Milk', 0, 0, 0)")
            v1.version = 1
        }

        val upgraded = MyKeepDatabase.build(context, name)
        try {
            val notes = upgraded.dao().getAllNotesWithDetailsOnce()
            assertEquals(1, notes.size)
            val note = notes.single()
            assertEquals("Kept title", note.note.title)
            assertEquals("Kept body", note.note.body)
            assertEquals(listOf("Milk"), note.checklistItems.map { it.text })
            // Existing notes count as opened when they were last edited.
            assertEquals(5000L, note.note.lastOpenedAt)
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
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

    private companion object {
        /** The schema shipped as database version 1, as Room generated it. */
        val V1_SCHEMA = listOf(
            "CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `body` TEXT NOT NULL, `noteType` TEXT NOT NULL, `colorKey` TEXT NOT NULL, `isPinned` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, `isTrashed` INTEGER NOT NULL, `isLocked` INTEGER NOT NULL, `reminderTimeMillis` INTEGER, `locationName` TEXT, `locationAddress` TEXT, `locationLat` REAL, `locationLng` REAL, `locationRadiusMeters` REAL NOT NULL, `isGeofenceActive` INTEGER NOT NULL, `calendarEventId` INTEGER, `autoSyncCalendar` INTEGER NOT NULL, `sourceFingerprint` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `isDirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `checklist_items` (`id` TEXT NOT NULL, `noteId` TEXT NOT NULL, `text` TEXT NOT NULL, `isChecked` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `indentLevel` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_checklist_items_noteId` ON `checklist_items` (`noteId`)",
            "CREATE TABLE IF NOT EXISTS `tags` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `parentId` TEXT, `colorHex` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_tags_parentId` ON `tags` (`parentId`)",
            "CREATE TABLE IF NOT EXISTS `note_tag_cross_ref` (`noteId` TEXT NOT NULL, `tagId` TEXT NOT NULL, PRIMARY KEY(`noteId`, `tagId`), FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_note_tag_cross_ref_tagId` ON `note_tag_cross_ref` (`tagId`)",
            "CREATE INDEX IF NOT EXISTS `index_note_tag_cross_ref_noteId` ON `note_tag_cross_ref` (`noteId`)",
            "CREATE TABLE IF NOT EXISTS `attachments` (`id` TEXT NOT NULL, `noteId` TEXT NOT NULL, `type` TEXT NOT NULL, `localPath` TEXT NOT NULL, `caption` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_attachments_noteId` ON `attachments` (`noteId`)",
            "CREATE TABLE IF NOT EXISTS `note_versions` (`id` TEXT NOT NULL, `noteId` TEXT NOT NULL, `titleSnapshot` TEXT NOT NULL, `bodySnapshot` TEXT NOT NULL, `checklistJsonSnapshot` TEXT NOT NULL, `changeLabel` TEXT NOT NULL, `savedAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_note_versions_noteId` ON `note_versions` (`noteId`)",
            "CREATE TABLE IF NOT EXISTS `note_templates` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `category` TEXT NOT NULL, `defaultTitle` TEXT NOT NULL, `defaultBody` TEXT NOT NULL, `defaultNoteType` TEXT NOT NULL, `defaultChecklistJson` TEXT NOT NULL, `defaultColorKey` TEXT NOT NULL, `isBuiltIn` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `cross_app_sync_logs` (`id` TEXT NOT NULL, `noteId` TEXT NOT NULL, `noteTitle` TEXT NOT NULL, `targetApp` TEXT NOT NULL, `status` TEXT NOT NULL, `details` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        )
    }
}
