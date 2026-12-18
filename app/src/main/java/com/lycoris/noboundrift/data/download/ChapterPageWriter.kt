package com.lycoris.noboundrift.data.download

import com.lycoris.noboundrift.domain.model.Page
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/** Novel chapters are saved as one paragraph per line in this file. */
const val NOVEL_FILE = "content.txt"

/** Line prefix marking the chapter heading inside [NOVEL_FILE]. */
const val NOVEL_HEADING_PREFIX = "# "

/**
 * Saves a chapter into [dir]: images as `0.jpg, 1.jpg, …` (existing files are skipped), or the
 * paragraphs of a novel into [NOVEL_FILE]. Files are written to `*.tmp` and renamed when complete.
 * Blocking I/O — call on an IO dispatcher.
 *
 * [onProgress] runs once with `done = 0` before anything is written, then after each saved
 * page. Throwing from it stops the download.
 */
suspend fun writeChapterPages(
    client: OkHttpClient,
    pages: List<Page>,
    dir: File,
    isNovel: Boolean,
    onProgress: suspend (done: Int, total: Int) -> Unit,
) {
    dir.mkdirs()

    if (isNovel) {
        // Text chapter: a single small file, written atomically via a temp file.
        onProgress(0, 1)
        val content = pages.joinToString("\n") { page ->
            val text = page.text.orEmpty().replace('\n', ' ')
            if (page.isHeading) NOVEL_HEADING_PREFIX + text else text
        }
        val tmp = File(dir, "$NOVEL_FILE.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(File(dir, NOVEL_FILE))) error("Could not save $NOVEL_FILE")
        onProgress(1, 1)
        return
    }

    onProgress(0, pages.size)
    pages.forEachIndexed { i, page ->
        val file = File(dir, "$i.jpg")
        if (!file.exists()) {
            val request = Request.Builder()
                .url(page.imageUrl)
                .apply { page.refererUrl?.let { addHeader("Referer", it) } }
                .build()
            val tmp = File(dir, "$i.jpg.tmp")
            client.newCall(request).execute().use { response ->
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
        onProgress(i + 1, pages.size)
    }
}
