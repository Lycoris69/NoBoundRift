package com.lycoris.noboundrift.data.remote.source

import com.lycoris.noboundrift.domain.model.MangaPreview
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/**
 * [Source] implementation for ManhwaTop (manhwatop.com).
 * Runs the Madara WordPress manga theme with Cloudflare Managed Challenge active.
 * Cloudflare bypass is handled at the ViewModel level — not in this source.
 *
 * // Selectors verified: 2026-08-08
 */
class ManhwaTopSource @Inject constructor(
    okHttpClient: OkHttpClient,
) : MadaraSource(okHttpClient) {

    override val id: Long = 9L
    override val name: String = "ManhwaTop"
    override val baseUrl: String = "https://manhwatop.com"
    override val usesCloudflare: Boolean = true
    // Relative date strings ("8 minutes ago") are fragile enough that some items land at 0L,
    // causing DB-enriched items to jump to "Today" while others stay in "Before".
    // Skip date grouping and preserve the source's latest-update order instead.
    override val providesLatestDates: Boolean = false

    // Format: "MMM dd, yyyy" (e.g. "Jan 18, 2025")
    override val dateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM dd, yyyy", Locale.ENGLISH)

    // Selector verified: 2026-08-08
    override fun browse(page: Int): List<MangaPreview> {
        val url = if (page <= 1) "$baseUrl/manga/?m_orderby=latest" else "$baseUrl/manga/page/$page/?m_orderby=latest"
        return getDocument(url).cards(date = ::latestDate)
    }

    // Search cards use <h2 class="h5"> while browse uses <h3>, so ".post-title a" (no heading
    // tag) handles both. Some Madara installs redirect the search URL to the browse grid, hence
    // the page-item-detail fallback. Verified: 2026-08-08
    override fun search(encodedQuery: String): List<MangaPreview> {
        val doc = getDocument("$baseUrl/?s=$encodedQuery&post_type=wp-manga")
        return if (doc.select("div.c-tabs-item__content").isNotEmpty()) {
            doc.cards(card = "div.c-tabs-item__content", title = ".post-title a", cover = ".tab-thumb img")
        } else {
            doc.cards(title = ".post-title a")
        }
    }

    // Madara themes vary in which selector carries the status value — try both.
    override fun statusText(doc: Document): String =
        doc.selectFirst(".post-status .post-content_item:has(.summary-heading:contains(Status)) .summary-content")?.text()?.trim()
            ?: doc.selectFirst(".post-status .mg_status")?.text()?.trim()
            ?: ""

    // li.wp-manga-chapter is NOT in the static HTML (only a #manga-chapters-holder placeholder),
    // so three tiers are tried in order (verified 2026-08-08):
    //   1 — static HTML (cheap check for future site changes)
    //   2 — POST wp-admin/admin-ajax.php with action=manga_get_chapters
    //   3 — POST {mangaUrl}/ajax/chapters/ (Madara fork fallback)
    override fun chapterDocument(mangaUrl: String): Document {
        val doc = getDocument(mangaUrl)
        if (doc.select("li.wp-manga-chapter").isNotEmpty()) return doc
        var chapterDoc = doc

        val postId = doc.selectFirst("div#manga-chapters-holder")?.attr("data-id").orEmpty()
        if (postId.isNotBlank()) {
            val body = "action=manga_get_chapters&manga=$postId"
                .toRequestBody("application/x-www-form-urlencoded; charset=UTF-8".toMediaType())
            val request = Request.Builder()
                .url("$baseUrl/wp-admin/admin-ajax.php")
                .post(body)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", mangaUrl)
                .build()
            val html = fetchOrNull(request)
            if (!html.isNullOrBlank()) chapterDoc = Jsoup.parse(html, mangaUrl)
        }

        if (chapterDoc.select("li.wp-manga-chapter").isEmpty()) {
            val request = Request.Builder()
                .url(mangaUrl.trimEnd('/') + "/ajax/chapters/")
                .post(ByteArray(0).toRequestBody(null, 0, 0))
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Content-Length", "0")
                .build()
            val html = fetchOrNull(request)
            if (!html.isNullOrBlank()) chapterDoc = Jsoup.parse(html, mangaUrl)
        }
        return chapterDoc
    }

    /** Like [fetch], but an HTTP error just means "try the next tier". */
    private fun fetchOrNull(request: Request): String? =
        okHttpClient.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
}
