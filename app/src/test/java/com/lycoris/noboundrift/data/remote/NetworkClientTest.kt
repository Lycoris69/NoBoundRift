package com.lycoris.noboundrift.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkClientTest {
    @Test
    fun onlyMangaDexHostsGetTheAppUserAgent() {
        listOf("api.mangadex.org", "uploads.mangadex.org", "abc.xyz.mangadex.network").forEach {
            assertEquals("NoBoundRift", NetworkClient.userAgentFor(it))
        }
        assertEquals(NetworkClient.USER_AGENT, NetworkClient.userAgentFor("www.mgeko.cc"))
    }
}
