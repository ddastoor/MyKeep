package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.connect.ConnectSettings
import com.example.connect.automation.AutomationCommand
import com.example.connect.automation.AutomationContract
import com.example.connect.automation.AutomationExecutor
import com.example.connect.automation.AutomationParser
import com.example.connect.export.ExportIndexEntry
import com.example.connect.export.MarkdownExporter
import com.example.connect.export.MarkdownFolderSync
import com.example.connect.places.PlaceCategory
import com.example.connect.places.PlaceLink
import com.example.connect.places.PlaceMatcher
import com.example.connect.places.PlacesData
import com.example.connect.places.SavedPlace
import com.example.connect.wear.WearBridge
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.wearprotocol.WearChecklist
import com.example.wearprotocol.WearCodec
import com.example.wearprotocol.WearCommand
import com.example.wearprotocol.WearItem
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
import org.robolectric.annotation.Config
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConnectedAppsTest {

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository
    private val utc = TimeZone.getTimeZone("UTC")

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java).allowMainThreadQueries().build()
        repository = NotesRepository(db.dao())
    }

    @After
    fun teardown() = db.close()

    // ---- Automation -------------------------------------------------------------------------

    @Test
    fun `parser reads Home Assistant style extras and splits lists on semicolons and pipes`() {
        val cmd = AutomationParser.parse(
            AutomationContract.ACTION_CREATE_NOTE,
            mapOf("title" to "Groceries", "items" to "Milk, 2%;Eggs | Bread", "tags" to "Home/Kitchen", "color" to "green", "pinned" to "true"),
        ).getOrThrow() as AutomationCommand.CreateNote

        assertEquals("Groceries", cmd.title)
        assertEquals(listOf("Milk, 2%", "Eggs", "Bread"), cmd.items)
        assertTrue(cmd.asChecklist)
        assertEquals(listOf("Home/Kitchen"), cmd.tagPaths)
        assertEquals("GREEN", cmd.colorKey)
        assertTrue(cmd.pinned)
    }

    @Test
    fun `parser rejects empty or untargeted commands`() {
        assertTrue(AutomationParser.parse(AutomationContract.ACTION_CREATE_NOTE, emptyMap()).isFailure)
        assertTrue(AutomationParser.parse(AutomationContract.ACTION_APPEND_TO_NOTE, mapOf("text" to "hi")).isFailure)
        assertTrue(AutomationParser.parse(AutomationContract.ACTION_APPEND_TO_NOTE, mapOf("note_title" to "x")).isFailure)
        assertTrue(AutomationParser.parse("com.other.ACTION", mapOf("title" to "x")).isFailure)
    }

    @Test
    fun `token check needs an exact match`() {
        val token = ConnectSettings.newToken()
        assertEquals(16, token.length)
        assertFalse(token.contains(',') || token.contains(':'))
        assertTrue(AutomationParser.tokenMatches(token, token))
        assertTrue(AutomationParser.tokenMatches(token, " $token "))
        assertFalse(AutomationParser.tokenMatches(token, token.dropLast(1)))
        assertFalse(AutomationParser.tokenMatches(token, null))
        assertFalse(AutomationParser.tokenMatches("", ""))
    }

    @Test
    fun `automation creates checklist notes with nested tags`() = runTest {
        val outcome = AutomationExecutor(repository).execute(
            AutomationCommand.CreateNote("Groceries", "", listOf("Milk", "Eggs"), true, listOf("Home/Kitchen"), "GREEN", pinned = true)
        ).getOrThrow()

        val note = repository.getNoteOnce(outcome.noteId)!!
        assertEquals(NoteType.CHECKLIST, note.note.noteType)
        assertEquals(listOf("Milk", "Eggs"), note.sortedChecklist.map { it.text })
        assertTrue(note.note.isPinned)
        assertEquals("Kitchen", note.tags.single().name)
    }

    @Test
    fun `automation appends to a checklist or text note by title, skipping vault notes`() = runTest {
        val listId = repository.createNote(
            title = "Groceries",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Milk", false)),
        )
        repository.createNote(title = "groceries", body = "secret", isLocked = true)
        val textId = repository.createNote(title = "Journal", body = "Monday")
        val executor = AutomationExecutor(repository)

        executor.execute(AutomationCommand.AppendToNote(null, "GROCERIES", "", listOf("Eggs", "Bread"), true)).getOrThrow()
        assertEquals(listOf("Milk", "Eggs", "Bread"), repository.getNoteOnce(listId)!!.sortedChecklist.map { it.text })

        executor.execute(AutomationCommand.AppendToNote(textId, null, "Tuesday", emptyList(), true)).getOrThrow()
        assertEquals("Monday\nTuesday", repository.getNoteOnce(textId)!!.note.body)

        val created = executor.execute(AutomationCommand.AppendToNote(null, "Hardware", "", listOf("Nails"), true)).getOrThrow()
        assertEquals("Hardware", repository.getNoteOnce(created.noteId)!!.note.title)

        val missing = executor.execute(AutomationCommand.AppendToNote(null, "Nope", "x", emptyList(), createIfMissing = false))
        assertTrue(missing.isFailure)
    }

    // ---- Markdown export --------------------------------------------------------------------

    @Test
    fun `markdown has front matter, checklists, nested tags and attachment links`() = runTest {
        val tag = repository.ensureTagPath("Work/Big Projects")!!
        val id = repository.createNote(
            title = "Launch: \"plan\"",
            body = "Ship it",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Write docs", true), ChecklistSnapshotItem("Sub task", false, indentLevel = 1)),
            tagIds = listOf(tag.id),
        )
        repository.addAttachment(AttachmentEntity(id = "att1", noteId = id, type = AttachmentType.IMAGE, localPath = "/data/x/photo.JPG"))
        val details = repository.getNoteOnce(id)!!
        val md = MarkdownExporter.render(details, repository.getAllTagsOnce().associateBy { it.id }, utc)

        assertTrue(md.startsWith("---\ntitle: \"Launch: \\\"plan\\\"\"\n"))
        assertTrue(md.contains("tags:\n  - Work/Big-Projects\n"))
        assertTrue(md.contains("mykeep_id: $id"))
        assertTrue(md.contains("Ship it\n\n- [x] Write docs\n  - [ ] Sub task\n"))
        assertTrue(md.contains("![Image](attachments/att1.jpg)"))
        assertEquals("Launch plan", MarkdownExporter.baseName(details))
    }

    @Test
    fun `export plan keeps file names stable, dedupes clashes and removes stale files`() = runTest {
        val a = repository.createNote(title = "Ideas", body = "one")
        val b = repository.createNote(title = "Ideas", body = "two")
        repository.createNote(title = "Diary", body = "private", isLocked = true)
        val trashed = repository.createNote(title = "Old", body = "gone")
        repository.updateNoteFlags(listOf(trashed), isTrashed = true)

        val first = MarkdownExporter.plan(repository.getAllNotesOnce(), emptyList(), emptyMap(), includeArchived = true, timeZone = utc)
        val names = first.files.associate { it.noteId to it.fileName }
        assertEquals(setOf("Ideas.md", "Ideas (2).md"), names.values.toSet())
        assertEquals(2, first.files.size) // vault and trashed notes are never exported

        val index = first.files.associate { it.noteId to ExportIndexEntry(it.fileName, it.contentHash) }
        // Round trip through the index file format.
        assertEquals(index, MarkdownFolderSync.parseIndex(MarkdownFolderSync.encodeIndex(index)))

        // Rename the first note: its old file becomes stale, the other keeps its name.
        val noteA = repository.getNoteOnce(a)!!
        repository.saveNoteEdits(noteA.note.copy(title = "Better ideas"), noteA.sortedChecklist, recordVersion = false)
        val second = MarkdownExporter.plan(repository.getAllNotesOnce(), emptyList(), index, includeArchived = true, timeZone = utc)
        val names2 = second.files.associate { it.noteId to it.fileName }
        assertEquals("Better ideas.md", names2[a])
        assertEquals(names[b], names2[b])
        assertEquals(listOf(names[a]), second.staleFileNames)
    }

    // ---- Places -----------------------------------------------------------------------------

    @Test
    fun `places data survives a JSON round trip`() {
        val place = SavedPlace(name = "Corner shop", category = PlaceCategory.GROCERY, address = "1 Main St", latitude = 1.5, longitude = -2.25)
        val data = PlacesData(listOf(place), listOf(PlaceLink("n1", placeId = place.id), PlaceLink("n2", category = PlaceCategory.PHARMACY)))
        assertEquals(data, PlacesData.fromJson(data.toJson()))
        assertEquals(PlacesData(), PlacesData.fromJson("not json"))
    }

    @Test
    fun `arrival shows linked notes and grocery lists by name, but not finished or linked-elsewhere ones`() = runTest {
        val groceries = repository.createNote(title = "Weekly groceries", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Milk", false)))
        val done = repository.createNote(title = "Groceries (done)", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Eggs", true)))
        val party = repository.createNote(title = "Party supplies", body = "Balloons")
        val pharmacyList = repository.createNote(title = "Pharmacy", body = "Vitamins")
        val shoppingElsewhere = repository.createNote(title = "Shopping list for Costco", body = "Paper towels")

        val shop = SavedPlace(name = "Trader Joe's", category = PlaceCategory.GROCERY, address = "", latitude = 0.0, longitude = 0.0)
        val other = SavedPlace(name = "Costco", category = PlaceCategory.GROCERY, address = "", latitude = 1.0, longitude = 1.0)
        val data = PlacesData(
            places = listOf(shop, other),
            links = listOf(PlaceLink(party, placeId = shop.id), PlaceLink(shoppingElsewhere, placeId = other.id)),
        )
        val notes = repository.getAllNotesOnce()

        val shown = PlaceMatcher.notesForArrival(shop, data, notes, smartMatching = true).map { it.details.note.id }.toSet()
        assertEquals(setOf(groceries, party), shown)
        assertFalse(done in shown || pharmacyList in shown)

        val strict = PlaceMatcher.notesForArrival(shop, data, notes, smartMatching = false).map { it.details.note.id }
        assertEquals(listOf(party), strict)

        assertEquals(PlaceCategory.PHARMACY, PlaceMatcher.suggestCategory(repository.getNoteOnce(pharmacyList)!!))
        val arrival = PlaceMatcher.notesForArrival(shop, data, notes, true).first { it.details.note.id == groceries }
        assertEquals(listOf("Milk"), arrival.openItems)
    }

    // ---- Wear OS ----------------------------------------------------------------------------

    @Test
    fun `wear messages round trip`() {
        val lists = listOf(WearChecklist("n1", "Groceries", "GREEN", true, listOf(WearItem("i1", "Milk", false), WearItem("i2", "Eggs", true, 1))))
        assertEquals(lists, WearCodec.decodeChecklists(WearCodec.encodeChecklists(lists, 0L)))
        listOf(
            WearCommand.Toggle("n1", "i1", true),
            WearCommand.AddItem("n1", "Bread"),
            WearCommand.NewNote("Call mum"),
            WearCommand.RequestSync,
        ).forEach { assertEquals(it, WearCodec.decodeCommand(WearCodec.encodeCommand(it))) }
        assertEquals(null, WearCodec.decodeCommand("{\"type\":\"explode\"}"))
    }

    @Test
    fun `watch gets active checklists only and its changes reach the notes`() = runTest {
        val list = repository.createNote(title = "Groceries", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("Milk", false)))
        repository.createNote(title = "Secret", noteType = NoteType.CHECKLIST, checklistItems = listOf(ChecklistSnapshotItem("x", false)), isLocked = true)
        repository.createNote(title = "Plain", body = "text")

        val forWatch = WearBridge.checklistsForWatch(repository.getAllNotesOnce())
        assertEquals(listOf("Groceries"), forWatch.map { it.title })

        val itemId = forWatch.single().items.single().id
        assertTrue(WearBridge.apply(repository, WearCommand.Toggle(list, itemId, true)))
        assertFalse(WearBridge.apply(repository, WearCommand.Toggle(list, itemId, true))) // already ticked
        assertTrue(repository.getNoteOnce(list)!!.sortedChecklist.single().isChecked)

        assertTrue(WearBridge.apply(repository, WearCommand.AddItem(list, "Bread")))
        assertEquals(listOf("Milk", "Bread"), repository.getNoteOnce(list)!!.sortedChecklist.map { it.text })

        assertTrue(WearBridge.apply(repository, WearCommand.NewNote("Call the plumber")))
        assertNotNull(repository.getAllNotesOnce().firstOrNull { it.note.body == "Call the plumber" })
    }
}
