package com.lycoris.noboundrift.source.live

import com.lycoris.noboundrift.data.remote.source.MangaReadSource
import okhttp3.OkHttpClient

class MangaReadSourceLiveTest : LiveSourceTest() {
    override fun create(client: OkHttpClient) = MangaReadSource(client)
    override val mangaUrl = "https://www.mangaread.org/manga/emperor-of-solo-play/"
    override val mangaTitle = "Emperor of Solo Play"
    override val query = "solo"
}
