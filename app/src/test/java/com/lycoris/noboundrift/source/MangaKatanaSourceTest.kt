package com.lycoris.noboundrift.source

import com.lycoris.noboundrift.data.remote.source.MangaKatanaSource
import com.lycoris.noboundrift.domain.model.MangaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaKatanaSourceTest : FixtureSourceTest("mangakatana") {

    private val source = MangaKatanaSource(client)
    private val base = "https://mangakatana.com"
    private val manga = "$base/manga/overgeared-team-argo.24404"

    @Test
    fun `browse page 1 and 2`() {
        serve("$base/latest", "browse1.html")
        serve("$base/latest/page/2", "browse2.html")

        val first = run { source.fetchMangaList(1) }
        val second = run { source.fetchMangaList(2) }

        assertEquals("The Undetectable Strongest Job: Rule Breaker", first[0].title)
        assertEquals("26130", first[0].id)
        assertEquals("$base/imgs/cover/09c/1f/967d0.jpg", first[0].coverUrl)
        assertTrue(first[0].latestChapterAt > 0)
        assertEquals("Four Knights of the Apocalypse", second[0].title)
    }

    @Test
    fun search() {
        serve("$base/?search=solo&search_by=book_name", "search.html")

        val results = run { source.fetchMangaList(1, "solo") }

        assertEquals(listOf("Solo Login", "Solo Leveling"), results.map { it.title })
        assertEquals("$base/manga/solo-login.24349", results[0].url)
    }

    @Test
    fun detail() {
        serve(manga, "detail.html")

        val detail = run { source.fetchMangaDetail(manga) }

        assertEquals("Overgeared (Team Argo)", detail.title)
        assertEquals("$base/imgs/cover/09c/17/c5ee8.jpg", detail.coverUrl)
        assertTrue(detail.synopsis, detail.synopsis.startsWith("Young Woo Shin"))
        assertEquals(listOf("Action", "Adventure", "Fantasy"), detail.genres.take(3))
        assertEquals(MangaStatus.ONGOING, detail.status)
    }

    @Test
    fun `chapter list is ascending`() {
        serve(manga, "chapters.html")

        val chapters = run { source.fetchChapterList(manga) }

        assertEquals(listOf(0f, 351f, 352f), chapters.map { it.number })
        assertEquals("$manga/c0", chapters[0].url)
        assertEquals(utc(2020, 4, 3), chapters[0].dateUpload)
    }

    @Test
    fun `page list and download`() {
        val chapter = "$manga/c1"
        serve(chapter, "reader.html")

        val pages = run { source.fetchPageList(chapter) }

        assertEquals(listOf("0.jpg", "1.jpg", "2.jpg"), pages.map { it.imageUrl.substringAfterLast('/') })
        assertTrue(pages.all { it.imageUrl.startsWith("https://i1.mangakatana.com/token/") })
        assertEquals("$base/", pages[0].refererUrl)
        assertDownloads(pages)
    }
}
