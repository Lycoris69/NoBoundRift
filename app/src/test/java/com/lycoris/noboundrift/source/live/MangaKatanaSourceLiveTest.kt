package com.lycoris.noboundrift.source.live

import com.lycoris.noboundrift.data.remote.source.MangaKatanaSource
import okhttp3.OkHttpClient

class MangaKatanaSourceLiveTest : LiveSourceTest() {
    override fun create(client: OkHttpClient) = MangaKatanaSource(client)
    override val mangaUrl = "https://mangakatana.com/manga/overgeared-team-argo.24404"
    override val mangaTitle = "Overgeared"
    override val query = "solo"
}
