package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.domain.TakeoutSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class TakeoutSourceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `Drive's Cello error becomes advice the user can act on`() {
        val msg = TakeoutSource.friendlyOpenError(
            IOException("twq: Cello error 2."),
            "com.google.android.apps.docs.storage",
        )
        assertTrue(msg.startsWith("Google Drive couldn't download this file"))
        assertTrue(msg.contains("available offline"))
        assertFalse(msg.contains("Cello"))
    }

    @Test
    fun `other errors keep their reason`() {
        val msg = TakeoutSource.friendlyOpenError(IOException("Permission denied"), "com.android.providers.downloads.documents")
        assertEquals("Couldn't read the selected file: Permission denied", msg)
    }

    @Test
    fun `picked archive is copied locally before import`(): Unit = runBlocking {
        val src = File(context.filesDir, "takeout-20261219.zip").apply { writeBytes(ByteArray(1024) { it.toByte() }) }
        val copy = TakeoutSource.copyToCache(context.contentResolver, Uri.fromFile(src), context.cacheDir, retryDelayMs = 1)
        assertFalse(copy.isJson)
        assertTrue(copy.file.readBytes().contentEquals(src.readBytes()))
        copy.file.delete()
    }

    @Test
    fun `missing file fails after retries with a readable message`(): Unit = runBlocking {
        val missing = Uri.fromFile(File(context.filesDir, "nope.zip"))
        val err = runCatching {
            TakeoutSource.copyToCache(context.contentResolver, missing, context.cacheDir, retryDelayMs = 1)
        }.exceptionOrNull()
        assertTrue(err is IOException)
        assertTrue(err!!.message!!.startsWith("Couldn't read the selected file"))
    }
}
