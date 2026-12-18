package com.lycoris.noboundrift.source.live

import com.lycoris.noboundrift.data.remote.source.ManhwazSource
import okhttp3.OkHttpClient

class ManhwazSourceLiveTest : LiveSourceTest() {
    override fun create(client: OkHttpClient) = ManhwazSource(client)
    override val mangaUrl = "https://manhwaz.com/manga/sword-god-dragon/"
    override val mangaTitle = "Sword God"
    override val query = "solo"
}
