package com.lycoris.noboundrift.source

import com.lycoris.noboundrift.data.remote.source.ManhuaTopSource
import com.lycoris.noboundrift.domain.model.MangaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ManhuaTopSourceTest : FixtureSourceTest("manhuatop") {

    private val source = ManhuaTopSource(client)
    private val base = "https://manhuatop.org"
    private val manga = "$base/manhua/aristocrat-s-revenge/"

    @Test
    fun `browse page 1 and 2`() {
        serve("$base/series/?sort=latest_update", "browse1.html")
        serve("$base/series/page/2/?sort=latest_update", "browse2.html")

        val first = run { source.fetchMangaList(1) }
        val second = run { source.fetchMangaList(2) }

        assertEquals("Fortis Sancta: Three Shall Come", first[0].title)
        assertEquals("$base/manhua/fortis-sancta-three-shall-come/", first[0].url)
        assertEquals("https://cache.manhuatop.org/images/2026/12/fortis-sancta-three-shall-come.jpg", first[0].coverUrl)
        assertTrue(first[0].latestChapterAt > 0)
        assertTrue(second.none { entry -> first.any { it.url == entry.url } })
    }

    @Test
    fun search() {
        serve("$base/?s=sword+god&post_type=wp-manga", "search.html")

        val results = run { source.fetchMangaList(1, "sword god") }

        assertEquals("sword-god-dragon", results[1].id)
    }

    @Test
    fun detail() {
        serve(manga, "detail.html")

        val detail = run { source.fetchMangaDetail(manga) }

        assertEquals("Aristocrat's Revenge", detail.title)
        assertEquals("https://cache.manhuatop.org/images/2025/05/aristocrat-s-revenge.jpg", detail.coverUrl)
        assertTrue(detail.synopsis, detail.synopsis.startsWith("Read manhwa Aristocrat's Revenge"))
        assertEquals(listOf("Drama", "Fantasy", "Manga"), detail.genres.take(3))
        assertEquals(MangaStatus.ONGOING, detail.status)
    }

    @Test
    fun `chapter list follows chapter pages and is ascending`() {
        serve("$manga?tab=chapters&chapter_page=1", "chapters1.html")
        serve("$manga?tab=chapters&chapter_page=2", "chapters2.html")

        val chapters = run { source.fetchChapterList(manga) }

        assertEquals(listOf(0f, 1f, 60f, 61f), chapters.map { it.number })
        assertEquals("${manga}chapter-0/", chapters[0].url)
        assertEquals(Instant.parse("2025-05-13T09:27:11Z").toEpochMilli(), chapters[0].dateUpload)
    }

    @Test
    fun `page list and download`() {
        val chapter = "${manga}chapter-61/"
        serve(chapter, "reader.html")

        val pages = run { source.fetchPageList(chapter) }

        val folder = "https://s3.manhuatop.org/manga_2be5f087d52f27c12342531a7925abe0/v2/chapter-61"
        assertEquals((1..3).map { "$folder/ch-61-img-$it.jpg" }, pages.map { it.imageUrl })
        assertEquals(chapter, pages[0].refererUrl)
        assertDownloads(pages)
    }
}
