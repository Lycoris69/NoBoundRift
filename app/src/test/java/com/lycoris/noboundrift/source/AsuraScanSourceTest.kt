package com.lycoris.noboundrift.source

import com.lycoris.noboundrift.data.remote.source.AsuraScanSource
import com.lycoris.noboundrift.domain.model.MangaStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Detail, chapter and reader fixtures are Internet Archive copies (live pages are Cloudflare 403). */
class AsuraScanSourceTest : FixtureSourceTest("asurascan") {

    private val source = AsuraScanSource(client)
    private val base = "https://asurascans.com"
    private val manga = "$base/comics/30-years-since-the-prologue-3ebcc5a9"

    @Test
    fun `browse page 1 and 2`() {
        serve("$base/browse?page=1", "browse1.html")
        serve("$base/browse?page=2", "browse2.html")

        val first = run { source.fetchMangaList(1) }
        val second = run { source.fetchMangaList(2) }

        assertEquals("Reincarnation of the Suicidal Battle God", first[0].title)
        assertEquals("$base/comics/reincarnation-of-the-suicidal-battle-god-c3ec229b", first[0].url)
        assertEquals("https://cdn.asurascans.com/asura-images/covers/reincarnation-of-the-suicidal-battle-god.773541-400.webp", first[0].coverUrl)
        assertEquals(listOf("Overgeared", "Dungeon Odyssey"), second.map { it.title })
    }

    @Test
    fun search() {
        serve("$base/browse?search=nano", "search.html")

        val results = run { source.fetchMangaList(1, "nano") }

        assertEquals("Nano Machine", results[1].title)
        assertEquals("nano-machine-c3ec229b", results[1].id)
    }

    @Test
    fun detail() {
        serve(manga, "detail.html")

        val detail = run { source.fetchMangaDetail(manga) }

        assertEquals("30 Years Since the Prologue", detail.title)
        assertEquals("https://cdn.asurascans.com/asura-images/covers/30-years-since-the-prologue.fc1a93.webp", detail.coverUrl)
        assertTrue(detail.synopsis, detail.synopsis.startsWith("[By the Studio"))
        assertEquals(listOf("Action", "Adventure", "Comedy"), detail.genres.take(3))
        assertEquals(MangaStatus.ONGOING, detail.status)
    }

    @Test
    fun `chapter list is ascending, unique and ignores other series`() {
        serve(manga, "detail.html")

        val chapters = run { source.fetchChapterList(manga) }

        assertEquals(chapters.map { it.url }.distinct(), chapters.map { it.url })
        assertEquals(chapters.map { it.number }.sorted(), chapters.map { it.number })
        assertTrue(chapters.all { it.url.startsWith("$manga/chapter/") })
        assertEquals(22f, chapters.last().number)
    }

    // Synthetic island: covers the is_locked mapping. The archived page carries is_premium instead.
    @Test
    fun `locked chapters are flagged`() {
        serve(manga, "locked.html")

        val chapters = run { source.fetchChapterList(manga) }

        assertEquals(listOf(false, true), chapters.map { it.isLocked })
    }

    @Test
    fun `page list and download`() {
        val chapter = "$manga/chapter/3"
        serve(chapter, "reader.html")

        val pages = run { source.fetchPageList(chapter) }

        val folder = "https://cdn.asurascans.com/asura-images/chapters/30-years-since-the-prologue/3"
        assertEquals(
            listOf("$folder/1cbbab.webp", "$folder/ac2609.webp", "$folder/485de9.webp"),
            pages.map { it.imageUrl.substringBefore('?') },
        )
        assertDownloads(pages)
    }
}
