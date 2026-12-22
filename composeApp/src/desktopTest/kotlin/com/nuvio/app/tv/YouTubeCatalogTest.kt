package com.nuvio.app.tv

import kotlin.test.*
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl

class YouTubeCatalogTest {
    @Test fun accountActionsUseSelectedAuthorizationAndRejectAnonymousWrites() = runBlocking {
        val calls = mutableListOf<Triple<String, String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val body = it.requestBody.bufferedReader().readText()
                synchronized(calls) { calls += Triple(it.requestMethod, it.requestURI.toString(),
                    it.requestHeaders.getFirst("Authorization").orEmpty() + body) }
                val response = "{}".toByteArray()
                it.sendResponseHeaders(200, response.size.toLong())
                it.responseBody.write(response)
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}/".toHttpUrl()
            val anonymous = YouTubeCatalog("fixture-key", client = OkHttpClient(), base = base)
            assertFalse(anonymous.like("12345678901", true))
            assertFalse(anonymous.addToPlaylist("12345678901", "PLfixture"))
            val account = YouTubeCatalog("", access = { "fixture-token" }, client = OkHttpClient(), base = base)
            assertTrue(account.like("12345678901", true))
            assertTrue(account.addToPlaylist("12345678901", "PLfixture"))
            assertTrue(account.deletePlaylist("PLfixture"))
            val recorded = synchronized(calls) { calls.toList() }
            assertEquals(listOf("POST", "POST", "DELETE"), recorded.map { it.first })
            assertTrue(recorded.all { it.third.startsWith("Bearer fixture-token") })
            assertTrue(recorded[0].second.contains("rating=like"))
            assertTrue(recorded[1].third.contains("PLfixture"))
        } finally { server.stop(0) }
    }

    @Test fun mapsOfficialSearchResultsAndRejectsInvalidIds() {
        val page = YouTubeCatalog.decode("""{"items":[{"id":{"kind":"youtube#video","videoId":"12345678901"},"snippet":{"title":"A & B","channelTitle":"Studio","channelId":"UCabc","liveBroadcastContent":"upcoming","thumbnails":{"high":{"url":"https://i.ytimg.com/vi/12345678901/hqdefault.jpg"}}}},{"id":{"kind":"youtube#video","videoId":"../bad"},"snippet":{"title":"Bad"}}]}""")
        assertEquals(1, page.size)
        assertEquals("/watch?v=12345678901", page.single().path)
        assertTrue(page.single().upcoming)
        assertEquals("/channel/UCabc", page.single().channel)
    }

    @Test fun rejectsUnsafeOAuthCallbacksAndKeepsPkceStable() {
        assertEquals("abc", YouTubeOAuth.callbackCode("/?state=abc&code=abc", "abc"))
        assertNull(YouTubeOAuth.callbackCode("/?state=wrong&code=abc", "abc"))
        assertNull(YouTubeOAuth.callbackCode("/?state=abc&error=access_denied", "abc"))
        assertTrue(YouTubeOAuth.callback("/?state=abc&error=access_denied", "abc")?.denied == true)
        assertNull(YouTubeOAuth.callback("/?state=wrong&error=access_denied", "abc"))
        assertNull(YouTubeOAuth.callback("/?state=abc&state=abc&code=abc", "abc"))
        assertEquals("ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0", YouTubeOAuth.challenge("abc"))
    }

    @Test fun searchUsesRegionAndPaginationAndKeepsCredentialsOutOfResults() = runBlocking {
        var query = ""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { exchange ->
            query = exchange.requestURI.rawQuery
            val data = """{"nextPageToken":"next","items":[{"id":{"videoId":"12345678901"},"snippet":{"title":"Video"}}]}""".toByteArray()
            exchange.sendResponseHeaders(200, data.size.toLong())
            exchange.responseBody.use { it.write(data) }
        }
        server.start()
        try {
            val catalog = YouTubeCatalog("test-key", client = OkHttpClient(),
                base = "http://127.0.0.1:${server.address.port}/".toHttpUrl())
            val page = catalog.search("hello world", "GB", "previous")
            assertEquals("next", page?.next)
            assertEquals("Video", page?.cards?.single()?.title)
            assertTrue(query.contains("regionCode=GB"))
            assertTrue(query.contains("pageToken=previous"))
        } finally { server.stop(0) }
    }

    @Test fun recommendationsCannotReplaceAnotherPlaybackAndRadioPreservesQueue() {
        val first = MediaTile("/watch?v=12345678901", "First")
        val second = MediaTile("/watch?v=abcdefghijk", "Second")
        val third = MediaTile("/watch?v=abcdefghij2", "Third")
        val model = MediaCatalog(true)
        model.receive(0, MediaPage(listOf(first, second)), false)
        model.select(first)
        val ticket = model.request
        model.acceptRecommendations(ticket - 1, listOf(third))
        assertFalse(model.hasRadio)
        model.acceptRecommendations(ticket, listOf(first, third))
        assertTrue(model.startRadio())
        assertEquals(listOf(first, second, third), model.musicQueue)
        model.move(1)
        model.acceptRecommendations(ticket, listOf(third))
        assertFalse(model.hasRadio)
        assertEquals(second, model.playing)
    }
}
