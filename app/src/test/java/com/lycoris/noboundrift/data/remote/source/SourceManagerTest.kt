package com.lycoris.noboundrift.data.remote.source

import com.lycoris.noboundrift.domain.model.Chapter
import com.lycoris.noboundrift.domain.model.Manga
import com.lycoris.noboundrift.domain.model.MangaPreview
import com.lycoris.noboundrift.domain.model.Page
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceManagerTest {

    private class Fake(override val id: Long) : Source {
        override val name = "Source $id"
        override val baseUrl = "https://example.invalid"
        override suspend fun fetchMangaList(page: Int, query: String): List<MangaPreview> = error("unused")
        override suspend fun fetchMangaDetail(url: String): Manga = error("unused")
        override suspend fun fetchChapterList(mangaUrl: String): List<Chapter> = error("unused")
        override suspend fun fetchPageList(chapterUrl: String): List<Page> = error("unused")
    }

    private val sources = listOf(Fake(2), Fake(3), Fake(4))

    @Test
    fun `disabled sources are hidden from pickers but still resolvable`() {
        val manager = SourceManager(sources, "2, 4")

        assertEquals(listOf(3L), manager.getAllSources().map { it.id })
        assertEquals(listOf(2L, 4L), manager.getUnreachableSources().map { it.id })
        assertEquals(2L, manager.getSource(2L).id)
        assertEquals(3L, manager.resolveSourceId(2L))
        assertEquals(3L, manager.resolveSourceId(3L))
    }

    @Test
    fun `nothing is disabled by an empty property`() {
        val manager = SourceManager(sources, "")

        assertEquals(listOf(2L, 3L, 4L), manager.getAllSources().map { it.id })
        assertEquals(2L, manager.resolveSourceId(2L))
    }
}
