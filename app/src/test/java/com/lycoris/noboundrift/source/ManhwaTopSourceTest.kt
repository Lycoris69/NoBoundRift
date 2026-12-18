package com.lycoris.noboundrift.source

import com.lycoris.noboundrift.data.remote.source.ManhwaTopSource
import com.lycoris.noboundrift.domain.model.MangaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManhwaTopSourceTest : FixtureSourceTest("manhwatop") {

    private val source = ManhwaTopSource(client)
    private val base = "https://manhwatop.com"
    private val manga = "$base/manga/solo-eating/"

    @Test
    fun `browse page 1 and 2`() {
        serve("$base/manga/?m_orderby=latest", "browse1.html")
        serve("$base/manga/page/2/?m_orderby=latest", "browse2.html")

        val first = run { source.fetchMangaList(1) }
        val second = run { source.fetchMangaList(2) }

        assertEquals("God of Martial Arts", first[0].title)
        assertEquals("$base/manga/god-of-martial-arts-series/", first[0].url)
        assertEquals("$base/wp-content/uploads/2020/05/Peerless-Youth-1-175x238.jpg", first[0].coverUrl)
        assertEquals(listOf("Fair Trade Commission", "Worthless Profession: Dragon Tamer"), second.map { it.title })
    }

    @Test
    fun search() {
        serve("$base/?s=solo&post_type=wp-manga", "search.html")

        val results = run { source.fetchMangaList(1, "solo") }

        assertEquals(listOf("Solo Leveling: Arise", "Emperor of Solo Play"), results.map { it.title })
        assertEquals("$base/wp-content/uploads/2025/06/Solo-Leveling-Arise-cover.jpg", results[0].coverUrl)
    }

    @Test
    fun detail() {
        serve(manga, "detail.html")

        val detail = run { source.fetchMangaDetail(manga) }

        assertEquals("Solo Eating", detail.title)
        assertEquals("$base/wp-content/uploads/2023/11/Solo-Eating-193x278.png", detail.coverUrl)
        assertTrue(detail.synopsis, detail.synopsis.startsWith("Read manhwa online Solo Eating"))
        assertEquals(listOf("Action", "Adventure", "Drama"), detail.genres.take(3))
    }

    @Test
    fun `detail status`() {
        serve(manga, "detail.html")

        assertEquals(MangaStatus.ONGOING, run { source.fetchMangaDetail(manga) }.status)
    }

    @Test
    fun `chapter list falls through to the ajax chapters endpoint`() {
        serve(manga, "placeholder.html")
        // admin-ajax.php is not served, like the live site which rejects it (HTTP 400).
        serve("${manga}ajax/chapters/", "chapters.html", method = "POST")

        val chapters = run { source.fetchChapterList(manga) }

        assertEquals(listOf(1f, 69f, 70f), chapters.map { it.number })
        assertEquals("${manga}chapter-1/", chapters[0].url)
        assertEquals(
            listOf(manga, "$base/wp-admin/admin-ajax.php", "${manga}ajax/chapters/"),
            requests.map { it.url.toString() },
        )
    }

    @Test
    fun `page list and download`() {
        val chapter = "${manga}chapter-1/"
        serve(chapter, "reader.html")

        val pages = run { source.fetchPageList(chapter) }

        val folder = "https://s2.manhwatop.com/manga_622e24f22a5ad66b6cdfe63c256ff01b/chapter_0"
        assertEquals(listOf("$folder/ch_0_1.jpg", "$folder/ch_0_2.jpg", "$folder/ch_0_3.jpg"), pages.map { it.imageUrl })
        assertDownloads(pages)
    }
}
