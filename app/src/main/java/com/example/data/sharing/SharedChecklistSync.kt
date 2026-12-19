package com.example.data.sharing

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.MyKeepDao
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.SharedChecklistEntity
import com.example.data.remote.GoogleDriveApi
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.UUID
import kotlin.coroutines.resume

@JsonClass(generateAdapter = true)
data class SharedListDriveFile(val id: String, val name: String? = null, val modifiedTime: String? = null)

@JsonClass(generateAdapter = true)
data class DrivePermissionRequest(val role: String, val type: String, val emailAddress: String)

/** The few Drive v3 calls a shared list needs, on files in the user's own Drive (not appData). */
interface SharedListDriveApi {
    @Multipart
    @POST("upload/drive/v3/files")
    suspend fun create(
        @Header("Authorization") bearer: String,
        @Part metadata: MultipartBody.Part,
        @Part media: MultipartBody.Part,
        @Query("uploadType") uploadType: String = "multipart",
        @Query("fields") fields: String = "id,name,modifiedTime",
    ): Response<SharedListDriveFile>

    @GET("drive/v3/files/{fileId}")
    suspend fun download(
        @Header("Authorization") bearer: String,
        @Path("fileId") fileId: String,
        @Query("alt") alt: String = "media",
    ): Response<ResponseBody>

    @PATCH("upload/drive/v3/files/{fileId}")
    suspend fun update(
        @Header("Authorization") bearer: String,
        @Path("fileId") fileId: String,
        @Body content: RequestBody,
        @Query("uploadType") uploadType: String = "media",
    ): Response<SharedListDriveFile>

    @POST("drive/v3/files/{fileId}/permissions")
    suspend fun addPermission(
        @Header("Authorization") bearer: String,
        @Path("fileId") fileId: String,
        @Body permission: DrivePermissionRequest,
        @Query("sendNotificationEmail") sendEmail: Boolean = true,
        @Query("emailMessage") message: String,
    ): Response<ResponseBody>

    companion object {
        fun create(baseUrl: String = "https://www.googleapis.com/"): SharedListDriveApi =
            Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(OkHttpClient.Builder().build())
                .addConverterFactory(
                    MoshiConverterFactory.create(Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build())
                )
                .build()
                .create(SharedListDriveApi::class.java)
    }
}

/** Result of asking Google for a Drive token: either a token, or a consent screen to show. */
sealed class SharedListAuth {
    data class Token(val accessToken: String) : SharedListAuth()
    data class NeedsConsent(val pendingIntent: PendingIntent) : SharedListAuth()
    data class Failed(val message: String) : SharedListAuth()

    companion object {
        /** drive.file lets this app read and write lists it created. */
        const val OWNER_SCOPE = GoogleDriveApi.DRIVE_FILE_SCOPE

        /**
         * Opening a list someone else shared needs the broader Drive scope, because with
         * drive.file the app can only see files it created itself.
         */
        const val JOIN_SCOPE = "https://www.googleapis.com/auth/drive"

        fun scopesFor(needsJoinScope: Boolean): List<String> =
            if (needsJoinScope) listOf(OWNER_SCOPE, JOIN_SCOPE) else listOf(OWNER_SCOPE)

        suspend fun request(context: Context, needsJoinScope: Boolean): SharedListAuth =
            suspendCancellableCoroutine { cont ->
                val request = AuthorizationRequest.Builder()
                    .setRequestedScopes(scopesFor(needsJoinScope).map { Scope(it) })
                    .build()
                Identity.getAuthorizationClient(context)
                    .authorize(request)
                    .addOnSuccessListener { result ->
                        val pending = result.pendingIntent
                        val token = result.accessToken
                        cont.resume(
                            when {
                                result.hasResolution() && pending != null -> NeedsConsent(pending)
                                !token.isNullOrBlank() -> Token(token)
                                else -> Failed("Google didn't return a Drive token.")
                            }
                        )
                    }
                    .addOnFailureListener { err ->
                        cont.resume(Failed(err.localizedMessage ?: "Google sign-in failed."))
                    }
            }

        fun tokenFromConsentResult(activity: Activity, data: Intent?): String? =
            runCatching {
                Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data).accessToken
            }.getOrNull()
    }
}

/**
 * Keeps checklist notes in sync with a JSON file in Google Drive that several people can edit.
 * Each sync downloads the file, three-way merges it with this phone's list, writes the merged
 * list locally and uploads it if it differs from what is in Drive.
 */
class SharedChecklistSync(
    private val dao: MyKeepDao,
    private val api: SharedListDriveApi = SharedListDriveApi.create(),
) {
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val docAdapter = moshi.adapter(SharedListDocument::class.java)
    private val itemsAdapter = moshi.adapter<List<SharedListItem>>(
        Types.newParameterizedType(List::class.java, SharedListItem::class.java)
    )
    private val mutex = Mutex()

    val sharedListsFlow = dao.observeSharedChecklists()

    suspend fun getShared(noteId: String): SharedChecklistEntity? = dao.getSharedChecklist(noteId)
    suspend fun allShared(): List<SharedChecklistEntity> = dao.getSharedChecklists()

    /** Turns a checklist note into a live list and invites [emails] as editors. Returns the Drive file id. */
    suspend fun startSharing(noteId: String, emails: List<String>, token: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                mutex.withLock {
                    val details = dao.getNoteByIdOnce(noteId) ?: error("Note not found")
                    check(!details.note.isPrivate) { "Vault and sensitive notes can't be shared" }
                    val existing = dao.getSharedChecklist(noteId)
                    val fileId = existing?.driveFileId ?: run {
                        val doc = documentFor(details)
                        val metadata = """{"name":${quote(fileNameFor(details))},"mimeType":"application/json","description":"Live shared list from MyKeep"}"""
                        val response = api.create(
                            bearer = bearer(token),
                            metadata = MultipartBody.Part.createFormData(
                                "metadata", null, metadata.toRequestBody(JSON),
                            ),
                            media = MultipartBody.Part.createFormData(
                                "file", null, docAdapter.toJson(doc).toRequestBody(JSON),
                            ),
                        )
                        val created = response.body()
                        if (!response.isSuccessful || created == null) {
                            error("Drive refused to create the list (HTTP ${response.code()}).")
                        }
                        dao.upsertSharedChecklist(
                            SharedChecklistEntity(
                                noteId = noteId,
                                driveFileId = created.id,
                                isOwner = true,
                                baseSnapshotJson = itemsAdapter.toJson(doc.items),
                                baseTitle = doc.title,
                                lastSyncedAt = System.currentTimeMillis(),
                            )
                        )
                        created.id
                    }
                    invite(noteId, fileId, emails, token, details.note.title)
                    fileId
                }
            }
        }

    private suspend fun invite(noteId: String, fileId: String, emails: List<String>, token: String, title: String) {
        val cleaned = emails.map { it.trim() }.filter { it.contains("@") }.distinct()
        val failed = mutableListOf<String>()
        cleaned.forEach { email ->
            val res = api.addPermission(
                bearer = bearer(token),
                fileId = fileId,
                permission = DrivePermissionRequest(role = "writer", type = "user", emailAddress = email),
                message = "I shared the list \"${title.ifBlank { "Shared list" }}\" with you in MyKeep. " +
                    "In MyKeep, choose Join a shared list and paste this file's link.",
            )
            if (!res.isSuccessful) failed.add(email)
        }
        val entity = dao.getSharedChecklist(noteId)
        if (entity != null) {
            val people = (entity.sharedWith.split(",").map { it.trim() } + (cleaned - failed.toSet()))
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")
            dao.upsertSharedChecklist(entity.copy(sharedWith = people))
        }
        if (failed.isNotEmpty()) error("Couldn't invite ${failed.joinToString()}. The list is shared with everyone else.")
    }

    /** Adds a list someone shared with this account. Returns the local note id. */
    suspend fun join(linkOrId: String, token: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            mutex.withLock {
                val fileId = SharedChecklistMerge.parseDriveFileId(linkOrId)
                    ?: error("That doesn't look like a Google Drive link.")
                dao.findSharedChecklistByFileId(fileId)?.let { return@withLock it.noteId }
                val doc = download(fileId, token)
                val now = System.currentTimeMillis()
                val noteId = UUID.randomUUID().toString()
                dao.upsertNote(
                    NoteEntity(
                        id = noteId,
                        title = doc.title,
                        noteType = NoteType.CHECKLIST,
                        createdAt = now,
                        updatedAt = now,
                    )
                )
                dao.replaceChecklistItems(noteId, toEntities(noteId, doc.items))
                dao.upsertSharedChecklist(
                    SharedChecklistEntity(
                        noteId = noteId,
                        driveFileId = fileId,
                        isOwner = false,
                        baseSnapshotJson = itemsAdapter.toJson(doc.items),
                        baseTitle = doc.title,
                        lastSyncedAt = now,
                    )
                )
                noteId
            }
        }
    }

    /** True if this phone has edits the shared file hasn't seen yet. */
    suspend fun hasLocalChanges(entity: SharedChecklistEntity): Boolean {
        val details = dao.getNoteByIdOnce(entity.noteId) ?: return false
        return localItems(details) != decodeItems(entity.baseSnapshotJson) || details.note.title != entity.baseTitle
    }

    /** Pulls, merges and pushes one list. Returns true when this phone's list changed. */
    suspend fun sync(entity: SharedChecklistEntity, token: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            mutex.withLock {
                val current = dao.getSharedChecklist(entity.noteId) ?: return@withLock false
                val details = dao.getNoteByIdOnce(current.noteId) ?: run {
                    dao.deleteSharedChecklist(current.noteId)
                    return@withLock false
                }
                // A note locked later stays put: its text must not go out, and while it can't be
                // read a merge would only see blanks.
                if (details.note.isPrivate) return@withLock false
                val remote = download(current.driveFileId, token)
                val base = decodeItems(current.baseSnapshotJson)
                val local = localItems(details)
                val mergedItems = SharedChecklistMerge.mergeItems(base, local, remote.items)
                val mergedTitle = SharedChecklistMerge.mergeText(current.baseTitle, details.note.title, remote.title)

                val localChanged = mergedItems != local || mergedTitle != details.note.title
                if (localChanged) {
                    dao.replaceChecklistItems(details.note.id, toEntities(details.note.id, mergedItems))
                    dao.upsertNote(
                        details.note.copy(title = mergedTitle, updatedAt = System.currentTimeMillis(), isDirty = true)
                    )
                }
                if (mergedItems != remote.items || mergedTitle != remote.title) {
                    val doc = SharedListDocument(title = mergedTitle, updatedAt = System.currentTimeMillis(), items = mergedItems)
                    val res = api.update(bearer(token), current.driveFileId, docAdapter.toJson(doc).toRequestBody(JSON))
                    if (!res.isSuccessful) error("Drive refused the update (HTTP ${res.code()}).")
                }
                dao.upsertSharedChecklist(
                    current.copy(
                        baseSnapshotJson = itemsAdapter.toJson(mergedItems),
                        baseTitle = mergedTitle,
                        lastSyncedAt = System.currentTimeMillis(),
                    )
                )
                localChanged
            }
        }
    }

    /**
     * Links [noteId] to a shared-list file another of this person's devices already syncs (learned
     * through Drive sync). The note's current list is the merge base, since it came from that device.
     */
    suspend fun adoptLink(noteId: String, fileId: String, isOwner: Boolean, sharedWith: String) = mutex.withLock {
        val details = dao.getNoteByIdOnce(noteId) ?: return@withLock
        if (details.note.isPrivate) return@withLock
        val existing = dao.getSharedChecklist(noteId)
        if (existing != null && existing.driveFileId == fileId) {
            dao.upsertSharedChecklist(existing.copy(sharedWith = sharedWith))
            return@withLock
        }
        if (existing != null || dao.findSharedChecklistByFileId(fileId) != null) return@withLock
        dao.upsertSharedChecklist(
            SharedChecklistEntity(
                noteId = noteId,
                driveFileId = fileId,
                isOwner = isOwner,
                baseSnapshotJson = itemsAdapter.toJson(localItems(details)),
                baseTitle = details.note.title,
                lastSyncedAt = 0L,
                sharedWith = sharedWith,
            )
        )
    }

    /** Stops syncing on this phone. The note and the Drive file are both kept. */
    suspend fun stopSharing(noteId: String) = dao.deleteSharedChecklist(noteId)

    private suspend fun download(fileId: String, token: String): SharedListDocument {
        val res = api.download(bearer(token), fileId)
        if (res.code() == 404) error("The shared list is gone, or this account can't open it.")
        if (res.code() == 403) error("This Google account doesn't have access to that list.")
        val body = res.body()?.string()
        if (!res.isSuccessful || body == null) error("Couldn't read the shared list (HTTP ${res.code()}).")
        val doc = runCatching { docAdapter.fromJson(body) }.getOrNull()
        if (doc == null || doc.format != SharedListDocument.FORMAT) error("That file isn't a MyKeep shared list.")
        return doc
    }

    private fun documentFor(details: NoteWithDetails) = SharedListDocument(
        title = details.note.title,
        updatedAt = System.currentTimeMillis(),
        items = localItems(details),
    )

    private fun localItems(details: NoteWithDetails): List<SharedListItem> =
        details.sortedChecklist.map { SharedListItem(it.id, it.text, it.isChecked, it.indentLevel) }

    private fun toEntities(noteId: String, items: List<SharedListItem>) = items.mapIndexed { index, item ->
        ChecklistItemEntity(
            id = item.id,
            noteId = noteId,
            text = item.text,
            isChecked = item.isChecked,
            sortOrder = index,
            indentLevel = item.indentLevel,
        )
    }

    private fun decodeItems(json: String): List<SharedListItem> =
        runCatching { itemsAdapter.fromJson(json).orEmpty() }.getOrDefault(emptyList())

    private fun fileNameFor(details: NoteWithDetails) =
        "${details.note.title.ifBlank { "Shared list" }} (MyKeep list).json"

    private fun bearer(token: String) = "Bearer $token"
    private fun quote(s: String) = moshi.adapter(String::class.java).toJson(s)

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
