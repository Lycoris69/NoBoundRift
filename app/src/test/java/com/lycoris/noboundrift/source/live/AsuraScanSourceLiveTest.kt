package com.lycoris.noboundrift.source.live

import com.lycoris.noboundrift.data.remote.source.AsuraScanSource
import okhttp3.OkHttpClient

class AsuraScanSourceLiveTest : LiveSourceTest() {
    override fun create(client: OkHttpClient) = AsuraScanSource(client)
    override val mangaUrl = "https://asurascans.com/comics/doctors-rebirth-c3ec229b"
    override val mangaTitle = "Rebirth"
    override val query = "nano"
}
