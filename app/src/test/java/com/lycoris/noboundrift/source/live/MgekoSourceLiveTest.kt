package com.lycoris.noboundrift.source.live

import com.lycoris.noboundrift.data.remote.source.MgekoSource
import okhttp3.OkHttpClient

class MgekoSourceLiveTest : LiveSourceTest() {
    override fun create(client: OkHttpClient) = MgekoSource(client)
    override val mangaUrl = "https://www.mgeko.cc/manga/solo-leveling-mg1/"
    override val mangaTitle = "Solo Leveling"
    override val query = "solo"
}
