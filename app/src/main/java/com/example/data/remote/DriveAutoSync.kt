package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.MyKeepDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.NotesRepository
import com.example.domain.AutoSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Keeps notes in step with Google Drive without the user tapping anything:
 * - a few seconds after the last edit ([AutoSync.EDIT_DELAY_MS]);
 * - when the app comes to the front, and every 2 minutes while it stays there, to pull other devices' changes;
 * - as soon as the phone is back online, and with growing waits (5s, 10s… 5 min) after a failed sync;
 * - in the background with WorkManager: soon after leaving the app with unsynced changes (once online),
 *   and every 30 minutes while signed in.
 */
class DriveAutoSync(
    private val scope: CoroutineScope,
    private val appContext: Context,
    private val manager: GoogleDriveSyncManager,
    private val repository: NotesRepository,
    private val preferences: UserPreferencesRepository,
) {
    private val _online = MutableStateFlow(true)
    /** False while the phone has no internet connection. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private val _needsSignIn = MutableStateFlow(false)
    /** True when Google wants the user to sign in again before syncing can continue. */
    val needsSignIn: StateFlow<Boolean> = _needsSignIn.asStateFlow()

    private val requests = MutableSharedFlow<Long>(extraBufferCapacity = 16)
    @Volatile private var failures = 0
    @Volatile private var inForeground = false
    private var pullLoop: Job? = null
    @Volatile private var pending = 0
    @Volatile private var pendingTombstones = false

    fun start() {
        watchNetwork()
        scope.launch {
            // Each new request replaces a waiting one, so a burst of edits makes one sync.
            requests.collectLatest { wait ->
                if (wait > 0) delay(wait)
                // Run the sync on its own, so a newer request can't cancel it halfway through.
                scope.launch { runSync() }.join()
            }
        }
        scope.launch {
            repository.allNotesFlow
                .map { notes -> notes.filter { it.note.isDirty }.map { it.note.id to it.note.updatedAt }.toSet() }
                .distinctUntilChanged()
                .collect { dirty ->
                    pending = dirty.size
                    if (dirty.isNotEmpty()) request(AutoSync.EDIT_DELAY_MS)
                }
        }
        scope.launch {
            // Permanent deletions and Empty Trash also need a prompt Drive push so other devices drop them.
            preferences.localTombstoneEdits.collect {
                pendingTombstones = true
                request(AutoSync.EDIT_DELAY_MS)
            }
        }
        scope.launch {
            // Prompt library edits travel in the same bundle.
            com.example.ai.PromptLibraryStore.get(appContext).localEdits.collect { request(AutoSync.EDIT_DELAY_MS) }
        }
        scope.launch {
            // A sync that worked (also a tap on Sync Now or a fresh sign-in) clears earlier trouble.
            manager.syncStatus.collect { status ->
                if (status is DriveSyncStatus.Synced) {
                    failures = 0
                    pendingTombstones = false
                    _needsSignIn.value = false
                }
            }
        }
        scope.launch {
            // Signed in: keep the background sync scheduled; signed out: stop it.
            preferences.preferencesFlow.map { it.signedInEmail != null }.distinctUntilChanged().collect { signedIn ->
                if (signedIn) DriveSyncWorker.schedulePeriodic(appContext) else DriveSyncWorker.cancel(appContext)
            }
        }
    }

    /** Asks for a sync after [waitMs]; a later request replaces an earlier one that hasn't started. */
    fun request(waitMs: Long = 0L) {
        requests.tryEmit(waitMs)
    }

    /** Marks that Google requires an interactive sign-in before sync can resume. */
    fun markNeedsSignIn() {
        _needsSignIn.value = true
    }

    /** Clears the interactive sign-in warning once a token or sync succeeds. */
    fun clearNeedsSignIn() {
        _needsSignIn.value = false
    }

    /** The app came to the front: pull now, then every couple of minutes while it stays open. */
    fun onForeground() {
        inForeground = true
        _needsSignIn.value = false
        request(0)
        pullLoop?.cancel()
        pullLoop = scope.launch {
            while (isActive) {
                delay(AutoSync.FOREGROUND_PULL_MS)
                if (inForeground) request(0)
            }
        }
    }

    /** The app went to the background: hand any unsynced changes to WorkManager. */
    fun onBackground() {
        inForeground = false
        pullLoop?.cancel()
        pullLoop = null
        if (pending > 0 || pendingTombstones) DriveSyncWorker.syncSoon(appContext)
    }

    /** Ensures an edit flushed right as the app pauses still gets uploaded by WorkManager. */
    fun flushIfBackgrounded() {
        if (!inForeground) DriveSyncWorker.syncSoon(appContext)
    }

    private suspend fun runSync() {
        if (!_online.value) return // The network callback asks again when the phone is back online.
        val email = preferences.preferencesFlow.first().signedInEmail
        if (!manager.hasActiveSession()) {
            if (email == null) return
            if (manager.restoreSession(appContext, email) == null) {
                _needsSignIn.value = true
                return
            }
        }
        if (manager.syncStatus.value is DriveSyncStatus.Syncing) {
            // Sync Now is running; look again once it's done.
            request(AutoSync.EDIT_DELAY_MS)
            return
        }
        when (manager.syncWithGoogleDrive()) {
            is DriveSyncStatus.Synced -> {
                failures = 0
                _needsSignIn.value = false
            }
            is DriveSyncStatus.Error -> {
                failures++
                // An expired token is dropped by the sync, so the retry gets a fresh one.
                request(if (!manager.hasActiveSession() && failures == 1) 0L else AutoSync.retryDelayMs(failures))
            }
            else -> Unit
        }
    }

    private fun watchNetwork() {
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        _online.value = runCatching { cm.activeNetwork != null }.getOrDefault(true)
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val wasOffline = !_online.value
                    _online.value = true
                    if (wasOffline) {
                        failures = 0
                        request(0)
                    }
                }

                override fun onLost(network: Network) {
                    _online.value = false
                }
            })
        }
    }
}

/** Syncs with Drive while MyKeep is in the background. */
class DriveSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = UserPreferencesRepository(applicationContext)
        val email = prefs.preferencesFlow.first().signedInEmail ?: return Result.success()
        val manager = GoogleDriveSyncManager(
            repository = NotesRepository(MyKeepDatabase.getInstance(applicationContext).dao()),
            preferencesRepository = prefs,
            attachmentsDir = File(applicationContext.filesDir, "attachments"),
            promptLibrary = com.example.ai.PromptLibraryStore.get(applicationContext),
            aiKeys = com.example.ai.AiKeyStore.get(applicationContext),
        )
        manager.setSignedInAccount(email)
        // Google wants the user to sign in again: only the app can show that, so stop here.
        val token = manager.restoreSession(applicationContext, email) ?: return Result.success()
        return when (manager.syncWithGoogleDrive(token)) {
            is DriveSyncStatus.Error -> if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
            else -> Result.success()
        }
    }

    companion object {
        private const val PERIODIC = "drive_sync_periodic"
        private const val SOON = "drive_sync_soon"
        private const val MAX_ATTEMPTS = 8

        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedulePeriodic(context: Context) {
            runCatching {
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    PERIODIC,
                    ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<DriveSyncWorker>(AutoSync.BACKGROUND_PULL_MINUTES, TimeUnit.MINUTES)
                        .setConstraints(online)
                        .build(),
                )
            }
        }

        /** Uploads unsynced changes as soon as the phone is online, retrying with growing waits. */
        fun syncSoon(context: Context) {
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    SOON,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<DriveSyncWorker>()
                        .setConstraints(online)
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                        .build(),
                )
            }
        }

        fun cancel(context: Context) {
            runCatching {
                WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
                WorkManager.getInstance(context).cancelUniqueWork(SOON)
            }
        }
    }
}

sealed interface ManualSyncOutcome {
    data class Synced(val uploadedNotes: Int, val downloadedNotes: Int) : ManualSyncOutcome
    data object Offline : ManualSyncOutcome
    data object SignedOut : ManualSyncOutcome
    data object NeedsSignIn : ManualSyncOutcome
    data class Error(val message: String) : ManualSyncOutcome
}

/**
 * Pure coordinator for user-triggered Drive syncs (pull-to-sync or top-right cloud tap):
 * checks connectivity, silently refreshes an expired/missing OAuth token via [restoreSession],
 * retries once on an HTTP 401 expiry, and reports clear outcomes for UI toasts & actions.
 */
suspend fun runManualDriveSync(
    online: Boolean,
    signedInEmail: String?,
    hasActiveSession: () -> Boolean,
    restoreSession: suspend (String) -> String?,
    syncOnce: suspend () -> DriveSyncStatus,
    onNeedsSignIn: () -> Unit = {},
    onSessionRestored: () -> Unit = {},
): ManualSyncOutcome {
    if (!online) return ManualSyncOutcome.Offline
    if (!hasActiveSession()) {
        if (signedInEmail.isNullOrBlank()) return ManualSyncOutcome.SignedOut
        val restored = restoreSession(signedInEmail)
        if (restored.isNullOrBlank()) {
            onNeedsSignIn()
            return ManualSyncOutcome.NeedsSignIn
        }
        onSessionRestored()
    }
    var status = syncOnce()
    // If an expired cached token caused HTTP 401 (which clears the cached session), refresh and retry once.
    if (status is DriveSyncStatus.Error && !hasActiveSession() && !signedInEmail.isNullOrBlank()) {
        val refreshed = restoreSession(signedInEmail)
        if (refreshed.isNullOrBlank()) {
            onNeedsSignIn()
            return ManualSyncOutcome.NeedsSignIn
        }
        onSessionRestored()
        status = syncOnce()
    }
    return when (status) {
        is DriveSyncStatus.Synced -> ManualSyncOutcome.Synced(status.uploadedNotes, status.downloadedNotes)
        is DriveSyncStatus.Error -> ManualSyncOutcome.Error(status.message)
        else -> ManualSyncOutcome.SignedOut
    }
}
