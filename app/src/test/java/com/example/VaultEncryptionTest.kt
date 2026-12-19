package com.example

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.preferences.VaultKeyMismatchException
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.data.vault.VaultCrypto
import com.example.data.vault.VaultSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * Locked notes are stored encrypted: in Room, in version history, in attachment text and in the
 * Drive bundle. These tests read the database underneath the repository to prove the plain text
 * is really gone, not just hidden by the UI.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VaultEncryptionTest {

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

        fun open(key: javax.crypto.SecretKey?) { session.value = VaultSession.State(unlocked = true, key = key) }
        fun lock() { session.value = VaultSession.State() }
        fun close() { db.close(); scope.cancel() }
    }

    private lateinit var context: Context
    private lateinit var dir: File
    private lateinit var phone: Device

    private val secretTitle = "Bank recovery codes"
    private val secretBody = "PIN for the safe is 9917"
    private val secretItem = "Passport number X1234567"
    private val secretCaption = "Photo of the will"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "vault_${UUID.randomUUID()}").apply { mkdirs() }
        phone = Device(context, dir)
    }

    @After
    fun tearDown() {
        phone.close()
        dir.deleteRecursively()
    }

    private suspend fun Device.createSecretNote(): String {
        val id = repo.createNote(
            title = secretTitle,
            body = secretBody,
            noteType = NoteType.CHECKLIST,
            checklistItems = listOf(ChecklistSnapshotItem(secretItem, false)),
        )
        val note = repo.getNoteOnce(id)!!
        repo.saveNoteEdits(note.note.copy(body = "$secretBody!"), note.sortedChecklist, recordVersion = true)
        repo.addAttachment(AttachmentEntity(noteId = id, type = AttachmentType.IMAGE, localPath = "/x.jpg", caption = secretCaption))
        return id
    }

    /** Every piece of text stored for the note, straight from Room. */
    private suspend fun Device.storedText(id: String): String {
        val d = db.dao().getNoteByIdOnce(id)!!
        return (listOf(d.note.title, d.note.body) + d.checklistItems.map { it.text } +
            d.attachments.flatMap { listOf(it.caption, it.transcript) } +
            d.versions.flatMap { listOf(it.titleSnapshot, it.bodySnapshot, it.checklistJsonSnapshot) }
            ).joinToString("\n")
    }

    private fun assertNoSecrets(text: String) {
        listOf(secretTitle, secretBody, secretItem, secretCaption, "9917", "X1234567").forEach {
            assertFalse("'$it' is stored in the clear", text.contains(it))
        }
    }

    @Test
    fun `locking a note encrypts its text, checklist, history and captions, and unlocking decrypts them`() = runBlocking {
        val key = phone.prefs.setVaultPin("4821")
        phone.open(key)
        val id = phone.createSecretNote()

        assertTrue(phone.repo.updateNoteFlags(listOf(id), isLocked = true))
        assertNoSecrets(phone.storedText(id))
        val stored = phone.db.dao().getNoteByIdOnce(id)!!
        assertTrue(VaultCrypto.isSealed(stored.note.title))
        assertTrue(stored.versions.all { VaultCrypto.isSealed(it.bodySnapshot) })

        // While the vault is open the app sees plain text.
        val open = phone.repo.getNoteOnce(id)!!
        assertEquals(secretTitle, open.note.title)
        assertEquals("$secretBody!", open.note.body)
        assertEquals(secretItem, open.sortedChecklist.single().text)
        assertEquals(secretCaption, open.attachments.single().caption)
        assertTrue(phone.repo.allNotesFlow.first().single().versions.any { it.bodySnapshot == "$secretBody!" })

        // Edits made while open are stored encrypted too.
        phone.repo.saveNoteEdits(open.note.copy(body = "New code 5550"), open.sortedChecklist, recordVersion = true)
        assertFalse(phone.storedText(id).contains("5550"))

        assertTrue(phone.repo.updateNoteFlags(listOf(id), isLocked = false))
        val plain = phone.db.dao().getNoteByIdOnce(id)!!
        assertEquals(secretTitle, plain.note.title)
        assertEquals("New code 5550", plain.note.body)
        assertEquals(secretItem, plain.checklistItems.single().text)
        assertEquals(secretCaption, plain.attachments.single().caption)
        assertFalse(plain.versions.any { VaultCrypto.isSealed(it.bodySnapshot) })
    }

    @Test
    fun `while the vault is locked, locked notes read blank and writing them back loses nothing`() = runBlocking {
        val key = phone.prefs.setVaultPin("4821")
        phone.open(key)
        val id = phone.createSecretNote()
        phone.repo.updateNoteFlags(listOf(id), isLocked = true)
        phone.lock()

        val masked = phone.repo.getNoteOnce(id)!!
        assertEquals("", masked.note.title)
        assertEquals("", masked.note.body)
        assertEquals("", masked.sortedChecklist.single().text)
        assertNoSecrets(phone.repo.getAllNotesOnce().joinToString { it.toString() })

        // Pinning, recolouring, ticking and the like all write the (blank) note back.
        phone.repo.saveNoteEdits(masked.note, masked.sortedChecklist, recordVersion = true)
        phone.repo.updateNoteFlags(listOf(id), isPinned = true, colorKey = "BLUE")
        phone.repo.toggleChecklistItem(id, masked.sortedChecklist.single().id)
        // Taking it out of the vault needs the key.
        assertFalse(phone.repo.updateNoteFlags(listOf(id), isLocked = false))
        assertTrue(phone.db.dao().getNoteByIdOnce(id)!!.note.isLocked)
        assertNull(phone.repo.duplicateNote(id))

        phone.open(key)
        val back = phone.repo.getNoteOnce(id)!!
        assertEquals(secretTitle, back.note.title)
        assertEquals("$secretBody!", back.note.body)
        assertEquals(secretItem, back.sortedChecklist.single().text)
        assertTrue(back.sortedChecklist.single().isChecked)
        assertTrue(back.note.isPinned)
        assertEquals("BLUE", back.note.colorKey)
    }

    @Test
    fun `notes locked before encryption existed are encrypted on the first unlock`() = runBlocking {
        // An existing install: a PIN and a locked note, both from before this release.
        phone.prefs.setVaultPin("2580")
        phone.db.dao().upsertNote(NoteEntity(id = "old", title = secretTitle, body = secretBody, isLocked = true))
        phone.db.dao().upsertChecklistItems(listOf(com.example.data.local.ChecklistItemEntity(noteId = "old", text = secretItem)))
        val upgraded = phone.prefs.verifyVaultPin("2580")
        assertTrue(upgraded)

        val key = phone.prefs.openVaultKey("2580")
        assertNotNull(key)
        phone.open(key)
        assertEquals(1, phone.repo.sealLockedNotes())
        assertNoSecrets(phone.storedText("old"))
        assertEquals(secretTitle, phone.repo.getNoteOnce("old")!!.note.title)
        assertEquals(0, phone.repo.sealLockedNotes())

        // The same PIN opens the same key next time; a different one doesn't.
        assertEquals(key, phone.prefs.openVaultKey("2580"))
        assertNull(phone.prefs.openVaultKey("0000"))
    }

    @Test
    fun `Drive gets only ciphertext, and another device reads it only with the same PIN`() = runBlocking {
        val key = phone.prefs.setVaultPin("4821")
        phone.open(key)
        val id = phone.createSecretNote()
        phone.repo.updateNoteFlags(listOf(id), isLocked = true)
        val unsealedLocked = phone.repo.createNote(title = "Locked while vault closed", isLocked = true)
        phone.db.dao().upsertNote(phone.db.dao().getNoteByIdOnce(unsealedLocked)!!.note.copy(title = "Plain-unsealed-secret"))
        phone.repo.createNote(title = "Shopping", body = "milk")

        val bundle = phone.sync.exportLocalBundleJson()
        assertNoSecrets(bundle)
        assertFalse("unencrypted locked notes stay off Drive", bundle.contains("Plain-unsealed-secret"))
        assertTrue(bundle.contains("milk"))
        assertTrue(bundle.contains("wrappedKey"))

        val tablet = Device(context, dir)
        try {
            assertEquals(2, tablet.sync.mergeRemoteBundleJson(bundle))
            assertNoSecrets(tablet.storedText(id))
            assertEquals("", tablet.repo.getNoteOnce(id)!!.note.title)

            try {
                tablet.prefs.setVaultPin("1111")
                fail("A different PIN must not open the synced vault")
            } catch (expected: VaultKeyMismatchException) {
            }
            assertFalse(tablet.prefs.preferencesFlow.first().hasVaultPin)

            val tabletKey = tablet.prefs.setVaultPin("4821")
            tablet.open(tabletKey)
            assertEquals(secretTitle, tablet.repo.getNoteOnce(id)!!.note.title)
            assertEquals(secretItem, tablet.repo.getNoteOnce(id)!!.sortedChecklist.single().text)
        } finally {
            tablet.close()
        }
    }

    @Test
    fun `removing the PIN needs the open vault and leaves notes readable but still locked`() = runBlocking {
        val key = phone.prefs.setVaultPin("4821")
        phone.open(key)
        val id = phone.createSecretNote()
        phone.repo.updateNoteFlags(listOf(id), isLocked = true)

        phone.lock()
        assertTrue(phone.repo.hasUnreadableNotes())
        assertFalse(phone.repo.unsealAllNotes())

        phone.open(key)
        assertFalse(phone.repo.hasUnreadableNotes())
        assertTrue(phone.repo.unsealAllNotes())
        val stored = phone.db.dao().getNoteByIdOnce(id)!!
        assertTrue(stored.note.isLocked)
        assertEquals(secretTitle, stored.note.title)
        assertEquals(secretCaption, stored.attachments.single().caption)
    }

    @Test
    fun `sealed text is authenticated, so a wrong key or tampering fails instead of returning garbage`() {
        val k1 = VaultCrypto.newVaultKey()
        val k2 = VaultCrypto.newVaultKey()
        val sealed = VaultCrypto.seal("hello", k1)
        assertEquals("hello", VaultCrypto.open(sealed, k1))
        assertNull(VaultCrypto.open(sealed, k2))
        assertNull(VaultCrypto.open(sealed, null))
        val tampered = sealed.dropLast(2) + if (sealed.endsWith("AA")) "BB" else "AA"
        assertNull(VaultCrypto.open(tampered, k1))
        assertTrue(VaultCrypto.seal("hello", k1) != sealed)
        assertEquals("", VaultCrypto.seal("", k1))
    }
}
