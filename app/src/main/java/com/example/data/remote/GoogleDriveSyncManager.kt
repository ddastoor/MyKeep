package com.example.data.remote

import com.example.domain.SyncConflict
import com.example.domain.DeviceName

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.IntentSenderRequest
import java.io.File
import java.security.MessageDigest
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.NotesRepository
import android.accounts.Account
import com.example.data.preferences.VaultKeyMaterial
import com.example.data.vault.VaultRecovery
import com.example.data.vault.hasPlainLockedText
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

@JsonClass(generateAdapter = true)
data class DriveSyncBundle(
    /**
     * 2 adds attachments (media travels as `mykeep_media_<attachment id>` files), deletions and the
     * recurrence, source and when-done fields. In a version 2 bundle a missing field means empty;
     * in an older one it means "unknown", so the local value is kept.
     */
    val schemaVersion: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val tags: List<DriveTagDto> = emptyList(),
    val notes: List<DriveNoteDto> = emptyList(),
    /** The PIN-wrapped vault key, so another device can open locked notes once the PIN is entered there. */
    val vault: DriveVaultDto? = null,
    /** Notes deleted for good, so other devices delete them too (kept for 180 days). */
    val deletedNotes: List<DriveTombstoneDto>? = null,
    /**
     * Which notes are live shared lists, so the phone and the web app sync the same Drive file
     * instead of each making its own. Missing (an older app) means "unknown": local links stay.
     */
    val sharedLists: List<DriveSharedListDto>? = null,
    /** Shared-list files a device stopped syncing (id = Drive file id), so the others stop too. */
    val stoppedSharedLists: List<DriveTombstoneDto>? = null,
    /** The editable AI prompt library (PromptLibrary.kt); missing means "unknown, keep yours". */
    val promptLibrary: com.example.ai.PromptLibraryDto? = null,
)

@JsonClass(generateAdapter = true)
data class DriveSharedListDto(
    val noteId: String,
    val fileId: String,
    val isOwner: Boolean,
    val sharedWith: String = "",
)

@JsonClass(generateAdapter = true)
data class DriveTombstoneDto(
    val id: String,
    val deletedAt: Long,
)

@JsonClass(generateAdapter = true)
data class DriveAttachmentDto(
    val id: String,
    val type: String,
    val caption: String = "",
    val mimeType: String = "",
    val durationMs: Long = 0L,
    val createdAt: Long = 0L,
    val transcript: String = "",
    /** The link of a LINK_PREVIEW attachment; other attachments' files are synced separately. */
    val url: String? = null,
)

@JsonClass(generateAdapter = true)
data class DriveVaultDto(
    val keySalt: String,
    val wrappedKey: String,
    /** The vault key wrapped under the recovery kit's code, when a kit was made. */
    val recoverySalt: String? = null,
    val recoveryWrappedKey: String? = null,
    val recoveryCreatedAt: Long? = null,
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
    /** A sensitive note's password-wrapped key; its text is encrypted with that key. */
    val sensitiveKey: String? = null,
    // Schema version 2
    val attachments: List<DriveAttachmentDto>? = null,
    val recurrenceRule: String? = null,
    val nextResetAt: Long? = null,
    val lastResetAt: Long? = null,
    val sourceUrl: String? = null,
    val sourceLabel: String? = null,
    val whenDone: String? = null,
    val expiresAt: Long? = null,
    val doneAt: Long? = null,
    val destructAt: Long? = null,
    /** Tags the note is pinned in; null (older apps) keeps the local value. */
    val pinnedInTags: List<String>? = null,
    /** Device that last changed the note, e.g. "Pixel 8" or "Web (Chrome on Windows)". */
    val lastEditedBy: String? = null,
    /** The other side of a sync conflict (JSON, see [com.example.domain.SyncConflict]); null when none. */
    val conflict: String? = null,
    /** Card cover, `img:<attachment id>` or `grad:<name>`; null in older bundles means "keep local". Database v9. */
    val coverKey: String? = null,
    /** Position in the custom order; null in older bundles means "keep local". Database v9. */
    val manualOrder: Double? = null,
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
    /** Where downloaded images, drawings and voice notes are saved; null leaves media out of sync. */
    private val attachmentsDir: File? = null,
    /** The AI prompt library, which travels in the same bundle; null leaves it out of sync. */
    private val promptLibrary: com.example.ai.PromptLibraryStore? = null,
    /** Optional AI key store for opt-in end-to-end encrypted AI key sync (`mykeep_ai_key.enc.json`). */
    private val aiKeys: com.example.ai.AiKeyStore? = null,
) {
    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()
    private val bundleAdapter = moshi.adapter(DriveSyncBundle::class.java)

    private val _syncStatus = MutableStateFlow<DriveSyncStatus>(DriveSyncStatus.Disconnected)
    val syncStatus: StateFlow<DriveSyncStatus> = _syncStatus.asStateFlow()

    /** Overall deadline for the notes pull/merge/push phase so flaky cellular never hangs forever. */
    var noteSyncTimeoutMs: Long = 90_000L
    /** Per-cycle time budget for media uploads/downloads after notes are already synced. */
    var mediaSyncTimeoutMs: Long = 45_000L
    /** Deadline for silent Google Play Services token refresh on app launch / cellular handoff. */
    var restoreSessionTimeoutMs: Long = 20_000L

    @Volatile
    private var cachedAccessToken: String? = null

    fun hasActiveSession(): Boolean = !cachedAccessToken.isNullOrBlank()

    fun setAccessToken(token: String?) {
        cachedAccessToken = token
        if (token.isNullOrBlank()) {
            _syncStatus.value = DriveSyncStatus.Disconnected
        }
    }

    /** The Google account the user picked when signing in, if known. */
    @Volatile
    var signedInEmail: String? = null
        private set

    fun setSignedInAccount(email: String?) {
        signedInEmail = email?.takeIf { it.contains("@") }
    }

    /**
     * Signs in with Google and asks for Drive access. With [chooseAccount] Google always shows its
     * account picker, so the user decides which Google account MyKeep uses.
     */
    fun requestDriveAuthorization(
        activity: Activity,
        onResolutionRequired: (IntentSenderRequest) -> Unit,
        onAuthorized: (String) -> Unit,
        onError: (String) -> Unit,
        chooseAccount: Boolean = true,
    ) {
        val request = buildAuthorizationRequest(
            accountEmail = if (chooseAccount) null else signedInEmail,
            chooseAccount = chooseAccount,
        )

        Identity.getAuthorizationClient(activity)
            .authorize(request)
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    val pendingIntent = result.pendingIntent
                    if (pendingIntent != null) {
                        onResolutionRequired(IntentSenderRequest.Builder(pendingIntent).build())
                    } else {
                        onError("Google sign-in needed your consent, but Google didn't open its sign-in screen.")
                    }
                } else {
                    val token = result.accessToken
                    if (!token.isNullOrBlank()) {
                        cachedAccessToken = token
                        emailFrom(result)?.let { signedInEmail = it }
                        onAuthorized(token)
                    } else {
                        onError("Google account connected without a Drive access token.")
                    }
                }
            }
            .addOnFailureListener { exc -> reportAuthFailure(activity, exc, onError) }
    }

    fun handleAuthorizationIntent(
        activity: Activity,
        data: Intent?,
        onAuthorized: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (data == null) {
            onError("Google sign-in was cancelled.")
            return
        }
        runCatching {
            val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (!token.isNullOrBlank()) {
                cachedAccessToken = token
                emailFrom(result)?.let { signedInEmail = it }
                onAuthorized(token)
            } else {
                onError("No Google Drive access token received.")
            }
        }.onFailure { exc -> reportAuthFailure(activity, exc, onError) }
    }

    /**
     * Gets a fresh token for the account the user signed in with before, without showing any
     * Google screens. Returns null if Google needs the user to sign in again or Play Services times out.
     */
    suspend fun restoreSession(context: Context, email: String): String? =
        withTimeoutOrNull(restoreSessionTimeoutMs) {
            suspendCancellableCoroutine { cont ->
                signedInEmail = email
                val request = buildAuthorizationRequest(accountEmail = email, chooseAccount = false)
                runCatching {
                    Identity.getAuthorizationClient(context)
                        .authorize(request)
                        .addOnSuccessListener { result ->
                            if (!cont.isActive) return@addOnSuccessListener
                            val token = result.accessToken
                            if (!result.hasResolution() && !token.isNullOrBlank()) {
                                cachedAccessToken = token
                                cont.resume(token)
                            } else {
                                cont.resume(null)
                            }
                        }
                        .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
        }

    /** Signs out: forgets the token and removes MyKeep's access to the Google account. */
    suspend fun signOut(context: Context) {
        val email = signedInEmail
        val token = cachedAccessToken
        cachedAccessToken = null
        signedInEmail = null
        _syncStatus.value = DriveSyncStatus.Disconnected
        val client = runCatching { Identity.getAuthorizationClient(context) }.getOrNull() ?: return
        if (token != null) {
            awaitQuietly { client.clearToken(ClearTokenRequest.builder().setToken(token).build()) }
        }
        if (email != null) {
            awaitQuietly {
                client.revokeAccess(
                    RevokeAccessRequest.builder()
                        .setAccount(Account(email, GOOGLE_ACCOUNT_TYPE))
                        .setScopes(SIGN_IN_SCOPES.map { Scope(it) })
                        .build()
                )
            }
        }
    }

    private suspend fun awaitQuietly(start: () -> Task<*>) {
        suspendCancellableCoroutine { cont ->
            runCatching {
                start()
                    .addOnCompleteListener { cont.resume(Unit) }
            }.onFailure { cont.resume(Unit) }
        }
    }

    private fun reportAuthFailure(activity: Activity, exc: Throwable, onError: (String) -> Unit) {
        val raw = exc.localizedMessage ?: "Google sign-in isn't available on this device."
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

    companion object {
        private val syncMutex = Mutex()

        private const val GOOGLE_ACCOUNT_TYPE = "com.google"

        /** Drive storage for the notes, plus the account's email so MyKeep can show who is signed in. */
        val SIGN_IN_SCOPES = listOf(
            GoogleDriveApi.DRIVE_APPDATA_SCOPE,
            GoogleDriveApi.DRIVE_FILE_SCOPE,
            "email",
        )

        fun buildAuthorizationRequest(accountEmail: String?, chooseAccount: Boolean): AuthorizationRequest {
            val builder = AuthorizationRequest.Builder()
                .setRequestedScopes(SIGN_IN_SCOPES.map { Scope(it) })
            if (chooseAccount) {
                builder.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
            } else if (!accountEmail.isNullOrBlank()) {
                builder.setAccount(Account(accountEmail, GOOGLE_ACCOUNT_TYPE))
            }
            return builder.build()
        }

        private fun emailFrom(result: AuthorizationResult): String? = runCatching {
            val account = result.toGoogleSignInAccount()
            account?.email ?: account?.account?.name
        }.getOrNull()?.takeIf { it.contains("@") }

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
        // One sync at a time in the whole app: an automatic sync, the background worker and a
        // tap on Sync Now must not interleave.
        syncMutex.withLock { syncOnce(accessToken) }

    private suspend fun syncOnce(accessToken: String?): DriveSyncStatus =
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
            val startedAt = System.currentTimeMillis()

            try {
                val synced = withTimeout(noteSyncTimeoutMs) {
                    val listResponse = driveApi.listFiles(bearerToken = authHeader)
                    if (!listResponse.isSuccessful) {
                        val errMsg = if (listResponse.code() == 401) {
                            cachedAccessToken = null
                            "Google Drive session expired. Please reconnect your Google account."
                        } else {
                            "Google Drive list failed (HTTP ${listResponse.code()})."
                        }
                        return@withTimeout DriveSyncStatus.Error(errMsg)
                    }

                    val existingFile = listResponse.body()?.files?.firstOrNull()
                    var downloadedCount = 0

                    if (existingFile != null) {
                        // Never upload without reading Drive's copy first: on a fresh install this
                        // phone is empty, and uploading would replace the notes saved in Drive.
                        val downloadResponse = driveApi.downloadFile(bearerToken = authHeader, fileId = existingFile.id)
                        if (!downloadResponse.isSuccessful) {
                            return@withTimeout DriveSyncStatus.Error(
                                "Couldn't read your notes from Google Drive (HTTP ${downloadResponse.code()}). Nothing was changed; try again."
                            )
                        }
                        val remoteJson = downloadResponse.body()?.string().orEmpty()
                        if (remoteJson.isNotBlank()) {
                            if (runCatching { bundleAdapter.fromJson(remoteJson) }.getOrNull() == null) {
                                return@withTimeout DriveSyncStatus.Error(
                                    "Your notes in Google Drive couldn't be read, so they were left as they are."
                                )
                            }
                            downloadedCount = mergeRemoteBundleJson(remoteJson)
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
                            return@withTimeout DriveSyncStatus.Error("Drive upload failed (HTTP ${createResp.code()}).")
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
                            return@withTimeout DriveSyncStatus.Error("Drive update failed (HTTP ${updateResp.code()}).")
                        }
                        existingFile.id
                    }

                    repository.stampEditedBy(DeviceName.current)
                    repository.markNotesClean(localNotes.map { it.note.id })

                    // Resolve the account email when Play Services didn't include it in the auth result,
                    // so silent session restore and background sync work reliably on future launches.
                    if (signedInEmail == null) {
                        val existingEmail = preferencesRepository.preferencesFlow.first().signedInEmail
                        if (existingEmail != null) {
                            signedInEmail = existingEmail
                        } else {
                            withTimeoutOrNull(10_000L) {
                                runCatching { driveApi.getUserInfo(authHeader) }.getOrNull()
                                    ?.takeIf { it.isSuccessful }?.body()?.email
                                    ?.takeIf { it.contains("@") }
                            }?.let { signedInEmail = it }
                        }
                    }

                    val now = System.currentTimeMillis()
                    val elapsed = formatDuration(now - startedAt)
                    preferencesRepository.updateDriveAccount(
                        email = signedInEmail ?: "Google Drive AppData Connected",
                        lastSyncedAt = now,
                    )
                    repository.logCrossAppSync(
                        noteId = "vault",
                        noteTitle = "MyKeep Vault (${localNotes.size} notes)",
                        targetApp = "Google Drive",
                        status = "Synced",
                        details = "Uploaded ${localNotes.size} notes, pulled $downloadedCount updates to appDataFolder ($elapsed)",
                    )

                    DriveSyncStatus.Synced(
                        syncedAtMillis = now,
                        uploadedNotes = localNotes.size,
                        downloadedNotes = downloadedCount,
                        remoteFileId = uploadFileId,
                    )
                }

                _syncStatus.value = synced
                if (synced is DriveSyncStatus.Error) {
                    val elapsed = formatDuration(System.currentTimeMillis() - startedAt)
                    runCatching {
                        repository.logCrossAppSync(
                            noteId = "vault",
                            noteTitle = "Google Drive sync",
                            targetApp = "Google Drive",
                            status = "Failed",
                            details = "${synced.message} ($elapsed)",
                        )
                    }
                }

                // Images and voice notes go AFTER marking notes Synced, with a bounded per-cycle
                // budget so slow cellular media transfers never leave the UI stuck on "Syncing…".
                if (synced is DriveSyncStatus.Synced) {
                    // Sync the separate opt-in encrypted AI key envelope (isolated so errors never fail note sync).
                    runCatching { withTimeoutOrNull(20_000L) { syncAiKeyFileInternal(authHeader) } }

                    val mediaCompleted = withTimeoutOrNull(mediaSyncTimeoutMs) {
                        syncMediaFiles(authHeader)
                        true
                    }
                    if (mediaCompleted == null) {
                        runCatching {
                            repository.logCrossAppSync(
                                noteId = "vault",
                                noteTitle = "Media sync",
                                targetApp = "Google Drive",
                                status = "Deferred",
                                details = "Paused after ${formatDuration(mediaSyncTimeoutMs)}; remaining attachments will finish on the next sync",
                            )
                        }
                    }
                }
                synced
            } catch (_: TimeoutCancellationException) {
                val err = DriveSyncStatus.Error("Google Drive sync timed out on this connection. Try again when signal improves.")
                _syncStatus.value = err
                val elapsed = formatDuration(System.currentTimeMillis() - startedAt)
                runCatching {
                    repository.logCrossAppSync(
                        noteId = "vault",
                        noteTitle = "Google Drive sync",
                        targetApp = "Google Drive",
                        status = "Failed",
                        details = "${err.message} ($elapsed)",
                    )
                }
                err
            } catch (e: CancellationException) {
                if (_syncStatus.value is DriveSyncStatus.Syncing) {
                    _syncStatus.value = DriveSyncStatus.Disconnected
                }
                throw e
            } catch (e: Exception) {
                val err = DriveSyncStatus.Error(e.localizedMessage ?: "Network error while syncing with Google Drive.")
                _syncStatus.value = err
                val elapsed = formatDuration(System.currentTimeMillis() - startedAt)
                runCatching {
                    repository.logCrossAppSync(
                        noteId = "vault",
                        noteTitle = "Google Drive sync",
                        targetApp = "Google Drive",
                        status = "Failed",
                        details = "${err.message} ($elapsed)",
                    )
                }
                err
            }
        }

    private fun formatDuration(ms: Long): String =
        if (ms < 1_000L) "<1s" else String.format(java.util.Locale.US, "%.1fs", ms / 1000.0)

    /**
     * The bundle uploaded to Drive (and used for JSON export). Locked notes go out only encrypted:
     * the stored ciphertext is used, never the decrypted view, and a locked note that hasn't been
     * encrypted yet (the vault hasn't been opened since it was locked) is left out until it is.
     */
    suspend fun exportLocalBundleJson(): String {
        val notes = repository.getAllNotesStoredOnce().filterNot { it.hasPlainLockedText() }
        val vaultKey = preferencesRepository.vaultKeyMaterial()
        val recovery = preferencesRepository.vaultRecoveryMaterial()
        val tags = repository.getAllTagsOnce()
        val now = System.currentTimeMillis()
        val bundle = DriveSyncBundle(
            schemaVersion = SCHEMA_VERSION,
            exportedAt = now,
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
            vault = vaultKey?.let {
                DriveVaultDto(
                    keySalt = it.salt, wrappedKey = it.wrappedKey,
                    recoverySalt = recovery?.salt, recoveryWrappedKey = recovery?.wrappedKey, recoveryCreatedAt = recovery?.createdAt,
                )
            },
            deletedNotes = preferencesRepository.syncTombstones()
                .filter { now - it.value <= TOMBSTONE_TTL_MS }
                .map { DriveTombstoneDto(it.key, it.value) },
            sharedLists = repository.createSharedChecklistSync().allShared()
                .map { DriveSharedListDto(it.noteId, it.driveFileId, it.isOwner, it.sharedWith) },
            stoppedSharedLists = preferencesRepository.stoppedSharedLists()
                .filter { now - it.value <= TOMBSTONE_TTL_MS }
                .map { DriveTombstoneDto(it.key, it.value) },
            promptLibrary = promptLibrary?.bundleDto(),
        )
        return bundleAdapter.toJson(bundle)
    }

    /**
     * Merges a JSON bundle into Room using Last-Write-Wins on `updatedAt`. Notes deleted for good
     * on another device are deleted here too, unless they were edited here after that.
     * Returns how many notes were created, updated or deleted locally.
     */
    /** Notes found changed on both sides in the last merge. */
    @Volatile
    var conflictsFound: Int = 0
        private set

    private fun snapshotOf(n: NoteWithDetails, device: String) = SyncConflict.Snapshot(
        n.note.title, n.note.body, n.note.noteType,
        n.sortedChecklist.map { SyncConflict.Item(it.text, it.isChecked, it.indentLevel) },
        n.note.updatedAt, device,
    )

    /**
     * A dry-run restore of a backup file: parses it as a restore would and counts what it would
     * bring back, saving nothing. Null when the file isn't a readable MyKeep backup.
     */
    fun testRestore(json: String): com.example.domain.BackupSchedule.Stats? {
        val bundle = runCatching { bundleAdapter.fromJson(json) }.getOrNull() ?: return null
        val tombs = bundle.deletedNotes.orEmpty().associate { it.id to it.deletedAt }
        val live = bundle.notes.filter { n -> !n.isTrashed && (tombs[n.id]?.let { it < n.updatedAt } ?: true) }
        return com.example.domain.BackupSchedule.Stats(
            notes = live.size,
            tags = bundle.tags.size,
            lockedNotes = live.count { it.isLocked },
            hasVault = bundle.vault != null,
            exportedAt = bundle.exportedAt,
        )
    }

    suspend fun mergeRemoteBundleJson(json: String): Int {
        conflictsFound = 0
        val bundle = runCatching { bundleAdapter.fromJson(json) }.getOrNull() ?: return 0
        bundle.vault?.let { v ->
            preferencesRepository.adoptVaultKeyMaterial(VaultKeyMaterial(v.keySalt, v.wrappedKey))
            if (v.recoverySalt != null && v.recoveryWrappedKey != null) {
                preferencesRepository.adoptVaultRecovery(VaultRecovery.Material(v.recoverySalt, v.recoveryWrappedKey, v.recoveryCreatedAt ?: 0L))
            }
        }
        val now = System.currentTimeMillis()
        val v2 = bundle.schemaVersion >= 2

        // Tags, parents first: the same id, else the same name under the same parent, else a new
        // tag that keeps the other device's id.
        val tagMap = mutableMapOf<String, String>()
        val localTags = repository.getAllTagsOnce().toMutableList()
        var pending = bundle.tags
        repeat(bundle.tags.size + 1) {
            if (pending.isEmpty()) return@repeat
            val next = mutableListOf<DriveTagDto>()
            for (dto in pending) {
                val remoteParent = dto.parentId
                if (remoteParent != null && remoteParent !in tagMap && localTags.none { it.id == remoteParent }) {
                    next += dto
                    continue
                }
                val parent = remoteParent?.let { tagMap[it] ?: it }
                val sameId = localTags.firstOrNull { it.id == dto.id }
                val sameName = localTags.firstOrNull {
                    it.name.trim().equals(dto.name.trim(), ignoreCase = true) && it.parentId == parent
                }
                when {
                    sameId != null -> tagMap[dto.id] = sameId.id
                    sameName != null -> tagMap[dto.id] = sameName.id
                    else -> {
                        val tag = TagEntity(
                            id = dto.id,
                            name = dto.name.trim(),
                            parentId = parent,
                            colorHex = dto.colorHex,
                            createdAt = dto.createdAt.takeIf { it > 0 } ?: now,
                        )
                        repository.upsertSyncedTag(tag)
                        localTags += tag
                        tagMap[dto.id] = tag.id
                    }
                }
            }
            // Parents that never arrive: keep those tags at the top level.
            pending = if (next.size == pending.size) next.map { it.copy(parentId = null) } else next
        }

        val tombstones = mutableMapOf<String, Long>()
        (preferencesRepository.syncTombstones().map { it.key to it.value } +
            bundle.deletedNotes.orEmpty().map { it.id to it.deletedAt })
            .filter { now - it.second <= TOMBSTONE_TTL_MS }
            .forEach { (id, at) -> tombstones[id] = maxOf(tombstones[id] ?: 0L, at) }

        val localNotes = repository.getAllNotesStoredOnce()
        val localById = localNotes.associateBy { it.note.id }
        val toDelete = localNotes.filter { n -> tombstones[n.note.id]?.let { it >= n.note.updatedAt } == true }
            .map { it.note.id }
        repository.deleteSyncedNotes(toDelete)

        var applied = toDelete.size
        val stillHere = localNotes.filter { it.note.id !in toDelete }.associate { it.note.id to it.note.updatedAt }
            .toMutableMap()
        val lastSyncedAt = preferencesRepository.preferencesFlow.first().driveLastSyncedAt
        for (remote in bundle.notes) {
            if (tombstones[remote.id]?.let { it >= remote.updatedAt } == true) continue
            val local = localById[remote.id]?.takeIf { it.note.id !in toDelete }
            // Edited here and on another device since the last sync: last write still wins, but the
            // other copy is kept in conflictJson so the user can compare and choose. The note's time
            // moves on by 1 ms so the other device picks up the conflict too.
            if (local != null && local.note.conflictJson == null && remote.conflict == null &&
                SyncConflict.isConflict(
                    localDirty = local.note.isDirty,
                    isPrivate = local.note.isPrivate || remote.isLocked || remote.sensitiveKey != null,
                    remoteUpdatedAt = remote.updatedAt,
                    lastSyncedAt = lastSyncedAt,
                    differs = SyncConflict.contentDiffers(
                        local.note.title, local.note.body, local.sortedChecklist.map { it.text to it.isChecked },
                        remote.title, remote.body, remote.checklist.sortedBy { it.sortOrder }.map { it.text to it.isChecked },
                    ),
                )
            ) {
                if (remote.updatedAt > local.note.updatedAt) {
                    applyRemoteNote(remote, local, tagMap, v2, conflictWith = SyncConflict.toJson(snapshotOf(local, DeviceName.current)))
                    stillHere[remote.id] = remote.updatedAt + 1
                } else {
                    val theirs = SyncConflict.Snapshot(
                        remote.title, remote.body, remote.noteType,
                        remote.checklist.sortedBy { it.sortOrder }.map { SyncConflict.Item(it.text, it.isChecked, it.indentLevel) },
                        remote.updatedAt, remote.lastEditedBy ?: "another device",
                    )
                    repository.setSyncConflict(local.note.id, SyncConflict.toJson(theirs), local.note.updatedAt + 1)
                }
                conflictsFound++
                applied++
                continue
            }
            if (local != null && remote.updatedAt <= local.note.updatedAt) continue
            applyRemoteNote(remote, local, tagMap, v2)
            stillHere[remote.id] = remote.updatedAt
            applied++
        }
        // A note edited after it was deleted elsewhere comes back, so its deletion is forgotten.
        tombstones.entries.removeAll { (id, at) -> stillHere[id]?.let { it > at } == true }
        preferencesRepository.setSyncTombstones(tombstones)
        mergeSharedLists(bundle, now)
        promptLibrary?.mergeFromBundle(bundle.promptLibrary)
        return applied
    }

    /** Adopts the shared-list links another device made, and drops the ones it stopped. */
    private suspend fun mergeSharedLists(bundle: DriveSyncBundle, now: Long) {
        val stopped = mutableMapOf<String, Long>()
        (preferencesRepository.stoppedSharedLists().map { it.key to it.value } +
            bundle.stoppedSharedLists.orEmpty().map { it.id to it.deletedAt })
            .filter { now - it.second <= TOMBSTONE_TTL_MS }
            .forEach { (id, at) -> stopped[id] = maxOf(stopped[id] ?: 0L, at) }
        preferencesRepository.setStoppedSharedLists(stopped)
        val sharing = repository.createSharedChecklistSync()
        sharing.allShared().filter { it.driveFileId in stopped }.forEach { sharing.stopSharing(it.noteId) }
        for (remote in bundle.sharedLists.orEmpty()) {
            if (remote.fileId in stopped) continue
            val local = sharing.getShared(remote.noteId)
            when {
                local == null -> sharing.adoptLink(remote.noteId, remote.fileId, remote.isOwner, remote.sharedWith)
                local.driveFileId == remote.fileId && remote.sharedWith.isNotBlank() -> {
                    val people = (local.sharedWith.split(",") + remote.sharedWith.split(","))
                        .map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString(", ")
                    if (people != local.sharedWith) sharing.adoptLink(local.noteId, local.driveFileId, local.isOwner, people)
                }
            }
        }
    }

    private suspend fun applyRemoteNote(
        remote: DriveNoteDto,
        local: NoteWithDetails?,
        tagMap: Map<String, String>,
        v2: Boolean,
        /** Set when this is a conflict: the local copy's snapshot, kept beside the remote text. */
        conflictWith: String? = null,
    ) {
        val base = local?.note ?: NoteEntity(id = remote.id)
        // Fields an older bundle doesn't carry keep their local values.
        fun <T> v2Field(remoteValue: T?, localValue: T?): T? = if (v2 || remoteValue != null) remoteValue else localValue
        val entity = base.copy(
            title = remote.title,
            body = remote.body,
            noteType = remote.noteType,
            colorKey = remote.colorKey,
            isPinned = remote.isPinned,
            isArchived = remote.isArchived,
            isTrashed = remote.isTrashed,
            isLocked = remote.isLocked,
            sensitiveKey = remote.sensitiveKey,
            reminderTimeMillis = remote.reminderTimeMillis,
            locationName = remote.locationName,
            locationAddress = remote.locationAddress,
            locationLat = remote.locationLat,
            locationLng = remote.locationLng,
            locationRadiusMeters = remote.locationRadiusMeters,
            sourceFingerprint = remote.sourceFingerprint,
            recurrenceRule = v2Field(remote.recurrenceRule, base.recurrenceRule),
            nextResetAt = v2Field(remote.nextResetAt, base.nextResetAt),
            lastResetAt = v2Field(remote.lastResetAt, base.lastResetAt),
            sourceUrl = v2Field(remote.sourceUrl, base.sourceUrl),
            sourceLabel = v2Field(remote.sourceLabel, base.sourceLabel),
            whenDone = v2Field(remote.whenDone, base.whenDone),
            expiresAt = v2Field(remote.expiresAt, base.expiresAt),
            doneAt = v2Field(remote.doneAt, base.doneAt),
            destructAt = v2Field(remote.destructAt, base.destructAt),
            coverKey = if (remote.coverKey != null || remote.manualOrder != null) remote.coverKey else base.coverKey,
            manualOrder = remote.manualOrder ?: base.manualOrder,
            createdAt = remote.createdAt,
            updatedAt = if (conflictWith != null) remote.updatedAt + 1 else remote.updatedAt,
            isDirty = conflictWith != null,
            pinnedInTags = remote.pinnedInTags?.map { tagMap[it] ?: it }?.distinct()?.joinToString(",") ?: base.pinnedInTags,
            lastEditedBy = remote.lastEditedBy ?: base.lastEditedBy,
            conflictJson = conflictWith ?: remote.conflict,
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
        val localAttachments = local?.attachments.orEmpty().associateBy { it.id }
        val attachments = remote.attachments?.map { dto ->
            val mine = localAttachments[dto.id]
            AttachmentEntity(
                id = dto.id,
                noteId = remote.id,
                type = dto.type,
                localPath = when {
                    dto.type == AttachmentType.LINK_PREVIEW -> dto.url ?: mine?.localPath.orEmpty()
                    mine != null -> mine.localPath
                    else -> mediaFileFor(dto.id, dto.mimeType)?.path.orEmpty()
                },
                caption = dto.caption,
                mimeType = dto.mimeType,
                durationMs = dto.durationMs,
                createdAt = dto.createdAt.takeIf { it > 0 } ?: remote.updatedAt,
                transcript = dto.transcript,
            )
        }
        repository.applySyncedNote(
            note = entity,
            checklistItems = items,
            tagIds = remote.tagIds.map { tagMap[it] ?: it }.distinct(),
            attachments = attachments,
        )
    }

    /** Where a synced media file is saved on this device. */
    private fun mediaFileFor(attachmentId: String, mimeType: String): File? =
        attachmentsDir?.let { File(it, "sync_${attachmentId}.${extensionFor(mimeType)}") }

    /**
     * Syncs the separate opt-in end-to-end encrypted AI key file (`mykeep_ai_key.enc.json`) in
     * Google Drive `appDataFolder`. Returns true if Drive was reached and the sync completed.
     */
    suspend fun syncAiKeyFile(accessToken: String? = cachedAccessToken): Boolean =
        syncMutex.withLock {
            val token = accessToken?.takeIf { it.isNotBlank() } ?: return@withLock false
            withContext(Dispatchers.IO) {
                runCatching { syncAiKeyFileInternal("Bearer $token") }.getOrDefault(false)
            }
        }

    private suspend fun syncAiKeyFileInternal(authHeader: String): Boolean {
        val store = aiKeys ?: return false
        val fileName = com.example.ai.AiKeySyncCrypto.DRIVE_FILE_NAME
        val listResp = driveApi.listFiles(
            bearerToken = authHeader,
            query = "name = '$fileName' and trashed = false",
        )
        if (!listResp.isSuccessful) return false
        val files = listResp.body()?.files.orEmpty()
        val state = store.state.value

        if (state.pendingRemoteDelete) {
            files.forEach { f ->
                val delResp = driveApi.deleteFile(bearerToken = authHeader, fileId = f.id)
                if (!delResp.isSuccessful && delResp.code() != 404) return false
            }
            store.markRemoteDeleted()
            return true
        }

        val primary = files.firstOrNull()
        val remoteEnv = if (primary != null) {
            val dl = driveApi.downloadFile(bearerToken = authHeader, fileId = primary.id)
            if (dl.isSuccessful) com.example.ai.AiKeySyncEnvelope.fromJsonString(dl.body()?.string()) else null
        } else null

        val pending = state.pendingSyncUpload
        if (pending != null) {
            if (remoteEnv == null || pending.updatedAt >= remoteEnv.updatedAt) {
                val json = pending.toJsonString()
                val ok = if (primary != null) {
                    driveApi.updateFileMedia(
                        bearerToken = authHeader,
                        fileId = primary.id,
                        content = json.toRequestBody("application/json; charset=utf-8".toMediaType()),
                    ).isSuccessful
                } else {
                    val meta = """{"name":"$fileName","parents":["appDataFolder"]}"""
                    driveApi.createMultipartFile(
                        bearerToken = authHeader,
                        metadata = GoogleDriveApi.jsonPart("metadata", meta),
                        media = GoogleDriveApi.jsonPart("file", json),
                    ).isSuccessful
                }
                if (ok) store.markSyncUploaded(pending)
                return ok
            }
            // A newer envelope arrived from another device: surface it without silently overwriting.
            store.setRemoteSyncEnvelope(remoteEnv)
            return true
        }

        store.setRemoteSyncEnvelope(remoteEnv)
        return true
    }

    /**
     * Images, drawings, voice notes and videos travel as their own appDataFolder files named
     * `mykeep_media_<attachment id>`: uploads the ones Drive doesn't have and downloads the ones
     * this device is missing. A media failure never fails the note sync; it is retried next time.
     */
    private suspend fun syncMediaFiles(authHeader: String) {
        val dir = attachmentsDir ?: return
        try {
            val remote = mutableMapOf<String, DriveFileItem>()
            var pageToken: String? = null
            do {
                val page = driveApi.listFilesPage(
                    bearerToken = authHeader,
                    query = "name contains '$MEDIA_PREFIX' and trashed = false",
                    pageToken = pageToken,
                )
                if (!page.isSuccessful) return
                page.body()?.files.orEmpty().forEach { remote[it.name.removePrefix(MEDIA_PREFIX)] = it }
                pageToken = page.body()?.nextPageToken
            } while (!pageToken.isNullOrBlank())

            val attachments = repository.getAllNotesStoredOnce()
                .flatMap { it.attachments }
                .filter { it.type != AttachmentType.LINK_PREVIEW }
            for (attachment in attachments) {
                val file = File(attachment.localPath)
                val remoteFile = remote[attachment.id]
                if (file.isFile && remoteFile == null) {
                    val metadata = """{"name":"$MEDIA_PREFIX${attachment.id}","parents":["appDataFolder"]}"""
                    try {
                        driveApi.createMultipartFile(
                            bearerToken = authHeader,
                            metadata = GoogleDriveApi.jsonPart("metadata", metadata),
                            media = GoogleDriveApi.filePart("file", file, attachment.mimeType.ifBlank { mimeFor(file) }),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A single media failure never fails the note sync; retried on the next cycle.
                    }
                } else if (!file.isFile && remoteFile != null) {
                    try {
                        val response = driveApi.downloadFile(bearerToken = authHeader, fileId = remoteFile.id)
                        val body = response.body()
                        if (response.isSuccessful && body != null) {
                            val target = if (attachment.localPath.startsWith(dir.path)) file
                            else mediaFileFor(attachment.id, attachment.mimeType)!!
                            target.parentFile?.mkdirs()
                            val partial = File(target.path + ".part")
                            body.byteStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
                            partial.renameTo(target)
                            if (target.path != attachment.localPath) {
                                repository.setSyncedAttachmentPath(attachment, target.path)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A single media failure never fails the note sync; retried on the next cycle.
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Media sync failure never fails note sync.
        }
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
        sensitiveKey = note.sensitiveKey,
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
        attachments = attachments.sortedBy { it.createdAt }.map {
            DriveAttachmentDto(
                id = it.id,
                type = it.type,
                caption = it.caption,
                mimeType = it.mimeType.ifBlank { if (it.type == AttachmentType.LINK_PREVIEW) "" else mimeFor(File(it.localPath)) },
                durationMs = it.durationMs,
                createdAt = it.createdAt,
                transcript = it.transcript,
                url = if (it.type == AttachmentType.LINK_PREVIEW) it.localPath else null,
            )
        },
        recurrenceRule = note.recurrenceRule,
        nextResetAt = note.nextResetAt,
        lastResetAt = note.lastResetAt,
        sourceUrl = note.sourceUrl,
        sourceLabel = note.sourceLabel,
        whenDone = note.whenDone,
        expiresAt = note.expiresAt,
        doneAt = note.doneAt,
        destructAt = note.destructAt,
        pinnedInTags = note.pinnedTagIds.toList(),
        lastEditedBy = if (note.isDirty) DeviceName.current else note.lastEditedBy,
        conflict = note.conflictJson,
        coverKey = note.coverKey,
        manualOrder = note.manualOrder,
    )
}

private const val SCHEMA_VERSION = 2
private const val MEDIA_PREFIX = "mykeep_media_"
private const val TOMBSTONE_TTL_MS = 180L * 86_400_000L

private fun extensionFor(mimeType: String): String = when (mimeType.substringBefore(";").lowercase()) {
    "image/png" -> "png"
    "image/jpeg", "image/jpg" -> "jpg"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    "audio/mp4", "audio/m4a", "audio/aac" -> "m4a"
    "audio/webm" -> "webm"
    "audio/ogg" -> "ogg"
    "audio/mpeg" -> "mp3"
    "audio/3gpp" -> "3gp"
    "video/mp4" -> "mp4"
    "video/webm" -> "webm"
    "video/quicktime" -> "mov"
    "application/pdf" -> "pdf"
    "text/plain" -> "txt"
    "text/markdown" -> "md"
    "text/csv" -> "csv"
    "application/json" -> "json"
    "text/html" -> "html"
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
    else -> "bin"
}

private fun mimeFor(file: File): String = when (file.extension.lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "m4a", "mp4", "aac" -> "audio/mp4"
    "webm" -> "audio/webm"
    "ogg", "opus" -> "audio/ogg"
    "mp3" -> "audio/mpeg"
    "3gp" -> "audio/3gpp"
    "pdf" -> "application/pdf"
    "txt" -> "text/plain"
    "md" -> "text/markdown"
    "csv" -> "text/csv"
    "json" -> "application/json"
    "html", "htm" -> "text/html"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    else -> "application/octet-stream"
}
