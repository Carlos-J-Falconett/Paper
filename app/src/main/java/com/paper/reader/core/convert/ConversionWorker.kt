package com.paper.reader.core.convert

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.paper.reader.MainActivity
import com.paper.reader.PaperApplication
import com.paper.reader.R
import com.paper.reader.core.convert.book.PdfToEpubConverter

/**
 * Runs one conversion as foreground work, so a long OCR pass keeps going when the reader leaves
 * the app. A progress notification is shown while it runs and a short one when it ends.
 */
class ConversionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as? PaperApplication)?.container ?: return Result.failure()
        val chapterId = inputData.getString(KEY_CHAPTER_ID) ?: return Result.failure()
        val title = container.libraryRepository.getChapter(chapterId)?.title ?: return Result.failure()
        ensureChannel(applicationContext)
        val notificationId = NOTIFICATION_BASE + (chapterId.hashCode() and 0xFFFF)
        // A foreground service may be refused (e.g. started while in the background); the work still runs.
        runCatching { setForeground(foregroundInfo(notificationId, title, null)) }

        var lastPercent = -1
        val created = container.conversionRepository.runPdfToEpub(chapterId) { running ->
            val percent = (running.fraction * 100).toInt()
            if (percent != lastPercent) {
                lastPercent = percent
                runCatching { setForegroundAsync(foregroundInfo(notificationId, title, running)) }
            }
        }
        val job = container.conversionRepository.jobs.value[chapterId]
        notifyFinished(notificationId + 1, title, job?.state)
        return if (created != null) Result.success() else Result.failure()
    }

    private fun foregroundInfo(id: Int, title: String, running: ConversionRepository.State.Running?): ForegroundInfo {
        val text = when (running?.stage) {
            null -> "Waiting…"
            PdfToEpubConverter.Stage.READING -> "Reading page ${running.done + 1} of ${running.total}"
            PdfToEpubConverter.Stage.RECOGNIZING -> "Recognizing scanned page ${running.done + 1} of ${running.total}"
            PdfToEpubConverter.Stage.WRITING -> "Writing EPUB…"
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_convert)
            .setContentTitle("Converting \"$title\" to EPUB")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(running?.total ?: 0, running?.done ?: 0, running == null)
            .setContentIntent(openAppIntent(applicationContext))
            .build()
        return when {
            Build.VERSION.SDK_INT >= 35 -> ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(id, notification)
        }
    }

    private fun notifyFinished(id: Int, title: String, state: ConversionRepository.State?) {
        if (!canNotify(applicationContext)) return
        val (heading, body) = when (state) {
            is ConversionRepository.State.Done -> "\"$title\" is ready as EPUB" to "It's on your shelf next to the PDF."
            is ConversionRepository.State.Failed -> "Couldn't convert \"$title\"" to state.message
            else -> return
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_convert)
            .setContentTitle(heading)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(applicationContext))
            .build()
        runCatching { NotificationManagerCompat.from(applicationContext).notify(id, notification) }
    }

    companion object {
        private const val KEY_CHAPTER_ID = "chapter_id"
        private const val CHANNEL_ID = "paper_conversions"
        private const val NOTIFICATION_BASE = 0x4E00_0000
        private const val TAG_PREFIX = "paper_convert:"

        fun enqueue(context: Context, chapterId: String) {
            val request = OneTimeWorkRequestBuilder<ConversionWorker>()
                .setInputData(workDataOf(KEY_CHAPTER_ID to chapterId))
                .addTag(TAG_PREFIX + chapterId)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                TAG_PREFIX + chapterId,
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context, chapterId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(TAG_PREFIX + chapterId)
        }

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Conversions", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress of books being converted, such as PDF to EPUB."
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
