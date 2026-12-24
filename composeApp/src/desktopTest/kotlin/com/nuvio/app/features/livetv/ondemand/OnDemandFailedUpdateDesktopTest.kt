/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.ondemand

import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.db.StoreContext
import com.nuvio.app.features.livetv.model.PlaylistSource
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/** A provider that can't answer (or answers with something else) never empties what's saved. */
class OnDemandFailedUpdateDesktopTest {
    private lateinit var root: Path
    private lateinit var server: HttpServer
    private var playlistsBefore: List<PlaylistSource> = emptyList()
    @Volatile private var categories: String? = """[{"category_id":"b","category_name":"Later"},{"category_id":"a","category_name":"Films"}]"""
    @Volatile private var list: String? = """[{"stream_id":1,"name":"One","category_id":"a"}]"""
    @Volatile private var info: String? = null
    private val infoAsked = AtomicInteger()

    @BeforeTest fun setUp() {
        root = Files.createTempDirectory("on-demand-test")
        LiveTvFiles.directoryForTests = root
        resetStore()
        OnDemandStore.initialize(StoreContext(root.resolve("databases")))
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            val query = exchange.requestURI.query.orEmpty()
            val body = when {
                "_info" in query -> { infoAsked.incrementAndGet(); info }
                "_categories" in query -> if ("vod" in query) categories else "[]"
                "get_vod_streams" in query -> list
                else -> "[]"
            }?.encodeToByteArray()
            exchange.sendResponseHeaders(if (body == null) 503 else 200, body?.size?.toLong() ?: -1)
            body?.let { exchange.responseBody.write(it) }
            exchange.close()
        }
        server.start()
        playlistsBefore = LiveTvPreferences.currentPlaylists()
        val login = PlaylistSource("one", "One", "", xtreamServer = "http://127.0.0.1:${server.address.port}",
            xtreamUsername = "user", xtreamPassword = "pass", importVod = true)
        LiveTvPreferences.updatePlaylists { listOf(login) }
    }

    @AfterTest fun tearDown() {
        server.stop(0)
        LiveTvPreferences.updatePlaylists { playlistsBefore }
        cache("infoCache").clear()
        resetStore()
        LiveTvFiles.directoryForTests = null
        root.toFile().deleteRecursively()
    }

    private fun resetStore() {
        val f = OnDemandStore::class.java.getDeclaredField("helper").apply { isAccessible = true }
        f.get(OnDemandStore)?.let { h -> runCatching { h.javaClass.getMethod("close").apply { isAccessible = true }.invoke(h) } }
        f.set(OnDemandStore, null)
    }

    @Suppress("UNCHECKED_CAST")
    private fun cache(name: String) = OnDemandRepository::class.java.getDeclaredField(name).apply { isAccessible = true }
        .get(OnDemandRepository) as MutableMap<String, Any>

    private fun refresh() = runBlocking { OnDemandRepository.refresh(force = true) }

    private fun assertLibraryKept() {
        assertEquals(1, OnDemandStore.count(VodKind.MOVIE), OnDemandRepository.status.value.message)
        assertEquals("Films", OnDemandStore.categoryNames("one", VodKind.MOVIE)["a"])
    }

    @Test fun titlesStillComeInUnderTheSavedCategoriesWhenTheCategoriesDont() {
        refresh()
        assertLibraryKept()
        for (answer in listOf(null, "false", "<html>busy</html>", """{"user_info":{"auth":0}}""")) {
            categories = answer
            list = """[{"stream_id":1,"name":"One","category_id":"a"},{"stream_id":2,"name":"Two","category_id":"b"}]"""
            refresh()
            assertEquals(2, OnDemandStore.count(VodKind.MOVIE), "after $answer")
            assertEquals(listOf("b" to "Later", "a" to "Films"), OnDemandStore.categoryNames("one", VodKind.MOVIE).toList(), "after $answer")
        }
    }

    @Test fun anAccountErrorInPlaceOfTheListKeepsTheLibrary() {
        refresh()
        for (answer in listOf(null, "false", """{"user_info":{"auth":0},"server_info":{}}""", "<html>busy</html>")) {
            list = answer
            refresh()
            assertLibraryKept()
            assertNotNull(OnDemandRepository.status.value.message, "after $answer")
        }
    }

    @Test fun anEmptyListIsStillAnAnswer() {
        refresh()
        list = "[]"
        refresh()
        assertEquals(0, OnDemandStore.count(VodKind.MOVIE))
    }

    @Test fun categoriesSentAsAnObjectAreRead() {
        categories = """{"3":{"category_id":"a","category_name":"Films"}}"""
        refresh()
        assertLibraryKept()
    }

    private val show = VodItem("one", VodKind.SERIES, "7", "Show", null, "", null, null, null, null, 0, null)
    private fun details() = runBlocking { OnDemandRepository.info(show) }

    @Test fun seasonsSentAsAListAreNumberedFromZero() {
        info = """{"info":{},"episodes":[[{"id":"10","episode_num":1}],[{"id":"20","episode_num":1}]]}"""
        assertEquals(listOf(0 to "10", 1 to "20"), details()?.episodes?.map { it.season to it.id })
    }

    @Test fun aSeriesIsAskedForAgainAfterADayAndKeepsItsEpisodesWhenThatFails() {
        info = """{"info":{},"episodes":{"1":[{"id":"10"}]}}"""
        assertEquals(1, details()?.episodes?.size)
        info = """{"info":{},"episodes":{"1":[{"id":"10"},{"id":"11"}]}}"""
        assertEquals(1, details()?.episodes?.size)
        assertEquals(1, infoAsked.get())
        val yesterday = System.currentTimeMillis() - 25 * 3_600_000L
        cache("infoFetched").let { it.keys.toList().forEach { k -> it[k] = yesterday } }
        assertEquals(2, details()?.episodes?.size)
        for (answer in listOf(null, """{"info":{},"episodes":[]}""")) {
            cache("infoFetched").let { it.keys.toList().forEach { k -> it[k] = yesterday } }
            info = answer
            assertEquals(2, details()?.episodes?.size, "after $answer")
        }
    }
}
