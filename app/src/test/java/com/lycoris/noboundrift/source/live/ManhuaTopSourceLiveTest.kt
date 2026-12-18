package com.lycoris.noboundrift.source.live

import com.lycoris.noboundrift.data.remote.source.ManhuaTopSource
import okhttp3.OkHttpClient

class ManhuaTopSourceLiveTest : LiveSourceTest() {
    override fun create(client: OkHttpClient) = ManhuaTopSource(client)
    override val mangaUrl = "https://manhuatop.org/manhua/aristocrat-s-revenge/"
    override val mangaTitle = "Revenge"
    override val query = "martial"
}
