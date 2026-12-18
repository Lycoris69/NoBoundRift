package com.lycoris.noboundrift.source.live

import com.lycoris.noboundrift.data.remote.source.FreeWebNovelSource
import okhttp3.OkHttpClient

class FreeWebNovelSourceLiveTest : LiveSourceTest() {
    override fun create(client: OkHttpClient) = FreeWebNovelSource(client)
    override val mangaUrl = "https://freewebnovel.com/novel/i-became-the-mafia-bosss-emotional-support-cat"
    override val mangaTitle = "Mafia Boss"
    override val query = "martial"
}
