package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MyKeepDatabase
import com.example.data.repository.NotesRepository
import com.example.integrations.NotificationChannels
import com.example.integrations.ReminderBroadcastReceiver
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Reminder notifications must never put a vault-locked note's text on the lock screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderVaultPrivacyTest {

    private lateinit var context: Context
    private lateinit var repository: NotesRepository
    private lateinit var manager: NotificationManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensureCreated(context)
        repository = NotesRepository(MyKeepDatabase.getInstance(context).dao())
        manager = context.getSystemService(NotificationManager::class.java)
    }

    @After
    fun teardown() {
        manager.cancelAll()
    }

    private fun fireReminder(noteId: String, title: String, preview: String): android.app.Notification {
        context.sendBroadcast(
            Intent(context, ReminderBroadcastReceiver::class.java)
                .putExtra(NotificationChannels.EXTRA_NOTE_ID, noteId)
                .putExtra(NotificationChannels.EXTRA_NOTE_TITLE, title)
                .putExtra(NotificationChannels.EXTRA_BODY_PREVIEW, preview),
        )
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            shadowOf(manager).allNotifications.firstOrNull()?.let { return it }
            Thread.sleep(20)
        }
        throw AssertionError("no notification posted")
    }

    private fun android.app.Notification.text(): String =
        listOfNotNull(
            extras.getCharSequence(NotificationCompat.EXTRA_TITLE),
            extras.getCharSequence(NotificationCompat.EXTRA_TEXT),
            extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT),
        ).joinToString(" | ")

    @Test
    fun `a locked note's reminder hides its title and text`() {
        val id = runBlocking { repository.createNote(title = "Bank PIN", body = "4821 for the joint account", isLocked = true) }
        val shown = fireReminder(id, title = "Bank PIN", preview = "4821 for the joint account").text()
        assertFalse(shown, shown.contains("Bank PIN"))
        assertFalse(shown, shown.contains("4821"))
        assertTrue(shown, shown.contains("Unlock MyKeep"))
    }

    @Test
    fun `an unlocked note's reminder shows its current title, not the one saved when it was scheduled`() {
        val id = runBlocking { repository.createNote(title = "Call plumber", body = "Kitchen tap leaking") }
        val shown = fireReminder(id, title = "Old title", preview = "old preview")
        assertEquals("Call plumber", shown.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString())
        assertTrue(shown.text().contains("Kitchen tap leaking"))
    }
}
