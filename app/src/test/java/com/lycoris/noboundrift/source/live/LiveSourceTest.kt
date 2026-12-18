package com.lycoris.noboundrift.source.live

import android.app.Application
import com.lycoris.noboundrift.data.download.NOVEL_FILE
import com.lycoris.noboundrift.data.download.writeChapterPages
import com.lycoris.noboundrift.data.remote.NetworkClient
import com.lycoris.noboundrift.data.remote.source.Source
import com.lycoris.noboundrift.domain.model.Chapter
import com.lycoris.noboundrift.domain.model.MangaPreview
import com.lycoris.noboundrift.domain.model.MangaStatus
import com.lycoris.noboundrift.domain.model.Page
import com.lycoris.noboundrift.source.assertImage
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Every [Source] call against the real site, with the app's [NetworkClient]. Run with
 * `./gradlew :app:testDebugUnitTest -PliveTests --tests '*LiveTest'`. Nothing is skipped on
 * network errors: an unreachable site fails, and the message names the call and the cause.
 *
 * Robolectric supplies the real `org.json` some sources parse with.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
abstract class LiveSourceTest {

    protected abstract fun create(client: OkHttpClient): Source

    /** A long-lived title used for detail, chapters, pages and download. */
    protected abstract val mangaUrl: String
    protected abstract val mangaTitle: String

    /** Must occur in at least one search result title. */
    protected abstract val query: String

    @get:Rule
    val tmp = TemporaryFolder()

    private val client = NetworkClient.build().newBuilder().callTimeout(60, TimeUnit.SECONDS).build()
    private val source by lazy { create(client) }

    private fun <T> call(name: String, block: suspend () -> T): T = try {
        runBlocking { block() }
    } catch (e: Exception) {
        throw AssertionError("${source.name} $name failed: ${e.javaClass.simpleName}: ${e.message}", e)
    }

    private fun checkList(name: String, list: List<MangaPreview>): List<MangaPreview> {
        assertTrue("${source.name} $name returned no entries", list.isNotEmpty())
        list.forEach {
            assertTrue("$name: blank title or non-http url in $it", it.title.isNotBlank() && it.url.startsWith("http"))
            assertTrue("$name: non-http cover in $it", it.coverUrl.startsWith("http"))
        }
        return list
    }

    /** Feeds sorted by "latest" may shift between requests, so only require mostly new entries. */
    private fun assertNewPage(name: String, first: List<MangaPreview>, second: List<MangaPreview>) {
        val repeated = second.count { entry -> first.any { it.url == entry.url } }
        assertTrue(
            "${source.name} $name page 2 repeats page 1 ($repeated of ${second.size} entries)",
            repeated * 2 < second.size,
        )
    }

    @Test
    fun browsePage1() {
        checkList("browse page 1", call("browse page 1") { source.fetchMangaList(1) })
    }

    @Test
    fun browsePage2() {
        val first = checkList("browse page 1", call("browse page 1") { source.fetchMangaList(1) })
        val second = checkList("browse page 2", call("browse page 2") { source.fetchMangaList(2) })
        assertNewPage("browse", first, second)
    }

    @Test
    fun search() {
        val results = checkList("search '$query'", call("search '$query'") { source.fetchMangaList(1, query) })
        assertTrue(
            "${source.name} search '$query' has no matching title: ${results.take(5).map { it.title }}",
            results.any { it.title.contains(query, ignoreCase = true) },
        )
    }

    /** Passes trivially for sources without genre browsing. */
    @Test
    fun genreList() {
        val genre = source.genres.firstOrNull() ?: return
        val first = checkList("genre '$genre'", call("genre '$genre'") { source.fetchGenreList(1, genre) })
        val second = checkList("genre '$genre' page 2", call("genre '$genre' page 2") { source.fetchGenreList(2, genre) })
        assertNewPage("genre '$genre'", first, second)
    }

    @Test
    fun detail() {
        val manga = call("detail $mangaUrl") { source.fetchMangaDetail(mangaUrl) }
        val name = "${source.name} detail"
        assertTrue("$name title '${manga.title}'", manga.title.contains(mangaTitle, ignoreCase = true))
        assertTrue("$name cover '${manga.coverUrl}'", manga.coverUrl.startsWith("http"))
        assertTrue("$name synopsis is blank", manga.synopsis.isNotBlank())
        assertTrue("$name has no genres", manga.genres.isNotEmpty())
        assertTrue("$name status is UNKNOWN", manga.status != MangaStatus.UNKNOWN)
    }

    private fun chapters(): List<Chapter> {
        val chapters = call("chapter list $mangaUrl") { source.fetchChapterList(mangaUrl) }
        assertTrue("${source.name} chapter list is empty", chapters.isNotEmpty())
        return chapters
    }

    @Test
    fun chapterList() {
        val chapters = chapters()
        assertEquals("${source.name} chapter list not ascending", chapters.map { it.number }.sorted(), chapters.map { it.number })
        assertEquals("${source.name} duplicate chapter urls", chapters.size, chapters.distinctBy { it.url.trimEnd('/') }.size)
    }

    private fun pages(): List<Page> {
        val chapter = chapters().first { !it.isLocked }
        val pages = call("page list ${chapter.url}") { source.fetchPageList(chapter.url) }
        assertTrue("${source.name} page list is empty for ${chapter.url}", pages.isNotEmpty())
        return pages
    }

    @Test
    fun pageList() {
        val pages = pages()
        if (source.isNovel) {
            assertTrue("${source.name} has blank paragraphs", pages.all { !it.text.isNullOrBlank() })
            return
        }
        val page = pages.first()
        call("image ${page.imageUrl}") {
            val request = Request.Builder().url(page.imageUrl)
                .apply { page.refererUrl?.let { addHeader("Referer", it) } }
                .build()
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code}" }
                assertImage("${source.name} ${page.imageUrl}", response.body!!.bytes())
            }
        }
    }

    @Test
    fun download() {
        val pages = pages().let { if (source.isNovel) it else it.take(3) }
        val dir = tmp.newFolder()
        call("download") { writeChapterPages(client, pages, dir, source.isNovel) { _, _ -> } }

        val expected = if (source.isNovel) listOf(NOVEL_FILE) else pages.indices.map { "$it.jpg" }
        assertEquals("${source.name} downloaded files", expected, dir.list()!!.sorted())
        if (source.isNovel) {
            assertEquals("${source.name} saved paragraphs", pages.size, File(dir, NOVEL_FILE).readLines().size)
        } else {
            expected.forEach { assertImage("${source.name} $it", File(dir, it).readBytes()) }
        }
    }
}
