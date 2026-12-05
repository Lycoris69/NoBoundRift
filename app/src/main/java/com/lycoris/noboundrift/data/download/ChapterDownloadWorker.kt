package com.lycoris.noboundrift.data.download

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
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
import okhttp3.Request
import java.io.File

@HiltWorker
class ChapterDownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sourceManager: SourceManager,
    private val downloadDao: DownloadDao,
    private val okHttpClient: OkHttpClient,
    private val downloadRepository: DownloadRepository,
    private val downloadNotifier: DownloadNotifier,
) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_SOURCE_ID = "sourceId"
        const val KEY_CHAPTER_URL = "chapterUrl"
        const val KEY_LOCAL_DIR = "localDir"
        const val KEY_MANGA_ID = "mangaId"

        /** Novel chapters are saved as one paragraph per line in this file. */
        const val NOVEL_FILE = "content.txt"
        /** Line prefix marking the chapter heading inside [NOVEL_FILE]. */
        const val NOVEL_HEADING_PREFIX = "# "

        private const val TAG = "ChapterDownloadWorker"
    }

    /** Thrown internally when the row was cancelled/deleted while this worker was running. */
    private class StoppedByUser : Exception()

    override suspend fun getForegroundInfo(): ForegroundInfo = downloadNotifier.foregroundInfo()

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

        // Run as a foreground service so downloads continue while the app is in the background.
        // Starting a foreground service can be refused when the app is backgrounded (Android 12+);
        // the download then still runs as ordinary background work.
        try {
            setForeground(downloadNotifier.foregroundInfo())
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Could not promote download to foreground", e)
        }

        downloadDao.updateStatus(chapterUrl, DownloadStatus.DOWNLOADING)

        try {
            val source = sourceManager.getSource(sourceId)
            val pages = source.fetchPageList(chapterUrl)
            if (pages.isEmpty()) {
                markFailedIfActive(chapterUrl)
                return@withContext Result.success()
            }
            ensureStillActive(chapterUrl)

            val dir = File(localDir).also { it.mkdirs() }

            if (source.isNovel) {
                // Text chapter: a single small file, written atomically via a temp file.
                downloadDao.updateProgress(chapterUrl, DownloadStatus.DOWNLOADING, 1, 0)
                val content = pages.joinToString("\n") { page ->
                    val text = page.text.orEmpty().replace('\n', ' ')
                    if (page.isHeading) NOVEL_HEADING_PREFIX + text else text
                }
                val tmp = File(dir, "$NOVEL_FILE.tmp")
                tmp.writeText(content)
                if (!tmp.renameTo(File(dir, NOVEL_FILE))) error("Could not save $NOVEL_FILE")
                downloadDao.updateProgress(chapterUrl, DownloadStatus.DOWNLOADING, 1, 1)
            } else {
                downloadDao.updateProgress(chapterUrl, DownloadStatus.DOWNLOADING, pages.size, 0)
                pages.forEachIndexed { i, page ->
                    val file = File(dir, "$i.jpg")
                    if (!file.exists()) {
                        val request = Request.Builder()
                            .url(page.imageUrl)
                            .apply { page.refererUrl?.let { addHeader("Referer", it) } }
                            .build()
                        val tmp = File(dir, "$i.jpg.tmp")
                        okHttpClient.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) {
                                throw IllegalStateException("HTTP ${response.code} fetching ${page.imageUrl}")
                            }
                            val body = response.body
                                ?: throw IllegalStateException("Empty body for ${page.imageUrl}")
                            body.byteStream().use { input ->
                                tmp.outputStream().use { output -> input.copyTo(output) }
                            }
                        }
                        // Rename only once fully written, so a cancelled download never leaves a
                        // truncated page that a later retry would skip as "already downloaded".
                        if (!tmp.renameTo(file)) error("Could not save page $i")
                    }
                    ensureStillActive(chapterUrl)
                    downloadDao.updateProgress(chapterUrl, DownloadStatus.DOWNLOADING, pages.size, i + 1)
                }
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
