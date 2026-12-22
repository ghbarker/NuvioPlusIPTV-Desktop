/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.downloads.*
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class MusicLibraryTest {
    @get:Rule val temp = TemporaryFolder()

    private fun library(profile: String = "A") = MusicLibrary(profile,
        store = DesktopStorage.Store("fixture", temp.root.toPath().resolve("$profile.properties")),
        defaultFolder = temp.root.resolve(profile))

    private suspend fun MusicLibrary.finish() {
        withTimeout(8000) {
            pending.first { jobs -> jobs.isEmpty() || jobs.values.any { it.state == MusicTransferState.Failed } }
            assertTrue(pending.value.isEmpty())
        }
    }

    @Test fun hiddenWindowKeepsOnlyTheOptedInProfileTransferAndReopensTheSameLibrary() = runBlocking {
        var currentProfile = 1
        val tray = MusicTransferTray { currentProfile }
        server { source, _ ->
            val lib = tray.open("A", 1, keepInTray = true) { library() }
            try {
                lib.ready.await()
                val remote = ServerTrack(LibraryTrack("holding", "Held transfer"), "waiting", "wav")
                lib.save(source, listOf(remote))
                withContext(Dispatchers.IO) { assertTrue(started.await(5, TimeUnit.SECONDS)) }
                assertEquals(MusicTrayWork(active = true, keepInTray = true), tray.work())

                tray.detach(lib, hidden = true)
                assertSame(lib, tray.open("A", 1, keepInTray = true) { error("Reopen lost the library") })
                val chosen = temp.newFolder("next-downloads")
                lib.destination(chosen).join()
                assertEquals(lib.defaultFolder, lib.pending.value.getValue("holding").folder)
                assertEquals(chosen.canonicalPath, File(assertNotNull(lib.shelf.value.folder)).canonicalPath)

                tray.detach(lib, hidden = true)
                currentProfile = 2
                tray.closeIfIneligible(2, musicEnabled = true)
                assertEquals(MusicTrayWork(), tray.work())
            } finally {
                hold.countDown()
                tray.close()
                withTimeout(5_000) { lib.awaitClosed() }
            }
        }
    }

    private val payload = ByteArray(131072) { (it % 227).toByte() }
    private val requests = CopyOnWriteArrayList<URI>()
    private val hold = CountDownLatch(1)
    private val started = CountDownLatch(1)
    private var bad = false

    private suspend fun server(block: suspend (MusicServer, String) -> Unit) {
        val web = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        web.createContext("/") { exchange ->
            exchange.use {
                val uri = exchange.requestURI
                requests.add(uri)
                val track = """{"id":"s1","track":2,"artist":"Bronze","title":"Late","album":"One","suffix":"wav"}"""
                val first = track.replace("s1","s2").replace("Late","Early").replace(":2",":1")
                val fields = when (uri.path.substringAfterLast('/')) {
                    "getAlbumList2.view" -> """"albumList2":{"album":[{"id":"a","name":"One","artist":"Bronze"}]}"""
                    "getAlbum.view" -> """"album":{"song":[$track,$first]}"""
                    "getPlaylists.view" -> """"playlists":{"playlist":[{"id":"p","name":"Mix"}]}"""
                    "getPlaylist.view" -> """"playlist":{"entry":[$first,$first]}"""
                    else -> null
                }
                val body = when {
                    fields != null -> """{"subsonic-response":{"status":"ok",$fields}}""".encodeToByteArray()
                    bad -> """{"subsonic-response":{"status":"failed"}}""".encodeToByteArray()
                    else -> payload
                }
                exchange.responseHeaders.add("Content-Type", if (fields != null) "application/json" else "application/octet-stream")
                exchange.sendResponseHeaders(200, body.size.toLong())
                if ("id=waiting" in uri.query) {
                    started.countDown()
                    hold.await(6, TimeUnit.SECONDS)
                }
                runCatching { exchange.responseBody.use { out -> out.write(body) } }
            }
        }
        web.start()
        val base = "http://127.0.0.1:" + web.address.port + "/music"
        try { block(MusicServer(base, "guest + test", "test-only"), base) }
        finally { hold.countDown(); web.stop(0) }
    }

    @Test fun localCopiesAreIndependentAndPersistPerProfile() = runBlocking {
        val file = temp.newFile("Bronze - Demo.flac").apply { writeBytes(payload) }
        val id = LibraryTrack.local(file).id
        library().use { lib ->
            lib.add(listOf(file, file, temp.newFile("no.m3u"))).join()
            lib.like(id).join()
            lib.played(file).join()
            lib.playlist("Trip", listOf(id, id, "absent")).join()
            lib.destination(temp.newFolder("usb")).join()
            lib.save(lib.shelf.value.tracks.values.toList())
            lib.finish()
            val copy = File(lib.shelf.value.tracks.getValue(id).copy!!)
            lib.played(file).join()
            assertEquals("usb", copy.parentFile.name)
            assertContentEquals(payload, copy.readBytes())
        }
        library("B").use { lib ->
            assertTrue(lib.ready.await())
            assertTrue(lib.shelf.value.tracks.isEmpty())
        }
        library().use { lib ->
            assertTrue(lib.ready.await())
            val entry = lib.shelf.value.list("Trip").single()
            assertEquals(2, entry.plays)
            assertTrue(entry.liked)
            lib.removeCopies(listOf(entry.copy(copy = file.path))).join()
            assertTrue(File(entry.copy!!).isFile)
            lib.removeCopies(listOf(entry)).join()
            assertFalse(File(entry.copy).exists())
            assertEquals(file.path, lib.shelf.value.list("Trip").single().path)
            assertContentEquals(payload, file.readBytes())
        }
    }

    @Test fun navidromeAlbumDuplicatesOrderAndOfflineReopen() = runBlocking {
        server { remote, _ ->
            val album = remote.browse(false).single()
            val songs = remote.tracks(album)
            library().use { lib ->
                assertTrue(lib.ready.await())
                lib.save(remote, songs + songs)
                lib.finish()
                assertEquals(2, requests.count { it.path.endsWith("/download.view") })
                assertTrue(requests.all { it.path.startsWith("/music/rest/") && !it.query.contains("test-only") })
                assertEquals(requests.size, requests.map { it.query.substringAfter("&s=").substringBefore('&') }.toSet().size)
            }
        }
        library().use { lib ->
            assertTrue(lib.ready.await())
            val shelf = lib.shelf.value
            val album = shelf.grouped(shelf.tracks.values).single()
            assertEquals(listOf("Early", "Late"), album.map { it.title })
            album.forEach { assertContentEquals(payload, File(it.copy!!).readBytes()) }
            lib.removeCopies(album).join()
            assertTrue(lib.shelf.value.tracks.isEmpty())
        }
    }

    @Test fun qualityAndErrorRetryWithNoPartialFiles() = runBlocking {
        server { remote, _ ->
            val rows = remote.tracks(remote.browse(true).single())
            library().use { lib ->
                lib.quality(MusicQuality.Medium).join()
                bad = true
                lib.save(remote, rows)
                val id = rows.first().song.id
                withTimeout(5000) { lib.pending.first { it[id]?.state == MusicTransferState.Failed } }
                assertTrue(lib.shelf.value.tracks.isEmpty())
                assertTrue(lib.defaultFolder.listFiles()!!.isEmpty())
                bad = false
                lib.resume(id)
                lib.finish()
                val uri = requests.last()
                assertTrue(uri.path.endsWith("stream.view"))
                assertTrue("maxBitRate=192" in uri.query && "format=mp3" in uri.query)
                assertEquals("mp3", File(lib.shelf.value.tracks.getValue(id).copy!!).extension)
            }
        }
    }

    @Test fun cancelAndPauseQueuedEntries() = runBlocking {
        server { remote, _ ->
            val songs = remote.tracks(remote.browse(false).single())
            val paused = songs[1].song.id
            val active = songs[0].song.id
            library().use { lib ->
                lib.ready.await()
                lib.save(remote, listOf(songs[0].copy(remoteId = "waiting")))
                assertTrue(started.await(5, TimeUnit.SECONDS))
                lib.save(remote, listOf(songs[1]))
                lib.cancel(paused, pause = true)
                lib.cancel(active)
                hold.countDown()
                withTimeout(5000) { lib.pending.first { it[paused]?.state == MusicTransferState.Paused } }
                lib.resume(paused)
                lib.finish()
                assertEquals(setOf(paused), lib.shelf.value.tracks.keys)
                assertEquals(1, lib.defaultFolder.listFiles()!!.size)
            }
        }
    }

    @Test fun invalidServerDetailsAreRejectedBeforeAnyRequest() {
        for (url in listOf("http://music.example", "https://user:secret@example.org", "https://example.org/?t=secret"))
            assertFails { MusicServer(url, "guest", "test-only") }
    }

    @Test fun directMovieInSelectedFolderDoesNotOverwriteExistingFile() = runBlocking {
        server { _, base ->
            val destination = temp.newFolder("movies")
            val item = DownloadItem(id = "1", contentType = "movie", parentMetaId = "1", parentMetaType = "movie",
                videoId = "1", title = "Example", streamTitle = "Test", providerName = "Fixture",
                sourceUrl = "$base/movie.mp4?key=sample", fileName = "example.mp4", status = DownloadStatus.Downloading,
                createdAtEpochMs = 1, updatedAtEpochMs = 1, folder = DownloadFolder(destination.toURI().toString(), "Movies"))
            suspend fun save(): String? {
                val done = CompletableDeferred<String?>()
                startDesktopFolderDownload(CoroutineScope(Dispatchers.IO), item, { _, _ -> },
                    { uri, _ -> done.complete(uri) }, { done.complete(null) }, { done.complete(null) })
                return withTimeout(5000) { done.await() }
            }
            val uri = assertNotNull(save())
            assertEquals(destination.resolve("example.mp4"), File(URI(uri)))
            assertNull(save())
            assertContentEquals(payload, destination.resolve("example.mp4").readBytes())
        }
    }
}
