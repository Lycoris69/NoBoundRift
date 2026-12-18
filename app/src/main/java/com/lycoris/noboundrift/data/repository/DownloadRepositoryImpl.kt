package com.lycoris.noboundrift.data.repository

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.lycoris.noboundrift.data.download.ChapterDownloadWorker
import com.lycoris.noboundrift.data.download.DownloadForegroundWorker
import com.lycoris.noboundrift.data.download.NOVEL_FILE
import com.lycoris.noboundrift.data.download.NOVEL_HEADING_PREFIX
import com.lycoris.noboundrift.data.local.DownloadPreferences
import com.lycoris.noboundrift.data.local.dao.DownloadDao
import com.lycoris.noboundrift.data.local.entity.DownloadEntity
import com.lycoris.noboundrift.data.local.entity.DownloadStatus
import com.lycoris.noboundrift.domain.model.Chapter
import com.lycoris.noboundrift.domain.model.Page
import com.lycoris.noboundrift.domain.repository.DownloadRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val downloadPreferences: DownloadPreferences,
) : DownloadRepository {

    private val workManager = WorkManager.getInstance(context)

    override suspend fun queueChapter(
        sourceId: Long,
        mangaId: String,
        mangaUrl: String,
        mangaTitle: String,
        mangaCoverUrl: String,
        chapter: Chapter,
    ) {
        val normalizedUrl = chapter.url.trimEnd('/')
        // Skip if already queued, downloading, or completed — only retry FAILED entries.
        val existing = downloadDao.getByChapterUrl(normalizedUrl)
        if (existing != null && existing.status != DownloadStatus.FAILED) return
        if (existing != null) {
            // FAILED / cancelled row: flip it back to QUEUED (insert would be ignored).
            downloadDao.requeueFailed(normalizedUrl, System.currentTimeMillis())
            enqueueQueuedChaptersForManga(mangaId)
            DownloadForegroundWorker.start(context)
            return
        }

        val localDir = buildLocalDir(mangaId, chapter)
        val entity = DownloadEntity(
            chapterUrl = normalizedUrl,
            mangaId = mangaId,
            mangaUrl = mangaUrl,
            sourceId = sourceId,
            mangaTitle = mangaTitle,
            mangaCoverUrl = mangaCoverUrl,
            chapterTitle = chapter.title.ifBlank { "Chapter ${chapter.number.toInt()}" },
            chapterNumber = chapter.number,
            status = DownloadStatus.QUEUED,
            localDir = localDir,
            queuedAt = System.currentTimeMillis(),
        )
        downloadDao.insert(entity)
        // Enqueue all QUEUED chapters for this manga so orphaned entries from a previously
        // broken chain also get workers. KEEP policy means live workers are untouched.
        enqueueQueuedChaptersForManga(mangaId)
        DownloadForegroundWorker.start(context)
    }

    override suspend fun queueAllChapters(
        sourceId: Long,
        mangaId: String,
        mangaUrl: String,
        mangaTitle: String,
        mangaCoverUrl: String,
        chapters: List<Chapter>,
    ) {
        // Insert new chapters as QUEUED and re-queue FAILED / cancelled ones, all up front so
        // the UI reflects them at once. Queued / downloading / completed rows are left alone.
        val now = System.currentTimeMillis()
        var anyQueued = false
        chapters.forEach { chapter ->
            val normalized = chapter.url.trimEnd('/')
            val existing = downloadDao.getByChapterUrl(normalized)
            when {
                existing == null -> Unit
                existing.status == DownloadStatus.FAILED -> {
                    downloadDao.requeueFailed(normalized, now)
                    anyQueued = true
                    return@forEach
                }
                else -> return@forEach
            }
            anyQueued = true
            val localDir = buildLocalDir(mangaId, chapter)
            downloadDao.insert(
                DownloadEntity(
                    chapterUrl = normalized,
                    mangaId = mangaId,
                    mangaUrl = mangaUrl,
                    sourceId = sourceId,
                    mangaTitle = mangaTitle,
                    mangaCoverUrl = mangaCoverUrl,
                    chapterTitle = chapter.title.ifBlank { "Chapter ${chapter.number.toInt()}" },
                    chapterNumber = chapter.number,
                    status = DownloadStatus.QUEUED,
                    localDir = localDir,
                    queuedAt = now,
                )
            )
        }
        if (!anyQueued) return

        enqueueQueuedChaptersForManga(mangaId)
        DownloadForegroundWorker.start(context)
    }

    override suspend fun cancelDownload(chapterUrl: String) {
        val normalized = chapterUrl.trimEnd('/')
        // Mark the row first: the cancelled worker's finally-block refills free slots from the
        // QUEUED rows, and the worker itself stops as soon as it sees its row is no longer active.
        downloadDao.updateStatus(normalized, DownloadStatus.FAILED)
        workManager.cancelUniqueWork(workTag(normalized))
        downloadDao.getByChapterUrl(normalized)?.let { scheduleNextForManga(it.mangaId) }
    }

    override suspend fun cancelAllDownloads(mangaId: String) {
        // Snapshot, then mark FAILED *before* cancelling workers. Cancelling first let a dying
        // worker's finally-block (scheduleNextForManga) pick up still-QUEUED rows and start
        // fresh workers that kept running after "Cancel All".
        val active = downloadDao.getActiveForManga(mangaId)
        downloadDao.cancelAllActive(mangaId)
        workManager.cancelUniqueWork("manga_dl_${mangaId.hashCode()}")
        active.forEach { entity -> workManager.cancelUniqueWork(workTag(entity.chapterUrl)) }
    }

    override suspend fun retryDownload(entity: DownloadEntity) {
        downloadDao.requeueFailed(entity.chapterUrl, System.currentTimeMillis())
        enqueueQueuedChaptersForManga(entity.mangaId)
        DownloadForegroundWorker.start(context)
    }

    override suspend fun deleteDownload(chapterUrl: String) {
        val normalized = chapterUrl.trimEnd('/')
        workManager.cancelUniqueWork(workTag(normalized))
        downloadDao.getByChapterUrl(normalized)?.let { entity ->
            File(entity.localDir).deleteRecursively()
        }
        downloadDao.deleteByChapterUrl(normalized)
    }

    override fun observeDownloadsForManga(mangaId: String): Flow<List<DownloadEntity>> =
        downloadDao.observeForManga(mangaId)

    override fun observeAllDownloads(): Flow<List<DownloadEntity>> =
        downloadDao.observeAll()

    override suspend fun getCompletedDownloadsForMangaUrl(mangaUrl: String): List<DownloadEntity> {
        val normalized = mangaUrl.trimEnd('/')
        return downloadDao.getCompletedByMangaUrl(normalized, "$normalized/")
    }

    override suspend fun getLocalPages(chapterUrl: String): List<Page>? {
        val normalized = chapterUrl.trimEnd('/')
        val entity = downloadDao.getByChapterUrl(normalized) ?: return null
        if (entity.status != DownloadStatus.COMPLETED) return null
        val dir = File(entity.localDir)
        if (!dir.exists()) return null
        // Novel chapters are stored as text (see writeChapterPages).
        val novelFile = File(dir, NOVEL_FILE)
        if (novelFile.exists()) {
            return novelFile.readLines()
                .filter { it.isNotBlank() }
                .mapIndexed { index, line ->
                    val isHeading = line.startsWith(NOVEL_HEADING_PREFIX)
                    Page(
                        index = index,
                        imageUrl = "",
                        text = if (isHeading) line.removePrefix(NOVEL_HEADING_PREFIX) else line,
                        isHeading = isHeading,
                    )
                }
                .takeIf { it.isNotEmpty() }
        }
        return dir.listFiles()
            ?.filter { it.extension == "jpg" }
            ?.sortedBy { it.nameWithoutExtension.toIntOrNull() ?: 0 }
            ?.mapIndexed { index, file ->
                Page(index = index, imageUrl = file.toURI().toString())
            }
            ?.takeIf { it.isNotEmpty() }
    }

    private suspend fun enqueueQueuedChaptersForManga(mangaId: String) {
        val limit = downloadPreferences.getConcurrency()
        val downloading = downloadDao.getDownloadingCountForManga(mangaId)
        val slots = (limit - downloading).coerceAtLeast(0)
        if (slots <= 0) return
        downloadDao.getQueuedForManga(mangaId, slots).forEach { entity ->
            enqueueWork(entity.sourceId, entity.chapterUrl, entity.localDir, entity.mangaId)
        }
    }

    private fun buildLocalDir(mangaId: String, chapter: Chapter): String {
        val mangaHash = mangaId.hashCode().toString(16)
        val urlHash = chapter.url.trimEnd('/').hashCode().toString(16)
        val chapterDir = "downloads/$mangaHash/${chapter.number}_$urlHash"
        return File(context.filesDir, chapterDir).absolutePath
    }

    private fun workTag(normalizedUrl: String) = "download_${normalizedUrl.hashCode()}"

    override suspend fun scheduleNextForManga(mangaId: String) {
        enqueueQueuedChaptersForManga(mangaId)
    }

    private fun enqueueWork(sourceId: Long, normalizedUrl: String, localDir: String, mangaId: String) {
        val inputData = Data.Builder()
            .putLong(ChapterDownloadWorker.KEY_SOURCE_ID, sourceId)
            .putString(ChapterDownloadWorker.KEY_CHAPTER_URL, normalizedUrl)
            .putString(ChapterDownloadWorker.KEY_LOCAL_DIR, localDir)
            .putString(ChapterDownloadWorker.KEY_MANGA_ID, mangaId)
            .build()
        val requestBuilder = OneTimeWorkRequestBuilder<ChapterDownloadWorker>()
            .setInputData(inputData)
            .addTag(workTag(normalizedUrl))
        if (downloadPreferences.isWifiOnly()) {
            requestBuilder.setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .build()
            )
        }
        workManager.enqueueUniqueWork(
            workTag(normalizedUrl),
            ExistingWorkPolicy.KEEP,
            requestBuilder.build(),
        )
    }
}
