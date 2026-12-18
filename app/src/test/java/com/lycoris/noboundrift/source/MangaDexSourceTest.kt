package com.lycoris.noboundrift.source

import com.lycoris.noboundrift.data.remote.source.MangaDexSource
import com.lycoris.noboundrift.domain.model.MangaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaDexSourceTest : FixtureSourceTest("mangadex") {

    private val source = MangaDexSource(client)
    private val api = "https://api.mangadex.org"
    private val cdn = "https://uploads.mangadex.org"
    private val uuid = "32d76d19-8a05-4db0-9fc2-e0b0648fe9d0"
    private val manga = "https://mangadex.org/title/$uuid"
    private val ratings = "&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica"

    private fun browseUrl(offset: Int) = "$api/manga?order[latestUploadedChapter]=desc&limit=20&offset=$offset" +
        "&includes[]=cover_art$ratings&hasAvailableChapters=1&availableTranslatedLanguage[]=en"

    @Test
    fun `browse page 1 and 2`() {
        serve(browseUrl(0), "browse1.json")
        serve(browseUrl(20), "browse2.json")

        val first = run { source.fetchMangaList(1) }
        val second = run { source.fetchMangaList(2) }

        assertEquals("I Met the Male Lead in Prison", first[0].title)
        assertEquals("https://mangadex.org/title/dc07afaa-643a-4bf4-a9d0-b21ecc101736", first[0].url)
        assertEquals("$cdn/covers/dc07afaa-643a-4bf4-a9d0-b21ecc101736/9a73fd90-5e32-4284-b2ed-170119adbb8f.png.256.jpg", first[0].coverUrl)
        assertEquals(1739716554000L, first[0].latestChapterAt)
        assertEquals("Digimon Dreamers", second[0].title)
    }

    @Test
    fun search() {
        serve("$api/manga?title=frieren&limit=20&includes[]=cover_art$ratings", "search.json")

        val results = run { source.fetchMangaList(1, "frieren") }

        assertEquals("Sousou no Frieren: Betsutan", results[0].title)
        assertEquals("64a93898-3c15-4285-b304-3f23a6d825c6", results[0].id)
    }

    @Test
    fun detail() {
        serve("$api/manga/$uuid?includes[]=cover_art", "detail.json")

        val detail = run { source.fetchMangaDetail(manga) }

        assertEquals("Na Honjaman Level-Up", detail.title)
        assertEquals("$cdn/covers/$uuid/e90bdc47-c8b9-4df7-b2c0-17641b645ee1.jpg.256.jpg", detail.coverUrl)
        assertTrue(detail.synopsis, detail.synopsis.startsWith("10 years ago"))
        assertEquals(listOf("Award Winning", "Monsters", "Action"), detail.genres)
        assertEquals(MangaStatus.COMPLETED, detail.status)
    }

    @Test
    fun `chapter list is ascending and skips external chapters`() {
        serve("$api/manga/$uuid/feed?order[chapter]=asc&limit=100&offset=0$ratings&includeExternalUrl=0", "feed.json")

        val chapters = run { source.fetchChapterList(manga) }

        assertEquals(listOf(0f, 1f, 46f), chapters.map { it.number })
        assertEquals("https://mangadex.org/chapter/d9109fa8-8fc7-48ee-b6ca-43f979edd4d1", chapters[0].url)
        assertEquals("Chapter 46", chapters[2].title)
        assertEquals("he", chapters[2].language)
    }

    @Test
    fun `page list and download`() {
        val id = "5e991650-2013-4ef7-8e3e-d643d0246c2a"
        val chapter = "https://mangadex.org/chapter/$id"
        serve("$api/at-home/server/$id", "at-home.json")

        val pages = run { source.fetchPageList(chapter) }

        assertEquals(3, pages.size)
        // The stable CDN is used, not the volunteer node the API returns.
        assertTrue(pages[0].imageUrl.startsWith("$cdn/data/c9d4c853ee3fa6e62239419f73e626aa/1-4ff217b4"))
        assertEquals(chapter, pages[0].refererUrl)
        assertDownloads(pages)
    }
}
