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
import com.example.data.remote.DriveAutoSync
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
import kotlinx.coroutines.cancel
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
    /** Fails only downloads of the notes file, like a flaky connection mid-sync. */
    var failNotesDownloadWithCode: Int? = null
    /** Simulates a stalled cellular connection on listFiles or media sync. */
    var listDelayMs: Long = 0L
    var mediaDelayMs: Long = 0L
    var userInfoEmail: String? = null
    var storedFileId: String? = null
    var storedContent: String? = null
    var createCalls = 0
    var updateCalls = 0
    /** Media files in the appDataFolder, by file name. */
    val media = linkedMapOf<String, ByteArray>()

    override suspend fun getUserInfo(bearerToken: String): Response<com.example.data.remote.GoogleUserInfoResponse> {
        return userInfoEmail?.let { Response.success(com.example.data.remote.GoogleUserInfoResponse(email = it)) }
            ?: Response.error(404, "none".toResponseBody())
    }

    override suspend fun listFiles(
        bearerToken: String,
        spaces: String,
        query: String,
        fields: String,
    ): Response<DriveFileListResponse> {
        if (listDelayMs > 0) kotlinx.coroutines.delay(listDelayMs)
        failWithCode?.let { return Response.error(it, "err".toResponseBody()) }
        val files = storedFileId?.let { listOf(DriveFileItem(id = it, name = "mykeep_vault.json")) } ?: emptyList()
        return Response.success(DriveFileListResponse(files))
    }

    override suspend fun listFilesPage(
        bearerToken: String,
        query: String,
        pageToken: String?,
        spaces: String,
        fields: String,
        pageSize: Int,
    ): Response<DriveFileListResponse> {
        if (mediaDelayMs > 0) kotlinx.coroutines.delay(mediaDelayMs)
        failWithCode?.let { return Response.error(it, "err".toResponseBody()) }
        // Two files per page, to exercise paging.
        val all = media.keys.filter { query.contains("mykeep_media_") && it.startsWith("mykeep_media_") }
        val from = pageToken?.toInt() ?: 0
        val page = all.drop(from).take(2).map { DriveFileItem(id = "media:$it", name = it) }
        val next = if (from + 2 < all.size) (from + 2).toString() else null
        return Response.success(DriveFileListResponse(page, next))
    }

    override suspend fun downloadFile(
        bearerToken: String,
        fileId: String,
        alt: String,
    ): Response<ResponseBody> {
        failWithCode?.let { return Response.error(it, "err".toResponseBody()) }
        if (fileId.startsWith("media:")) {
            val bytes = media[fileId.removePrefix("media:")] ?: return Response.error(404, "gone".toResponseBody())
            return Response.success(bytes.toResponseBody("application/octet-stream".toMediaType()))
        }
        failNotesDownloadWithCode?.let { return Response.error(it, "err".toResponseBody()) }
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
        val meta = Buffer().also { metadata.body.writeTo(it) }.readUtf8()
        val buf = Buffer()
        media.body.writeTo(buf)
        val mediaName = Regex("\"name\":\"(mykeep_media_[^\"]+)\"").find(meta)?.groupValues?.get(1)
        if (mediaName != null) {
            this.media[mediaName] = buf.readByteArray()
            return Response.success(DriveFileItem(id = "media:$mediaName", name = mediaName))
        }
        createCalls++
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

    override suspend fun deleteFile(
        bearerToken: String,
        fileId: String,
    ): Response<Unit> {
        failWithCode?.let { return Response.error(it, "err".toResponseBody()) }
        if (fileId == storedFileId) {
            storedFileId = null
            storedContent = null
        }
        return Response.success(Unit)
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
    fun `backup test-restore counts notes and the recovery kit travels with the vault key`() = runTest {
        repository.createNote(title = "One", body = "a")
        repository.createNote(title = "Two", body = "b")
        val key = prefsRepo.setVaultPin("2468")
        val code = prefsRepo.createVaultRecovery(key)
        val manager = GoogleDriveSyncManager(repository, prefsRepo, FakeGoogleDriveApi())
        val json = manager.exportLocalBundleJson()
        val stats = manager.testRestore(json)!!
        assertEquals(2, stats.notes)
        assertTrue(com.example.domain.BackupSchedule.verdict(stats, 2).ok)
        assertEquals(null, manager.testRestore("{not json"))

        // Another device that already has the vault key picks up the kit, and the code opens the vault there.
        val otherStore = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            produceFile = { File(tempDir, "other.preferences_pb") }
        )
        val otherPrefs = UserPreferencesRepository(otherStore)
        val otherDb = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java).allowMainThreadQueries().build()
        try {
            GoogleDriveSyncManager(NotesRepository(otherDb.dao()), otherPrefs, FakeGoogleDriveApi()).mergeRemoteBundleJson(json)
            assertTrue(otherPrefs.preferencesFlow.first().vaultRecoveryCreatedAt > 0)
            val recovered = otherPrefs.recoverVault(code, "1357")
            assertNotNull(recovered)
            assertTrue(recovered!!.encoded.contentEquals(key.encoded))
            assertTrue(otherPrefs.verifyVaultPin("1357"))
            assertEquals(null, otherPrefs.recoverVault(com.example.data.vault.VaultRecovery.newCode(), "1111"))
        } finally {
            otherDb.close()
        }
    }

    @Test
    fun `notes come back from Drive after the app is reinstalled`() = runTest {
        val fakeApi = FakeGoogleDriveApi()
        val first = GoogleDriveSyncManager(repository, prefsRepo, fakeApi)
        repository.createNote(title = "Imported from Keep", body = "Takeout note")
        repository.createNote(title = "Second", body = "Also imported")
        assertTrue(first.syncWithGoogleDrive("token") is DriveSyncStatus.Synced)

        // Reinstall: an empty database and fresh settings, same Google account.
        val freshDb = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val freshRepo = NotesRepository(freshDb.dao())
            val freshPrefs = UserPreferencesRepository(
                PreferenceDataStoreFactory.create(
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                    produceFile = { File(tempDir, "fresh.preferences_pb") },
                )
            )
            val afterReinstall = GoogleDriveSyncManager(freshRepo, freshPrefs, fakeApi)
            assertTrue(afterReinstall.syncWithGoogleDrive("token") is DriveSyncStatus.Synced)
            val titles = freshRepo.getAllNotesOnce().map { it.note.title }.toSet()
            assertEquals(setOf("Imported from Keep", "Second"), titles)
            assertTrue(fakeApi.storedContent!!.contains("Imported from Keep"))
        } finally {
            freshDb.close()
        }
    }

    @Test
    fun `a sync that can't read Drive's notes never overwrites them`() = runTest {
        val fakeApi = FakeGoogleDriveApi()
        val syncManager = GoogleDriveSyncManager(repository, prefsRepo, fakeApi)
        repository.createNote(title = "Saved in Drive", body = "keep me")
        assertTrue(syncManager.syncWithGoogleDrive("token") is DriveSyncStatus.Synced)
        val saved = fakeApi.storedContent

        // A fresh install with an empty database whose download fails must not upload "nothing".
        val emptyDb = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val emptyDevice = GoogleDriveSyncManager(NotesRepository(emptyDb.dao()), prefsRepo, fakeApi)
            fakeApi.failNotesDownloadWithCode = 503
            assertTrue(emptyDevice.syncWithGoogleDrive("token") is DriveSyncStatus.Error)
            assertEquals(saved, fakeApi.storedContent)
            assertEquals(0, fakeApi.updateCalls)

            // Unreadable contents are left alone too.
            fakeApi.failNotesDownloadWithCode = null
            fakeApi.storedContent = "{not json"
            assertTrue(emptyDevice.syncWithGoogleDrive("token") is DriveSyncStatus.Error)
            assertEquals("{not json", fakeApi.storedContent)
            assertEquals(0, fakeApi.updateCalls)
        } finally {
            emptyDb.close()
        }
    }

    @Test
    fun `automatic sync uploads an edit on its own and retries after a failure`() = kotlinx.coroutines.runBlocking {
        val fakeApi = FakeGoogleDriveApi()
        val syncManager = GoogleDriveSyncManager(repository, prefsRepo, fakeApi)
        syncManager.setAccessToken("token")
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Default)
        suspend fun waitFor(what: String, check: suspend () -> Boolean) {
            val until = System.currentTimeMillis() + 20_000
            while (!check()) {
                if (System.currentTimeMillis() > until) throw AssertionError("Timed out waiting for $what")
                kotlinx.coroutines.delay(100)
            }
        }
        try {
            fakeApi.failWithCode = 503 // Drive is unavailable for the first attempt.
            DriveAutoSync(scope, context, syncManager, repository, prefsRepo).start()
            // No tap on Sync Now: an edit is enough.
            val id = repository.createNote(title = "Written on the bus", body = "no button needed")
            waitFor("the first automatic sync") { syncManager.syncStatus.value is DriveSyncStatus.Error }
            assertTrue(repository.getNoteOnce(id)!!.note.isDirty)
            fakeApi.failWithCode = null
            // The retry comes by itself a few seconds later. Wait for syncStatus too: Drive sync
            // clears isDirty before writing sync logs and publishing DriveSyncStatus.Synced.
            waitFor("the retry") {
                !repository.getNoteOnce(id)!!.note.isDirty && syncManager.syncStatus.value is DriveSyncStatus.Synced
            }
            assertTrue(fakeApi.storedContent!!.contains("Written on the bus"))
            assertTrue(syncManager.syncStatus.value is DriveSyncStatus.Synced)
        } finally {
            job.cancel()
            job.join()
        }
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
    fun `Drive sync carries images, voice notes, deletions and tag ids between devices`() = runTest {
        val fakeApi = FakeGoogleDriveApi()
        val attachmentsDir = File(tempDir, "attachments").apply { mkdirs() }
        val syncManager = GoogleDriveSyncManager(repository, prefsRepo, fakeApi, attachmentsDir)

        // This device: a note with a photo, and a note that the other device deleted for good.
        val photoNote = repository.createNote(title = "Receipt", body = "Lunch")
        val photo = File(attachmentsDir, "img_1.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        repository.addAttachment(
            com.example.data.local.AttachmentEntity(
                id = "att_photo", noteId = photoNote, type = AttachmentType.IMAGE,
                localPath = photo.path, mimeType = "image/png", createdAt = 5,
            )
        )
        val goneNote = repository.createNote(title = "Old list", body = "delete me")
        assertTrue(syncManager.syncWithGoogleDrive("token") is DriveSyncStatus.Synced)
        assertTrue(fakeApi.media["mykeep_media_att_photo"]!!.contentEquals(byteArrayOf(1, 2, 3, 4)))
        val uploaded = fakeApi.storedContent!!
        assertTrue(uploaded.contains("\"schemaVersion\":2"))
        assertTrue(uploaded.contains("\"att_photo\""))

        // The other device (the web app) adds a voice note under a tag, and deletes "Old list".
        val later = System.currentTimeMillis() + 60_000
        fakeApi.media["mykeep_media_att_voice"] = byteArrayOf(9, 8, 7)
        fakeApi.media["mykeep_media_unused_1"] = byteArrayOf(0)
        fakeApi.media["mykeep_media_unused_2"] = byteArrayOf(0)
        fakeApi.storedContent = """
            {
              "schemaVersion": 2,
              "tags": [{"id": "t_web", "name": "Errands", "colorHex": 4282280796, "createdAt": 100}],
              "notes": [{
                "id": "web_note", "title": "Call the plumber", "body": "", "noteType": "TEXT",
                "colorKey": "DEFAULT", "isPinned": false, "isArchived": false, "isTrashed": false,
                "isLocked": false, "createdAt": 1000, "updatedAt": $later, "tagIds": ["t_web"],
                "checklist": [], "recurrenceRule": "WEEKLY:1",
                "attachments": [{"id": "att_voice", "type": "VOICE", "mimeType": "audio/mp4",
                  "durationMs": 3000, "createdAt": 2000, "transcript": "call him"}]
              }],
              "deletedNotes": [{"id": "$goneNote", "deletedAt": $later}]
            }
        """.trimIndent()

        val result = syncManager.syncWithGoogleDrive("token")
        assertTrue(result is DriveSyncStatus.Synced)
        assertEquals(null, repository.getNoteOnce(goneNote))
        val webNote = repository.getNoteOnce("web_note")!!
        assertEquals(listOf("t_web"), webNote.tags.map { it.id })
        assertEquals("WEEKLY:1", webNote.note.recurrenceRule)
        assertEquals(later, webNote.note.updatedAt)
        val voice = webNote.attachments.single()
        assertEquals("call him", voice.transcript)
        assertTrue(File(voice.localPath).readBytes().contentEquals(byteArrayOf(9, 8, 7)))
        assertTrue(voice.localPath.endsWith(".m4a"))
        // The deletion is passed on, so a third device deletes the note too.
        assertTrue(fakeApi.storedContent!!.contains(goneNote))
        assertEquals(setOf(goneNote), prefsRepo.syncTombstones().keys)

        // A note deleted here is announced the same way.
        prefsRepo.addSyncTombstones(listOf(photoNote))
        repository.deleteNotePermanently(photoNote)
        syncManager.syncWithGoogleDrive("token")
        assertTrue(fakeApi.storedContent!!.contains("\"id\":\"$photoNote\",\"deletedAt\""))
        assertEquals(null, repository.getNoteOnce(photoNote))
    }

    @Test
    fun `an older bundle without the new fields keeps local recurrence and attachments`() = runTest {
        val syncManager = GoogleDriveSyncManager(repository, prefsRepo, FakeGoogleDriveApi())
        val id = repository.createNote(title = "Weekly", body = "")
        repository.addAttachment(
            com.example.data.local.AttachmentEntity(id = "keep_me", noteId = id, type = AttachmentType.IMAGE, localPath = "/x.png")
        )
        db.dao().upsertNote(repository.getNoteOnce(id)!!.note.copy(recurrenceRule = "DAILY:1"))
        val newer = System.currentTimeMillis() + 60_000
        syncManager.mergeRemoteBundleJson(
            """{"schemaVersion":1,"tags":[],"notes":[{"id":"$id","title":"Weekly (edited)","body":"",
            "noteType":"TEXT","colorKey":"DEFAULT","isPinned":false,"isArchived":false,"isTrashed":false,
            "isLocked":false,"createdAt":1,"updatedAt":$newer}]}"""
        )
        val note = repository.getNoteOnce(id)!!
        assertEquals("Weekly (edited)", note.note.title)
        assertEquals("DAILY:1", note.note.recurrenceRule)
        assertEquals(listOf("keep_me"), note.attachments.map { it.id })
    }

    @Test
    fun `the prompt library travels with Drive sync and the newer copy wins`() = runTest {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val library = com.example.ai.PromptLibraryStore(ctx.getSharedPreferences("plib_sync_test", android.content.Context.MODE_PRIVATE))
        val syncManager = GoogleDriveSyncManager(repository, prefsRepo, FakeGoogleDriveApi(), promptLibrary = library)
        // Never edited: left out of the bundle, so another device's library isn't overwritten.
        assertTrue(!syncManager.exportLocalBundleJson().contains("promptLibrary"))
        // The web app's library (with a malformed entry, which is dropped).
        syncManager.mergeRemoteBundleJson(
            """{"schemaVersion":2,"tags":[],"notes":[],"promptLibrary":{"updatedAt":100,
            "groups":[{"id":"g1","name":"Work"},{"id":null,"name":"x"}],
            "prompts":[{"id":"p1","groupId":"g1","text":"List my work tasks"},{"id":"p2","groupId":"gone","text":"x"}],
            "hidden":["Show my pinned notes"]}}"""
        )
        val groups = com.example.ai.PromptLibrary.resolve(library.current)
        assertEquals(listOf("List my work tasks"), groups.last().prompts.map { it.text })
        assertEquals("Work", groups.last().name)
        assertTrue(groups.first { it.id == "find" }.prompts.none { it.text == "Show my pinned notes" })
        // An older copy, or a bundle without a library, changes nothing.
        syncManager.mergeRemoteBundleJson("""{"schemaVersion":2,"tags":[],"notes":[],"promptLibrary":{"updatedAt":50,"groups":[],"prompts":[],"hidden":[]}}""")
        syncManager.mergeRemoteBundleJson("""{"schemaVersion":2,"tags":[],"notes":[]}""")
        assertEquals(100L, library.current.updatedAt)
        // An edit here is newer and goes out with the next sync.
        library.addPrompt("plan", "Plan my Saturday")
        assertTrue(library.current.updatedAt > 100L)
        assertTrue(syncManager.exportLocalBundleJson().contains("Plan my Saturday"))
    }

    @Test
    fun `prompt library edits make own groups and presets, and hide or replace built-ins`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = ctx.getSharedPreferences("plib_edit_test", android.content.Context.MODE_PRIVATE)
        val store = com.example.ai.PromptLibraryStore(prefs)
        val g = store.addGroup("  Home ")
        val p = store.addPrompt(g, "Make a cleaning rota")
        store.editPrompt(p, "Make a weekly cleaning rota", g)
        store.replaceBuiltIn("What's due today or overdue?", "plan", "What's due today?")
        store.hideBuiltIn("Show my pinned notes")
        var groups = com.example.ai.PromptLibrary.resolve(store.current)
        assertEquals("Home", groups.last().name)
        assertEquals(listOf("Make a weekly cleaning rota"), groups.last().prompts.map { it.text })
        val plan = groups.first { it.id == "plan" }
        assertTrue(plan.prompts.none { it.text == "What's due today or overdue?" })
        assertEquals("What's due today?", plan.prompts.last().text)
        assertEquals(2, com.example.ai.PromptLibrary.hiddenBuiltIns(store.current).size)
        // Kept on the phone.
        assertEquals(store.current, com.example.ai.PromptLibraryStore(prefs).current)
        store.showBuiltIn("Show my pinned notes")
        store.deleteGroup(g)
        groups = com.example.ai.PromptLibrary.resolve(store.current)
        assertTrue(groups.none { it.name == "Home" })
        assertTrue(store.current.prompts.none { it.groupId == g })
        assertEquals(1, com.example.ai.PromptLibrary.hiddenBuiltIns(store.current).size)
        store.showAllBuiltIns()
        assertTrue(store.current.hidden.isEmpty())
    }

    @Test
    fun `shared-list links travel with Drive sync and a stop on one device stops the others`() = runTest {
        val syncManager = GoogleDriveSyncManager(repository, prefsRepo, FakeGoogleDriveApi())
        val id = repository.createNote(title = "Groceries", body = "", noteType = com.example.data.local.NoteType.CHECKLIST)
        // The web app shared this list.
        syncManager.mergeRemoteBundleJson(
            """{"schemaVersion":2,"tags":[],"notes":[],
            "sharedLists":[{"noteId":"$id","fileId":"file_abc_123456","isOwner":true,"sharedWith":"a@example.com"}]}"""
        )
        val sharing = repository.createSharedChecklistSync()
        val link = sharing.getShared(id)!!
        assertEquals("file_abc_123456", link.driveFileId)
        assertTrue(link.isOwner)
        assertEquals("a@example.com", link.sharedWith)
        assertTrue(syncManager.exportLocalBundleJson().contains("\"fileId\":\"file_abc_123456\""))
        // An older app's bundle says nothing about shared lists: the link stays.
        syncManager.mergeRemoteBundleJson("""{"schemaVersion":2,"tags":[],"notes":[]}""")
        assertEquals("file_abc_123456", sharing.getShared(id)?.driveFileId)
        // The web app stopped syncing it.
        syncManager.mergeRemoteBundleJson(
            """{"schemaVersion":2,"tags":[],"notes":[],"sharedLists":[],
            "stoppedSharedLists":[{"id":"file_abc_123456","deletedAt":${System.currentTimeMillis()}}]}"""
        )
        assertEquals(null, sharing.getShared(id))
        assertTrue(prefsRepo.stoppedSharedLists().containsKey("file_abc_123456"))
        assertTrue(repository.getNoteOnce(id) != null)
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

    @Test
    fun `Drive sync times out cleanly on stalled cellular, marks notes Synced before slow media, and resolves email via userinfo`() = kotlinx.coroutines.runBlocking {
        val mediaDir = File(tempDir, "media_timeout_test").apply { mkdirs() }
        val fakeApi = FakeGoogleDriveApi()
        val syncManager = GoogleDriveSyncManager(repository, prefsRepo, fakeApi, attachmentsDir = mediaDir)
        syncManager.noteSyncTimeoutMs = 150L
        syncManager.mediaSyncTimeoutMs = 120L

        val noteId = repository.createNote(title = "Cellular note", body = "Written on 4G")
        val photo = File(mediaDir, "big.jpg").apply { writeBytes(ByteArray(32) { 1 }) }
        repository.addAttachment(
            com.example.data.local.AttachmentEntity(
                noteId = noteId,
                type = com.example.data.local.AttachmentType.IMAGE,
                localPath = photo.path,
                mimeType = "image/jpeg",
            )
        )

        // 1. A stalled Drive request exits Syncing into Error cleanly (never stuck on Syncing) and frees the mutex.
        fakeApi.listDelayMs = 5_000L
        val timedOut = syncManager.syncWithGoogleDrive("token_1")
        assertTrue("Expected timeout Error, got $timedOut", timedOut is DriveSyncStatus.Error)
        assertTrue((timedOut as DriveSyncStatus.Error).message.contains("timed out", ignoreCase = true))
        assertTrue(syncManager.syncStatus.value is DriveSyncStatus.Error)

        // 2. When notes succeed but media sync stalls, notes still report Synced, email resolves via userinfo, and media obeys its budget.
        fakeApi.listDelayMs = 0L
        fakeApi.mediaDelayMs = 5_000L
        fakeApi.userInfoEmail = "dd@example.com"
        val start = System.currentTimeMillis()
        val ok = syncManager.syncWithGoogleDrive("token_1")
        val elapsed = System.currentTimeMillis() - start
        assertTrue("Expected Synced even if media timed out, got $ok", ok is DriveSyncStatus.Synced)
        assertTrue("Expected syncStatus to be Synced, not stuck Syncing", syncManager.syncStatus.value is DriveSyncStatus.Synced)
        assertTrue("Expected media budget to cap hang, elapsed=${elapsed}ms", elapsed < 2_500L)
        assertEquals("dd@example.com", syncManager.signedInEmail)
        assertEquals("dd@example.com", prefsRepo.preferencesFlow.first().signedInEmail)

        val logs = repository.syncLogsFlow.first()
        assertTrue("Expected Failed sync log for timeout", logs.any { it.status == "Failed" && it.details.contains("timed out", ignoreCase = true) })
        assertTrue("Expected Synced log with duration", logs.any { it.status == "Synced" && it.details.contains("s)") })
        assertTrue("Expected Deferred media log when media timed out", logs.any { it.status == "Deferred" && it.noteTitle == "Media sync" })
    }

    @Test
    fun `merging duplicates and smart-merging deduplicate identical attachment files and link previews`() = runTest {
        val sameBytes = byteArrayOf(10, 20, 30, 40, 50)
        val otherBytes = byteArrayOf(99, 88, 77)
        val imgA = File(tempDir, "dup_a.jpg").apply { writeBytes(sameBytes) }
        val imgB = File(tempDir, "dup_b.jpg").apply { writeBytes(sameBytes) }
        val imgUnique = File(tempDir, "unique.jpg").apply { writeBytes(otherBytes) }

        // 1. Duplicates merge (mergeNotes): keeps primary's attachment + unique attachment from duplicate, skips byte-identical & link duplicates.
        val n1 = repository.createNote(title = "Receipts", body = "coffee 5")
        val n2 = repository.createNote(title = "Receipts", body = "coffee 5\ntea 3")
        repository.addAttachment(com.example.data.local.AttachmentEntity(noteId = n1, type = com.example.data.local.AttachmentType.IMAGE, localPath = imgA.path, mimeType = "image/jpeg"))
        repository.addAttachment(com.example.data.local.AttachmentEntity(noteId = n1, type = com.example.data.local.AttachmentType.LINK_PREVIEW, localPath = "https://example.com/menu", caption = "Menu"))
        repository.addAttachment(com.example.data.local.AttachmentEntity(noteId = n2, type = com.example.data.local.AttachmentType.IMAGE, localPath = imgB.path, mimeType = "image/jpeg"))
        repository.addAttachment(com.example.data.local.AttachmentEntity(noteId = n2, type = com.example.data.local.AttachmentType.IMAGE, localPath = imgUnique.path, mimeType = "image/jpeg"))
        repository.addAttachment(com.example.data.local.AttachmentEntity(noteId = n2, type = com.example.data.local.AttachmentType.LINK_PREVIEW, localPath = "https://example.com/menu", caption = "Menu"))

        assertNotNull(repository.mergeNotes(n1, listOf(n2)))
        val mergedPrimary = repository.getNoteOnce(n1)!!
        assertEquals(2, mergedPrimary.attachments.count { it.type == com.example.data.local.AttachmentType.IMAGE })
        assertEquals(1, mergedPrimary.attachments.count { it.type == com.example.data.local.AttachmentType.LINK_PREVIEW })

        // 2. Smart merge (mergeIntoNewNote): deduplicates identical attachments across combined notes.
        val s1 = repository.createNote(title = "Trip A", body = "flight")
        val s2 = repository.createNote(title = "Trip B", body = "hotel")
        repository.addAttachment(com.example.data.local.AttachmentEntity(noteId = s1, type = com.example.data.local.AttachmentType.IMAGE, localPath = imgA.path, mimeType = "image/jpeg"))
        repository.addAttachment(com.example.data.local.AttachmentEntity(noteId = s2, type = com.example.data.local.AttachmentType.IMAGE, localPath = imgB.path, mimeType = "image/jpeg"))
        repository.addAttachment(com.example.data.local.AttachmentEntity(noteId = s2, type = com.example.data.local.AttachmentType.IMAGE, localPath = imgUnique.path, mimeType = "image/jpeg"))

        val smartUndo = repository.mergeIntoNewNote(listOf(s1, s2), "Trip Combined", keepOriginals = false)
        assertNotNull(smartUndo)
        val smartMerged = repository.getNoteOnce(smartUndo!!.mergedNoteId)!!
        assertEquals(2, smartMerged.attachments.size)
    }

    @Test
    fun `DriveAutoSync pushes permanent deletions promptly and marks notes dirty on attachment removal and transcript updates`() = kotlinx.coroutines.runBlocking {
        val fakeApi = FakeGoogleDriveApi()
        val syncManager = GoogleDriveSyncManager(repository, prefsRepo, fakeApi)
        syncManager.setAccessToken("token_auto_del")

        val noteId = repository.createNote(title = "Voice memo", body = "Initial")
        val att = com.example.data.local.AttachmentEntity(
            noteId = noteId,
            type = com.example.data.local.AttachmentType.VOICE,
            localPath = File(tempDir, "memo.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }.path,
            mimeType = "audio/mp4",
        )
        repository.addAttachment(att)
        assertTrue(syncManager.syncWithGoogleDrive("token_auto_del") is DriveSyncStatus.Synced)
        assertFalse(repository.getNoteOnce(noteId)!!.note.isDirty)

        suspend fun waitFor(what: String, check: suspend () -> Boolean) {
            val until = System.currentTimeMillis() + 20_000
            while (!check()) {
                if (System.currentTimeMillis() > until) throw AssertionError("Timed out waiting for $what")
                kotlinx.coroutines.delay(100)
            }
        }
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            DriveAutoSync(scope, context, syncManager, repository, prefsRepo).start()
            // Give collectors a moment to subscribe before emitting local edits.
            kotlinx.coroutines.delay(150L)

            // 1. Transcript update marks parent note dirty and triggers auto-sync.
            val beforeTranscript = fakeApi.updateCalls
            repository.setAttachmentTranscript(att.id, "Buy crisp apples")
            assertTrue(repository.getNoteOnce(noteId)!!.note.isDirty)
            waitFor("transcript auto-sync") {
                fakeApi.updateCalls > beforeTranscript &&
                    !repository.getNoteOnce(noteId)!!.note.isDirty &&
                    syncManager.syncStatus.value is DriveSyncStatus.Synced
            }
            assertTrue(fakeApi.storedContent!!.contains("Buy crisp apples"))

            // 2. Removing attachment marks parent note dirty and triggers auto-sync.
            val beforeRemove = fakeApi.updateCalls
            repository.removeAttachment(att.id)
            assertTrue(repository.getNoteOnce(noteId)!!.note.isDirty)
            waitFor("attachment removal auto-sync") {
                fakeApi.updateCalls > beforeRemove &&
                    !repository.getNoteOnce(noteId)!!.note.isDirty &&
                    syncManager.syncStatus.value is DriveSyncStatus.Synced
            }
            assertFalse(fakeApi.storedContent!!.contains(att.id))

            // 3. Permanent deletion with ZERO dirty notes still triggers auto-sync via local tombstone event.
            val beforeDelete = fakeApi.updateCalls
            repository.deleteNotePermanently(noteId)
            prefsRepo.addSyncTombstones(listOf(noteId))
            waitFor("tombstone auto-sync") {
                fakeApi.updateCalls > beforeDelete &&
                    fakeApi.storedContent!!.contains(noteId) &&
                    fakeApi.storedContent!!.contains("deletedNotes") &&
                    syncManager.syncStatus.value is DriveSyncStatus.Synced
            }
            val afterDeleteUploads = fakeApi.updateCalls
            // Confirm setSyncTombstones inside sync merge does NOT trigger a sync loop.
            kotlinx.coroutines.delay(500L)
            assertEquals(afterDeleteUploads, fakeApi.updateCalls)
        } finally {
            job.cancel()
            job.join()
        }
    }

    @Test
    fun `autosave marks dirty without premature versions or mid-typing link rewrites, then explicit save records one version and rewrites links`() = runTest {
        val id = repository.createNote(title = "Old Title", body = "start")
        val linkerId = repository.createNote(title = "Index", body = "See [[Old Title]]")
        val initial = repository.getNoteOnce(id)!!

        // Debounced autosave persists draft & marks dirty, but creates no version and does not rewrite links mid-typing.
        repository.saveNoteEdits(
            note = initial.note.copy(title = "Half", body = "draft 1"),
            checklistItems = emptyList(),
            recordVersion = false,
            rewriteLinks = false,
        )
        val afterAuto = repository.getNoteOnce(id)!!
        assertEquals("Half", afterAuto.note.title)
        assertEquals("draft 1", afterAuto.note.body)
        assertTrue(afterAuto.note.isDirty)
        assertTrue(afterAuto.versions.isEmpty())
        assertEquals("See [[Old Title]]", repository.getNoteOnce(linkerId)!!.note.body)

        // Explicit save with forceVersion=true records ONE version and rewrites links using previousTitleForLinks.
        repository.saveNoteEdits(
            note = afterAuto.note.copy(title = "New Title", body = "draft 1"),
            checklistItems = emptyList(),
            recordVersion = true,
            versionLabel = "Switched to READ mode",
            forceVersion = true,
            rewriteLinks = true,
            previousTitleForLinks = "Old Title",
        )
        val afterCommit = repository.getNoteOnce(id)!!
        assertEquals(1, afterCommit.versions.size)
        assertEquals("New Title", afterCommit.versions.first().titleSnapshot)
        assertEquals("draft 1", afterCommit.versions.first().bodySnapshot)
        assertEquals("See [[New Title]]", repository.getNoteOnce(linkerId)!!.note.body)

        // Repeating explicit save with identical content never inserts a duplicate consecutive version.
        repository.saveNoteEdits(
            note = afterCommit.note,
            checklistItems = emptyList(),
            recordVersion = true,
            versionLabel = "Saved on exit",
            forceVersion = true,
            rewriteLinks = true,
            previousTitleForLinks = "New Title",
        )
        assertEquals(1, repository.getNoteOnce(id)!!.versions.size)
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
