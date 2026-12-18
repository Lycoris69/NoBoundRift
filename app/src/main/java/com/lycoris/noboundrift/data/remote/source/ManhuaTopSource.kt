package com.lycoris.noboundrift.data.remote.source

import com.lycoris.noboundrift.domain.model.Chapter
import com.lycoris.noboundrift.domain.model.Manga
import com.lycoris.noboundrift.domain.model.MangaPreview
import com.lycoris.noboundrift.domain.model.Page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.time.Instant
import javax.inject.Inject

/**
 * [Source] implementation for ManhuaTop (manhuatop.org).
 * Custom server-rendered (Next.js) site: everything needed is in the HTML, no API calls.
 *
 * // Selectors verified: 2026-12-12
 */
class ManhuaTopSource @Inject constructor(
    okHttpClient: OkHttpClient,
) : BaseHttpSource(okHttpClient) {

    override val id: Long = 6L
    override val name: String = "ManhuaTop"
    override val baseUrl: String = "https://manhuatop.org"
    override val usesCloudflare: Boolean = true

    override suspend fun fetchMangaList(page: Int, query: String): List<MangaPreview> =
        withContext(Dispatchers.IO) {
            val url = when {
                // Redirects to /search/{query}/.
                query.isNotBlank() -> "$baseUrl/?s=${URLEncoder.encode(query, "UTF-8")}&post_type=wp-manga"
                page == 1 -> "$baseUrl/series/?sort=latest_update"
                else -> "$baseUrl/series/page/$page/?sort=latest_update"
            }
            getDocument(url).select("li.manga-card-main[data-manga-id]").mapNotNull { card ->
                val anchor = card.selectFirst("h3 a") ?: return@mapNotNull null
                val mangaUrl = anchor.absUrl("href")
                MangaPreview(
                    id = slug(mangaUrl),
                    title = anchor.text(),
                    coverUrl = card.selectFirst("img")?.absUrl("src").orEmpty(),
                    sourceId = id,
                    url = mangaUrl,
                    latestChapterAt = isoMillis(card.selectFirst(".chapter-line time")),
                )
            }
        }

    override suspend fun fetchMangaDetail(url: String): Manga =
        withContext(Dispatchers.IO) {
            val doc = getDocument(url)
            Manga(
                id = slug(url),
                title = doc.selectFirst("h1#manga-title")?.text().orEmpty(),
                coverUrl = doc.selectFirst("img[loading=eager][alt$=cover]")?.absUrl("src").orEmpty(),
                synopsis = doc.selectFirst(".synopsis")?.text()?.substringBefore("Associated Names")?.trim().orEmpty(),
                genres = doc.select(".genre-chips a").map { it.text() },
                status = parseStatus(doc.selectFirst(".status-badge")?.text().orEmpty()),
                sourceId = id,
                url = url,
            )
        }

    // The chapter tab holds 50 chapters per page and links to the next one.
    override suspend fun fetchChapterList(mangaUrl: String): List<Chapter> =
        withContext(Dispatchers.IO) {
            val mangaId = slug(mangaUrl)
            val rows = mutableListOf<Element>()
            var page = 1
            do {
                val doc = getDocument("${mangaUrl.trimEnd('/')}/?tab=chapters&chapter_page=$page")
                val found = doc.select("article.chapter-item")
                rows += found
                page++
            } while (found.isNotEmpty() && doc.selectFirst("a[href$=chapter_page=$page]") != null)

            rows.mapIndexedNotNull { index, row ->
                val anchor = row.selectFirst("a") ?: return@mapIndexedNotNull null
                val chapterUrl = anchor.absUrl("href")
                val title = row.selectFirst("strong")?.text().orEmpty()
                Chapter(
                    id = slug(chapterUrl),
                    mangaId = mangaId,
                    title = title,
                    number = CHAPTER_TITLE_NUMBER_REGEX.find(title)?.groupValues?.get(1)?.toFloatOrNull()
                        ?: (rows.size - index).toFloat(), // rows are newest first
                    url = chapterUrl,
                    dateUpload = isoMillis(row.selectFirst("time")),
                )
            }.distinctBy { it.url }.sortedBy { it.number }
        }

    override suspend fun fetchPageList(chapterUrl: String): List<Page> =
        withContext(Dispatchers.IO) {
            getDocument(chapterUrl)
                .select(".reader-content img")
                .mapNotNull { it.absUrl("src").asImageUrl() }
                .toPages(chapterUrl)
        }

    private fun isoMillis(time: Element?): Long =
        runCatching { Instant.parse(time?.attr("datetime")).toEpochMilli() }.getOrDefault(0L)
}
