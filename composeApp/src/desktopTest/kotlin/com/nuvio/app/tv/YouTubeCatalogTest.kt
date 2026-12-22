package com.nuvio.app.tv

import kotlin.test.*
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl

class YouTubeCatalogTest {
    @Test fun searchRecoversAfterTheServerReturns() = runBlocking {
        val online = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var connected = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            if (!connected) throw java.io.IOException("Offline fixture")
            chain.proceed(chain.request())
        }.build()
        val api = YouTubeCatalog("public-key", client = client,
            base = "http://127.0.0.1:${online.address.port}/".toHttpUrl())
        online.createContext("/") { exchange ->
            val body = """{"items":[{"id":{"videoId":"12345678901"},"snippet":{"title":"Recovered"}}]}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        online.start()
        try {
            assertNull(api.search("test", "US"))
            connected = true
            assertEquals("Recovered", api.search("test", "US")?.cards?.single()?.title)
        } finally { online.stop(0) }
    }

    @Test fun accountListsAndWritesFailClosedWhenAuthorizationIsUnavailable() = runBlocking {
        var calls = 0
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            calls++
            exchange.sendResponseHeaders(401, -1)
            exchange.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}/".toHttpUrl()
            val anonymous = YouTubeCatalog("public-key", client = OkHttpClient(), base = base)
            assertNull(anonymous.playlists())
            assertNull(anonymous.subscriptions())
            assertNull(anonymous.liked())
            assertFalse(anonymous.addToPlaylist("12345678901", "PLfixture"))
            assertEquals(0, calls)
            val expired = YouTubeCatalog("public-key", access = { "expired" }, client = OkHttpClient(), base = base)
            assertFalse(expired.like("12345678901", true))
            assertEquals(1, calls)
        } finally { server.stop(0) }
    }

    @Test fun playlistWritesUseOneAccountGrantAndNeverFallBackToAnApiKey() = runBlocking {
        var calls = 0
        var authorization: String? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            calls++
            authorization = exchange.requestHeaders.getFirst("Authorization")
            exchange.sendResponseHeaders(200, 2)
            exchange.responseBody.use { it.write("{}".toByteArray()) }
        }
        server.start()
        try {
            var grants = 0
            val api = YouTubeCatalog("public-key", access = { if (grants++ == 0) "expired" else null },
                client = OkHttpClient(), base = "http://127.0.0.1:${server.address.port}/".toHttpUrl())
            assertTrue(api.createPlaylist("Test"))
            assertEquals(1, grants, "Resolve the selected account once for a write")
            assertEquals(1, calls)
            assertEquals("Bearer expired", authorization, "A write must never use the public API key")
        } finally { server.stop(0) }
    }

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
