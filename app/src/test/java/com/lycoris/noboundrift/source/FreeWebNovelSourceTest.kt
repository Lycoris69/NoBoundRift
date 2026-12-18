package com.lycoris.noboundrift.source

import com.lycoris.noboundrift.data.remote.source.FreeWebNovelSource
import com.lycoris.noboundrift.domain.model.MangaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.lycoris.noboundrift.data.download.NOVEL_FILE
import com.lycoris.noboundrift.data.download.writeChapterPages
import org.junit.Test
import java.io.File

class FreeWebNovelSourceTest : FixtureSourceTest("freewebnovel") {

    private val source = FreeWebNovelSource(client)
    private val base = "https://freewebnovel.com"
    private val novel = "$base/novel/i-became-the-mafia-bosss-emotional-support-cat"

    @Test
    fun `browse page 1 and 2`() {
        serve("$base/sort/latest-release", "browse1.html")
        serve("$base/sort/latest-release/2", "browse2.html")

        val first = run { source.fetchMangaList(1) }
        val second = run { source.fetchMangaList(2) }

        assertEquals("One Piece: Even the Yonko Fear My Island!", first[0].title)
        assertEquals("fwn_one-piece-even-the-yonko-fear-my-island", first[0].id)
        assertEquals("$base/files/article/image/16/16653/16653s.jpg", first[0].coverUrl)
        assertEquals("I Have a Cultivation Simulator", second[0].title)
    }

    @Test
    fun search() {
        serve("$base/search?keyword=martial", "search.html")

        val results = run { source.fetchMangaList(1, "martial") }

        assertEquals(listOf("Martial Dao: I Can Enhance My Talents", "Martial God Asura"), results.map { it.title })
    }

    @Test
    fun `genre list`() {
        serve("$base/genre/Gender+Bender", "genre.html")

        val results = run { source.fetchGenreList(1, "Gender Bender") }

        assertEquals("(BL) The Villain wants a Divorce!", results[0].title)
        assertEquals("$base/novel/bl-the-villain-wants-a-divorce", results[0].url)
    }

    @Test
    fun detail() {
        serve(novel, "detail.html")

        val detail = run { source.fetchMangaDetail(novel) }

        assertEquals("I became the Mafia Boss's Emotional Support Cat", detail.title)
        assertEquals("$base/files/article/image/17/17108/17108s.jpg", detail.coverUrl)
        assertTrue(detail.synopsis, detail.synopsis.isNotBlank())
        assertEquals(listOf("Yaoi", "Adult", "Romance"), detail.genres.take(3))
        assertEquals(MangaStatus.ONGOING, detail.status)
    }

    @Test
    fun `chapter list reads every index page, ascending and unique`() {
        serve(novel, "chapters1.html")
        serve("$novel?page=2", "chapters2.html")

        val chapters = run { source.fetchChapterList(novel) }

        assertEquals(listOf(1f, 2f, 35f, 36f), chapters.map { it.number })
        assertEquals("$novel/chapter-1", chapters[0].url)
    }

    @Test
    fun `page list and download`() {
        val chapter = "$novel/chapter-1"
        serve(chapter, "reader.html")

        val pages = run { source.fetchPageList(chapter) }

        assertEquals("Chapter 1: Chapter 1", pages[0].text)
        assertTrue(pages[0].isHeading)
        assertEquals(listOf("Seolhwa", "\"Seolhwa, run!\""), listOf(pages[1].text, pages[3].text))
        assertEquals(4, pages.size)

        val dir = tmp.newFolder()
        run { writeChapterPages(client, pages, dir, isNovel = true) { _, _ -> } }
        val lines = File(dir, NOVEL_FILE).readLines()
        assertEquals("# Chapter 1: Chapter 1", lines[0])
        assertEquals(pages.drop(1).map { it.text }, lines.drop(1))
    }
}
