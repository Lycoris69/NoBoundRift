package com.lycoris.noboundrift.data.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import com.lycoris.noboundrift.MainActivity
import com.lycoris.noboundrift.data.local.dao.DownloadDao
import com.lycoris.noboundrift.data.local.entity.DownloadEntity
import com.lycoris.noboundrift.data.local.entity.DownloadStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the download notifications.
 *
 * - One **progress** notification ([PROGRESS_ID]) aggregates every chapter of the current
 *   "batch" (all chapters seen QUEUED/DOWNLOADING since downloads last went idle), across all
 *   manga. It doubles as the foreground-service notification, held by the single
 *   [DownloadForegroundWorker] for the whole batch. Chapter workers must NOT call
 *   `setForeground` themselves: WorkManager keeps each worker's last ForegroundInfo and
 *   re-posts another worker's (stale) one whenever a worker finishes, which made the
 *   "done/total" count jump backwards.
 * - When no chapter is QUEUED/DOWNLOADING any more, the progress notification is removed and a
 *   **completion** notification ([DONE_ID]) is posted (only if something actually downloaded).
 *
 * State is derived purely from the `downloads` table, so it stays correct no matter which
 * worker / UI action changed it. Started once from [com.lycoris.noboundrift.NoBoundRiftApp].
 */
@Singleton
class DownloadNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
) {
    companion object {
        const val PROGRESS_ID = 4201
        const val DONE_ID = 4202
        private const val CHANNEL_PROGRESS = "downloads_progress"
        private const val CHANNEL_DONE = "downloads_done"
        private const val PROGRESS_MAX = 1000
        /** Android drops notification updates faster than ~5/s; one per this interval is plenty. */
        private const val UPDATE_INTERVAL_MS = 500L
        private const val MAX_LINES = 5
    }

    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Only touched from the single collector coroutine.
    private val batch = LinkedHashSet<String>()

    // Current progress notification, or null when no batch is active. Observed by
    // DownloadForegroundWorker to keep the foreground-service notification current.
    private val _progress = MutableStateFlow<Notification?>(null)
    val progress: StateFlow<Notification?> = _progress.asStateFlow()

    private var started = false

    fun start() {
        if (started) return
        started = true
        createChannels()
        scope.launch {
            downloadDao.observeAll().conflate().collect { all ->
                onDownloadsChanged(all)
                delay(UPDATE_INTERVAL_MS)
            }
        }
    }

    /** Foreground info for the current aggregated progress notification (or [notification]). */
    fun foregroundInfo(notification: Notification? = null): ForegroundInfo {
        val n = notification ?: _progress.value ?: buildProgress(emptyList(), 0, 0, 0f)
        return foregroundInfoFor(n)
    }

    private fun foregroundInfoFor(notification: Notification): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(PROGRESS_ID, notification)
        }

    private fun onDownloadsChanged(all: List<DownloadEntity>) {
        val byUrl = all.associateBy { it.chapterUrl }
        val active = all.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }

        if (active.isEmpty()) {
            if (batch.isEmpty()) return
            val completed = batch.count { byUrl[it]?.status == DownloadStatus.COMPLETED }
            val notCompleted = batch.size - completed
            batch.clear()
            _progress.value = null
            notificationManager.cancel(PROGRESS_ID)
            if (completed > 0) postDone(completed, notCompleted)
            return
        }

        // A new batch starting: clear the previous "complete" notification.
        if (batch.isEmpty()) notificationManager.cancel(DONE_ID)
        active.forEach { batch.add(it.chapterUrl) }

        var finished = 0
        var units = 0f
        batch.forEach { url ->
            val e = byUrl[url]
            when {
                // Deleted rows and finished (completed / failed / cancelled) rows count as done.
                e == null || e.status == DownloadStatus.COMPLETED || e.status == DownloadStatus.FAILED -> {
                    finished++
                    units += 1f
                }
                e.status == DownloadStatus.DOWNLOADING && e.totalPages > 0 ->
                    units += e.downloadedPages.toFloat() / e.totalPages
                else -> Unit
            }
        }
        val downloading = active.filter { it.status == DownloadStatus.DOWNLOADING }
        val notification = buildProgress(downloading, finished, batch.size, units / batch.size)
        _progress.value = notification
        if (canPostNotifications()) notificationManager.notify(PROGRESS_ID, notification)
    }

    private fun buildProgress(
        downloading: List<DownloadEntity>,
        finished: Int,
        total: Int,
        fraction: Float,
    ): Notification {
        val title = if (total > 0) "Downloading chapters ($finished/$total)" else "Preparing downloads…"
        val lines = downloading.take(MAX_LINES).map { e ->
            val pages = if (e.totalPages > 0) "  ${e.downloadedPages}/${e.totalPages}" else ""
            "${e.mangaTitle} · ${e.chapterTitle}$pages"
        }
        val style = NotificationCompat.InboxStyle().also { s -> lines.forEach { s.addLine(it) } }
        if (downloading.size > MAX_LINES) style.setSummaryText("+${downloading.size - MAX_LINES} more")

        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(lines.firstOrNull() ?: "Waiting…")
            .setStyle(style)
            .setProgress(PROGRESS_MAX, (fraction * PROGRESS_MAX).toInt().coerceIn(0, PROGRESS_MAX), total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openAppIntent())
            .build()
    }

    private fun postDone(completed: Int, notCompleted: Int) {
        if (!canPostNotifications()) return
        val text = buildString {
            append("$completed chapter${if (completed == 1) "" else "s"} downloaded")
            if (notCompleted > 0) append(" · $notCompleted failed or cancelled")
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Downloads complete")
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        notificationManager.notify(DONE_ID, notification)
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Download progress", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Progress of chapter downloads" }
        )
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, "Downloads complete", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Shown when all queued downloads have finished" }
        )
    }
}
