package com.lycoris.noboundrift.data.remote.source

import com.lycoris.noboundrift.domain.model.Chapter
import com.lycoris.noboundrift.domain.model.Manga
import com.lycoris.noboundrift.domain.model.MangaPreview
import com.lycoris.noboundrift.domain.model.Page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.time.format.DateTimeFormatter

/**
 * Parsing shared by the sites using Madara (WordPress) markup. Subclasses own their URLs and
 * card layouts and override only the selectors that differ.
 *
 * // Selectors verified: see each subclass
 */
abstract class MadaraSource(okHttpClient: OkHttpClient) : BaseHttpSource(okHttpClient) {

    /** Format of absolute dates on this site; relative ones are handled by [parseDateMillis]. */
    protected abstract val dateFormatter: DateTimeFormatter

    protected abstract fun browse(page: Int): List<MangaPreview>

    /** @param encodedQuery the search text, already URL-encoded. */
    protected abstract fun search(encodedQuery: String): List<MangaPreview>

    override suspend fun fetchMangaList(page: Int, query: String): List<MangaPreview> =
        withContext(Dispatchers.IO) {
            if (query.isNotBlank()) search(URLEncoder.encode(query, "UTF-8")) else browse(page)
        }

    // ── Cards ────────────────────────────────────────────────────────────────

    /** Href of a manga / chapter anchor. */
    protected open fun link(anchor: Element): String = anchor.absUrl("href")

    protected fun Document.cards(
        card: String = "div.page-item-detail",
        title: String = ".post-title h3 a",
        cover: String = ".item-thumb img",
        coverAttrs: Array<String> = arrayOf("data-src", "src"),
        date: (Element) -> Long = { 0L },
    ): List<MangaPreview> = select(card).mapNotNull { element ->
        val anchor = element.selectFirst(title) ?: return@mapNotNull null
        val mangaUrl = link(anchor)
        if (mangaUrl.isBlank()) return@mapNotNull null
        MangaPreview(
            id = slug(mangaUrl),
            title = anchor.text().trim(),
            coverUrl = element.selectFirst(cover)?.firstAttr(*coverAttrs).orEmpty().withScheme(),
            sourceId = id,
            url = mangaUrl,
            latestChapterAt = date(element),
        )
    }

    /** Latest chapter date on a browse card: relative ("2 hours ago") or absolute. */
    protected fun latestDate(card: Element): Long =
        parseDateMillis(card.selectFirst(".chapter-item .post-on")?.text()?.trim() ?: "", dateFormatter)

    // ── Detail ───────────────────────────────────────────────────────────────

    protected open fun title(doc: Document): String =
        doc.selectFirst(".post-title h1")?.text()?.trim() ?: ""

    /** First non-blank paragraph of the synopsis block. */
    protected open fun synopsis(doc: Document): String =
        doc.select(".summary__content p").firstOrNull { it.text().isNotBlank() }?.text()?.trim() ?: ""

    protected open fun statusText(doc: Document): String =
        doc.selectFirst(".post-status .post-content_item:has(.summary-heading:contains(Status)) .summary-content")?.text()?.trim() ?: ""

    override suspend fun fetchMangaDetail(url: String): Manga =
        withContext(Dispatchers.IO) {
            val doc = getDocument(url)
            Manga(
                id = slug(url),
                title = title(doc),
                coverUrl = doc.selectFirst(".summary_image img")?.firstAttr("data-src", "src").orEmpty().withScheme(),
                synopsis = synopsis(doc),
                genres = doc.select(".genres-content a").map { it.text().trim() }.filter { it.isNotBlank() },
                status = parseStatus(statusText(doc)),
                sourceId = id,
                url = url,
            )
        }

    // ── Chapters ─────────────────────────────────────────────────────────────

    /** Document holding the `li.wp-manga-chapter` rows; by default the manga page itself. */
    protected open fun chapterDocument(mangaUrl: String): Document = getDocument(mangaUrl)

    protected open val chapterDateSelector: String = ".chapter-release-date i"

    override suspend fun fetchChapterList(mangaUrl: String): List<Chapter> =
        withContext(Dispatchers.IO) {
            val mangaId = slug(mangaUrl)
            chapterDocument(mangaUrl).select("li.wp-manga-chapter").mapIndexedNotNull { index, li ->
                val anchor = li.selectFirst("a") ?: return@mapIndexedNotNull null
                val chapterUrl = link(anchor)
                if (chapterUrl.isBlank()) return@mapIndexedNotNull null

                val chapterTitle = anchor.text().trim()
                val dateText = li.selectFirst(chapterDateSelector)?.text()?.trim() ?: ""
                Chapter(
                    id = slug(chapterUrl),
                    mangaId = mangaId,
                    title = chapterTitle,
                    number = CHAPTER_TITLE_NUMBER_REGEX.find(chapterTitle)
                        ?.groupValues?.get(1)?.toFloatOrNull()
                        ?: index.toFloat(),
                    url = chapterUrl,
                    dateUpload = parseDateMillis(dateText, dateFormatter),
                )
            }.sortedBy { it.number }
        }

    // ── Pages ────────────────────────────────────────────────────────────────

    /** Lazy-loading attributes checked, in order, for each page image. */
    protected open val pageImageAttrs: Array<String> = arrayOf("data-src", "data-lazy-src", "src")

    /** URL actually requested for a chapter (the Referer stays [chapterUrl]). */
    protected open fun readerUrl(chapterUrl: String): String = chapterUrl

    override suspend fun fetchPageList(chapterUrl: String): List<Page> =
        withContext(Dispatchers.IO) {
            getDocument(readerUrl(chapterUrl))
                .select("div.reading-content img")
                .mapNotNull { it.firstAttr(*pageImageAttrs).asImageUrl() }
                .toPages(chapterUrl)
        }
}
