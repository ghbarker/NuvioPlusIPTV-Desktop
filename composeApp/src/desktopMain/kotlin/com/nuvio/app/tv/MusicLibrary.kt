/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import java.io.*
import java.nio.file.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.platform.win32.Crypt32Util
import java.util.Base64

@Serializable
internal data class LibraryTrack(
    val id: String, val title: String, val artist: String = "", val album: String = "",
    val albumArtist: String = "", val track: Int = 0, val disc: Int = 1, val duration: Int = 0,
    val source: String? = null, val copy: String? = null, val added: Long = 0,
    val liked: Boolean = false, val plays: Int = 0, val lastPlayed: Long = 0
) {
    val path get() = copy ?: source
    val albumKey get() = if (album.isBlank()) "" else albumArtist.ifBlank { artist } + "\n" + album
    companion object {
        fun local(file: File): LibraryTrack {
            val parts = file.nameWithoutExtension.split(" - ", limit = 2)
            return LibraryTrack(mediaProfile(file.path.lowercase(), 0),
                parts.last(), if (parts.size > 1) parts.first() else "",
                file.parentFile?.name.orEmpty(), source = file.path)
        }
    }
}

@Serializable
internal data class MusicShelf(
    val tracks: Map<String, LibraryTrack> = emptyMap(),
    val playlists: Map<String, List<String>> = emptyMap(),
    val folder: String? = null, val quality: MusicQuality = MusicQuality.Original,
) {
    fun list(name: String) = playlists[name].orEmpty().mapNotNull(tracks::get)
    fun grouped(items: Collection<LibraryTrack>) = items.groupBy { it.albumKey }.values.map { songs ->
        songs.sortedWith(compareBy({ it.disc }, { it.track }, { it.title.lowercase() }))
    }
}

internal enum class MusicTransferState { Queued, Saving, Paused, Failed }

internal data class MusicTransfer(
    val track: LibraryTrack, val quality: MusicQuality, val folder: File,
    val server: MusicSource?, val remote: ServerTrack?,
    val state: MusicTransferState = MusicTransferState.Queued, val percent: Int? = null
)

/** One catalogue per account/profile. A transfer belongs to the signed-in shell, not a page. */
internal class MusicLibrary(
    private val owner: String, initial: List<File> = emptyList(),
    private val store: DesktopStorage.Store = DesktopStorage.store("music-library-$owner"),
    val defaultFolder: File = DesktopStorage.rootDir.resolve("downloads/music/$owner").toFile()
) : Closeable {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val edits = Mutex()
    private val logins = Dispatchers.IO.limitedParallelism(1)
    private val lane = Semaphore(1)
    private val tasks = ConcurrentHashMap<String, Job>()
    private val calls = ConcurrentHashMap<String, Call>()
    private val json = Json { ignoreUnknownKeys = true }
    val shelf = MutableStateFlow(MusicShelf())
    val party = MutableStateFlow<MusicParty?>(null)
    val export = MutableStateFlow<MusicCopyProgress?>(null)
    val exporting = MutableStateFlow(false)
    private var copying: Job? = null
    @Synchronized fun exportTo(songs: List<LibraryTrack>, folder: File) {
        if (!exporting.compareAndSet(false, true)) return
        export.value = MusicCopyProgress(songs.size)
        copying = io.launch {
            try {
                copyMusic(songs, folder) { export.value = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                problem.value = "Could not copy music. Check the destination folder."
                export.value = export.value?.let { it.copy(failed = it.failed + it.total - it.done) }
            }
        }.apply {
            invokeOnCompletion { error ->
                if (error is CancellationException) export.value = export.value?.copy(cancelled = true)
                exporting.value = false
            }
        }
    }

    @Synchronized fun cancelExport() { copying?.cancel() }

    private var hosting: Job? = null

    @Synchronized fun startParty(address: java.net.Inet4Address) {
        if (party.value != null || hosting?.isActive == true) return
        hosting = io.launch {
            try {
                val session = MusicParty(address, { shelf.value.tracks }) { track, ended ->
                    WindowsTv.stopPreview()
                    MediaDesk.playEntries(listOf(track), 0, completed = ended) { entry ->
                        entry.file?.let { played(it) }
                    }
                }
                synchronized(this@MusicLibrary) {
                    if (isActive) {
                        party.value = session
                        launch { MediaDesk.current.collect { session.observe(it) } }
                    } else session.close()
                }
            } catch (_: Exception) {
                problem.value = "Could not start the party. Check this PC’s network connection."
            }
        }
    }

    @Synchronized fun endParty() {
        hosting?.cancel()
        party.value?.close()
        party.value = null
    }

    val pending = MutableStateFlow<Map<String, MusicTransfer>>(emptyMap())
    val problem = MutableStateFlow<String?>(null)
    private fun lastFmApi(): MusicLastFmApi? = runCatching {
        val saved = store.rawGet("lastfm_client") ?: return MusicLastFmApi.configured()
        val bytes = Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(saved))
        val fields = try { bytes.decodeToString().split('\n', limit = 2) } finally { bytes.fill(0) }
        if (fields.size == 2) MusicLastFmApi.from(fields[0], fields[1]) else null
    }.getOrNull()
    var lastFm by mutableStateOf(lastFmApi()?.let { MusicLastFm(it, store, io, problem) })
        private set

    suspend fun configureLastFm(key: String, secret: String): Boolean = withContext(Dispatchers.IO) {
        val api = MusicLastFmApi.from(key.trim(), secret.trim()) ?: return@withContext false
        val bytes = "${key.trim()}\n${secret.trim()}".encodeToByteArray()
        val protected = try { Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes)) }
            finally { bytes.fill(0) }
        lastFm?.save(null, false)
        store.updateRaw { it["lastfm_client"] = protected }
        lastFm?.deactivate()
        lastFm = MusicLastFm(api, store, io, problem)
        true
    }
    val server = MutableStateFlow<MusicServer?>(null)
    val dav = MutableStateFlow<MusicWebDav?>(null)
    val radio = MusicRadio(store)
    fun owns(source: MusicSource?) = source == null || source === server.value || source === dav.value || source === radio
    fun connect(server: MusicServer?, remember: Boolean = false) =
        changeServer("server", this.server, server, remember)
    fun connectDav(server: MusicWebDav?, remember: Boolean = false) =
        changeServer("webdav", dav, server, remember)

    @Synchronized private fun <T : MusicSource> changeServer(key: String, state: MutableStateFlow<T?>, next: T?, remember: Boolean) {
        val old = state.value
        state.value = next
        if (old != null && old !== next) {
            if (MediaDesk.current.value?.source === old) MediaDesk.stop()
            pending.value.values.filter { it.server === old }.forEach { cancel(it.track.id) }
        }
        io.launch(logins) {
            runCatching {
                val saved = if (remember) next?.protectedLogin() else null
                store.updateRaw(guard = { ensureActive() }) { if (saved == null) it.remove(key) else it[key] = saved }
            }.onFailure { problem.value = "Could not update the saved server on this PC." }
        }
    }

    val ready = io.async {
        try {
            store.rawGet("shelf")?.let { shelf.value = json.decodeFromString<MusicShelf>(it) }
            store.rawGet("webdav")?.let { saved ->
                runCatching { dav.compareAndSet(null, MusicWebDav.restore(saved)) }
                    .onFailure { problem.value = "Please reconnect your WebDAV folder." }
            }
            store.rawGet("server")?.let { saved ->
                runCatching { server.compareAndSet(null, MusicServer.restore(saved)) }
                    .onFailure { problem.value = "Please reconnect your music server." }
            }
            runCatching { lastFm?.restore() }
                .onFailure { problem.value = "Please reconnect Last.fm." }
            true
        } catch (_: Exception) {
            problem.value = "Music library could not be read. No files were changed."
            false
        }
    }
    init { if (initial.isNotEmpty()) add(initial) }

    private suspend fun edit(change: (MusicShelf) -> MusicShelf) {
        check(ready.await())
        edits.withLock {
            currentCoroutineContext().ensureActive()
            val next = change(shelf.value)
            if (next == shelf.value) return
            val payload = json.encodeToString(next)
            val job = currentCoroutineContext().job
            store.updateRaw(guard = { job.ensureActive() }) { it["shelf"] = payload }
            shelf.value = next
        }
    }

    private fun modify(change: (MusicShelf) -> MusicShelf) = io.launch {
        try { edit(change) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { problem.value = "Could not save your music library." }
    }

    fun add(files: List<File>) = modify { old ->
        val known = old.tracks.values.mapNotNullTo(hashSetOf()) { it.path?.lowercase() }
        val additions = files.asSequence()
            .filterNot { it.name.startsWith("nuvio-$owner-") }
            .filter { supportedAudio(it) && it.path.lowercase() !in known && it.isFile }
            .map(LibraryTrack::local).filter { it.id !in old.tracks }
            .associate { it.id to it.copy(added = System.currentTimeMillis()) }
        old.copy(tracks = old.tracks + additions)
    }

    fun like(id: String) = modify { old ->
        val item = old.tracks[id] ?: return@modify old
        old.copy(tracks = old.tracks + (id to item.copy(liked = !item.liked)))
    }

    fun played(file: File) = modify { old ->
        val item = old.tracks.values.firstOrNull { it.source == file.path || it.copy == file.path } ?: return@modify old
        old.copy(tracks = old.tracks + (item.id to item.copy(plays = item.plays + 1, lastPlayed = System.currentTimeMillis())))
    }

    fun playlist(name: String, ids: List<String>?) = modify { old ->
        val key = name.trim().take(80)
        if (key.isEmpty()) return@modify old
        old.copy(playlists = if (ids == null) old.playlists - key
            else old.playlists + (key to ids.distinct().filter { it in old.tracks }))
    }

    fun addToPlaylist(name: String, id: String) = modify { old ->
        val key = name.trim().take(80)
        if (key.isEmpty() || id !in old.tracks) return@modify old
        old.copy(playlists = old.playlists + (key to (old.playlists[key].orEmpty() + id).distinct()))
    }

    fun destination(folder: File?) = modify { old ->
        if (folder == null) old.copy(folder = null)
        else {
            val dir = folder.toPath().toRealPath().toFile()
            require(dir.isDirectory && dir.canWrite() && !dir.path.startsWith("\\\\"))
            old.copy(folder = dir.path)
        }
    }

    fun quality(value: MusicQuality) = modify { it.copy(quality = value) }

    fun save(server: MusicSource, songs: List<ServerTrack>) = songs.forEach { enqueue(it.song, server, it) }
    fun save(songs: List<LibraryTrack>) = songs.filter { it.source != null }.forEach { enqueue(it, null, null) }

    @Synchronized private fun enqueue(song: LibraryTrack, server: MusicSource?, remote: ServerTrack?) {
        val old = shelf.value
        if (old.tracks[song.id]?.copy != null || song.id in pending.value || tasks.containsKey(song.id)) return
        val transfer = MusicTransfer(song, if (server is MusicServer) old.quality else MusicQuality.Original, old.folder?.let(::File) ?: defaultFolder, server, remote)
        pending.update { it + (song.id to transfer) }
        resume(song.id)
    }

    @Synchronized fun resume(id: String) {
        if (!io.isActive || tasks.containsKey(id)) return
        val transfer = pending.value[id] ?: return
        update(id) { it.copy(state = MusicTransferState.Queued, percent = null) }
        val task = io.async(start = CoroutineStart.LAZY) {
            lane.withPermit {
                check(ready.await())
                if (shelf.value.tracks[id]?.copy == null) {
                    update(id) { it.copy(state = MusicTransferState.Saving) }
                    download(transfer)
                }
            }
        }
        tasks[id] = task
        task.invokeOnCompletion { failure ->
            synchronized(this@MusicLibrary) {
                tasks.remove(id, task)
                if (failure == null || shelf.value.tracks[id]?.copy != null) pending.update { it - id }
                else update(id) { it.copy(state = if (failure is CancellationException)
                    MusicTransferState.Paused else MusicTransferState.Failed) }
            }
        }
        task.start()
    }

    private fun update(id: String, change: (MusicTransfer) -> MusicTransfer) {
        pending.update { map -> map[id]?.let { map + (id to change(it)) } ?: map }
    }

    @Synchronized fun cancel(id: String, pause: Boolean = false) {
        if (!pause) pending.update { it - id }
        tasks[id]?.cancel()
        calls[id]?.cancel()
    }

    private suspend fun download(item: MusicTransfer) {
        val id = item.track.id
        val ext = when {
            item.remote == null -> File(checkNotNull(item.track.source)).extension.lowercase()
            item.quality == MusicQuality.Original -> item.remote.suffix
            else -> "mp3"
        }
        require(ext.matches(Regex("[a-z0-9]{2,5}")))
        if (item.folder == defaultFolder) Files.createDirectories(item.folder.toPath())
        val dir = item.folder.toPath().toRealPath()
        val nonce = UUID.randomUUID()
        val file = dir.resolve("nuvio-$owner-$id-$nonce.$ext").toFile()
        require(supportedAudio(file))
        val partial = Files.createTempFile(dir, ".nuvio-", ".part")
        var moved = false
        try {
            if (item.remote == null) {
                val local = File(checkNotNull(item.track.source))
                local.inputStream().use { copyStream(id, it, local.length(), partial) }
            } else {
                val call = checkNotNull(item.server).audio(item.remote, item.quality)
                calls[id] = call
                try {
                    currentCoroutineContext().ensureActive()
                    call.execute().use { response ->
                        check(response.code == 200)
                        val type = response.body.contentType()
                        check(type == null || type.type == "audio" || type.toString() == "application/octet-stream" ||
                            type.toString() == "application/ogg")
                        val prefix = response.peekBody(256).bytes().decodeToString().trimStart('\uFEFF', ' ', '\n', '\r', '\t')
                        check(!prefix.startsWith("<") && !prefix.startsWith("{") && !prefix.startsWith("#EXT"))
                        copyStream(id, response.body.byteStream(), response.body.contentLength(), partial)
                    }
                } finally { calls.remove(id, call) }
            }
            currentCoroutineContext().ensureActive()
            Files.move(partial, file.toPath())
            moved = true
            edit { old ->
                val existing = old.tracks[id] ?: item.track.copy(added = System.currentTimeMillis())
                old.copy(tracks = old.tracks + (id to existing.copy(copy = file.path)))
            }
        } catch (e: Exception) {
            if (moved) Files.deleteIfExists(file.toPath())
            throw e
        } finally { Files.deleteIfExists(partial) }
    }

    private suspend fun copyStream(id: String, input: InputStream, length: Long, partial: Path) {
        Files.newOutputStream(partial).use { out ->
            val bytes = ByteArray(64 * 1024)
            var total = 0L
            var reported = -1
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(bytes)
                if (count < 0) break
                out.write(bytes, 0, count)
                total += count
                if (length > 0) {
                    val percent = (100L * total / length).toInt()
                    if (percent > reported) {
                        update(id) { it.copy(percent = percent) }
                        reported = percent
                    }
                }
            }
            check(total > 0 && (length < 0 || total == length))
        }
    }

    fun removeCopies(tracks: List<LibraryTrack>, onRemoved: (Set<String>) -> Unit = {}) = io.launch {
        val reserved = mutableSetOf<File>()
        val removed = mutableSetOf<File>()
        try {
            edit { deleteCopies(it, tracks, reserved, removed) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            problem.value = "Could not save your music library."
        } finally {
            try {
                if (removed.isNotEmpty()) withContext(NonCancellable + Dispatchers.Main) {
                    onRemoved(removed.mapTo(hashSetOf()) { it.path })
                }
            } finally {
                MediaDesk.finishCopyDeletion(reserved, removed)
            }
        }
    }

    private fun deleteCopies(
        old: MusicShelf, tracks: List<LibraryTrack>, reserved: MutableSet<File>, removed: MutableSet<File>
    ): MusicShelf {
        val replacements = old.tracks.toMutableMap()
        for (item in tracks) {
            val song = replacements[item.id] ?: continue
            val file = song.copy?.takeIf { it == item.copy }?.let(::File) ?: continue
            if (!supportedAudio(file) || !file.name.startsWith("nuvio-$owner-" + song.id + "-") ||
                !MediaDesk.reserveCopyDeletion(file)) {
                problem.value = "Could not remove a track. Stop playback and check the folder."
                continue
            }
            if (runCatching { Files.deleteIfExists(file.toPath()) }.isFailure) {
                MediaDesk.finishCopyDeletion(setOf(file), emptySet())
                problem.value = "Could not remove a track. Stop playback and check the folder."
                continue
            }
            reserved.add(file)
            removed.add(file)
            if (song.source == null) replacements.remove(song.id)
            else replacements[song.id] = song.copy(copy = null)
        }
        return old.copy(tracks = replacements, playlists = old.playlists.mapValues { (_, ids) -> ids.filter { it in replacements } })
    }

    suspend fun awaitClosed() = io.coroutineContext.job.join()

    override fun close() {
        io.cancel()
        endParty()
        calls.values.forEach(Call::cancel)
    }
}
