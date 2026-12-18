package com.lycoris.noboundrift.data.download

import com.lycoris.noboundrift.domain.model.Page
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class ChapterPageWriterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val pages = listOf("ok", "bad").mapIndexed { i, name -> Page(i, "https://example.invalid/$name") }

    /** Serves "ok" normally and lets [bad] build the response for the second page. */
    private fun client(bad: Response.Builder.() -> Response.Builder) = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val builder = Response.Builder()
                .request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("test")
            if (chain.request().url.encodedPath == "/ok") builder.body("image".toResponseBody()).build()
            else builder.bad().build()
        }
        .build()

    @Test
    fun `HTTP error leaves no file for the failed page`() {
        val client = client { code(503).body("error page".toResponseBody()) }
        val dir = tmp.newFolder()

        val error = assertThrows(IllegalStateException::class.java) {
            runBlocking { writeChapterPages(client, pages, dir, isNovel = false) { _, _ -> } }
        }

        assertEquals("HTTP 503 fetching https://example.invalid/bad", error.message)
        assertEquals(listOf("0.jpg"), dir.list()!!.sorted())
    }

    @Test
    fun `dropped connection never leaves a truncated page`() {
        // Delivers a few bytes, then fails like a lost connection.
        val dropping = object : Source {
            private var sent = false
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (sent) throw IOException("connection reset")
                sent = true
                sink.writeUtf8("half")
                return 4
            }

            override fun timeout() = Timeout.NONE
            override fun close() = Unit
        }
        val client = client { body(dropping.buffer().asResponseBody()) }
        val dir = tmp.newFolder()

        assertThrows(IOException::class.java) {
            runBlocking { writeChapterPages(client, pages, dir, isNovel = false) { _, _ -> } }
        }

        // The partial data stays in *.tmp, which a retry overwrites; "1.jpg" must not exist.
        assertEquals(listOf("0.jpg", "1.jpg.tmp"), dir.list()!!.sorted())
    }
}
