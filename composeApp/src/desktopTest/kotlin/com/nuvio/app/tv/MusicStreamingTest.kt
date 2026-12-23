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
    @Test fun streamingQualityOnlyChangesSupportedServerRequests() {
        val server = MusicServer("https://example.test", "fixture", "fixture")
        val track = ServerTrack(LibraryTrack("id", "Title"), "song", "flac")
        assertEquals("raw", server.playback(track, MusicStreamQuality.Original).url.queryParameter("format"))
        for (quality in listOf(MusicStreamQuality.Low, MusicStreamQuality.Medium, MusicStreamQuality.High)) {
            val url = server.playback(track, quality).url
            assertEquals("mp3", url.queryParameter("format"))
            assertEquals(quality.kbps.toString(), url.queryParameter("maxBitRate"))
        }
    }

    @Test fun fadesRespectSpeedAndUnknownDurations() {
        assertEquals(100, musicFadeVolume(0, 10000, 1f, 0))
        assertEquals(100, musicFadeVolume(0, 0, 1f, 2))
        assertEquals(0, musicFadeVolume(0, 10000, 1f, 2))
        assertEquals(50, musicFadeVolume(1000, 10000, 1f, 2))
        assertEquals(50, musicFadeVolume(9000, 10000, 1f, 2))
        assertEquals(50, musicFadeVolume(2000, 20000, 2f, 2))
    }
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

    @Test fun webmAudioFromYouTubeReachesThePlayer() {
        val http = HttpServer.create(InetSocketAddress(local, 0), 0)
        http.createContext("/") { x ->
            x.use {
                val body = byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte()) + ByteArray(64)
                it.responseHeaders.set("Content-Type", "audio/webm")
                it.sendResponseHeaders(200, body.size.toLong())
                it.responseBody.write(body)
            }
        }
        http.start()
        try {
            DesktopMediaRelay.open("http://127.0.0.1:" + http.address.port + "/song",
                client, {}, "single-audio").use {
                client.newCall(Request.Builder().url(it.url).build()).execute().use { reply ->
                    assertEquals(200, reply.code)
                }
            }
        } finally { http.stop(0) }
    }

    @Test fun guestsCannotTakeOverPlaybackOrReadLocalPaths() {
        val songs = (1..3).associate { num ->
            "$num" to LibraryTrack("$num", "Song $num", "Guest artist", source = "private-path/$num.wav")
        }
        var playing: MusicEntry? = null
        var complete: (() -> Unit)? = null
        val party = MusicParty(local, { songs }) { item, end -> playing = item; complete = end }
        fun send(path: String, post: Boolean = false, origin: String? = null, mark: Boolean = true): Pair<Int, String> {
            val request = Request.Builder().url(party.url + path)
            if (post) {
                request.post(ByteArray(0).toRequestBody())
                if (mark) request.header("X-Party", "1")
            }
            if (origin != null) request.header("Origin", origin)
            return client.newCall(request.build()).execute().use { it.code to it.body.string() }
        }
        party.use {
            assertTrue(send("").second.contains("Music party"))
            val listing = send("state?q=Song+1").second
            assertTrue(listing.contains("Song 1"))
            assertFalse(listing.contains("Song 2"))
            assertFalse(listing.contains("private-path"))
            assertEquals(403, send("state", origin = "http://other.test").first)
            assertEquals(404, send("request?id=1").first)
            assertEquals(404, send("request?id=1", true, mark = false).first)
            assertEquals(409, send("request?id=bad", true).first)
            assertEquals(200, send("request?id=1", true).first)
            assertEquals(409, send("request?id=1", true).first)
            val first = party.state.value.requests.single()
            assertFalse(first.approved)
            party.next()
            assertNull(playing)
            party.review(first, true)
            party.lock(true)
            assertEquals(409, send("request?id=2", true).first)
            assertFalse(send("state").second.contains("Song 2"))
            party.lock(false)
            party.approval(false)
            assertEquals(200, send("request?id=2", true).first)
            assertEquals(200, send("request?id=3", true).first)
            assertEquals(200, send("withdraw?id=3", true).first)
            party.next()
            assertEquals("1.wav", playing?.file?.name)
            assertEquals(200, send("vote?id=1", true).first)
            assertEquals(409, send("vote?id=1", true).first)
            val old = checkNotNull(complete)
            old()
            assertEquals("2.wav", playing?.file?.name)
            old()
            assertEquals("2", party.state.value.playing?.id)
            assertTrue(party.state.value.votes.isEmpty())
        }
        complete?.invoke()
        assertNull(party.state.value.playing)
        assertFails { send("state") }
    }

    @Test fun stoppingCopyKeepsCompletedTracksAndDoesNotStartTheNextFile() {
        val root = Files.createTempDirectory("music-cancel").toFile()
        try {
            val songs = (1..3).map { LibraryTrack.local(File(root, "$it.wav").apply { writeText("audio") }) }
            runBlocking {
                val transfer = launch {
                    copyMusic(songs, root) { if (it.done == 1) cancel() }
                }
                transfer.join()
                assertTrue(transfer.isCancelled)
                val first = File(root, "Nuvio Music").listFiles()!!.single()
                assertTrue(first.name.endsWith(".wav"))
                val resumed = copyMusic(songs, root)
                assertEquals(1, resumed.unchanged)
                assertEquals(2, resumed.copied)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun leavingProfileClosesItsGuestLink() {
        val root = Files.createTempDirectory("party-close")
        try {
            val lib = MusicLibrary("guest-test", store = com.nuvio.app.core.storage.DesktopStorage.Store(
                "fixture", root.resolve("party.properties")), defaultFolder = root.toFile())
            val party = lib.use {
                assertNull(it.party.value)
                it.startParty(local)
                runBlocking { withTimeout(5000) {
                    while (it.party.value == null) delay(10)
                    checkNotNull(it.party.value)
                } }
            }
            assertNull(lib.party.value)
            assertFails { client.newCall(Request.Builder().url(party.url).build()).execute().close() }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun copyIsExplicitRepeatableAndNeverOverwritesChangedOrMissingFiles() {
        val root = Files.createTempDirectory("music-export").toFile()
        try {
            val song = File(root, "first.wav").apply { writeText("original") }
            val original = LibraryTrack.local(song).copy(title = "../folder/name?")
            val songs = listOf(original, original.copy(source = File(root, "missing.wav").path))
            val dest = File(root, "Nuvio Music")
            runBlocking {
                val copied = copyMusic(songs, root)
                assertEquals(1, copied.copied)
                assertEquals(1, copied.failed)
                val file = dest.listFiles()!!.single()
                assertEquals("original", file.readText())
                assertEquals(1, copyMusic(songs, root).unchanged)
                file.writeText("modified")
                assertEquals(1, copyMusic(songs, root).conflicts)
                assertEquals("modified", file.readText())
                assertEquals("original", song.readText())
                assertEquals(1, dest.listFiles()!!.size)
            }
        } finally { root.deleteRecursively() }
    }
}
