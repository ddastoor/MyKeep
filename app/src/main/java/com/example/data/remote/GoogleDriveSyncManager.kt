package com.example.data.remote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.IntentSenderRequest
import java.security.MessageDigest
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.NotesRepository
import com.example.data.preferences.VaultKeyMaterial
import com.example.data.vault.hasPlainLockedText
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

@JsonClass(generateAdapter = true)
data class DriveSyncBundle(
    val schemaVersion: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val tags: List<DriveTagDto> = emptyList(),
    val notes: List<DriveNoteDto> = emptyList(),
    /** The PIN-wrapped vault key, so another device can open locked notes once the PIN is entered there. */
    val vault: DriveVaultDto? = null,
)

@JsonClass(generateAdapter = true)
data class DriveVaultDto(
    val keySalt: String,
    val wrappedKey: String,
)

@JsonClass(generateAdapter = true)
data class DriveTagDto(
    val id: String,
    val name: String,
    val parentId: String? = null,
    val colorHex: Long = 0xFF3E6B5C,
    val createdAt: Long = 0L,
)

@JsonClass(generateAdapter = true)
data class DriveChecklistDto(
    val id: String,
    val text: String,
    val isChecked: Boolean,
    val sortOrder: Int,
    val indentLevel: Int = 0,
)

@JsonClass(generateAdapter = true)
data class DriveNoteDto(
    val id: String,
    val title: String,
    val body: String,
    val noteType: String,
    val colorKey: String,
    val isPinned: Boolean,
    val isArchived: Boolean,
    val isTrashed: Boolean,
    val isLocked: Boolean,
    val reminderTimeMillis: Long? = null,
    val locationName: String? = null,
    val locationAddress: String? = null,
    val locationLat: Double? = null,
    val locationLng: Double? = null,
    val locationRadiusMeters: Float = 150f,
    val sourceFingerprint: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val tagIds: List<String> = emptyList(),
    val checklist: List<DriveChecklistDto> = emptyList(),
)

sealed class DriveSyncStatus {
    data object Disconnected : DriveSyncStatus()
    data object Syncing : DriveSyncStatus()
    data class Synced(
        val syncedAtMillis: Long,
        val uploadedNotes: Int,
        val downloadedNotes: Int,
        val remoteFileId: String?,
    ) : DriveSyncStatus()
    data class SetupRequired(
        val packageName: String,
        val sha1Fingerprint: String?,
        val rawError: String,
    ) : DriveSyncStatus()
    data class Error(val message: String) : DriveSyncStatus()
}

class GoogleDriveSyncManager(
    private val repository: NotesRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val driveApi: GoogleDriveApi = GoogleDriveApi.create(),
) {
    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()
    private val bundleAdapter = moshi.adapter(DriveSyncBundle::class.java)

    private val _syncStatus = MutableStateFlow<DriveSyncStatus>(DriveSyncStatus.Disconnected)
    val syncStatus: StateFlow<DriveSyncStatus> = _syncStatus.asStateFlow()

    @Volatile
    private var cachedAccessToken: String? = null

    fun hasActiveSession(): Boolean = !cachedAccessToken.isNullOrBlank()

    fun setAccessToken(token: String?) {
        cachedAccessToken = token
        if (token.isNullOrBlank()) {
            _syncStatus.value = DriveSyncStatus.Disconnected
        }
    }

    fun requestDriveAuthorization(
        activity: Activity,
        onResolutionRequired: (IntentSenderRequest) -> Unit,
        onAuthorized: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val request = AuthorizationRequest.Builder()
            .setRequestedScopes(
                listOf(
                    Scope(GoogleDriveApi.DRIVE_APPDATA_SCOPE),
                    Scope(GoogleDriveApi.DRIVE_FILE_SCOPE),
                )
            )
            .build()

        Identity.getAuthorizationClient(activity)
            .authorize(request)
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    val pendingIntent = result.pendingIntent
                    if (pendingIntent != null) {
                        onResolutionRequired(IntentSenderRequest.Builder(pendingIntent).build())
                    } else {
                        onError("Google Drive authorization required additional consent, but no consent dialog was returned.")
                    }
                } else {
                    val token = result.accessToken
                    if (!token.isNullOrBlank()) {
                        cachedAccessToken = token
                        onAuthorized(token)
                    } else {
                        onError("Google account connected without a Drive access token.")
                    }
                }
            }
            .addOnFailureListener { exc ->
                val raw = exc.localizedMessage ?: "Google Drive authorization unavailable on this device."
                if (isUnregisteredConsoleError(raw)) {
                    val sha1 = getAppSigningSha1(activity)
                    _syncStatus.value = DriveSyncStatus.SetupRequired(
                        packageName = activity.packageName,
                        sha1Fingerprint = sha1,
                        rawError = raw,
                    )
                    onError("Register Android OAuth Client ID for ${activity.packageName} in Google Cloud Console.")
                } else {
                    _syncStatus.value = DriveSyncStatus.Error(raw)
                    onError(raw)
                }
            }
    }

    fun handleAuthorizationIntent(
        activity: Activity,
        data: Intent?,
        onAuthorized: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (data == null) {
            onError("Google Drive sign-in was cancelled.")
            return
        }
        runCatching {
            val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (!token.isNullOrBlank()) {
                cachedAccessToken = token
                onAuthorized(token)
            } else {
                onError("No Google Drive access token received.")
            }
        }.onFailure { exc ->
            val raw = exc.localizedMessage ?: "Failed to complete Google Drive authorization."
            if (isUnregisteredConsoleError(raw)) {
                val sha1 = getAppSigningSha1(activity)
                _syncStatus.value = DriveSyncStatus.SetupRequired(
                    packageName = activity.packageName,
                    sha1Fingerprint = sha1,
                    rawError = raw,
                )
                onError("Register Android OAuth Client ID for ${activity.packageName} in Google Cloud Console.")
            } else {
                _syncStatus.value = DriveSyncStatus.Error(raw)
                onError(raw)
            }
        }
    }

    companion object {
        private fun isUnregisteredConsoleError(message: String): Boolean {
            return message.contains("UNREGISTERED_ON_API_CONSOLE", ignoreCase = true) ||
                message.contains("DEVELOPER_ERROR", ignoreCase = true) ||
                message.contains("10:", ignoreCase = false)
        }

        @Suppress("DEPRECATION")
        fun getAppSigningSha1(context: Context): String? = runCatching {
            val pm = context.packageManager
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                if (signingInfo == null) null
                else if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
                else signingInfo.signingCertificateHistory
            } else {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
            }
            val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return null
            val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
            digest.joinToString(":") { "%02X".format(it) }
        }.getOrNull()
    }

    /**
     * Performs a full bidirectional Last-Write-Wins sync against the user's hidden
     * Google Drive appDataFolder (`mykeep_vault.json`).
     */
    suspend fun syncWithGoogleDrive(accessToken: String? = cachedAccessToken): DriveSyncStatus =
        withContext(Dispatchers.IO) {
            val token = accessToken?.takeIf { it.isNotBlank() }
            if (token == null) {
                val err = DriveSyncStatus.Error("Connect your Google account to sync with Google Drive AppData.")
                _syncStatus.value = err
                return@withContext err
            }

            cachedAccessToken = token
            _syncStatus.value = DriveSyncStatus.Syncing
            val authHeader = "Bearer $token"

            try {
                val listResponse = driveApi.listFiles(bearerToken = authHeader)
                if (!listResponse.isSuccessful) {
                    val errMsg = if (listResponse.code() == 401) {
                        cachedAccessToken = null
                        "Google Drive session expired. Please reconnect your Google account."
                    } else {
                        "Google Drive list failed (HTTP ${listResponse.code()})."
                    }
                    val err = DriveSyncStatus.Error(errMsg)
                    _syncStatus.value = err
                    return@withContext err
                }

                val existingFile = listResponse.body()?.files?.firstOrNull()
                var downloadedCount = 0

                if (existingFile != null) {
                    val downloadResponse = driveApi.downloadFile(bearerToken = authHeader, fileId = existingFile.id)
                    if (downloadResponse.isSuccessful) {
                        val remoteJson = downloadResponse.body()?.string().orEmpty()
                        if (remoteJson.isNotBlank()) {
                            downloadedCount = mergeRemoteBundleJson(remoteJson)
                        }
                    }
                }

                val mergedBundleJson = exportLocalBundleJson()
                val localNotes = repository.getAllNotesOnce()

                val uploadFileId: String? = if (existingFile == null) {
                    val metadataJson = """{"name":"mykeep_vault.json","parents":["appDataFolder"]}"""
                    val createResp = driveApi.createMultipartFile(
                        bearerToken = authHeader,
                        metadata = GoogleDriveApi.jsonPart("metadata", metadataJson),
                        media = GoogleDriveApi.jsonPart("file", mergedBundleJson),
                    )
                    if (!createResp.isSuccessful) {
                        val err = DriveSyncStatus.Error("Drive upload failed (HTTP ${createResp.code()}).")
                        _syncStatus.value = err
                        return@withContext err
                    }
                    createResp.body()?.id
                } else {
                    val body = mergedBundleJson.toRequestBody("application/json; charset=utf-8".toMediaType())
                    val updateResp = driveApi.updateFileMedia(
                        bearerToken = authHeader,
                        fileId = existingFile.id,
                        content = body,
                    )
                    if (!updateResp.isSuccessful) {
                        val err = DriveSyncStatus.Error("Drive update failed (HTTP ${updateResp.code()}).")
                        _syncStatus.value = err
                        return@withContext err
                    }
                    existingFile.id
                }

                repository.markNotesClean(localNotes.map { it.note.id })
                val now = System.currentTimeMillis()
                preferencesRepository.updateDriveAccount(
                    email = "Google Drive AppData Connected",
                    lastSyncedAt = now,
                )
                repository.logCrossAppSync(
                    noteId = "vault",
                    noteTitle = "MyKeep Vault (${localNotes.size} notes)",
                    targetApp = "Google Drive",
                    status = "Synced",
                    details = "Uploaded ${localNotes.size} notes, pulled $downloadedCount updates to appDataFolder",
                )

                val synced = DriveSyncStatus.Synced(
                    syncedAtMillis = now,
                    uploadedNotes = localNotes.size,
                    downloadedNotes = downloadedCount,
                    remoteFileId = uploadFileId,
                )
                _syncStatus.value = synced
                synced
            } catch (e: Exception) {
                val err = DriveSyncStatus.Error(e.localizedMessage ?: "Network error while syncing with Google Drive.")
                _syncStatus.value = err
                err
            }
        }

    /**
     * The bundle uploaded to Drive (and used for JSON export). Locked notes go out only encrypted:
     * the stored ciphertext is used, never the decrypted view, and a locked note that hasn't been
     * encrypted yet (the vault hasn't been opened since it was locked) is left out until it is.
     */
    suspend fun exportLocalBundleJson(): String {
        val notes = repository.getAllNotesStoredOnce().filterNot { it.hasPlainLockedText() }
        val vaultKey = preferencesRepository.vaultKeyMaterial()
        val tags = repository.getAllTagsOnce()
        val bundle = DriveSyncBundle(
            exportedAt = System.currentTimeMillis(),
            tags = tags.map {
                DriveTagDto(
                    id = it.id,
                    name = it.name,
                    parentId = it.parentId,
                    colorHex = it.colorHex,
                    createdAt = it.createdAt,
                )
            },
            notes = notes.map { it.toDriveDto() },
            vault = vaultKey?.let { DriveVaultDto(keySalt = it.salt, wrappedKey = it.wrappedKey) },
        )
        return bundleAdapter.toJson(bundle)
    }

    /**
     * Merges a JSON bundle into Room using Last-Write-Wins on `updatedAt`.
     * Returns count of remote notes created or updated locally.
     */
    suspend fun mergeRemoteBundleJson(json: String): Int {
        val bundle = runCatching { bundleAdapter.fromJson(json) }.getOrNull() ?: return 0
        bundle.vault?.let { preferencesRepository.adoptVaultKeyMaterial(VaultKeyMaterial(it.keySalt, it.wrappedKey)) }

        // Upsert tags in topological order (parents first)
        val remainingTags = bundle.tags.toMutableList()
        val existingTags = repository.getAllTagsOnce().associateBy { it.id }.toMutableMap()
        repeat(bundle.tags.size + 1) {
            val iterator = remainingTags.iterator()
            while (iterator.hasNext()) {
                val tagDto = iterator.next()
                if (tagDto.parentId == null || tagDto.parentId in existingTags) {
                    if (tagDto.id !in existingTags) {
                        val created = repository.createTag(tagDto.name, tagDto.parentId, tagDto.colorHex)
                        existingTags[tagDto.id] = created
                    }
                    iterator.remove()
                }
            }
        }

        val localNotesById = repository.getAllNotesOnce().associateBy { it.note.id }
        var applied = 0
        for (remote in bundle.notes) {
            val local = localNotesById[remote.id]
            if (local == null || remote.updatedAt > local.note.updatedAt) {
                val entity = NoteEntity(
                    id = remote.id,
                    title = remote.title,
                    body = remote.body,
                    noteType = remote.noteType,
                    colorKey = remote.colorKey,
                    isPinned = remote.isPinned,
                    isArchived = remote.isArchived,
                    isTrashed = remote.isTrashed,
                    isLocked = remote.isLocked,
                    reminderTimeMillis = remote.reminderTimeMillis,
                    locationName = remote.locationName,
                    locationAddress = remote.locationAddress,
                    locationLat = remote.locationLat,
                    locationLng = remote.locationLng,
                    locationRadiusMeters = remote.locationRadiusMeters,
                    sourceFingerprint = remote.sourceFingerprint,
                    createdAt = remote.createdAt,
                    updatedAt = remote.updatedAt,
                    isDirty = false,
                )
                val items = remote.checklist.map {
                    ChecklistItemEntity(
                        id = it.id,
                        noteId = remote.id,
                        text = it.text,
                        isChecked = it.isChecked,
                        sortOrder = it.sortOrder,
                        indentLevel = it.indentLevel,
                    )
                }
                repository.saveNoteEdits(entity, items, recordVersion = false)
                remote.tagIds.forEach { oldTagId ->
                    val mapped = existingTags[oldTagId]
                    if (mapped != null) {
                        repository.toggleTagOnNote(remote.id, mapped.id, true)
                    }
                }
                applied++
            }
        }
        return applied
    }

    private fun NoteWithDetails.toDriveDto(): DriveNoteDto = DriveNoteDto(
        id = note.id,
        title = note.title,
        body = note.body,
        noteType = note.noteType,
        colorKey = note.colorKey,
        isPinned = note.isPinned,
        isArchived = note.isArchived,
        isTrashed = note.isTrashed,
        isLocked = note.isLocked,
        reminderTimeMillis = note.reminderTimeMillis,
        locationName = note.locationName,
        locationAddress = note.locationAddress,
        locationLat = note.locationLat,
        locationLng = note.locationLng,
        locationRadiusMeters = note.locationRadiusMeters,
        sourceFingerprint = note.sourceFingerprint,
        createdAt = note.createdAt,
        updatedAt = note.updatedAt,
        tagIds = tags.map { it.id },
        checklist = sortedChecklist.map {
            DriveChecklistDto(
                id = it.id,
                text = it.text,
                isChecked = it.isChecked,
                sortOrder = it.sortOrder,
                indentLevel = it.indentLevel,
            )
        },
    )
}
