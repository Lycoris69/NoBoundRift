package com.lycoris.noboundrift.data.remote.source

import com.lycoris.noboundrift.domain.model.MangaPreview
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/**
 * [Source] implementation for Manhwaz (manhwaz.com).
 * Custom site (not WordPress) with Madara-like markup; chapters are embedded directly in the
 * manga page — no AJAX step needed.
 *
 * // Selectors verified: 2026-06-01 (browse dates 2026-06-07, synopsis 2026-08-11,
 * paging and search 2026-12-12)
 */
class ManhwazSource @Inject constructor(
    okHttpClient: OkHttpClient,
) : MadaraSource(okHttpClient) {

    override val id: Long = 3L
    override val name: String = "Manhwaz"
    override val baseUrl: String = "https://manhwaz.com"
    override val usesCloudflare: Boolean = true

    // Format: "dd.MM.yyyy" (e.g. "03.09.2025")
    override val dateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ENGLISH)

    override val pageImageAttrs = arrayOf("data-src", "data-lazy-src", "data-original", "src")

    override fun link(anchor: Element): String = anchor.attr("href").withScheme()

    // ?page=N is ignored by the site and returns page 1.
    override fun browse(page: Int): List<MangaPreview> =
        getDocument(if (page == 1) "$baseUrl/" else "$baseUrl/page/$page/").cards(date = ::latestDate)

    override fun search(encodedQuery: String): List<MangaPreview> =
        getDocument("$baseUrl/?s=$encodedQuery&post_type=wp-manga")
            .cards(card = "div.c-tabs-item__content", cover = ".tab-thumb img")

    // The site prepends boilerplate ending in "The Summary is" — strip it.
    override fun synopsis(doc: Document): String {
        val raw = doc.select(".summary__content p").joinToString("\n") { it.text() }
        val markerIndex = raw.indexOf("The Summary is", ignoreCase = true)
        return if (markerIndex >= 0) {
            raw.substring(markerIndex + "The Summary is".length).trimStart()
        } else {
            super.synopsis(doc)
        }
    }
}
