package com.example.google.drive

import com.example.google.GoogleApiAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/** A Takeout archive (or other .zip / Keep .json) in the person's Google Drive. */
data class DriveTakeoutFile(val id: String, val name: String, val size: Long, val modifiedTime: String) {
    val isJson: Boolean get() = name.endsWith(".json", ignoreCase = true)
}

/**
 * Imports a Google Takeout export straight from Google Drive (Takeout's "Add to Drive" delivery),
 * so it never has to be downloaded and picked by hand. The web app does the same.
 * Needs drive.readonly, asked for the first time it is used.
 */
class DriveTakeoutImport(
    private val client: OkHttpClient = OkHttpClient(),
    private val baseUrl: String = "https://www.googleapis.com/",
) {
    /** Takeout files first, then other archives, newest first within each. */
    suspend fun list(token: String, search: String = ""): List<DriveTakeoutFile> = withContext(Dispatchers.IO) {
        val types = (ZIP_MIMES + "application/json").joinToString(" or ") { "mimeType = '$it'" }
        val words = search.trim().replace("'", "").replace("\\", "")
        val q = "trashed = false and ($types)" + if (words.isNotEmpty()) " and name contains '$words'" else ""
        val out = mutableListOf<DriveTakeoutFile>()
        var pageToken: String? = null
        do {
            val url = "${baseUrl}drive/v3/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", q)
                .addQueryParameter("orderBy", "modifiedTime desc")
                .addQueryParameter("pageSize", "100")
                .addQueryParameter("spaces", "drive")
                .addQueryParameter("fields", "nextPageToken,files(id,name,size,modifiedTime)")
                .apply { pageToken?.let { addQueryParameter("pageToken", it) } }
                .build()
            val body = client.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build()).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw IllegalStateException(GoogleApiAuth.explainHttpError("Google Drive", res.code, text))
                JSONObject(text)
            }
            val files = body.optJSONArray("files")
            for (i in 0 until (files?.length() ?: 0)) {
                val f = files!!.getJSONObject(i)
                out += DriveTakeoutFile(
                    id = f.getString("id"),
                    name = f.optString("name"),
                    size = f.optString("size").toLongOrNull() ?: 0L,
                    modifiedTime = f.optString("modifiedTime"),
                )
            }
            pageToken = body.optString("nextPageToken").takeIf { it.isNotBlank() }
        } while (pageToken != null && out.size < 300)
        out.sortedByDescending { it.name.contains("takeout", ignoreCase = true) }
    }

    /** Downloads [file] into [dest], reporting bytes as they arrive. */
    suspend fun download(token: String, file: DriveTakeoutFile, dest: File, onProgress: (Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        val url = "${baseUrl}drive/v3/files/${file.id}".toHttpUrl().newBuilder().addQueryParameter("alt", "media").build()
        client.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build()).execute().use { res ->
            if (res.code == 404) throw IllegalStateException("That file is gone from Google Drive.")
            if (!res.isSuccessful) throw IllegalStateException(GoogleApiAuth.explainHttpError("Google Drive", res.code, res.body?.string()))
            val body = res.body ?: throw IllegalStateException("Google Drive sent an empty file.")
            val total = file.size.takeIf { it > 0 } ?: body.contentLength()
            var done = 0L
            var lastReport = 0L
            body.byteStream().use { input ->
                dest.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (done - lastReport >= 256 * 1024) { onProgress(done, total); lastReport = done }
                    }
                }
            }
            onProgress(done, total)
        }
    }

    companion object {
        const val DRIVE_READONLY_SCOPE = "https://www.googleapis.com/auth/drive.readonly"
        private val ZIP_MIMES = listOf("application/zip", "application/x-zip-compressed", "application/x-zip")

        fun formatSize(bytes: Long): String = when {
            bytes >= 1_000_000_000 -> String.format(java.util.Locale.US, "%.1f GB", bytes / 1e9)
            bytes >= 1_000_000 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1e6)
            else -> "${maxOf(1, bytes / 1000)} KB"
        }
    }
}
