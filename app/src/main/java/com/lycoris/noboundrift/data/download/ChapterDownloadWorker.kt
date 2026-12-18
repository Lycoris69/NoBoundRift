package com.lycoris.noboundrift.data.download

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.lycoris.noboundrift.data.local.dao.DownloadDao
import com.lycoris.noboundrift.data.local.entity.DownloadStatus
import com.lycoris.noboundrift.data.remote.source.SourceManager
import com.lycoris.noboundrift.domain.repository.DownloadRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File

@HiltWorker
class ChapterDownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sourceManager: SourceManager,
    private val downloadDao: DownloadDao,
    private val okHttpClient: OkHttpClient,
    private val downloadRepository: DownloadRepository,
) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_SOURCE_ID = "sourceId"
        const val KEY_CHAPTER_URL = "chapterUrl"
        const val KEY_LOCAL_DIR = "localDir"
        const val KEY_MANGA_ID = "mangaId"

        private const val TAG = "ChapterDownloadWorker"
    }

    /** Thrown internally when the row was cancelled/deleted while this worker was running. */
    private class StoppedByUser : Exception()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val sourceId = inputData.getLong(KEY_SOURCE_ID, -1L)
        val chapterUrl = inputData.getString(KEY_CHAPTER_URL) ?: return@withContext Result.success()
        val localDir = inputData.getString(KEY_LOCAL_DIR) ?: return@withContext Result.success()
        val mangaId = inputData.getString(KEY_MANGA_ID) ?: ""

        // The row may have been cancelled (FAILED), completed or deleted after this work was
        // enqueued. DOWNLOADING is accepted so work re-run after process death resumes.
        val initial = downloadDao.getByChapterUrl(chapterUrl)?.status
        if (initial != DownloadStatus.QUEUED && initial != DownloadStatus.DOWNLOADING) {
            return@withContext Result.success()
        }

        // No setForeground() here: DownloadForegroundWorker holds the foreground service for the
        // whole batch (see DownloadNotifier for why per-chapter foreground info misbehaves).

        downloadDao.updateStatus(chapterUrl, DownloadStatus.DOWNLOADING)

        try {
            val source = sourceManager.getSource(sourceId)
            val pages = source.fetchPageList(chapterUrl)
            if (pages.isEmpty()) {
                markFailedIfActive(chapterUrl)
                return@withContext Result.success()
            }
            ensureStillActive(chapterUrl)

            writeChapterPages(okHttpClient, pages, File(localDir), source.isNovel) { done, total ->
                // Images re-check after every page; a novel's single file is checked below.
                if (done > 0 && !source.isNovel) ensureStillActive(chapterUrl)
                downloadDao.updateProgress(chapterUrl, DownloadStatus.DOWNLOADING, total, done)
            }

            ensureStillActive(chapterUrl)
            downloadDao.updateStatus(chapterUrl, DownloadStatus.COMPLETED)
        } catch (e: StoppedByUser) {
            // Cancelled or deleted from the UI — the row already reflects that; leave it alone.
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Download failed: $chapterUrl", e)
            markFailedIfActive(chapterUrl)
        } finally {
            withContext(NonCancellable) {
                if (mangaId.isNotEmpty()) downloadRepository.scheduleNextForManga(mangaId)
            }
        }
        Result.success()
    }

    /** Stops the download if the user cancelled (row set to FAILED) or deleted it meanwhile. */
    private suspend fun ensureStillActive(chapterUrl: String) {
        val status = downloadDao.getByChapterUrl(chapterUrl)?.status
        if (status != DownloadStatus.DOWNLOADING) throw StoppedByUser()
    }

    private suspend fun markFailedIfActive(chapterUrl: String) {
        if (downloadDao.getByChapterUrl(chapterUrl)?.status == DownloadStatus.DOWNLOADING) {
            downloadDao.updateStatus(chapterUrl, DownloadStatus.FAILED)
        }
    }
}
