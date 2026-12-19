package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.TagEntity
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.domain.DuplicateFinder
import com.example.domain.GroceryAisles
import com.example.domain.GroceryAisles.Aisle
import com.example.domain.Recurrence
import com.example.integrations.MeetingEvent
import com.example.integrations.MeetingNotesFromCalendar
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
class SmartChecklistsAndRecurringNotesTest {

    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository
    private val utc = TimeZone.getTimeZone("UTC")
    private var defaultTz: TimeZone? = null

    @Before
    fun setup() {
        defaultTz = TimeZone.getDefault()
        TimeZone.setDefault(utc)
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NotesRepository(db.dao())
    }

    @After
    fun teardown() {
        db.close()
        TimeZone.setDefault(defaultTz)
    }

    private fun utcMillis(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): Long =
        Calendar.getInstance(utc).apply {
            clear()
            set(year, month - 1, day, hour, minute)
        }.timeInMillis

    // ---------- Smart checklists ----------

    @Test
    fun `ticking moves an item to the top of the ticked group and unticking moves it back`() = runTest {
        val id = repository.createNote(
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf("A", "B", "C", "D").map { ChecklistSnapshotItem(it, false) },
        )
        fun texts() = kotlinx.coroutines.runBlocking { repository.getNoteOnce(id)!!.sortedChecklist.map { it.text to it.isChecked } }
        val itemId = { text: String -> kotlinx.coroutines.runBlocking { repository.getNoteOnce(id)!!.sortedChecklist.first { it.text == text }.id } }

        repository.toggleChecklistItem(id, itemId("B"), moveCheckedToBottom = true)
        assertEquals(listOf("A" to false, "C" to false, "D" to false, "B" to true), texts())

        repository.toggleChecklistItem(id, itemId("A"), moveCheckedToBottom = true)
        assertEquals(listOf("C" to false, "D" to false, "A" to true, "B" to true), texts())

        repository.toggleChecklistItem(id, itemId("B"), moveCheckedToBottom = true)
        assertEquals(listOf("C" to false, "D" to false, "B" to false, "A" to true), texts())

        // Without the setting the order is untouched.
        repository.toggleChecklistItem(id, itemId("C"), moveCheckedToBottom = false)
        assertEquals(listOf("C" to true, "D" to false, "B" to false, "A" to true), texts())
    }

    @Test
    fun `grocery items are classified by aisle with the most specific keyword winning`() {
        assertEquals(Aisle.PRODUCE, GroceryAisles.classify("Bananas"))
        assertEquals(Aisle.FROZEN, GroceryAisles.classify("Frozen peas"))
        assertEquals(Aisle.PANTRY, GroceryAisles.classify("Peanut butter"))
        assertEquals(Aisle.DAIRY_EGGS, GroceryAisles.classify("2 dozen eggs"))
        assertEquals(Aisle.PRODUCE, GroceryAisles.classify("Eggplant"))
        assertEquals(Aisle.PERSONAL_CARE, GroceryAisles.classify("Shampoo"))
        assertEquals(Aisle.PANTRY, GroceryAisles.classify("Basmati rice"))
        assertEquals(Aisle.OTHER, GroceryAisles.classify("Birthday card"))
    }

    @Test
    fun `sort by aisle groups items in store order, keeps ticked last, and can be undone`() = runTest {
        val id = repository.createNote(
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(
                ChecklistSnapshotItem("Shampoo", false),
                ChecklistSnapshotItem("Milk", false),
                ChecklistSnapshotItem("Apples", true),
                ChecklistSnapshotItem("Sourdough bread", false),
                ChecklistSnapshotItem("Spinach", false),
            ),
        )
        val previous = repository.sortByAisle(id)
        assertEquals(
            listOf("Spinach", "Sourdough bread", "Milk", "Shampoo", "Apples"),
            repository.getNoteOnce(id)!!.sortedChecklist.map { it.text },
        )
        repository.restoreChecklistSnapshot(id, previous)
        assertEquals(
            listOf("Shampoo", "Milk", "Apples", "Sourdough bread", "Spinach"),
            repository.getNoteOnce(id)!!.sortedChecklist.map { it.text },
        )
    }

    // ---------- Recurring notes ----------

    @Test
    fun `recurrence rules round-trip and compute the next local-midnight reset`() {
        assertEquals(Recurrence.Daily, Recurrence.parse("DAILY"))
        assertEquals(Recurrence.Weekly(Calendar.MONDAY), Recurrence.parse(Recurrence.Weekly(Calendar.MONDAY).encode()))
        assertEquals(Recurrence.Monthly(31), Recurrence.parse("MONTHLY:31"))
        assertNull(Recurrence.parse(null))
        assertNull(Recurrence.parse("WEEKLY:9"))
        assertNull(Recurrence.parse("HOURLY"))

        // Saturday 19 Dec 2026, 08:55
        val now = utcMillis(2026, 12, 19, 8, 55)
        assertEquals(utcMillis(2026, 12, 20), Recurrence.Daily.nextResetAfter(now, utc))
        assertEquals(utcMillis(2026, 12, 21), Recurrence.Weekly(Calendar.MONDAY).nextResetAfter(now, utc))
        // Same weekday as today resets a week later, not today.
        assertEquals(utcMillis(2026, 12, 26), Recurrence.Weekly(Calendar.SATURDAY).nextResetAfter(now, utc))
        assertEquals(utcMillis(2027, 1, 1), Recurrence.Monthly(1).nextResetAfter(now, utc))
        // Day 31 is clamped to the end of shorter months.
        assertEquals(utcMillis(2027, 2, 28), Recurrence.Monthly(31).nextResetAfter(utcMillis(2027, 2, 1, 10), utc))
        // Exactly at midnight, the next reset is the following one.
        assertEquals(utcMillis(2026, 12, 21), Recurrence.Daily.nextResetAfter(utcMillis(2026, 12, 20), utc))
    }

    @Test
    fun `markdown tasks in text notes are unticked`() {
        val body = "Chores\n- [x] Vacuum\n  * [X] Dust shelves\n- [ ] Laundry\nNot a [x] task"
        assertEquals(
            "Chores\n- [ ] Vacuum\n  * [ ] Dust shelves\n- [ ] Laundry\nNot a [x] task",
            Recurrence.uncheckMarkdownTasks(body),
        )
    }

    @Test
    fun `due recurring notes are reset once, keep a version, and reschedule`() = runTest {
        val setAt = utcMillis(2026, 12, 19, 9)
        val id = repository.createNote(
            title = "Weekly chores",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Bins", true), ChecklistSnapshotItem("Plants", false)),
        )
        repository.setRecurrence(id, Recurrence.Weekly(Calendar.MONDAY), now = setAt)
        val scheduled = repository.getNoteOnce(id)!!.note
        assertEquals("WEEKLY:${Calendar.MONDAY}", scheduled.recurrenceRule)
        assertEquals(utcMillis(2026, 12, 21), scheduled.nextResetAt)

        // Not due yet on Sunday.
        assertTrue(repository.processDueRecurringResets(now = utcMillis(2026, 12, 20, 23)).isEmpty())
        assertTrue(repository.getNoteOnce(id)!!.sortedChecklist.first().isChecked)

        // Opened weeks later: one reset, scheduled for the next Monday after now.
        val later = utcMillis(2027, 1, 6, 12) // Wednesday
        assertEquals(listOf(id), repository.processDueRecurringResets(now = later))
        val after = repository.getNoteOnce(id)!!
        assertTrue(after.sortedChecklist.none { it.isChecked })
        assertEquals(later, after.note.lastResetAt)
        assertEquals(utcMillis(2027, 1, 11), after.note.nextResetAt)
        assertEquals("Before scheduled reset", after.sortedVersions.first().changeLabel)
        assertTrue(after.sortedVersions.first().checklistJsonSnapshot.contains("\"isChecked\":true"))

        assertTrue(repository.processDueRecurringResets(now = later + 1000).isEmpty())

        // Turning repeat off clears the schedule.
        repository.setRecurrence(id, null, now = later)
        assertNull(repository.getNoteOnce(id)!!.note.recurrenceRule)
        assertNull(repository.getNoteOnce(id)!!.note.nextResetAt)
    }

    @Test
    fun `trashed recurring notes are not reset`() = runTest {
        val id = repository.createNote(
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Pack", true)),
        )
        repository.setRecurrence(id, Recurrence.Daily, now = utcMillis(2026, 12, 19, 9))
        repository.updateNoteFlags(listOf(id), isTrashed = true)
        assertTrue(repository.processDueRecurringResets(now = utcMillis(2026, 12, 25)).isEmpty())
    }

    // ---------- Duplicate finder ----------

    private fun details(
        id: String,
        title: String,
        body: String = "",
        items: List<Pair<String, Boolean>> = emptyList(),
        type: String = if (items.isEmpty()) NoteType.TEXT else NoteType.CHECKLIST,
        updatedAt: Long = 0L,
        tags: List<TagEntity> = emptyList(),
        locked: Boolean = false,
    ) = NoteWithDetails(
        note = NoteEntity(id = id, title = title, body = body, noteType = type, updatedAt = updatedAt, isLocked = locked),
        checklistItems = items.mapIndexed { i, (t, c) -> ChecklistItemEntity(noteId = id, text = t, isChecked = c, sortOrder = i) },
        tags = tags,
    )

    @Test
    fun `near-identical notes are grouped and the newest is kept`() {
        val notes = listOf(
            details("a", "Groceries", items = listOf("milk" to false, "eggs" to false, "bread" to false, "apples" to false), updatedAt = 1),
            details("b", "groceries!", items = listOf("Bread" to true, "Milk" to false, "Eggs" to false, "Apples" to false), updatedAt = 5),
            details("c", "Trip ideas", body = "Lisbon in spring, Kyoto in autumn"),
            details("d", "Groceries", items = listOf("milk" to false, "eggs" to false, "bread" to false, "apples" to false), locked = true),
            details("e", "", body = ""),
        )
        val groups = DuplicateFinder.findDuplicates(notes)
        assertEquals(1, groups.size)
        assertEquals("b", groups[0].primary.note.id)
        assertEquals(listOf("a"), groups[0].duplicates.map { it.note.id })
        assertEquals(1.0, groups[0].similarity, 0.0001)
    }

    @Test
    fun `merging keeps everything without repeating lines`() {
        val tagA = TagEntity(id = "t1", name = "Home")
        val tagB = TagEntity(id = "t2", name = "Shopping")
        val primary = details("p", "Groceries", items = listOf("Milk" to true, "Eggs" to false), tags = listOf(tagA))
        val other = details("o", "Groceries", items = listOf("milk" to false, "Bread" to false), tags = listOf(tagB))
        val textOther = details("t", "Groceries", body = "- [ ] Eggs\n- [x] Coffee\nOat milk")
        val merged = DuplicateFinder.merge(primary, listOf(other, textOther))
        assertEquals(
            listOf(Triple("Milk", true, 0), Triple("Eggs", false, 0), Triple("Bread", false, 0), Triple("Coffee", true, 0), Triple("Oat milk", false, 0)),
            merged.checklist,
        )
        assertEquals(setOf("t1", "t2"), merged.tagIds)

        val textPrimary = details("tp", "Notes", body = "Line one\nLine two")
        val mergedText = DuplicateFinder.merge(textPrimary, listOf(details("x", "Notes", body = "line one\nLine three", items = listOf("Task" to false))))
        assertEquals("Line one\nLine two\n\nLine three\n- [ ] Task", mergedText.body)
        assertTrue(mergedText.checklist.isEmpty())
    }

    @Test
    fun `merge moves duplicates to trash and undo restores them`() = runTest {
        val tag = repository.createTag("Errands")
        val keepId = repository.createNote(
            title = "Shopping",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Milk", false)),
        )
        val dupId = repository.createNote(
            title = "Shopping",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Milk", false), ChecklistSnapshotItem("Bread", false)),
            tagIds = listOf(tag.id),
        )
        val undo = repository.mergeNotes(keepId, listOf(dupId))
        assertNotNull(undo)
        val kept = repository.getNoteOnce(keepId)!!
        assertEquals(listOf("Milk", "Bread"), kept.sortedChecklist.map { it.text })
        assertEquals(listOf(tag.id), kept.tags.map { it.id })
        assertTrue(repository.getNoteOnce(dupId)!!.note.isTrashed)
        assertTrue(kept.sortedVersions.first().changeLabel.startsWith("Before merging"))

        repository.undoMerge(undo!!)
        val restored = repository.getNoteOnce(keepId)!!
        assertEquals(listOf("Milk"), restored.sortedChecklist.map { it.text })
        assertTrue(restored.tags.isEmpty())
        assertFalse(repository.getNoteOnce(dupId)!!.note.isTrashed)
    }

    // ---------- Meeting notes ----------

    @Test
    fun `meetings are ranked in progress, then upcoming, then just ended`() {
        val now = 10_000L
        val ended = MeetingEvent(1, "Ended", 1_000, 9_000)
        val later = MeetingEvent(2, "Later", 20_000, 30_000)
        val ongoing = MeetingEvent(3, "Ongoing", 8_000, 12_000)
        val soon = MeetingEvent(4, "Soon", 11_000, 15_000)
        assertEquals(listOf(3L, 4L, 2L, 1L), MeetingNotesFromCalendar.rankEvents(listOf(ended, later, ongoing, soon), now).map { it.eventId })
    }

    @Test
    fun `meeting note is filled from the calendar event and linked to it`() = runTest {
        val event = MeetingEvent(
            eventId = 42,
            title = "Design review",
            startMillis = utcMillis(2026, 12, 21, 14),
            endMillis = utcMillis(2026, 12, 21, 15),
            location = "Room 4",
            description = "Navigation changes\n- Color palette",
            attendees = listOf("Sam", "alex@example.com"),
        )
        val draft = MeetingNotesFromCalendar.buildDraft(event, Locale.US)
        assertEquals("Meeting — Design review", draft.title)
        assertTrue(draft.body.contains("**Where:** Room 4"))
        assertTrue(draft.body.contains("## Attendees\n- Sam\n- alex@example.com"))
        assertTrue(draft.body.contains("## Agenda\n- Navigation changes\n- Color palette"))
        assertTrue(draft.body.contains("## Action items\n- [ ] "))

        val id = repository.createMeetingNote(draft)
        val note = repository.getNoteOnce(id)!!.note
        assertEquals(42L, note.calendarEventId)
        assertEquals(draft.body, note.body)
    }
}
