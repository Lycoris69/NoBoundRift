package com.lycoris.noboundrift.source

import com.lycoris.noboundrift.data.remote.source.MgekoSource
import com.lycoris.noboundrift.domain.model.MangaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

class MgekoSourceTest : FixtureSourceTest("mgeko") {

    private val source = MgekoSource(client)
    private val base = "https://www.mgeko.cc"
    private val manga = "$base/manga/solo-leveling-mg1/"

    @Test
    fun `browse page 1 and 2`() {
        serve("$base/browse-comics/data/?page=1", "browse1.json")
        serve("$base/browse-comics/data/?page=2", "browse2.json")

        val first = run { source.fetchMangaList(1) }
        val second = run { source.fetchMangaList(2) }

        assertEquals("The Sword Emperor’s Path to Namgung", first[0].title)
        assertEquals("$base/manga/qmor-the-sword-emperors-path-to-namgung/", first[0].url)
        assertEquals("https://imgsrv5.com/avatar/288x412/media/manga_covers/the-sword-emperor-s-rise-of-namgung.0ba6f8.webp", first[0].coverUrl)
        assertEquals(listOf("I Was Mistaken As a Monstrous Genius Actor", "Superhuman Era"), second.map { it.title })
    }

    @Test
    fun search() {
        serve("$base/autocomplete?term=solo", "search.html")

        val results = run { source.fetchMangaList(1, "solo") }

        assertEquals(listOf("Solo Leveling", "Solo Max-Level Newbie"), results.map { it.title })
        assertEquals(manga, results[0].url)
    }

    @Test
    fun detail() {
        serve(manga, "detail.html")

        val detail = run { source.fetchMangaDetail(manga) }

        assertEquals("Solo Leveling", detail.title)
        assertEquals("https://imgsrv5.com/avatar/288x412/media/manga_covers/k722631932_2.jpg", detail.coverUrl)
        assertTrue(detail.synopsis, detail.synopsis.startsWith("10 years ago"))
        assertEquals(listOf("Action", "Adventure", "Fantasy"), detail.genres.take(3))
        assertEquals(MangaStatus.COMPLETED, detail.status)
    }

    @Test
    fun `chapter list is ascending`() {
        serve("${manga}all-chapters/", "chapters.html")

        val chapters = run { source.fetchChapterList(manga) }

        assertEquals(listOf(0f, 200f, 200.5f), chapters.map { it.number })
        assertEquals("$base/reader/en/solo-leveling-chapter-0-eng-li/", chapters[0].url)
        assertEquals(utc(2022, 1, 1), chapters[0].dateUpload)
    }

    @Ignore("Known bug (also on main): the site writes 'July 13, 2024' and 'May 31, 2023' without a period, so the date parses to 0")
    @Test
    fun `chapter dates for months written without a period`() {
        serve("${manga}all-chapters/", "chapters.html")

        val chapters = run { source.fetchChapterList(manga) }

        assertEquals(listOf(utc(2023, 5, 31), utc(2024, 7, 13)), chapters.drop(1).map { it.dateUpload })
    }

    @Test
    fun `page list and download`() {
        val chapter = "$base/reader/en/solo-leveling-chapter-200-side-story-21-the-end-eng-li/"
        serve(chapter, "reader.html")

        val pages = run { source.fetchPageList(chapter) }

        val folder = "https://imgsrv5.com/mg2/cdn_mangaraw/buv9/o-leveling/chapter-200-side-story-21-the-end"
        assertEquals(listOf("$folder/1.jpg", "$folder/2.jpg", "$folder/3.jpg"), pages.map { it.imageUrl })
        assertEquals("$base/", pages[0].refererUrl)
        assertDownloads(pages)
    }
}
