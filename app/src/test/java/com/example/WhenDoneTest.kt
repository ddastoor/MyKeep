package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.domain.WhenDone
import com.example.integrations.NotificationChannels
import com.example.integrations.WhenDoneRunner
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WhenDoneTest {

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository
    private lateinit var runner: WhenDoneRunner
    private lateinit var manager: NotificationManager
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensureCreated(context)
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java).allowMainThreadQueries().build()
        repository = NotesRepository(db.dao())
        runner = WhenDoneRunner(context, db.dao())
        manager = context.getSystemService(NotificationManager::class.java)
    }

    @After
    fun teardown() {
        manager.cancelAll()
        db.close()
    }

    private suspend fun note(id: String) = db.dao().getNoteByIdOnce(id)!!.note

    private suspend fun checklist(vararg items: Pair<String, Boolean>): String = repository.createNote(
        title = "Packing",
        noteType = NoteType.CHECKLIST,
        checklistItems = items.map { ChecklistSnapshotItem(it.first, it.second, 0) },
    )

    private fun shownText(): String = shadowOf(manager).allNotifications.joinToString(" || ") { n ->
        listOfNotNull(
            n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE),
            n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT),
        ).joinToString(" | ")
    }

    @Test
    fun `ticking the last item of a self-destruct list starts a 24 hour countdown with Keep`(): Unit = runBlocking {
        val id = checklist("Passport" to true, "Charger" to false)
        db.dao().setWhenDone(id, WhenDone.SELF_DESTRUCT, null)

        assertTrue(runner.sweep(now).isEmpty())
        repository.toggleChecklistItem(id, db.dao().getNoteByIdOnce(id)!!.sortedChecklist.last().id)

        val events = runner.sweep(now)
        assertEquals(WhenDoneRunner.Event.CountdownStarted::class, events.single()::class)
        assertEquals(now + WhenDone.GRACE_MILLIS, note(id).destructAt)
        assertFalse(note(id).isTrashed)
        val shown = shownText()
        assertTrue(shown, shown.contains("“Packing” self-destructs in 24 h"))
        assertEquals("Keep", shadowOf(manager).allNotifications.single().actions.single().title)

        // Nothing more happens until the time is up; then it moves to Trash, never deleted.
        assertTrue(runner.sweep(now + 23 * hour).isEmpty())
        assertEquals(WhenDoneRunner.Event.Trashed::class, runner.sweep(now + 25 * hour).single()::class)
        assertTrue(note(id).isTrashed)
        assertNull(note(id).destructAt)
    }

    @Test
    fun `Keep cancels the countdown and the note is not trashed later`(): Unit = runBlocking {
        val id = checklist("Milk" to true)
        db.dao().setWhenDone(id, WhenDone.SELF_DESTRUCT, null)
        runner.sweep(now)

        runner.keep(id)

        assertTrue(runner.sweep(now + 48 * hour).isEmpty())
        assertFalse(note(id).isTrashed)
        assertNull(note(id).whenDone)
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun `archive when done archives a finished list once`(): Unit = runBlocking {
        val id = checklist("Milk" to true)
        db.dao().setWhenDone(id, WhenDone.ARCHIVE, null)

        assertEquals(WhenDoneRunner.Event.Archived::class, runner.sweep(now).single()::class)
        assertTrue(note(id).isArchived)
        // Unarchiving doesn't archive it again.
        db.dao().setArchivedKeepingEditDate(listOf(id), false)
        assertTrue(runner.sweep(now + hour).isEmpty())
        assertFalse(note(id).isArchived)
    }

    @Test
    fun `a note counts as done once its end date passes`(): Unit = runBlocking {
        val id = repository.createNote(title = "Parking ticket", body = "Level 3, bay 41")
        db.dao().setWhenDone(id, WhenDone.SELF_DESTRUCT, now + 2 * hour)

        assertTrue(runner.sweep(now + hour).isEmpty())
        assertEquals(WhenDoneRunner.Event.CountdownStarted::class, runner.sweep(now + 3 * hour).single()::class)
    }

    @Test
    fun `the reminder's Done action finishes a text note`(): Unit = runBlocking {
        val id = repository.createNote(title = "Call the bank", body = "")
        db.dao().setWhenDone(id, WhenDone.ARCHIVE, null)

        assertEquals(WhenDoneRunner.Event.Archived::class, runner.markDone(id, now)!!::class)
        assertTrue(note(id).isArchived)
        assertNull(runner.markDone(id, now))
    }

    @Test
    fun `pinned and locked notes ask before going to Trash, without their text`(): Unit = runBlocking {
        val pinned = checklist("Done" to true)
        repository.updateNoteFlags(listOf(pinned), isPinned = true)
        db.dao().setWhenDone(pinned, WhenDone.SELF_DESTRUCT, null)
        val locked = repository.createNote(title = "Bank PIN", body = "4821", isLocked = true)
        db.dao().setWhenDone(locked, WhenDone.SELF_DESTRUCT, null)

        assertEquals(WhenDoneRunner.Event.AskedFirst::class, runner.sweep(now).single()::class)
        assertEquals(WhenDoneRunner.Event.AskedFirst::class, runner.markDone(locked, now)!!::class)

        assertNull(note(pinned).destructAt)
        assertTrue(runner.sweep(now + 48 * hour).isEmpty())
        assertFalse(note(pinned).isTrashed)
        assertFalse(note(locked).isTrashed)
        val shown = shownText()
        assertTrue(shown, shown.contains("Move it to Trash?"))
        assertFalse(shown, shown.contains("Bank PIN"))

        runner.confirmTrash(locked, now)
        assertTrue(note(locked).isTrashed)
    }

    @Test
    fun `notes without a when-done action are left alone`(): Unit = runBlocking {
        checklist("Milk" to true)
        assertTrue(runner.sweep(now).isEmpty())
    }

    @Test
    fun `countdown labels`() {
        assertEquals("Self-destructs in 24 h", WhenDone.countdownLabel(now + WhenDone.GRACE_MILLIS, now))
        assertEquals("Self-destructs in 2 h", WhenDone.countdownLabel(now + 90 * 60_000L, now))
        assertEquals("Self-destructs in 40 min", WhenDone.countdownLabel(now + 40 * 60_000L, now))
        assertEquals("Self-destructs soon", WhenDone.countdownLabel(now - 1, now))
    }
}
