package com.lycoris.noboundrift.source.live

import com.lycoris.noboundrift.data.remote.source.MangaDexSource
import okhttp3.OkHttpClient

class MangaDexSourceLiveTest : LiveSourceTest() {
    override fun create(client: OkHttpClient) = MangaDexSource(client)
    override val mangaUrl = "https://mangadex.org/title/32d76d19-8a05-4db0-9fc2-e0b0648fe9d0"
    override val mangaTitle = "Na Honjaman"
    override val query = "frieren"
}
