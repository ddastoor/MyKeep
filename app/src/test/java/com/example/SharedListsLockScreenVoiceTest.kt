package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.ALL_MIGRATIONS
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.data.sharing.DrivePermissionRequest
import com.example.data.sharing.SharedChecklistMerge
import com.example.data.sharing.SharedChecklistSync
import com.example.data.sharing.SharedListDocument
import com.example.data.sharing.SharedListDriveApi
import com.example.data.sharing.SharedListDriveFile
import com.example.data.sharing.SharedListItem
import com.example.integrations.LockScreenNotes
import com.example.ui.voiceTranscriptText
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** In-memory stand-in for Drive: one JSON file per id, plus the permissions granted on it. */
private class FakeSharedListDriveApi : SharedListDriveApi {
    val files = mutableMapOf<String, String>()
    val permissions = mutableListOf<Pair<String, String>>()
    private var nextId = 1

    override suspend fun create(
        bearer: String,
        metadata: MultipartBody.Part,
        media: MultipartBody.Part,
        uploadType: String,
        fields: String,
    ): Response<SharedListDriveFile> {
        val id = "sharedFile00${nextId++}"
        files[id] = Buffer().also { media.body.writeTo(it) }.readUtf8()
        return Response.success(SharedListDriveFile(id))
    }

    override suspend fun download(bearer: String, fileId: String, alt: String): Response<ResponseBody> {
        val text = files[fileId] ?: return Response.error(404, "missing".toResponseBody())
        return Response.success(text.toResponseBody("application/json".toMediaType()))
    }

    override suspend fun update(
        bearer: String,
        fileId: String,
        content: RequestBody,
        uploadType: String,
    ): Response<SharedListDriveFile> {
        files[fileId] = Buffer().also { content.writeTo(it) }.readUtf8()
        return Response.success(SharedListDriveFile(fileId))
    }

    override suspend fun addPermission(
        bearer: String,
        fileId: String,
        permission: DrivePermissionRequest,
        sendEmail: Boolean,
        message: String,
    ): Response<ResponseBody> {
        permissions.add(fileId to permission.emailAddress)
        return Response.success("{}".toResponseBody())
    }
}

private typealias Response<T> = retrofit2.Response<T>

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SharedListsLockScreenVoiceTest {

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository
    private val docAdapter = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        .adapter(SharedListDocument::class.java)

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NotesRepository(db.dao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun item(id: String, text: String, checked: Boolean = false) = SharedListItem(id, text, checked)

    @Test
    fun `merge keeps both sides' edits, additions and deletions`() {
        val base = listOf(item("a", "Milk"), item("b", "Eggs"), item("c", "Bread"), item("d", "Jam"))
        // This phone ticks Milk, deletes Bread and adds Coffee after Eggs.
        val local = listOf(item("a", "Milk", true), item("b", "Eggs"), item("x", "Coffee"), item("d", "Jam"))
        // The other phone renames Eggs, deletes Jam and adds Apples at the end.
        val remote = listOf(item("a", "Milk"), item("b", "Free-range eggs"), item("c", "Bread"), item("y", "Apples"))

        val merged = SharedChecklistMerge.mergeItems(base, local, remote)

        assertEquals(
            listOf(
                item("a", "Milk", true),
                item("b", "Free-range eggs"),
                item("x", "Coffee"),
                item("y", "Apples"),
            ),
            merged,
        )
    }

    @Test
    fun `merge keeps an item one side deleted if the other side changed it`() {
        val base = listOf(item("a", "Milk"))
        val local = emptyList<SharedListItem>()
        val remote = listOf(item("a", "Milk", checked = true))
        assertEquals(remote, SharedChecklistMerge.mergeItems(base, local, remote))
        assertEquals(remote, SharedChecklistMerge.mergeItems(base, remote, local))
    }

    @Test
    fun `merge combines different fields changed on the same item`() {
        val base = listOf(item("a", "Milk"))
        val local = listOf(item("a", "Oat milk"))
        val remote = listOf(item("a", "Milk", checked = true))
        assertEquals(listOf(item("a", "Oat milk", true)), SharedChecklistMerge.mergeItems(base, local, remote))
    }

    @Test
    fun `Drive links and bare ids are both accepted when joining`() {
        val id = "1AbCdEfGhIjKlMnOpQrStUv"
        assertEquals(id, SharedChecklistMerge.parseDriveFileId("https://drive.google.com/file/d/$id/view?usp=sharing"))
        assertEquals(id, SharedChecklistMerge.parseDriveFileId("https://drive.google.com/open?id=$id"))
        assertEquals(id, SharedChecklistMerge.parseDriveFileId("  $id "))
        assertNull(SharedChecklistMerge.parseDriveFileId("not a link"))
    }

    @Test
    fun `a list shared from one phone syncs edits both ways with a phone that joined it`() = runTest {
        val drive = FakeSharedListDriveApi()
        val owner = SharedChecklistSync(db.dao(), drive)

        val noteId = repository.createNote(
            title = "Groceries",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Milk", false), ChecklistSnapshotItem("Eggs", false)),
        )
        val fileId = owner.startSharing(noteId, listOf("partner@example.com", "not-an-email"), "token").getOrThrow()
        assertEquals(listOf(fileId to "partner@example.com"), drive.permissions)
        assertEquals("partner@example.com", owner.getShared(noteId)!!.sharedWith)

        // The partner's phone (a separate database) joins the list.
        val partnerDb = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java).allowMainThreadQueries().build()
        try {
            val partner = SharedChecklistSync(partnerDb.dao(), drive)
            val partnerNoteId = partner.join("https://drive.google.com/file/d/$fileId/view", "token").getOrThrow()
            val joined = partnerDb.dao().getNoteByIdOnce(partnerNoteId)!!
            assertEquals("Groceries", joined.note.title)
            assertEquals(listOf("Milk", "Eggs"), joined.sortedChecklist.map { it.text })
            // Joining twice opens the same note.
            assertEquals(partnerNoteId, partner.join(fileId, "token").getOrThrow())

            // Partner ticks Milk; owner adds Coffee at the same time.
            val milk = joined.sortedChecklist.first()
            partnerDb.dao().replaceChecklistItems(
                partnerNoteId,
                joined.sortedChecklist.map { if (it.id == milk.id) it.copy(isChecked = true) else it },
            )
            val ownerNote = repository.getNoteOnce(noteId)!!
            repository.saveNoteEdits(
                ownerNote.note,
                ownerNote.sortedChecklist + ownerNote.sortedChecklist.first().copy(id = "coffee", text = "Coffee", isChecked = false),
                recordVersion = false,
            )
            assertTrue(owner.hasLocalChanges(owner.getShared(noteId)!!))

            partner.sync(partner.getShared(partnerNoteId)!!, "token").getOrThrow()
            assertTrue(owner.sync(owner.getShared(noteId)!!, "token").getOrThrow())
            partner.sync(partner.getShared(partnerNoteId)!!, "token").getOrThrow()

            val ownerItems = repository.getNoteOnce(noteId)!!.sortedChecklist.map { it.text to it.isChecked }
            val partnerItems = partnerDb.dao().getNoteByIdOnce(partnerNoteId)!!.sortedChecklist.map { it.text to it.isChecked }
            val expected = listOf("Milk" to true, "Eggs" to false, "Coffee" to false)
            assertEquals(expected, ownerItems)
            assertEquals(expected, partnerItems)
            assertEquals(expected, docAdapter.fromJson(drive.files[fileId]!!)!!.items.map { it.text to it.isChecked })
            assertFalse(owner.hasLocalChanges(owner.getShared(noteId)!!))
        } finally {
            partnerDb.close()
        }
    }

    @Test
    fun `lock screen text lists open items first and hides vault notes`() = runTest {
        val noteId = repository.createNote(
            title = "Shopping",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(
                ChecklistSnapshotItem("Milk", true),
                ChecklistSnapshotItem("Eggs", false),
                ChecklistSnapshotItem("Bread", false, indentLevel = 1),
            ),
        )
        val details = repository.getNoteOnce(noteId)!!
        assertEquals(listOf("☐ Eggs", "☐   Bread", "☑ Milk"), LockScreenNotes.renderLines(details))
        assertEquals("1 of 3 done", LockScreenNotes.summary(details))

        repository.setPinnedToLockScreen(noteId, true)
        assertEquals(listOf(noteId), db.dao().getLockScreenNotes().map { it.note.id })
        repository.updateNoteFlags(listOf(noteId), isTrashed = true)
        assertTrue(db.dao().getLockScreenNotes().isEmpty())
    }

    @Test
    fun `voice transcripts are stored per recording and feed search`() = runTest {
        val noteId = repository.createNote(title = "Voice Note")
        val att = AttachmentEntity(noteId = noteId, type = AttachmentType.VOICE, localPath = "/tmp/a.m4a")
        repository.addAttachment(att)
        repository.setAttachmentTranscript(att.id, "remember to book the dentist on Friday")
        val details = repository.getNoteOnce(noteId)!!
        assertTrue(voiceTranscriptText(details).contains("dentist"))
    }

    @Test
    fun `upgrading from version 1 keeps notes and fills voice transcripts`() {
        val name = "migration_test_${System.nanoTime()}.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { v1 ->
            v1.execSQL("CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `body` TEXT NOT NULL, `noteType` TEXT NOT NULL, `colorKey` TEXT NOT NULL, `isPinned` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, `isTrashed` INTEGER NOT NULL, `isLocked` INTEGER NOT NULL, `reminderTimeMillis` INTEGER, `locationName` TEXT, `locationAddress` TEXT, `locationLat` REAL, `locationLng` REAL, `locationRadiusMeters` REAL NOT NULL, `isGeofenceActive` INTEGER NOT NULL, `calendarEventId` INTEGER, `autoSyncCalendar` INTEGER NOT NULL, `sourceFingerprint` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `isDirty` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            v1.execSQL("CREATE TABLE IF NOT EXISTS `checklist_items` (`id` TEXT NOT NULL, `noteId` TEXT NOT NULL, `text` TEXT NOT NULL, `isChecked` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `indentLevel` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            v1.execSQL("CREATE INDEX IF NOT EXISTS `index_checklist_items_noteId` ON `checklist_items` (`noteId`)")
            v1.execSQL("CREATE TABLE IF NOT EXISTS `tags` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `parentId` TEXT, `colorHex` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            v1.execSQL("CREATE INDEX IF NOT EXISTS `index_tags_parentId` ON `tags` (`parentId`)")
            v1.execSQL("CREATE TABLE IF NOT EXISTS `note_tag_cross_ref` (`noteId` TEXT NOT NULL, `tagId` TEXT NOT NULL, PRIMARY KEY(`noteId`, `tagId`), FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            v1.execSQL("CREATE INDEX IF NOT EXISTS `index_note_tag_cross_ref_tagId` ON `note_tag_cross_ref` (`tagId`)")
            v1.execSQL("CREATE INDEX IF NOT EXISTS `index_note_tag_cross_ref_noteId` ON `note_tag_cross_ref` (`noteId`)")
            v1.execSQL("CREATE TABLE IF NOT EXISTS `attachments` (`id` TEXT NOT NULL, `noteId` TEXT NOT NULL, `type` TEXT NOT NULL, `localPath` TEXT NOT NULL, `caption` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            v1.execSQL("CREATE INDEX IF NOT EXISTS `index_attachments_noteId` ON `attachments` (`noteId`)")
            v1.execSQL("CREATE TABLE IF NOT EXISTS `note_versions` (`id` TEXT NOT NULL, `noteId` TEXT NOT NULL, `titleSnapshot` TEXT NOT NULL, `bodySnapshot` TEXT NOT NULL, `checklistJsonSnapshot` TEXT NOT NULL, `changeLabel` TEXT NOT NULL, `savedAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            v1.execSQL("CREATE INDEX IF NOT EXISTS `index_note_versions_noteId` ON `note_versions` (`noteId`)")
            v1.execSQL("CREATE TABLE IF NOT EXISTS `note_templates` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `category` TEXT NOT NULL, `defaultTitle` TEXT NOT NULL, `defaultBody` TEXT NOT NULL, `defaultNoteType` TEXT NOT NULL, `defaultChecklistJson` TEXT NOT NULL, `defaultColorKey` TEXT NOT NULL, `isBuiltIn` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            v1.execSQL("CREATE TABLE IF NOT EXISTS `cross_app_sync_logs` (`id` TEXT NOT NULL, `noteId` TEXT NOT NULL, `noteTitle` TEXT NOT NULL, `targetApp` TEXT NOT NULL, `status` TEXT NOT NULL, `details` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            v1.execSQL("INSERT INTO notes VALUES ('n1','Kept','body','TEXT','DEFAULT',0,0,0,0,NULL,NULL,NULL,NULL,NULL,150.0,0,NULL,0,NULL,1,1,0)")
            v1.execSQL("INSERT INTO attachments VALUES ('v1','n1','VOICE','/x.m4a','call the plumber','audio/mp4',1000,1)")
            v1.version = 1
        }

        val migrated = Room.databaseBuilder(context, MyKeepDatabase::class.java, name)
            .addMigrations(*ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            runTest {
                val note = migrated.dao().getNoteByIdOnce("n1")!!
                assertEquals("Kept", note.note.title)
                assertFalse(note.note.pinnedToLockScreen)
                assertEquals("call the plumber", note.attachments.single().transcript)
                assertTrue(migrated.dao().getSharedChecklists().isEmpty())
            }
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }
}
