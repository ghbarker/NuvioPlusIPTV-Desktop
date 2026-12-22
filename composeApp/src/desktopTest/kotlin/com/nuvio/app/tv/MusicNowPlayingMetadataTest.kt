/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import java.nio.file.Files
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MusicNowPlayingMetadataTest {
    @Test
    fun lrcTimingHandlesRepeatedStampsAndGlobalOffset() {
        val lyrics = parseMusicLyrics("\uFEFF[ar:An artist]\n[00:07.300]Second\n[00:02.25][01:11.5]First\n[offset:-500]")!!
        assertEquals(listOf(1750L, 6800L, 71000L), lyrics.map { it.startMs })
        assertEquals(listOf("First", "Second", "First"), lyrics.map { it.text })
        assertEquals(-1, activeMusicLyric(lyrics, 1749))
        assertEquals(0, activeMusicLyric(lyrics, 1750))
        assertEquals(2, activeMusicLyric(lyrics, 71500))
    }

    @Test
    fun plainLyricsDoNotTrackPlaybackAndMetadataAloneDoesNotCount() {
        val lyrics = parseMusicLyrics("[ti:Title]\nAn untimed line\nAnother line\n")!!
        assertEquals(listOf("An untimed line", "Another line"), lyrics.map { it.text })
        assertEquals(-1, activeMusicLyric(lyrics, 30000))
        assertNull(parseMusicLyrics("[ti:Title]\n[ar:Artist]\n[offset:1000]"))
    }

    @Test
    fun localLyricsUseMatchingSidecarAndFallBackFromAnEmptyLrc() {
        val directory = Files.createTempDirectory("music-now-lyrics").toFile()
        try {
            val audio = directory.resolve("Fixture song.flac")
            directory.resolve("Unrelated.lrc").writeText("[00:01.00]Other track")
            assertNull(readLocalMusicLyrics(audio))
            directory.resolve("Fixture song.txt").writeText("Correct plain lyrics")
            directory.resolve("Fixture song.lrc").writeText("[ar:Fixture]")
            assertEquals("Correct plain lyrics", readLocalMusicLyrics(audio)?.single()?.text)
            directory.resolve("Fixture song.lrc").writeText("[00:01.00]Correct timed lyrics")
            assertEquals(1000L, readLocalMusicLyrics(audio)?.single()?.startMs)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun exactLookupUsesOnlyTrackMetadataAndPrefersTimedLyrics() = runBlocking {
        val requested = AtomicReference<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/get") { exchange ->
            try {
                requested.set(exchange.requestURI.rawQuery)
                val bytes = """{"syncedLyrics":"[00:04.05]Fixture line","plainLyrics":"Fallback line"}""".encodeToByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.write(bytes)
            } finally {
                exchange.close()
            }
        }
        server.start()
        try {
            val endpoint = "http://127.0.0.1:${server.address.port}/api/get".toHttpUrl()
            val result = lookupMusicLyrics("One & Two", "Fixture Artist", 76, OkHttpClient(), endpoint)
            assertEquals(LyricsLookup.Found(listOf(MusicLyric("Fixture line", 4050L))), result)
            assertEquals("track_name=One%20%26%20Two&artist_name=Fixture%20Artist&duration=76", requested.get())
        } finally {
            server.stop(0)
        }
    }
}
