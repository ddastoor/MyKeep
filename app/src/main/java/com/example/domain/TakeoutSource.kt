package com.example.domain

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.delay
import java.io.File
import java.io.IOException

/**
 * Reads the Takeout file the user picked into a local copy before importing it.
 *
 * Files picked from Google Drive are streamed by the Drive app, which downloads them on demand.
 * Large Takeout archives often fail part way ("Cello error" from Drive's file provider) when the
 * connection drops or the file isn't available offline. Copying first lets us retry the download
 * a few times and keeps the importer working on a reliable local file.
 */
object TakeoutSource {

    private const val DRIVE_AUTHORITY_PREFIX = "com.google.android.apps.docs"

    data class LocalCopy(val file: File, val displayName: String, val isJson: Boolean)

    suspend fun copyToCache(
        resolver: ContentResolver,
        uri: Uri,
        cacheDir: File,
        attempts: Int = 3,
        retryDelayMs: Long = 1_500,
    ): LocalCopy {
        val displayName = displayName(resolver, uri)
        val mime = runCatching { resolver.getType(uri) }.getOrNull().orEmpty()
        val isJson = mime.contains("json") || displayName.endsWith(".json", ignoreCase = true)
        val target = File(cacheDir, "takeout_import${if (isJson) ".json" else ".zip"}")
        var lastError: Throwable? = null
        repeat(attempts) { attempt ->
            try {
                target.delete()
                val stream = resolver.openInputStream(uri) ?: throw IOException("The file could not be opened.")
                stream.use { input -> target.outputStream().use { input.copyTo(it, bufferSize = 256 * 1024) } }
                if (target.length() == 0L) throw IOException("The selected file is empty.")
                return LocalCopy(target, displayName, isJson)
            } catch (t: Throwable) {
                lastError = t
                target.delete()
                if (attempt < attempts - 1) delay(retryDelayMs * (attempt + 1))
            }
        }
        throw IOException(friendlyOpenError(lastError, uri.authority), lastError)
    }

    /** Turns provider errors (like Drive's "Cello error 2") into something the user can act on. */
    fun friendlyOpenError(error: Throwable?, authority: String?): String {
        val raw = error?.message.orEmpty()
        val fromDrive = authority?.startsWith(DRIVE_AUTHORITY_PREFIX) == true || raw.contains("Cello", ignoreCase = true)
        return if (fromDrive) {
            "Google Drive couldn't download this file to MyKeep. Check your connection and try again. " +
                "For big Takeout archives, open Drive, make the file available offline (or download it), " +
                "then pick it again from Downloads."
        } else {
            "Couldn't read the selected file" + (if (raw.isNotBlank()) ": $raw" else ".")
        }
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String =
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()
}
