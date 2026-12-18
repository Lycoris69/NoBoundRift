package com.lycoris.noboundrift.source.live

import com.lycoris.noboundrift.data.remote.source.ManhwaTopSource
import okhttp3.OkHttpClient

class ManhwaTopSourceLiveTest : LiveSourceTest() {
    override fun create(client: OkHttpClient) = ManhwaTopSource(client)
    override val mangaUrl = "https://manhwatop.com/manga/solo-eating/"
    override val mangaTitle = "Solo Eating"
    override val query = "solo"
}
