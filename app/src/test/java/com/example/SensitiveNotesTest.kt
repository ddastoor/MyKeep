package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.data.vault.SensitiveNotes
import com.example.data.vault.VaultCrypto
import com.example.data.vault.VaultSession
import com.example.integrations.LocationReminderManager
import com.example.domain.TakeoutImportEngine
import com.example.ui.MyKeepApp
import com.example.ui.MyKeepViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import javax.crypto.SecretKey

/** Sensitive notes: each with its own password and key, off by default, and reversible. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class SensitiveNotesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class Device(context: Context, dir: File) {
        val db: MyKeepDatabase = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries().build()
        val session = MutableStateFlow(VaultSession.State())
        val repo = NotesRepository(db.dao(), session)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefs = UserPreferencesRepository(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "${UUID.randomUUID()}.preferences_pb") })
        )
        val sync = GoogleDriveSyncManager(repo, prefs)

        fun openNote(id: String, key: SecretKey) { session.value = session.value.copy(noteKeys = session.value.noteKeys + (id to key)) }
        fun closeNote(id: String) { session.value = session.value.copy(noteKeys = session.value.noteKeys - id) }
        fun openVault(key: SecretKey?) { session.value = session.value.copy(unlocked = true, key = key) }
        fun close() { db.close(); scope.cancel() }
    }

    private lateinit var context: Context
    private lateinit var dir: File
    private lateinit var phone: Device

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "sensitive_${UUID.randomUUID()}").apply { mkdirs() }
        phone = Device(context, dir)
    }

    @After
    fun tearDown() {
        VaultSession.lock()
        phone.close()
        dir.deleteRecursively()
    }

    private suspend fun Device.note(title: String, body: String, item: String): String {
        val id = repo.createNote(
            title = title, body = body, noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem(item, false)),
        )
        val d = repo.getNoteOnce(id)!!
        repo.saveNoteEdits(d.note.copy(body = "$body."), d.sortedChecklist, recordVersion = true)
        repo.addAttachment(AttachmentEntity(noteId = id, type = AttachmentType.VOICE, localPath = "/v.m4a", transcript = "said $body"))
        return id
    }

    private suspend fun Device.storedText(id: String): String {
        val d = db.dao().getNoteByIdOnce(id)!!
        return (listOf(d.note.title, d.note.body) + d.checklistItems.map { it.text } +
            d.attachments.flatMap { listOf(it.caption, it.transcript) } +
            d.versions.flatMap { listOf(it.titleSnapshot, it.bodySnapshot, it.checklistJsonSnapshot) }).joinToString("\n")
    }

    @Test
    fun `a note protected with PBKDF2 is re-wrapped with Argon2id when opened, text and edit time untouched`() = runBlocking {
        val id = phone.note("Old secret", "pbkdf2 era", "item")
        // Protect it the way versions before Argon2id did: a bare salt and PBKDF2.
        val key = VaultCrypto.newVaultKey()
        val salt = VaultCrypto.newSalt()
        val legacy = SensitiveNotes.Protection("$salt|${VaultCrypto.wrapKey(key, VaultCrypto.deriveWrappingKey("correct horse", salt))}", key)
        assertTrue(phone.repo.setSensitivePassword(id, legacy))
        val before = phone.db.dao().getNoteByIdOnce(id)!!
        assertTrue(SensitiveNotes.needsRewrap(before.note.sensitiveKey!!))
        val textBefore = phone.storedText(id)

        assertNull(phone.repo.openSensitiveNote(id, "wrong horse"))
        assertEquals(before.note.sensitiveKey, phone.db.dao().getNoteByIdOnce(id)!!.note.sensitiveKey)
        val opened = phone.repo.openSensitiveNote(id, "correct horse")!!
        assertTrue(key.encoded.contentEquals(opened.encoded))

        val after = phone.db.dao().getNoteByIdOnce(id)!!
        assertTrue(after.note.sensitiveKey!!, after.note.sensitiveKey!!.startsWith("argon2id\$v=19\$m=19456,t=2,p=1\$"))
        assertFalse(SensitiveNotes.needsRewrap(after.note.sensitiveKey!!))
        assertEquals("edit time must not move", before.note.updatedAt, after.note.updatedAt)
        assertEquals(before.note.isDirty, after.note.isDirty)
        assertEquals("note text is never re-encrypted", textBefore, phone.storedText(id))

        // The new wrapping opens the same note.
        val again = phone.repo.openSensitiveNote(id, "correct horse")!!
        phone.openNote(id, again)
        assertEquals("Old secret", phone.repo.getNoteOnce(id)!!.note.title)
    }

    @Test
    fun `notes are ordinary by default, and a password encrypts one with its own key`() = runBlocking {
        val id = phone.note("Health record", "blood type O-neg", "allergy penicillin")
        assertFalse(phone.repo.getNoteOnce(id)!!.note.isSensitive)

        val protection = SensitiveNotes.protect("correct horse")
        assertTrue(phone.repo.setSensitivePassword(id, protection))
        val stored = phone.storedText(id)
        listOf("Health record", "O-neg", "penicillin").forEach { assertFalse("'$it' stored in the clear", stored.contains(it)) }
        assertTrue(phone.db.dao().getNoteByIdOnce(id)!!.note.isSensitive)

        // Closed: blank everywhere, even with the vault open.
        phone.openVault(VaultCrypto.newVaultKey())
        assertEquals("", phone.repo.getNoteOnce(id)!!.note.title)
        assertEquals("", phone.repo.getNoteOnce(id)!!.sortedChecklist.single().text)

        assertNull(phone.repo.openSensitiveNote(id, "wrong horse"))
        val key = phone.repo.openSensitiveNote(id, "correct horse")
        assertNotNull(key)
        phone.openNote(id, key!!)
        val open = phone.repo.getNoteOnce(id)!!
        assertEquals("Health record", open.note.title)
        assertEquals("blood type O-neg.", open.note.body)
        assertEquals("allergy penicillin", open.sortedChecklist.single().text)
        assertEquals("said blood type O-neg", open.attachments.single().transcript)
        assertTrue(open.versions.any { it.bodySnapshot == "blood type O-neg." })

        // Edits while open stay encrypted with the note's key.
        phone.repo.saveNoteEdits(open.note.copy(body = "updated 4242"), open.sortedChecklist, recordVersion = true)
        assertFalse(phone.storedText(id).contains("4242"))
        phone.closeNote(id)
        assertEquals("", phone.repo.getNoteOnce(id)!!.note.body)
    }

    @Test
    fun `each note has its own password`() = runBlocking {
        val a = phone.note("Note A", "alpha secret", "a1")
        val b = phone.note("Note B", "bravo secret", "b1")
        phone.repo.setSensitivePassword(a, SensitiveNotes.protect("password-a"))
        phone.repo.setSensitivePassword(b, SensitiveNotes.protect("password-b"))

        assertNull(phone.repo.openSensitiveNote(a, "password-b"))
        assertNull(phone.repo.openSensitiveNote(b, "password-a"))
        val keyA = phone.repo.openSensitiveNote(a, "password-a")!!
        phone.openNote(a, keyA)
        assertEquals("Note A", phone.repo.getNoteOnce(a)!!.note.title)
        assertEquals("", phone.repo.getNoteOnce(b)!!.note.title)
        // A's key doesn't open B even if it were attached to B.
        phone.openNote(b, keyA)
        assertEquals("", phone.repo.getNoteOnce(b)!!.note.title)
    }

    @Test
    fun `while closed, changing flags keeps the text and the password, and removing the password makes it ordinary again`() = runBlocking {
        val id = phone.note("Diary", "dear diary", "item")
        phone.repo.setSensitivePassword(id, SensitiveNotes.protect("letmein"))
        phone.repo.updateNoteFlags(listOf(id), isPinned = true, colorKey = "PINK")
        val masked = phone.repo.getNoteOnce(id)!!
        phone.repo.saveNoteEdits(masked.note.copy(sensitiveKey = null), masked.sortedChecklist, recordVersion = true)
        assertTrue(phone.db.dao().getNoteByIdOnce(id)!!.note.isSensitive)
        assertNull(phone.repo.duplicateNote(id))
        assertFalse("needs the password first", phone.repo.removeSensitivePassword(id))

        phone.openNote(id, phone.repo.openSensitiveNote(id, "letmein")!!)
        assertEquals("Diary", phone.repo.getNoteOnce(id)!!.note.title)
        assertTrue(phone.repo.removeSensitivePassword(id))
        phone.closeNote(id)

        val plain = phone.db.dao().getNoteByIdOnce(id)!!
        assertFalse(plain.note.isSensitive)
        assertTrue(plain.note.isPinned)
        assertEquals("Diary", plain.note.title)
        assertEquals("dear diary.", plain.note.body)
        assertEquals("item", plain.checklistItems.single().text)
        assertFalse(phone.storedText(id).contains(VaultCrypto.PREFIX))
    }

    @Test
    fun `a vault-locked note that loses its password goes back to vault encryption`() = runBlocking {
        val vaultKey = phone.prefs.setVaultPin("1357")
        phone.openVault(vaultKey)
        val id = phone.note("Both", "double locked", "x")
        phone.repo.updateNoteFlags(listOf(id), isLocked = true)
        val protection = SensitiveNotes.protect("own-pass")
        phone.openNote(id, protection.key)
        assertTrue(phone.repo.setSensitivePassword(id, protection))
        assertEquals("Both", phone.repo.getNoteOnce(id)!!.note.title)
        phone.closeNote(id)
        assertEquals("vault key alone can't read it", "", phone.repo.getNoteOnce(id)!!.note.title)

        phone.openNote(id, protection.key)
        assertTrue(phone.repo.removeSensitivePassword(id))
        phone.closeNote(id)
        val stored = phone.db.dao().getNoteByIdOnce(id)!!
        assertTrue(stored.note.isLocked)
        assertTrue(VaultCrypto.isSealed(stored.note.title))
        assertEquals("Both", phone.repo.getNoteOnce(id)!!.note.title)
    }

    @Test
    fun `sensitive notes sync encrypted and open on another device with the same password`() = runBlocking {
        val id = phone.note("Travel docs", "passport 998877", "visa")
        phone.repo.setSensitivePassword(id, SensitiveNotes.protect("trip-2027"))
        val bundle = phone.sync.exportLocalBundleJson()
        assertFalse(bundle.contains("998877"))
        assertFalse(bundle.contains("Travel docs"))
        assertTrue(bundle.contains("sensitiveKey"))

        val tablet = Device(context, dir)
        try {
            tablet.sync.mergeRemoteBundleJson(bundle)
            assertEquals("", tablet.repo.getNoteOnce(id)!!.note.title)
            assertTrue(tablet.repo.getNoteOnce(id)!!.note.isSensitive)
            tablet.openNote(id, tablet.repo.openSensitiveNote(id, "trip-2027")!!)
            assertEquals("Travel docs", tablet.repo.getNoteOnce(id)!!.note.title)
            assertEquals("visa", tablet.repo.getNoteOnce(id)!!.sortedChecklist.single().text)
        } finally {
            tablet.close()
        }
    }

    @Test
    fun `opening a sensitive note shows only the password screen until the right password`() {
        val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor(Runnable::run).setTransactionExecutor(Runnable::run).build()
        val repository = NotesRepository(db.dao())
        val prefs = UserPreferencesRepository(
            PreferenceDataStoreFactory.create(scope = dataStoreScope, produceFile = { File(dir, "ui.preferences_pb") })
        )
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            MyKeepViewModel.Factory(
                repository = repository,
                preferencesRepository = prefs,
                driveSyncManager = GoogleDriveSyncManager(repository, prefs),
                takeoutEngine = TakeoutImportEngine(repository, File(dir, "attachments")),
                locationManager = LocationReminderManager(context),
                appContext = context,
            )
        )[MyKeepViewModel::class.java]
        try {
            val id = runBlocking {
                val id = repository.createNote(title = "Gate test", body = "the secret body 5150")
                repository.setSensitivePassword(id, SensitiveNotes.protect("open-sesame"))
                id
            }
            composeRule.setContent {
                MyKeepApp(viewModel = viewModel, initialOpenNoteId = id, onLaunchExternalIntent = {})
            }
            composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("sensitive_note_gate").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(composeRule.onAllNodesWithText("5150", substring = true).fetchSemanticsNodes().isEmpty())

            composeRule.onNodeWithTag("sensitive_password_field").performTextInput("nope")
            composeRule.onNodeWithTag("sensitive_open_button").performClick()
            // The password check runs off the main thread (PBKDF2); wait for its verdict.
            composeRule.waitUntil(15_000) {
                composeRule.onAllNodesWithText("Wrong password").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(composeRule.onAllNodesWithTag("sensitive_note_gate").fetchSemanticsNodes().isNotEmpty())
            assertTrue(composeRule.onAllNodesWithText("5150", substring = true).fetchSemanticsNodes().isEmpty())

            composeRule.onNodeWithTag("sensitive_password_field").performTextReplacement("open-sesame")
            composeRule.onNodeWithTag("sensitive_open_button").performClick()
            composeRule.waitUntil(15_000) {
                composeRule.onAllNodesWithText("the secret body 5150", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(composeRule.onAllNodesWithTag("sensitive_note_gate").fetchSemanticsNodes().isEmpty())
        } finally {
            composeRule.waitForIdle()
            store.clear()
            dataStoreScope.cancel()
            runCatching { db.close() }
        }
    }
}
