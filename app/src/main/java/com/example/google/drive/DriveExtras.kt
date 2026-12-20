package com.example.google.drive

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.connect.ConnectGraph
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.GoogleDriveSyncManager
import com.example.domain.BackupSchedule
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Small Drive REST helpers that need only the drive.file scope (files MyKeep itself created):
 * a spreadsheet made from a list (Drive converts the CSV into a Google Sheet, so the Sheets API
 * isn't needed) and the weekly JSON backup into a Drive folder that keeps the newest 8.
 */
object DriveExtras {
    private const val API = "https://www.googleapis.com/drive/v3/files"
    private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
    private const val FOLDER_MIME = "application/vnd.google-apps.folder"
    const val SHEET_MIME = "application/vnd.google-apps.spreadsheet"
    private val JSON = "application/json; charset=UTF-8".toMediaType()
    private val client by lazy { OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build() }

    data class Uploaded(val id: String, val url: String)

    private fun call(request: Request): JSONObject {
        client.newCall(request).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw IllegalStateException(GoogleApiAuth.explainHttpError("Google Drive", res.code, body))
            return if (body.isBlank()) JSONObject() else JSONObject(body)
        }
    }

    private fun upload(token: String, metadata: JSONObject, content: String, contentType: String): Uploaded {
        val body = MultipartBody.Builder().setType("multipart/related".toMediaType())
            .addPart(metadata.toString().toRequestBody(JSON))
            .addPart(content.toRequestBody(contentType.toMediaType()))
            .build()
        val url = "$UPLOAD?uploadType=multipart&fields=id,webViewLink"
        val json = call(Request.Builder().url(url).header("Authorization", "Bearer $token").post(body).build())
        return Uploaded(json.getString("id"), json.optString("webViewLink"))
    }

    /** Makes a Google Sheet from [csv] and returns where to open it. */
    suspend fun createSheet(token: String, title: String, csv: String): Uploaded = withContext(Dispatchers.IO) {
        val meta = JSONObject().put("name", title.ifBlank { "MyKeep list" }).put("mimeType", SHEET_MIME)
        val up = upload(token, meta, csv, "text/csv; charset=UTF-8")
        up.copy(url = up.url.ifBlank { "https://docs.google.com/spreadsheets/d/${up.id}/edit" })
    }

    private fun q(token: String, query: String, orderBy: String? = null): List<Pair<String, String>> {
        val url = API.toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("fields", "files(id,name)")
            .addQueryParameter("pageSize", "200")
            .apply { if (orderBy != null) addQueryParameter("orderBy", orderBy) }
            .build()
        val json = call(Request.Builder().url(url).header("Authorization", "Bearer $token").build())
        val files = json.optJSONArray("files") ?: return emptyList()
        return (0 until files.length()).map { files.getJSONObject(it).let { f -> f.getString("id") to f.getString("name") } }
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("'", "\\'")

    private fun folderId(token: String, name: String): String {
        q(token, "name = '${esc(name)}' and mimeType = '$FOLDER_MIME' and trashed = false").firstOrNull()?.let { return it.first }
        val body = JSONObject().put("name", name).put("mimeType", FOLDER_MIME).toString().toRequestBody(JSON)
        return call(Request.Builder().url("$API?fields=id").header("Authorization", "Bearer $token").post(body).build()).getString("id")
    }

    /** Uploads [json] as a new backup file and deletes all but the newest [BackupSchedule.KEEP]. Returns how many were removed. */
    suspend fun backup(token: String, folder: String, json: String, now: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        val parent = folderId(token, folder.ifBlank { BackupSchedule.DEFAULT_FOLDER })
        val meta = JSONObject().put("name", BackupSchedule.fileName(now)).put("parents", org.json.JSONArray().put(parent))
        upload(token, meta, json, "application/json; charset=UTF-8")
        val files = q(token, "'$parent' in parents and trashed = false and name contains 'MyKeep backup'")
        val prune = BackupSchedule.toPrune(files.map { it.second })
        files.filter { it.second in prune }.forEach { (id, _) ->
            runCatching {
                client.newCall(Request.Builder().url("$API/$id").header("Authorization", "Bearer $token").delete().build()).execute().close()
            }
        }
        prune.size
    }

    /** Runs a backup now with a token that needs no consent screen; records the outcome in settings. */
    suspend fun backupNow(context: Context): Result<Int> {
        val app = context.applicationContext
        return runCatching {
            val token = when (val auth = GoogleApiAuth.request(app, listOf(GoogleScopes.DRIVE_FILE))) {
                is GoogleAuthResult.Token -> auth.accessToken
                is GoogleAuthResult.NeedsConsent -> throw IllegalStateException("Google Drive needs your permission: open MyKeep and tap Back up now.")
                is GoogleAuthResult.Failed -> throw IllegalStateException(auth.message)
            }
            backupWithToken(app, token)
        }
    }

    suspend fun backupWithToken(context: Context, token: String): Int {
        val app = context.applicationContext
        val prefs = UserPreferencesRepository(app)
        return runCatching {
            val manager = GoogleDriveSyncManager(
                repository = ConnectGraph.repository(app),
                preferencesRepository = prefs,
                attachmentsDir = File(app.filesDir, "attachments"),
            )
            backup(token, prefs.preferencesFlow.first().backupFolder, manager.exportLocalBundleJson())
        }.onSuccess {
            prefs.setBackupResult(System.currentTimeMillis(), "")
        }.onFailure {
            prefs.setBackupResult(prefs.preferencesFlow.first().lastBackupAt, it.message ?: "Backup failed")
        }.getOrThrow()
    }

    /** The text of the newest backup file in [folder], with its name; null when there is none. */
    private fun newestBackup(token: String, folder: String): Pair<String, String>? {
        val parent = folderId(token, folder.ifBlank { BackupSchedule.DEFAULT_FOLDER })
        val newest = q(token, "'$parent' in parents and trashed = false and name contains 'MyKeep backup'", orderBy = "createdTime desc")
            .filter { it.second.startsWith("MyKeep backup ") && it.second.endsWith(".json") }
            .maxByOrNull { it.second } ?: return null
        client.newCall(Request.Builder().url("$API/${newest.first}?alt=media").header("Authorization", "Bearer $token").build()).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw IllegalStateException("Couldn't download ${newest.second}: " + GoogleApiAuth.explainHttpError("Google Drive", res.code, body))
            return newest.second to body
        }
    }

    /**
     * The backup health check: downloads the newest backup, test-restores it without saving
     * anything, and records the outcome with today's date.
     */
    suspend fun verifyWithToken(context: Context, token: String): BackupSchedule.Verdict = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val prefs = UserPreferencesRepository(app)
        val folder = prefs.preferencesFlow.first().backupFolder
        val verdict = run {
            val found = newestBackup(token, folder)
                ?: return@run BackupSchedule.Verdict(false, "No backup found in “${folder.ifBlank { BackupSchedule.DEFAULT_FOLDER }}”. Tap Back up now first.")
            val manager = GoogleDriveSyncManager(
                repository = ConnectGraph.repository(app),
                preferencesRepository = prefs,
                attachmentsDir = File(app.filesDir, "attachments"),
            )
            val stats = manager.testRestore(found.second)
                ?: return@run BackupSchedule.Verdict(false, "${found.first} is damaged and couldn't be restored. Back up now and check again.")
            val live = ConnectGraph.repository(app).getAllNotesOnce().count { !it.note.isTrashed }
            BackupSchedule.verdict(stats, live)
        }
        prefs.setBackupVerified(System.currentTimeMillis(), verdict.ok, verdict.message)
        verdict
    }

    /** Runs the health check with a token that needs no consent screen. */
    suspend fun verifyNow(context: Context): Result<BackupSchedule.Verdict> = runCatching {
        val token = when (val auth = GoogleApiAuth.request(context.applicationContext, listOf(GoogleScopes.DRIVE_FILE))) {
            is GoogleAuthResult.Token -> auth.accessToken
            is GoogleAuthResult.NeedsConsent -> throw IllegalStateException("Google Drive needs your permission: open MyKeep and tap Check backup.")
            is GoogleAuthResult.Failed -> throw IllegalStateException(auth.message)
        }
        verifyWithToken(context, token)
    }

    /** Checks once a day whether a weekly backup is due; runs while the app is closed too. */
    fun scheduleWeeklyBackup(context: Context, enabled: Boolean) = runCatching {
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(WORK_NAME)
        } else {
            wm.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<WeeklyBackupWorker>(1, TimeUnit.DAYS).build(),
            )
        }
    }

    const val WORK_NAME = "weekly_drive_backup"
}

class WeeklyBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = UserPreferencesRepository(applicationContext).preferencesFlow.first()
        if (!prefs.backupWeekly) return Result.success()
        if (BackupSchedule.isDue(prefs.lastBackupAt) && DriveExtras.backupNow(applicationContext).isFailure) return Result.retry()
        // The monthly health check; a failure to reach Drive is tried again tomorrow.
        val after = UserPreferencesRepository(applicationContext).preferencesFlow.first()
        if (BackupSchedule.isVerifyDue(after.lastBackupVerifiedAt, after.lastBackupAt)) DriveExtras.verifyNow(applicationContext)
        return Result.success()
    }
}
