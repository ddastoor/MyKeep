package com.example

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AttachmentType
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.DriveFileItem
import com.example.data.remote.DriveFileListResponse
import com.example.data.remote.DriveSyncStatus
import com.example.data.remote.GoogleDriveApi
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.domain.TakeoutImportEngine
import com.example.integrations.CrossAppSyncModule
import com.example.integrations.EntityType
import com.example.integrations.GeofenceBroadcastReceiver
import com.example.integrations.LocationReminderManager
import com.example.integrations.NotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import retrofit2.Response
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private class FakeGoogleDriveApi : GoogleDriveApi {
    var failWithCode: Int? = null
    var storedFileId: String? = null
    var storedContent: String? = null
    var createCalls = 0
    var updateCalls = 0

    override suspend fun listFiles(
        bearerToken: String,
        spaces: String,
        query: String,
        fields: String,
    ): Response<DriveFileListResponse> {
        failWithCode?.let { return Response.error(it, "err".toResponseBody()) }
        val files = storedFileId?.let { listOf(DriveFileItem(id = it, name = "mykeep_vault.json")) } ?: emptyList()
        return Response.success(DriveFileListResponse(files))
    }

    override suspend fun downloadFile(
        bearerToken: String,
        fileId: String,
        alt: String,
    ): Response<ResponseBody> {
        failWithCode?.let { return Response.error(it, "err".toResponseBody()) }
        val text = storedContent ?: "{}"
        return Response.success(text.toResponseBody("application/json".toMediaType()))
    }

    override suspend fun createMultipartFile(
        bearerToken: String,
        uploadType: String,
        metadata: MultipartBody.Part,
        media: MultipartBody.Part,
    ): Response<DriveFileItem> {
        failWithCode?.let { return Response.error(it, "err".toResponseBody()) }
        createCalls++
        val buf = Buffer()
        media.body.writeTo(buf)
        storedContent = buf.readUtf8()
        storedFileId = "drive_file_${createCalls}"
        return Response.success(DriveFileItem(id = storedFileId!!, name = "mykeep_vault.json"))
    }

    override suspend fun updateFileMedia(
        bearerToken: String,
        fileId: String,
        uploadType: String,
        content: RequestBody,
    ): Response<DriveFileItem> {
        failWithCode?.let { return Response.error(it, "err".toResponseBody()) }
        updateCalls++
        val buf = Buffer()
        content.writeTo(buf)
        storedContent = buf.readUtf8()
        return Response.success(DriveFileItem(id = fileId, name = "mykeep_vault.json"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MyKeepDomainAndSyncTest {

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var tempDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NotesRepository(db.dao())
        tempDir = File(context.cacheDir, "test_mykeep_${UUID.randomUUID()}").apply { mkdirs() }
        val dataStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            produceFile = { File(tempDir, "prefs.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(dataStore)
    }

    @After
    fun teardown() {
        db.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun `takeout ZIP importer imports Keep notes, hierarchical labels, attachments, and skips duplicates`() = runTest {
        val groceryJson = """
            {
              "title": "Weekend Groceries",
              "color": "GREEN",
              "isPinned": true,
              "isArchived": false,
              "isTrashed": false,
              "listContent": [
                {"text": "Avocados", "isChecked": true},
                {"text": "Sourdough", "isChecked": false}
              ],
              "labels": [{"name": "Home/Kitchen/Groceries"}],
              "createdTimestampUsec": 1700000000000000,
              "userEditedTimestampUsec": 1700000500000000
            }
        """.trimIndent()

        val archivedJson = """
            {
              "title": "Design Inspiration",
              "textContent": "Warm paper palette with terracotta ink.",
              "color": "BLUE",
              "isPinned": false,
              "isArchived": true,
              "isTrashed": false,
              "labels": [{"name": "Work/Design"}],
              "annotations": [{"url": "https://m3.material.io", "title": "Material 3"}],
              "attachments": [{"filePath": "sketch1.png", "mimetype": "image/png"}],
              "createdTimestampUsec": 1700001000000000
            }
        """.trimIndent()

        val trashedJson = """
            {
              "title": "Old Draft",
              "textContent": "Delete me",
              "isTrashed": true,
              "createdTimestampUsec": 1700002000000000
            }
        """.trimIndent()

        val zipBytes = buildZipBytes(
            mapOf(
                "Takeout/Keep/grocery.json" to groceryJson.toByteArray(),
                "Takeout/Keep/archived.json" to archivedJson.toByteArray(),
                "Takeout/Keep/trashed.json" to trashedJson.toByteArray(),
                "Takeout/Keep/sketch1.png" to byteArrayOf(1, 2, 3, 4, 5),
            )
        )

        val attachDir = File(tempDir, "attachments")
        val engine = TakeoutImportEngine(repository, attachDir)

        val firstSummary = engine.importZipStream(ByteArrayInputStream(zipBytes))
        assertEquals(3, firstSummary.importedNotes)
        assertEquals(0, firstSummary.skippedDuplicates)
        assertEquals(5, firstSummary.tagsCreated) // Home, Kitchen, Groceries, Work, Design
        assertEquals(1, firstSummary.attachmentsExtracted)
        assertTrue(firstSummary.errors.isEmpty())

        val allNotes = repository.getAllNotesOnce()
        val grocery = allNotes.first { it.note.title == "Weekend Groceries" }
        assertEquals(NoteType.CHECKLIST, grocery.note.noteType)
        assertEquals("GREEN", grocery.note.colorKey)
        assertTrue(grocery.note.isPinned)
        assertEquals(2, grocery.checklistItems.size)
        assertEquals("Groceries", grocery.tags.single().name)

        val archived = allNotes.first { it.note.title == "Design Inspiration" }
        assertTrue(archived.note.isArchived)
        assertTrue(archived.attachments.any { it.type == AttachmentType.LINK_PREVIEW && it.localPath == "https://m3.material.io" })
        assertTrue(archived.attachments.any { it.type == AttachmentType.IMAGE && File(it.localPath).exists() })

        // Re-importing the exact same ZIP skips all 3 as duplicates!
        val secondSummary = engine.importZipStream(ByteArrayInputStream(zipBytes))
        assertEquals(0, secondSummary.importedNotes)
        assertEquals(3, secondSummary.skippedDuplicates)
    }

    @Test
    fun `Google Drive AppData sync uploads local notes, merges remote updates, and handles 401 expiry`() = runTest {
        val fakeApi = FakeGoogleDriveApi()
        val syncManager = GoogleDriveSyncManager(repository, prefsRepo, fakeApi)

        val localId = repository.createNote(title = "Local Strategy", body = "Initial draft")
        val firstSync = syncManager.syncWithGoogleDrive("token_abc")
        assertTrue(firstSync is DriveSyncStatus.Synced)
        assertEquals(1, fakeApi.createCalls)
        assertNotNull(fakeApi.storedContent)
        assertFalse(repository.getNoteOnce(localId)!!.note.isDirty)

        // Simulate a second device pushing a brand new remote note to appDataFolder
        val remoteOnlyBundle = """
            {
              "schemaVersion": 1,
              "exportedAt": ${System.currentTimeMillis() + 10000},
              "tags": [{"id": "t_remote", "name": "SyncedTag", "parentId": null, "colorHex": 4282280796, "createdAt": 100}],
              "notes": [{
                "id": "remote_note_1",
                "title": "From Tablet",
                "body": "Synced via Google Drive appDataFolder",
                "noteType": "TEXT",
                "colorKey": "YELLOW",
                "isPinned": true,
                "isArchived": false,
                "isTrashed": false,
                "isLocked": false,
                "createdAt": 1000,
                "updatedAt": ${System.currentTimeMillis() + 50000},
                "tagIds": ["t_remote"],
                "checklist": []
              }]
            }
        """.trimIndent()
        fakeApi.storedContent = remoteOnlyBundle

        val secondSync = syncManager.syncWithGoogleDrive("token_abc")
        assertTrue(secondSync is DriveSyncStatus.Synced)
        val synced = secondSync as DriveSyncStatus.Synced
        assertEquals(1, synced.downloadedNotes)
        assertEquals(2, synced.uploadedNotes) // Merged local + remote
        assertEquals(1, fakeApi.updateCalls)
        assertNotNull(repository.getNoteOnce("remote_note_1"))

        // Simulate expired OAuth token (401)
        fakeApi.failWithCode = 401
        val expiredResult = syncManager.syncWithGoogleDrive("token_abc")
        assertTrue(expiredResult is DriveSyncStatus.Error)
        assertTrue((expiredResult as DriveSyncStatus.Error).message.contains("expired", ignoreCase = true))
    }

    @Test
    fun `hierarchical tags roll up note counts and safely promote children when parent is deleted`() = runTest {
        val leaf = repository.ensureTagPath("Work/Projects/Q4")!!
        val allTags = repository.getAllTagsOnce()
        val work = allTags.first { it.name == "Work" }
        val projects = allTags.first { it.name == "Projects" }

        repository.createNote(title = "Launch Plan", tagIds = listOf(leaf.id))
        val notes = repository.getAllNotesOnce()
        val tree = NotesRepository.buildTagTree(allTags, notes)
        val workNode = tree.single { it.tag.id == work.id }

        assertEquals(0, workNode.directNoteCount)
        assertEquals(1, workNode.totalNoteCount)
        assertEquals("Work › Projects › Q4", NotesRepository.breadcrumbForTag(leaf.id, allTags.associateBy { it.id }))

        // Delete middle tag "Projects" -> "Q4" should promote cleanly under "Work"
        repository.deleteTagSafely(projects.id)
        val updatedTags = repository.getAllTagsOnce()
        val updatedLeaf = updatedTags.first { it.id == leaf.id }
        assertEquals(work.id, updatedLeaf.parentId)
    }

    @Test
    fun `GPS location resolver, Geofence arrival notification, and Google Suite cross-app intents work cleanly`() = runTest {
        val locManager = LocationReminderManager(context)
        val resolved = locManager.resolveAddressOrCoordinates("37.4220, -122.0841")
        assertNotNull(resolved)
        assertEquals(37.4220, resolved!!.latitude, 0.0001)
        assertEquals(-122.0841, resolved.longitude, 0.0001)

        // Grant POST_NOTIFICATIONS runtime permission on API 36 so NotificationChannels posts the alert
        Shadows.shadowOf(context.applicationContext as android.app.Application)
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)

        // Trigger GeofenceBroadcastReceiver arrival alert and verify Android notification posted
        val receiver = GeofenceBroadcastReceiver()
        val arrivalIntent = Intent(context, GeofenceBroadcastReceiver::class.java).apply {
            putExtra(NotificationChannels.EXTRA_NOTE_ID, "note_geo_1")
            putExtra(NotificationChannels.EXTRA_NOTE_TITLE, "Pick up coffee beans")
            putExtra(NotificationChannels.EXTRA_PLACE_NAME, "Blue Bottle")
        }
        receiver.onReceive(context, arrivalIntent)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notifications = Shadows.shadowOf(nm).allNotifications
        assertTrue("Expected geofence arrival notification", notifications.isNotEmpty())
        val extras = notifications.last().extras
        assertTrue(extras.getString("android.title").orEmpty().contains("Blue Bottle"))
        assertTrue(extras.getString("android.text").orEmpty().contains("Pick up coffee beans"))

        // Verify Smart Entity extraction & Google Suite Intents
        val noteId = repository.createNote(
            title = "Client Visit",
            body = "Call 415-555-0199 or email alex@studio.io. Docs at https://example.com/brief near 37.7749, -122.4194",
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem("Bring mockups", false)),
        )
        val details = repository.getNoteOnce(noteId)!!

        val entities = CrossAppSyncModule.extractSmartEntities(details.note.body)
        assertTrue(entities.any { it.type == EntityType.PHONE })
        assertTrue(entities.any { it.type == EntityType.EMAIL && it.value == "alex@studio.io" })
        assertTrue(entities.any { it.type == EntityType.URL })
        assertTrue(entities.any { it.type == EntityType.COORDINATES })

        val calIntent = CrossAppSyncModule.buildCalendarInsertIntent(details)
        assertEquals(Intent.ACTION_INSERT, calIntent.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, calIntent.data)

        val alarmIntent = CrossAppSyncModule.buildClockAlarmIntent(details)
        assertEquals(AlarmClock.ACTION_SET_ALARM, alarmIntent.action)

        val mapsIntent = CrossAppSyncModule.buildGoogleMapsIntent("HQ", "1600 Amphitheatre", 37.422, -122.084)
        assertTrue(mapsIntent.dataString!!.startsWith("geo:37.422,-122.084"))

        val streetIntent = CrossAppSyncModule.buildGoogleStreetViewIntent(null, 37.422, -122.084)
        assertEquals("google.streetview:cbll=37.422,-122.084", streetIntent.dataString)

        val gmailIntent = CrossAppSyncModule.buildGmailIntent(details)
        assertTrue(gmailIntent.dataString!!.startsWith("mailto:"))

        val tasksIntent = CrossAppSyncModule.buildTaskManagerPushIntent(details)
        assertEquals(Intent.ACTION_SEND, tasksIntent.action)
        assertTrue(tasksIntent.getStringExtra(Intent.EXTRA_TEXT)!!.contains("Bring mockups"))
    }

    @Test
    fun `vault PIN uses salted hash verification and clears cleanly`() = runTest {
        assertFalse(prefsRepo.preferencesFlow.first().hasVaultPin)
        prefsRepo.setVaultPin("2580")
        assertTrue(prefsRepo.preferencesFlow.first().hasVaultPin)
        assertTrue(prefsRepo.verifyVaultPin("2580"))
        assertFalse(prefsRepo.verifyVaultPin("0000"))

        prefsRepo.clearVaultPin()
        assertFalse(prefsRepo.preferencesFlow.first().hasVaultPin)
    }

    private fun buildZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
