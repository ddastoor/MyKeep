package com.example.google.tasks

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.connect.ConnectGraph
import com.example.data.local.MyKeepDatabase
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAppsSettings
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import java.util.concurrent.TimeUnit

/** Runs a Google Tasks sync in the background, hourly and shortly after the app is used. */
class TasksSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = GoogleAppsSettings(applicationContext)
        if (!settings.current().tasksSyncEnabled) return Result.success()
        return when (val auth = GoogleApiAuth.request(applicationContext, listOf(GoogleScopes.TASKS))) {
            is GoogleAuthResult.Token -> {
                val sync = GoogleTasksSync(
                    dao = MyKeepDatabase.getInstance(applicationContext).dao(),
                    repository = ConnectGraph.repository(applicationContext),
                    settings = settings,
                )
                if (sync.sync(auth.accessToken).isSuccess) Result.success() else Result.retry()
            }
            is GoogleAuthResult.NeedsConsent -> {
                settings.recordTasksSync(System.currentTimeMillis(), "Open Connected apps to reconnect Google Tasks.")
                Result.success()
            }
            is GoogleAuthResult.Failed -> Result.retry()
        }
    }

    companion object {
        private const val PERIODIC = "google_tasks_sync"
        private const val SOON = "google_tasks_sync_soon"

        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Hourly sync while Google Tasks sync is on. */
        fun schedule(context: Context) = runCatching {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<TasksSyncWorker>(1, TimeUnit.HOURS).setConstraints(online).build(),
            )
        }

        /** One sync a few seconds from now; repeated calls push it back so edits are batched. */
        fun syncSoon(context: Context) = runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(
                SOON,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<TasksSyncWorker>()
                    .setInitialDelay(5, TimeUnit.SECONDS)
                    .setConstraints(online)
                    .build(),
            )
        }

        fun cancel(context: Context) = runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
            WorkManager.getInstance(context).cancelUniqueWork(SOON)
        }
    }
}
