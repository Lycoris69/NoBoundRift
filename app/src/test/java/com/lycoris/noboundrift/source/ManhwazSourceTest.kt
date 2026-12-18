package com.lycoris.noboundrift.source

import com.lycoris.noboundrift.data.remote.source.ManhwazSource
import com.lycoris.noboundrift.domain.model.MangaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManhwazSourceTest : FixtureSourceTest("manhwaz") {

    private val source = ManhwazSource(client)
    private val base = "https://manhwaz.com"
    private val manga = "$base/manga/sword-god-dragon/"

    @Test
    fun `browse page 1 and 2`() {
        serve("$base/", "browse1.html")
        serve("$base/page/2/", "browse2.html")

        val first = run { source.fetchMangaList(1) }
        val second = run { source.fetchMangaList(2) }

        assertEquals(listOf("The Undetectable Strongest Job: Rule Breaker", "Genius of the Unique Lineage"), first.map { it.title })
        assertEquals("$base/manga/the-undetectable-strongest-job-rule-breaker/", first[0].url)
        assertEquals("$base/wp-content/uploads/2021/08/Read-Manga-4-110x150.jpg", first[0].coverUrl)
        assertEquals(listOf("Evolution Begins With a Big Tree", "How to Live as a Bootleg Healer"), second.map { it.title })
    }

    @Test
    fun search() {
        serve("$base/?s=sword&post_type=wp-manga", "search.html")

        val results = run { source.fetchMangaList(1, "sword") }

        assertEquals("Cyberpunk Swordsman", results[0].title)
        assertEquals("$base/wp-content/uploads/2026/11/Read-Manhwa-1-193x278.webp", results[0].coverUrl)
        assertEquals("the-butler-of-the-swordmaster-family-was-the-hero-emperor", results[1].id)
    }

    @Test
    fun detail() {
        serve(manga, "detail.html")

        val detail = run { source.fetchMangaDetail(manga) }

        assertEquals("Sword God Dragon", detail.title)
        assertEquals("$base/wp-content/uploads/2024/10/MLbpvE-m-193x278.jpg", detail.coverUrl)
        assertTrue(detail.synopsis, detail.synopsis.startsWith("He was referred to as the Sword Monster"))
        assertEquals(listOf("Action", "Drama", "Fantasy"), detail.genres.take(3))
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

        assertEquals(listOf(1f, 36f, 37f), chapters.map { it.number })
        assertEquals("$base/manga/sword-god-dragon/chapter-1/", chapters[0].url)
        assertEquals(utc(2024, 10, 14), chapters[0].dateUpload)
    }

    @Test
    fun `page list and download`() {
        val chapter = "$base/manga/sword-god-dragon/chapter-1/"
        serve(chapter, "reader.html")

        val pages = run { source.fetchPageList(chapter) }

        val folder = "$base/wp-content/uploads/WP-manga/data/manga_670d2d1772cf6/8c5fcff91a2ceb8a6019904af18f2382"
        assertEquals(listOf("$folder/2.jpeg", "$folder/3.jpeg", "$folder/4.jpeg"), pages.map { it.imageUrl })
        assertDownloads(pages)
    }
}
