package com.lycoris.noboundrift.source

import android.app.Application
import com.lycoris.noboundrift.data.download.writeChapterPages
import com.lycoris.noboundrift.domain.model.Page
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Offline source tests: an interceptor answers from `resources/fixtures/<dir>/`, so a request for
 * any URL that was not [serve]d is a 404 and no network is touched. Robolectric supplies the real
 * `org.json` some sources parse with.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
abstract class FixtureSourceTest(private val dir: String) {

    @get:Rule
    val tmp = TemporaryFolder()

    private val routes = mutableMapOf<String, ByteArray>()
    protected val requests = mutableListOf<Request>()

    protected val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            synchronized(requests) { requests += request }
            val body = routes["${request.method} ${request.url}"]
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(if (body != null) 200 else 404)
                .message("fixture")
                .body((body ?: ByteArray(0)).toResponseBody("text/html; charset=utf-8".toMediaType()))
                .build()
        }
        .build()

    protected fun serve(url: String, fixture: String, method: String = "GET") {
        val path = "/fixtures/$dir/$fixture"
        val stream = checkNotNull(javaClass.getResourceAsStream(path)) { "missing fixture $path" }
        routes["$method ${url.toHttpUrl()}"] = stream.use { it.readBytes() }
    }

    protected fun <T> run(block: suspend () -> T): T = runBlocking { block() }

    protected fun utc(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** Downloads [pages] through [writeChapterPages] and checks files and the Referer sent. */
    protected fun assertDownloads(pages: List<Page>) {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x00)
        pages.forEach { routes["GET ${it.imageUrl.toHttpUrl()}"] = jpeg }
        requests.clear()

        val target = tmp.newFolder()
        run { writeChapterPages(client, pages, target, isNovel = false) { _, _ -> } }

        assertEquals(pages.indices.map { "$it.jpg" }, target.list()!!.sorted())
        pages.indices.forEach { assertArrayEquals(jpeg, File(target, "$it.jpg").readBytes()) }
        assertEquals(pages.map { it.refererUrl }, requests.map { it.header("Referer") })
    }
}
