package com.lycoris.noboundrift.source

import com.lycoris.noboundrift.data.remote.source.MangaReadSource
import com.lycoris.noboundrift.domain.model.MangaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaReadSourceTest : FixtureSourceTest("mangaread") {

    private val source = MangaReadSource(client)
    private val base = "https://www.mangaread.org"
    private val manga = "$base/manga/emperor-of-solo-play/"

    @Test
    fun `browse page 1 and 2`() {
        serve("$base/manga/?page=1&order=update", "browse1.html")
        serve("$base/manga/?page=2&order=update", "browse2.html")

        val first = run { source.fetchMangaList(1) }
        val second = run { source.fetchMangaList(2) }

        assertEquals(listOf("The Undetectable Strongest Job: Rule Breaker", "Genius of the Unique Lineage"), first.map { it.title })
        assertEquals("the-undetectable-strongest-job-rule-breaker", first[0].id)
        assertEquals("$base/manga/the-undetectable-strongest-job-rule-breaker/", first[0].url)
        assertEquals("$base/wp-content/uploads/2021/08/Read-Manga-4-110x150.jpg", first[0].coverUrl)
        assertTrue(first[0].latestChapterAt > 0)
        assertEquals(listOf("Full-Time Awakening", "The Executioner (Lee Jehwan)"), second.map { it.title })
    }

    @Test
    fun search() {
        serve("$base/?s=solo&post_type=wp-manga", "search.html")

        val results = run { source.fetchMangaList(1, "solo") }

        assertEquals(listOf("Solo Swordmaster", "Emperor of Solo Play"), results.map { it.title })
        assertEquals("$base/manga/solo-swordmaster/", results[0].url)
        assertEquals("$base/wp-content/uploads/2026/09/Read-Manhwa-6-193x278.webp", results[0].coverUrl)
    }

    @Test
    fun detail() {
        serve(manga, "detail.html")

        val detail = run { source.fetchMangaDetail(manga) }

        assertEquals("Emperor of Solo Play", detail.title)
        assertEquals("$base/wp-content/uploads/2025/06/Read-Manhwa-3-193x278.jpg", detail.coverUrl)
        assertTrue(detail.synopsis, detail.synopsis.startsWith("Betrayed by his guild"))
        assertEquals(listOf("Action", "Adventure", "Comedy"), detail.genres.take(3))
    }

    @Test
    fun `detail status`() {
        serve(manga, "detail.html")

        assertEquals(MangaStatus.ONGOING, run { source.fetchMangaDetail(manga) }.status)
    }

    @Test
    fun `chapter list is ascending`() {
        serve(manga, "chapters.html")

        val chapters = run { source.fetchChapterList(manga) }

        assertEquals(listOf(1f, 95f, 96f), chapters.map { it.number })
        assertEquals("$base/manga/emperor-of-solo-play/chapter-1/", chapters[0].url)
        assertEquals(utc(2025, 6, 9), chapters[0].dateUpload)
    }

    @Test
    fun `page list and download`() {
        val chapter = "$base/manga/emperor-of-solo-play/chapter-1/"
        serve(chapter, "reader.html")

        val pages = run { source.fetchPageList(chapter) }

        val folder = "$base/wp-content/uploads/WP-manga/data/manga_68474abb5b907/2c46ef0f5c1f5b3ca1f99f1a404c48c8"
        assertEquals(listOf("$folder/3.jpeg", "$folder/4.jpeg", "$folder/5.jpeg"), pages.map { it.imageUrl })
        assertEquals(chapter, pages[0].refererUrl)
        assertDownloads(pages)
    }
}
