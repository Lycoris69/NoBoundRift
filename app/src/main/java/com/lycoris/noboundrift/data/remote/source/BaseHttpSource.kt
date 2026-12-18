package com.lycoris.noboundrift.data.remote.source

import com.lycoris.noboundrift.domain.model.MangaStatus
import com.lycoris.noboundrift.domain.model.Page
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * Base class for all HTTP-backed [Source] implementations.
 *
 * Centralises:
 * - [fetch] / [getDocument] / [getRawHtml] — requests with the `response.isSuccessful` guard
 * - [withScheme], [firstAttr], [asImageUrl], [toPages] — URL and page-image normalisation
 * - [parseStatus] — maps common status strings to [MangaStatus]
 * - [parseDateMillis] — parses an absolute date string using the provided [DateTimeFormatter],
 *   with a fallback to relative ("X days ago") expressions
 *
 * All [DateTimeFormatter] instances should be declared as `companion object` constants in the
 * subclass so they are allocated once and reused — [DateTimeFormatter] is immutable and
 * thread-safe, unlike [java.text.SimpleDateFormat].
 */
abstract class BaseHttpSource(protected val okHttpClient: OkHttpClient) : Source {

    companion object {
        val CHAPTER_TITLE_NUMBER_REGEX = Regex("Chapter\\s*([\\d.]+)", RegexOption.IGNORE_CASE)

        // Matches both full-word ("2 hours ago", "3 days ago") and single-letter abbreviated
        // forms ("2h ago", "3d ago") used by some sources (e.g. ManhuaTop).
        // Group 1 — numeric amount; Group 2 — unit word or letter.
        private val RELATIVE_DATE_REGEX = Regex(
            "(\\d+)\\s*(second|sec|s|minute|min|hour|h|day|d|week|w|month|year|yr)s?(?:\\s+ago)?",
            RegexOption.IGNORE_CASE,
        )
    }

    // -------------------------------------------------------------------------
    // HTTP helpers
    // -------------------------------------------------------------------------

    /**
     * Executes [request] and returns the body. Must be called from a background thread.
     *
     * @throws IllegalStateException on non-2xx response or empty body
     */
    protected fun fetch(request: Request): String =
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code} from ${request.url}")
            response.body?.string()
                ?: throw IllegalStateException("Empty response body from ${request.url}")
        }

    /** GET [url] as a raw string, for sites that need regex/JSON extraction before Jsoup parsing. */
    protected fun getRawHtml(url: String): String = fetch(Request.Builder().url(url).build())

    /** GET [url] parsed with [url] as the base for `absUrl`. */
    protected fun getDocument(url: String): Document = Jsoup.parse(getRawHtml(url), url)

    // -------------------------------------------------------------------------
    // URL / element helpers
    // -------------------------------------------------------------------------

    /** Adds the scheme to protocol-relative (`//host/...`) URLs. */
    protected fun String.withScheme(): String = if (startsWith("//")) "https:$this" else this

    /** Last path segment, used as manga / chapter id. */
    protected fun slug(url: String): String = url.trimEnd('/').substringAfterLast('/')

    /** First non-blank attribute among [names] (lazy-loading fallbacks), or "". */
    protected fun Element.firstAttr(vararg names: String): String =
        names.firstNotNullOfOrNull { name -> attr(name).takeIf { it.isNotBlank() } }.orEmpty()

    /** A usable page image URL, or null for blanks and base64 placeholders. */
    protected fun String.asImageUrl(): String? =
        trim().takeUnless { it.isEmpty() || it.startsWith("data:") }?.withScheme()

    /**
     * Indices are assigned *after* filtering so they are always 0-based and gap-free — gaps cause
     * duplicate-key crashes in the reader when the next chapter is offset by `pages.size`.
     */
    protected fun List<String>.toPages(refererUrl: String?): List<Page> =
        mapIndexed { index, imageUrl -> Page(index = index, imageUrl = imageUrl, refererUrl = refererUrl) }

    // -------------------------------------------------------------------------
    // -------------------------------------------------------------------------
    // Shared parsers
    // -------------------------------------------------------------------------

    /**
     * Maps a free-text status string to the canonical [MangaStatus] enum value.
     */
    protected fun parseStatus(text: String): MangaStatus = when {
        text.contains("ongoing", ignoreCase = true) -> MangaStatus.ONGOING
        text.contains("completed", ignoreCase = true) -> MangaStatus.COMPLETED
        text.contains("hiatus", ignoreCase = true) -> MangaStatus.HIATUS
        text.contains("cancelled", ignoreCase = true) ||
            text.contains("canceled", ignoreCase = true) -> MangaStatus.CANCELLED
        else -> MangaStatus.UNKNOWN
    }

    /**
     * Parses [text] as an upload date in milliseconds (UTC epoch).
     *
     * Tries [formatter] first for absolute dates (e.g. "03.09.2025" or "Dec 31, 2023").
     * Falls back to a relative expression like "3 days ago" if the absolute parse fails.
     * Returns 0 if both attempts fail or [text] is blank.
     *
     * [formatter] must be a [DateTimeFormatter] that produces a full date (year, month, day).
     * Declare it as a `companion object` `val` in the subclass so it is created once.
     */
    protected fun parseDateMillis(text: String, formatter: DateTimeFormatter): Long {
        if (text.isBlank()) return 0L

        // Attempt absolute date parse
        runCatching {
            LocalDate.parse(text.trim(), formatter)
                .atStartOfDay(java.time.ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli()
        }.onSuccess { return it }

        // Fall back to relative expression: "X hours ago", "2h ago", "3d ago", etc.
        val match = RELATIVE_DATE_REGEX.find(text) ?: return 0L
        val amount = match.groupValues[1].toLong()
        val unitMs = when (match.groupValues[2].lowercase(Locale.ROOT)) {
            "second", "sec", "s" -> 1_000L
            "minute", "min"      -> 60_000L
            "hour",   "h"        -> 3_600_000L
            "day",    "d"        -> 86_400_000L
            "week",   "w"        -> 7 * 86_400_000L
            "month"              -> 30 * 86_400_000L
            "year",   "yr"       -> 365 * 86_400_000L
            else                 -> return 0L
        }
        return System.currentTimeMillis() - amount * unitMs
    }
}
