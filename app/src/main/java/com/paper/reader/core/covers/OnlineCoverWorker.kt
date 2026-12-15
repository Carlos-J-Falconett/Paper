package com.paper.reader.core.covers

import android.content.Context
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
import androidx.work.workDataOf
import com.paper.reader.PaperApplication
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * Looks up online covers in the background with WorkManager: it waits for a network, survives
 * the app being closed, and is retried later when a provider is busy or the connection drops.
 * A daily run re-asks titles that had no match a while ago.
 */
class OnlineCoverWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as? PaperApplication)?.container ?: return Result.failure()
        val force = inputData.getBoolean(KEY_FORCE, false)
        // The library is read from the database when the process has just started.
        val targets = withTimeoutOrNull(TARGETS_TIMEOUT_MS) {
            container.onlineCoverTargetsFlow.filterNotNull().first()
        } ?: return Result.retry()
        if (targets.isEmpty()) return Result.success()

        var result = container.onlineCovers.runPass(targets, force)
        // Titles added while the pass ran.
        val latest = container.onlineCoverTargetsFlow.value
        if (result == OnlineCoverService.PassResult.DONE && latest != null && latest != targets) {
            result = container.onlineCovers.runPass(latest)
        }
        return when {
            result == OnlineCoverService.PassResult.DONE -> Result.success()
            runAttemptCount >= MAX_ATTEMPTS -> Result.success()
            else -> Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "paper_online_covers"
        private const val PERIODIC_WORK_NAME = "paper_online_covers_daily"
        private const val KEY_FORCE = "force"
        private const val TARGETS_TIMEOUT_MS = 60_000L
        private const val MAX_ATTEMPTS = 6

        private val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        /**
         * Starts a lookup; [force] re-asks titles that had no match and replaces a running pass,
         * while an automatic request leaves a running pass alone.
         */
        fun enqueue(context: Context, force: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<OnlineCoverWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInputData(workDataOf(KEY_FORCE to force))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun scheduleDaily(context: Context) {
            val request = PeriodicWorkRequestBuilder<OnlineCoverWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun cancelAll(context: Context) {
            WorkManager.getInstance(context).apply {
                cancelUniqueWork(UNIQUE_WORK_NAME)
                cancelUniqueWork(PERIODIC_WORK_NAME)
            }
        }
    }
}
