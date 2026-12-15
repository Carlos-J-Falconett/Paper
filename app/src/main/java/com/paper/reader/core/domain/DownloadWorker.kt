package com.paper.reader.core.domain

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.paper.reader.MainActivity
import com.paper.reader.PaperApplication
import com.paper.reader.R
import kotlinx.coroutines.CancellationException

/**
 * Runs "Download All" for a series as foreground WorkManager work, so downloads keep going in the
 * background when the user switches apps or locks the screen, as long as the server connection
 * remains available.
 */
class DownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as? PaperApplication)?.container ?: return Result.failure()
        val seriesId = inputData.getString(KEY_SERIES_ID) ?: return Result.failure()
        val initialTitle = container.downloadRepository.seriesTitleFor(seriesId)

        ensureChannel(applicationContext)
        val notificationId = NOTIFICATION_BASE + (seriesId.hashCode() and 0xFFFF)
        // Promote to a foreground service so Android keeps networking alive in the background.
        // If refused (e.g. started from background on API 31+), the worker still runs.
        runCatching { setForeground(foregroundInfo(notificationId, initialTitle, null)) }

        var lastNotifiedItem = -1
        var lastNotifiedPercent = -1
        var lastUpdateMs = 0L

        return try {
            val outcome = container.downloadRepository.downloadAllForSeries(seriesId) { progress ->
                val now = SystemClock.elapsedRealtime()
                val itemChanged = progress.completedCount != lastNotifiedItem
                val percentDelta = kotlin.math.abs(progress.currentItemPercent - lastNotifiedPercent)
                val shouldUpdate = itemChanged ||
                    progress.currentItemPercent >= 100 ||
                    (percentDelta >= 2 && now - lastUpdateMs >= 300L)
                if (shouldUpdate) {
                    lastNotifiedItem = progress.completedCount
                    lastNotifiedPercent = progress.currentItemPercent
                    lastUpdateMs = now
                    runCatching {
                        setForegroundAsync(foregroundInfo(notificationId, progress.seriesName, progress))
                    }
                }
            }

            notifyFinished(notificationId + 1, outcome)
            if (outcome.stoppedDueToConnection) Result.failure() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure()
        }
    }

    private fun foregroundInfo(
        notificationId: Int,
        seriesName: String,
        progress: DownloadRepository.SeriesDownloadProgress?
    ): ForegroundInfo {
        val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val (contentText, maxProgress, currentProgress, indeterminate) = if (progress == null) {
            ProgressDisplay("Preparing downloads…", 0, 0, true)
        } else {
            val itemNumber = (progress.completedCount + 1).coerceAtMost(progress.totalCount)
            val text = "$itemNumber of ${progress.totalCount} · ${progress.currentItemTitle} (${progress.currentItemPercent}%)"
            val maxP = progress.totalCount * 100
            val curP = (progress.completedCount * 100 + progress.currentItemPercent).coerceIn(0, maxP)
            ProgressDisplay(text, maxP, curP, false)
        }

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("Downloading \"$seriesName\"")
            .setContentText(contentText)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(maxProgress, currentProgress, indeterminate)
            .setContentIntent(openAppIntent(applicationContext))
            .addAction(0, "Cancel", cancelIntent)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun notifyFinished(notificationId: Int, outcome: DownloadRepository.SeriesDownloadOutcome) {
        if (!canNotify(applicationContext) || outcome.total <= 0) return
        val (heading, body) = when {
            outcome.stoppedDueToConnection -> {
                "Paused \"${outcome.seriesName}\"" to
                    "Downloaded ${outcome.downloaded} of ${outcome.total}. Connection to the server was lost — tap Download All when reconnected to resume."
            }
            outcome.failedCount > 0 -> {
                "Downloaded \"${outcome.seriesName}\" (${outcome.failedCount} failed)" to
                    "${outcome.downloaded} of ${outcome.total} items saved for offline reading."
            }
            outcome.downloaded > 0 -> {
                val noun = if (outcome.downloaded == 1) "item" else "items"
                "Downloaded \"${outcome.seriesName}\"" to
                    "${outcome.downloaded} $noun saved for offline reading."
            }
            else -> return
        }

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(heading)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(applicationContext))
            .build()
        runCatching { NotificationManagerCompat.from(applicationContext).notify(notificationId, notification) }
    }

    private data class ProgressDisplay(
        val text: String,
        val max: Int,
        val current: Int,
        val indeterminate: Boolean
    )

    companion object {
        private const val KEY_SERIES_ID = "series_id"
        private const val CHANNEL_ID = "paper_downloads"
        private const val NOTIFICATION_BASE = 0x4D00_0000
        private const val TAG_PREFIX = "paper_download_series:"

        fun enqueueSeries(context: Context, seriesId: String) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf(KEY_SERIES_ID to seriesId))
                .setConstraints(constraints)
                .addTag(TAG_PREFIX + seriesId)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                TAG_PREFIX + seriesId,
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun cancelSeries(context: Context, seriesId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(TAG_PREFIX + seriesId)
        }

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress of series downloading in the background."
                }
            )
        }

        private fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
