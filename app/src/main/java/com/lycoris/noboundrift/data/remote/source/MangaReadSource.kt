package com.lycoris.noboundrift.data.remote.source

import com.lycoris.noboundrift.domain.model.MangaPreview
import okhttp3.OkHttpClient
import org.jsoup.nodes.Element
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/**
 * [Source] implementation for MangaRead (mangaread.org).
 * Site runs the Madara WordPress manga theme. Chapters are embedded directly in the
 * manga page — no AJAX step needed.
 *
 * // Selectors verified: 2025-05-27 (chapters 2025-05-28, browse dates 2026-06-07)
 */
class MangaReadSource @Inject constructor(
    okHttpClient: OkHttpClient,
) : MadaraSource(okHttpClient) {

    override val id: Long = 2L
    override val name: String = "MangaRead"
    override val baseUrl: String = "https://www.mangaread.org"

    // Format: "dd.MM.yyyy" (e.g. "03.09.2025")
    override val dateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ENGLISH)

    override val pageImageAttrs = arrayOf("data-src", "data-lazy-src", "data-original", "src")

    override fun link(anchor: Element): String = anchor.attr("href").withScheme()

    override fun browse(page: Int): List<MangaPreview> =
        getDocument("$baseUrl/manga/?page=$page&order=update").cards(date = ::latestDate)

    // Search results use a different container than the browse grid.
    override fun search(encodedQuery: String): List<MangaPreview> =
        getDocument("$baseUrl/?s=$encodedQuery&post_type=wp-manga")
            .cards(card = "div.c-tabs-item__content", cover = ".tab-thumb img")
}
