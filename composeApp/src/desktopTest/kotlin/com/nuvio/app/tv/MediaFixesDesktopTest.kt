/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.ui.currentListing
import com.nuvio.app.features.livetv.ui.guideLiveSlot
import com.nuvio.app.tv.music.ArtistPage
import com.nuvio.app.tv.music.MusicCuration
import com.nuvio.app.tv.music.MusicListeningHistory
import com.nuvio.app.tv.music.MusicTrackListen
import com.nuvio.app.tv.music.SearchFilter
import com.nuvio.app.tv.music.SearchPage
import com.nuvio.app.tv.music.Song
import com.nuvio.app.tv.music.WindowsMusicCurator
import com.nuvio.app.tv.music.YtMusicRepository
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.Instant
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/** The TV app's December fixes for Music, NuTube and the guide's header, as Windows has them. */
class MediaFixesDesktopTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun store(name: String) = DesktopStorage.Store(name, temp.root.toPath().resolve("$name.properties"))

    // ---- Last.fm

    /** Answers each scrobble with [answer] and keeps the names of the tracks it was sent. */
    private class LastFm : AutoCloseable {
        val sent = java.util.Collections.synchronizedList(mutableListOf<String>())
        @Volatile var answer: (String) -> Pair<Int, String> = { 200 to """{"scrobbles":{"@attr":{"accepted":1}}}""" }
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    val track = exchange.requestBody.reader().readText().split('&')
                        .first { it.startsWith("track=") }.substringAfter('=').let { URLDecoder.decode(it, Charsets.UTF_8) }
                    val (code, body) = answer(track)
                    sent += track
                    val bytes = body.encodeToByteArray()
                    exchange.sendResponseHeaders(code, bytes.size.toLong())
                    exchange.responseBody.write(bytes)
                }
            }
            start()
        }
        val api = MusicLastFmApi("fixture-key", "fixture-secret", "http://127.0.0.1:${server.address.port}/".toHttpUrl(), OkHttpClient())
        override fun close() = server.stop(0)
    }

    private fun play(title: String) = LastFmPlay(LastFmTrack(title, "Artist", ""), System.currentTimeMillis() / 1000 - 300, 200)

    private suspend fun until(ready: () -> Boolean) = withTimeoutOrNull(10_000) { while (!ready()) delay(20); true } ?: false

    @Test fun aPlayLastFmCouldNotTakeIsSentAfterARestart() = runBlocking {
        LastFm().use { server ->
            val store = store("lastfm-later")
            server.answer = { 503 to "down" }
            val first = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val before = MusicLastFm(server.api, store, first, MutableStateFlow(null))
            before.save(LastFmSession("fixture", "session"), true)
            assertNotNull(before.onTrackStarted())(play("Kept"))
            assertTrue(until { "Kept" in server.sent })
            delay(200)
            first.cancel()

            server.sent.clear()
            server.answer = { 200 to """{"scrobbles":{"@attr":{"accepted":1}}}""" }
            val second = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            MusicLastFm(server.api, store, second, MutableStateFlow(null)).restore()
            assertTrue(until { "Kept" in server.sent }, "the play was dropped")
            delay(200)
            second.cancel()

            server.sent.clear()
            val third = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            MusicLastFm(server.api, store, third, MutableStateFlow(null)).restore()
            delay(500)
            third.cancel()
            assertEquals(emptyList(), server.sent.toList(), "a play Last.fm took is sent once")
        }
    }

    @Test fun aRefusedPlayDoesNotHoldUpTheOnesAfterIt() = runBlocking {
        LastFm().use { server ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val lastFm = MusicLastFm(server.api, store("lastfm-refused"), scope, MutableStateFlow(null))
            lastFm.save(LastFmSession("fixture", "session"), true)
            val submit = assertNotNull(lastFm.onTrackStarted())
            server.answer = { 503 to "down" }
            submit(play("Waiting"))
            assertTrue(until { "Waiting" in server.sent })
            delay(200)
            server.sent.clear()
            server.answer = { track ->
                if (track == "Waiting") 403 to """{"error":6,"message":"Invalid parameters"}"""
                else 200 to """{"scrobbles":{"@attr":{"accepted":1}}}"""
            }
            submit(play("Next"))
            assertTrue(until { "Next" in server.sent })
            delay(200)
            submit(play("Last"))
            assertTrue(until { "Last" in server.sent })
            scope.cancel()
            assertEquals(listOf("Waiting", "Next", "Last"), server.sent.toList())
        }
    }

    // ---- Listening history

    @Test fun aNewSongBuildsUpPlaysInAFullHistory() {
        val store = store("history-full")
        val full = List(1_000) { MusicTrackListen("old${it.toString().padStart(8, '0')}", "Song $it", "Artist $it", plays = 1_000 - it, lastPlayedMs = 1_000L + it) }
        store.updateRaw { it["music_listening_history"] = Json.encodeToString(full) }
        val history = MusicListeningHistory(store)
        val song = Song(videoId = "new00000001", title = "New Song", artist = "New Artist")
        repeat(4) { history.recordPlay(song, atMs = 10_000L + it) }
        assertEquals(1_000, history.allTracks().size)
        assertEquals(4, history.allTracks().firstOrNull { it.videoId == song.videoId }?.plays)
        assertFalse("old00000750" in history.heardIds(), "the one played longest ago in the least-played quarter goes")
        assertTrue("old00000000" in history.heardIds())
    }

    // ---- Saved mixes

    private class Online(var connected: Boolean = true) : YtMusicRepository() {
        override suspend fun radio(videoId: String, region: String?): Result<List<Song>> =
            if (!connected) Result.failure(IOException("offline"))
            else Result.success(List(6) { Song("rad${videoId.takeLast(2)}00000$it", listOf("Starlight Drift", "Glass Harbor", "Velvet Pulse", "Chromatic Rain", "Quiet Satellites", "Golden Tide")[it], "Radio Artist $it", durationText = "3:20") })
        override suspend fun artistPage(browseId: String, region: String?): Result<ArtistPage> = Result.failure(IOException("offline"))
        override suspend fun searchPage(query: String, filter: SearchFilter, region: String?): Result<SearchPage> = Result.failure(IOException("offline"))
    }

    @Test fun savedMixesStayWhenOffline() = runBlocking {
        val store = store("mixes-offline")
        val history = MusicListeningHistory(store)
        val song = Song("hot00000001", "Neon Horizon", "Solaris", durationText = "3:30")
        repeat(3) { history.recordPlay(song) }
        val online = Online()
        val curator = WindowsMusicCurator(store, online, history)
        val good = curator.build(liked = listOf(song))
        assertNotNull(good.discoverWeekly)
        online.connected = false
        val offline = curator.build(liked = listOf(song))
        assertEquals(good.discoverWeekly, curator.loadCached()?.discoverWeekly, "the saved mixes were replaced")
        assertFalse(offline.replaces(good))
        assertTrue(offline.replaces(MusicCuration()), "your own songs are better than nothing")
        assertTrue(good.replaces(good))
    }

    // ---- NuTube

    @Test fun aPageYourFiltersHideLeadsToTheNext() {
        val model = MediaCatalog(false)
        model.current.searchFilter = NuTubeSearchFilter.Shorts
        val video = MediaTile("/watch?v=abcdefghijk", "Video")
        val short = MediaTile("/shorts/abcdefghijl", "Short")
        model.receiveApi(model.request, YouTubeCatalog.Result(listOf(video), "two"), false)
        assertEquals(emptyList(), model.visibleCards)
        model.moreNear(-1)
        assertTrue(model.loading, "nothing asked for the next page")
        model.receiveApi(model.request, YouTubeCatalog.Result(listOf(video), "three"), true)
        model.moreNear(-1)
        assertFalse(model.loading, "a page with nothing new on it isn't followed for ever")
        model.more()
        model.receiveApi(model.request, YouTubeCatalog.Result(listOf(short), null), true)
        assertEquals(listOf(short), model.visibleCards)
    }

    // ---- Guide

    @Test fun halfHoursAreLocalWhereTheClockIsAQuarterHourOff() {
        val zone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kathmandu"))
            // 12:35 there; the half hour began at 12:30, which is 06:45 UTC.
            val now = Instant.parse("2026-12-24T06:50:00Z").toEpochMilli()
            assertEquals(Instant.parse("2026-12-24T06:45:00Z").toEpochMilli(), guideLiveSlot(now, null, 180))
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    @Test fun theHeaderFollowsAShowTheGuideReplaced() {
        val old = EpgProgram(1_000, 2_000, "To be announced")
        val new = EpgProgram(1_000, 2_500, "The Final")
        assertEquals(new, currentListing(old, listOf(EpgProgram(0, 1_000, "News"), new)))
        assertEquals(old, currentListing(old, emptyList()))
    }
}
