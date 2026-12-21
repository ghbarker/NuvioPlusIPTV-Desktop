/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.player.desktop.DesktopMediaRelay
import com.sun.net.httpserver.HttpServer
import java.net.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.RequestBody.Companion.toRequestBody

class MusicStreamingTest {
    private val local = InetAddress.getByName("127.0.0.1") as Inet4Address
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()

    @Test fun webDavKeepsCredentialsOnTheChosenServerAndFolder() {
        val dav = MusicWebDav("https://example.test/music", "user", "test")
        val hrefs = listOf("/music/", "/music/Artist%20-%20Test.flac", "/music/Artist%20-%20Test.flac",
            "https://other.test/music/attack.mp3", "//other.test/music/attack.wav",
            "http://example.test/music/other.mp3", "/music/../other.flac", "/music/sub/album.mp3",
            "/music/Bad%2fname.wav", "/music/%252e%252e%252fescape.wav", "/music/file.mp3?secret=1",
            "/music-other/track.ogg", "/music/list.m3u8", "/music/poster.png")
        val xml = """<d:multistatus xmlns:d="DAV:">""" +
            hrefs.joinToString("") { "<d:response><d:href>$it</d:href></d:response>" } +
            """<d:response><d:href>/music/Album/</d:href><d:propstat><d:prop><d:resourcetype>
                <d:collection/></d:resourcetype></d:prop></d:propstat></d:response></d:multistatus>"""
        val list = dav.parse(dav.root, xml.encodeToByteArray())
        assertEquals("Album", list.folders.single().name)
        val track = list.tracks.single()
        assertEquals("Artist", track.song.artist)
        assertEquals("Test", track.song.title)
        assertEquals(Credentials.basic("user", "test"), dav.playback(track).header("Authorization"))
        assertFails { dav.playback(track.copy(remoteId = "https://other.test/music/Test.wav")) }
        assertFails { dav.playback(track.copy(remoteId = "https://example.test/elsewhere/Test.wav")) }
        assertFails { MusicWebDav("http://example.test", "u", "test") }
        assertFails { MusicWebDav("https://u:p@example.test", "", "") }
    }

    @Test fun webDavLimitsUntrustedListings() {
        val dav = MusicWebDav("https://example.test", "", "")
        val xml = """<!DOCTYPE multistatus [<!ENTITY test "unsafe">]>
            <multistatus xmlns="DAV:"><response><href>&test;</href></response></multistatus>"""
        assertFails { dav.parse(dav.root, xml.encodeToByteArray()) }
        assertFails { dav.parse(dav.root, ByteArray(4 * 1024 * 1024 + 1)) }
        assertFails { dav.parse(dav.root, "<html/>".encodeToByteArray()) }
    }

    @Test fun navidromeStreamingResignsReadsWithoutChangingDownloadPreference() {
        val server = MusicServer("https://example.test/prefix", "user", "fixture-password")
        val row = ServerTrack(LibraryTrack("1","Song"), "100", "flac")
        val first = server.playback(row).url
        val next = server.playback(row).url
        assertEquals("/prefix/rest/stream.view", first.encodedPath)
        assertEquals("raw", first.queryParameter("format"))
        assertNotEquals(first.queryParameter("s"), next.queryParameter("s"))
        assertNotEquals(first.queryParameter("t"), next.queryParameter("t"))
        assertFalse(first.toString().contains("fixture-password"))
        assertEquals("128", server.audio(row, MusicQuality.Low).request().url.queryParameter("maxBitRate"))
        assertEquals("/prefix/rest/download.view", server.audio(row, MusicQuality.Original).request().url.encodedPath)
    }

    @Test fun aMusicResponseCannotSwitchThePlayerToAnExternalPlaylist() {
        val http = HttpServer.create(InetSocketAddress(local, 0), 0)
        http.createContext("/") { x ->
            x.use {
                val body = "#EXTM3U\nhttps://example.test/should-never-open.mp3".encodeToByteArray()
                it.responseHeaders.set("Content-Type", "audio/mpeg")
                it.sendResponseHeaders(200, body.size.toLong())
                it.responseBody.write(body)
            }
        }
        http.start()
        try {
            DesktopMediaRelay.open("http://127.0.0.1:" + http.address.port + "/song",
                client, {}, "single-audio").use {
                client.newCall(Request.Builder().url(it.url).build()).execute().use { reply ->
                    assertEquals(415, reply.code)
                }
            }
        } finally { http.stop(0) }
    }
}
