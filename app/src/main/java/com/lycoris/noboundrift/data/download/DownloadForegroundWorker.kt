package com.lycoris.noboundrift.data.download

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Holds the download foreground service for a whole batch of chapter downloads.
 *
 * It is the **only** worker that calls `setForeground`, and it re-sends the current
 * [DownloadNotifier.progress] notification on every change. With a single owner, WorkManager
 * can never swap in a stale notification when a chapter worker finishes, which used to make
 * the "done/total" count jump backwards. Chapter workers ([ChapterDownloadWorker]) do the
 * actual downloading and are kept alive by this worker's foreground service.
 *
 * Ends as soon as no chapter is QUEUED/DOWNLOADING, which removes the progress notification;
 * [DownloadNotifier] then posts the completion notification.
 */
@HiltWorker
class DownloadForegroundWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val downloadNotifier: DownloadNotifier,
) : CoroutineWorker(context, params) {

    companion object {
        private const val UNIQUE_NAME = "download_foreground"
        private const val TAG = "DownloadForegroundWorker"
        /** How long to wait for the notifier to see the newly queued rows before giving up. */
        private const val START_TIMEOUT_MS = 10_000L

        /** Starts the holder if it isn't running (KEEP). Call when the user queues downloads. */
        fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<DownloadForegroundWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.KEEP, request)
        }
    }

    // Required for expedited work on Android < 12.
    override suspend fun getForegroundInfo(): ForegroundInfo = downloadNotifier.foregroundInfo()

    override suspend fun doWork(): Result {
        try {
            setForeground(downloadNotifier.foregroundInfo())
        } catch (e: IllegalStateException) {
            // Android 12+ can refuse a foreground service started from the background. Downloads
            // still run as normal background work; the notifier keeps posting progress itself.
            Log.w(TAG, "Could not start download foreground service", e)
            return Result.success()
        }

        // The notifier only sees the new rows on its next DB emission — wait for the batch.
        withTimeoutOrNull(START_TIMEOUT_MS) { downloadNotifier.progress.first { it != null } }
            ?: return Result.success()

        // Mirror every progress update into the foreground notification until the batch ends.
        downloadNotifier.progress
            .takeWhile { it != null }
            .collect { notification ->
                try {
                    setForeground(downloadNotifier.foregroundInfo(notification))
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "Foreground update refused", e)
                }
            }
        return Result.success()
    }
}
