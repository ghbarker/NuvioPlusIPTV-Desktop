/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class MusicDiscoveryTest {
    private fun track(id: String, artist: String, album: String = "", added: Long = 0) =
        LibraryTrack(id, id, artist, album, source = File("$id.wav").absolutePath, added = added)

    @Test fun discoverSeparatesFamiliarArtistsAndNeverRecommendsPlayedSongs() {
        val liked = track("liked", "Artist one").copy(liked = true)
        val played = track("played", "Artist two").copy(lastPlayed = 42)
        val a = track("a", "Artist one", added = 5)
        val b = track("b", "ARTIST ONE", added = 4)
        val c = track("c", "Artist two", added = 2)
        val d = track("d", "Unfamiliar", added = 3)
        val unavailable = track("missing", "Artist one").copy(source = null)
        val shelf = MusicShelf(listOf(liked, played, a, b, c, d, unavailable).associateBy { it.id })

        val result = musicDiscover(shelf)

        assertEquals(listOf(a, c, b), result["From your artists"])
        assertEquals(listOf(d), result["New to you"])
    }

    @Test fun mixCombinesRelatedLibrarySongsAndCurrentSourceWithoutDuplicates() {
        val server = MusicServer("https://example.test", "fixture", "fixture")
        val other = MusicServer("https://other.example.test", "fixture", "fixture")
        val seed = track("seed", "Artist", "First album")
        val sameAlbum = track("same", "Artist", "First album")
        val otherAlbum = track("different", "artist", "Second album")
        val unrelated = track("unrelated", "Unrelated")
        val remote = MusicEntry(server, ServerTrack(seed, "seed", "wav"))
        val related = MusicEntry(server, ServerTrack(sameAlbum, "same", "wav"))
        val wrongSource = MusicEntry(other, ServerTrack(otherAlbum, "different", "wav"))
        val shelf = MusicShelf(listOf(seed, sameAlbum, otherAlbum, unrelated).associateBy { it.id })
        val queue = MusicPlaybackQueue("fixture", false, listOf(remote, related, wrongSource))

        val mix = musicMix(remote, seed, shelf, queue)

        assertEquals(listOf(otherAlbum.path, null), mix.map { it.path })
        assertSame(related, mix.last())
    }

    @Test fun navidromeSimilarSongsUseTheArtistIdentityAndDiscardTheSeedAndDuplicates() = runBlocking {
        val request = AtomicReference<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/rest/getSimilarSongs2.view") { exchange ->
            exchange.use {
                request.set(it.requestURI.rawQuery)
                val body = """{"subsonic-response":{"status":"ok","similarSongs2":{"song":[
                    {"id":"seed","title":"Seed","artistId":"artist"},
                    {"id":"related","title":"Related","artistId":"other","artist":"Other","suffix":"wav"},
                    {"id":"related","title":"Duplicate"}, {"title":"Missing ID"}]}}}""".encodeToByteArray()
                it.sendResponseHeaders(200, body.size.toLong())
                it.responseBody.write(body)
            }
        }
        server.start()
        try {
            val music = MusicServer("http://127.0.0.1:${server.address.port}", "fixture", "fixture")
            val seed = ServerTrack(track("seed", "Artist"), "seed", "wav", artistId = "artist")
            val similar = music.similarSongs(seed).single()
            assertTrue(request.get().split('&').containsAll(listOf("id=artist", "count=30")))
            assertEquals("related", similar.remoteId)
            assertEquals("other", similar.artistId)
            assertEquals("Other", similar.song.artist)
            assertTrue(music.similarSongs(seed.copy(artistId = null)).isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test fun songMixUsesRealLoadedIdentitiesAndWatchPageReturnsToTheSameSong() {
        val model = MediaCatalog(true)
        val seed = MediaTile("/watch?v=aaaaaaaaaaa", "Seed", "Artist")
        val other = MediaTile("/watch?v=bbbbbbbbbbb", "Other", "Other artist")
        val related = MediaTile("/watch?v=ccccccccccc", "Related", "artist")
        val album = MediaTile("/browse/album", "Album", "Artist")
        assertTrue(model.receive(0, MediaPage(listOf(seed, other, related, album)), append = false))
        model.select(seed)
        val initial = model.request
        assertEquals(other, model.neighbour(1))

        model.startMusicMix()
        assertEquals(listOf(seed, related), model.musicQueue)
        assertEquals(initial, model.request)
        model.watchMusicVideo(23)
        assertNull(model.playing)
        assertEquals("/music-video/aaaaaaaaaaa/23", model.playbackPath(0))

        assertTrue(model.back())
        assertEquals(seed, model.playing)
        assertEquals("/player/aaaaaaaaaaa/${model.request}/23", model.playbackPath(0))
        assertEquals(related, model.neighbour(1))
        model.finishMusic(model.request, autoplay = true)
        assertEquals(related, model.playing)
        assertEquals("/player/ccccccccccc/${model.request}/0", model.playbackPath(0))
        model.removeFromMusicQueue(seed)
        assertEquals(listOf(related), model.musicQueue)
        assertTrue(model.back())
        assertEquals(listOf(seed, other, related, album), model.visibleCards)
    }
}
