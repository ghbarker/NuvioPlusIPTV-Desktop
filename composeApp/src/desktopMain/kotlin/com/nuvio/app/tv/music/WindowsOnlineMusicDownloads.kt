/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv.music

import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.trailer.AudioStreamResult
import com.nuvio.app.features.trailer.InAppYouTubeExtractor
import com.nuvio.app.features.vpn.appWebVpn
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
enum class OnlineMusicDownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETE,
    FAILED,
}

@Serializable
data class OnlineMusicDownloadItem(
    val song: Song,
    val status: OnlineMusicDownloadStatus = OnlineMusicDownloadStatus.QUEUED,
    val progress: Float = 0f,
    val bytes: Long = 0L,
    val totalBytes: Long = -1L,
    val localPath: String? = null,
    val error: String? = null,
)

data class OnlineMusicDownloadsState(
    val items: Map<String, OnlineMusicDownloadItem> = emptyMap(),
    val waitingForUnmetered: Boolean = false,
    val error: String? = null,
)

/**
 * Online YouTube Music track downloader for Windows desktop. Every profile sees one list of downloads.
 *
 * Streams audio via OkHttp + `appWebVpn`, writes into a `.part` temporary file,
 * atomically promotes it to the final destination on completion, deletes `.part` on
 * cancellation or failure, respects Wi-Fi-only / metered connection rules, and persists
 * the completed download index in [DesktopStorage.Store].
 */
internal class WindowsOnlineMusicDownloads(
    private val owner: String,
    private val folderProvider: () -> File = {
        DesktopStorage.rootDir.resolve("downloads/music/online/$owner").toFile()
    },
    private val qualityProvider: () -> MusicAudioQuality = { MusicAudioQuality.HIGH },
    private val wifiOnlyProvider: () -> Boolean = { false },
    private val store: DesktopStorage.Store = sharedList(),
    private val extractAudio: suspend (String, Int) -> AudioStreamResult? = { videoId, maxBitrateKbps ->
        InAppYouTubeExtractor().extractAudioStream(videoId, maxBitrateKbps)
    },
    private val meteredCheck: () -> Boolean = ::isWindowsMeteredConnection,
    private val httpClient: Call.Factory = defaultDownloadClient,
    private val meteredRecheckMillis: Long = 30_000L,
) : Closeable {
    private val log = Logger.withTag(TAG)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lane = Semaphore(2)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val calls = ConcurrentHashMap<String, Call>()
    private val activeParts = ConcurrentHashMap<String, Path>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()
    private val stateLock = Any()
    private var meteredWatch: Job? = null

    private val _state = MutableStateFlow(OnlineMusicDownloadsState(items = loadPersisted()))
    val state: StateFlow<OnlineMusicDownloadsState> = _state.asStateFlow()

    fun download(song: Song) {
        val videoId = song.videoId.trim()
        if (videoId.isBlank()) return
        synchronized(stateLock) {
            val existing = _state.value.items[videoId]
            if (existing?.status == OnlineMusicDownloadStatus.COMPLETE &&
                existing.localPath?.let(::File)?.isFile == true
            ) {
                return
            }
            if (existing?.status == OnlineMusicDownloadStatus.QUEUED ||
                existing?.status == OnlineMusicDownloadStatus.DOWNLOADING
            ) {
                return
            }
            cancelledIds.remove(videoId)

            if (isBlockedByMeteredConnection()) {
                val paused = OnlineMusicDownloadItem(
                    song = song,
                    status = OnlineMusicDownloadStatus.PAUSED,
                    progress = existing?.progress ?: 0f,
                    bytes = 0L,
                    totalBytes = -1L,
                    localPath = null,
                    error = null,
                )
                updateStateLocked(
                    items = _state.value.items + (videoId to paused),
                    waitingForUnmetered = true,
                    error = null,
                )
                watchForUnmeteredLocked()
                return
            }

            val queued = OnlineMusicDownloadItem(
                song = song,
                status = OnlineMusicDownloadStatus.QUEUED,
                progress = 0f,
                bytes = 0L,
                totalBytes = -1L,
                localPath = null,
                error = null,
            )
            updateStateLocked(
                items = _state.value.items + (videoId to queued),
                error = null,
            )
            startJobLocked(song)
        }
    }

    fun cancel(videoId: String) {
        val job: Job?
        val call: Call?
        synchronized(stateLock) {
            cancelledIds.add(videoId)
            job = jobs.remove(videoId)
            call = calls.remove(videoId)
            val current = _state.value.items[videoId]
            if (current != null && current.status != OnlineMusicDownloadStatus.COMPLETE) {
                val nextItems = _state.value.items - videoId
                updateStateLocked(
                    items = nextItems,
                    waitingForUnmetered = nextItems.values.any { it.status == OnlineMusicDownloadStatus.PAUSED } &&
                        isBlockedByMeteredConnection(),
                )
            }
        }
        call?.cancel()
        job?.cancel()
        activeParts.remove(videoId)?.let { runCatching { Files.deleteIfExists(it) } }
    }

    fun retry(videoId: String) {
        val existing = entry(videoId) ?: return
        if (existing.status == OnlineMusicDownloadStatus.COMPLETE && localFileFor(videoId) != null) return
        synchronized(stateLock) {
            val nextItems = _state.value.items - videoId
            updateStateLocked(items = nextItems, error = null)
        }
        download(existing.song)
    }

    fun remove(videoId: String) {
        cancel(videoId)
        val removedPath: String?
        synchronized(stateLock) {
            val existing = _state.value.items[videoId]
            removedPath = existing?.localPath
            val nextItems = _state.value.items - videoId
            updateStateLocked(
                items = nextItems,
                waitingForUnmetered = nextItems.values.any { it.status == OnlineMusicDownloadStatus.PAUSED } &&
                    isBlockedByMeteredConnection(),
            )
            persistLocked(nextItems)
        }
        removedPath?.let { path -> runCatching { Files.deleteIfExists(Path.of(path)) } }
    }

    fun localFileFor(videoId: String): File? {
        val item = _state.value.items[videoId] ?: return null
        if (item.status != OnlineMusicDownloadStatus.COMPLETE) return null
        return item.localPath?.let(::File)?.takeIf { it.isFile }
    }

    fun entry(videoId: String): OnlineMusicDownloadItem? = _state.value.items[videoId]

    fun resumeAllIfUnmetered() {
        synchronized(stateLock) {
            if (isBlockedByMeteredConnection()) {
                val hasPaused = _state.value.items.values.any { it.status == OnlineMusicDownloadStatus.PAUSED }
                updateStateLocked(waitingForUnmetered = hasPaused)
                return
            }
            val pausedEntries = _state.value.items.values
                .filter { it.status == OnlineMusicDownloadStatus.PAUSED }
            updateStateLocked(waitingForUnmetered = false, error = null)
            pausedEntries.forEach { item ->
                cancelledIds.remove(item.song.videoId)
                val queued = item.copy(
                    status = OnlineMusicDownloadStatus.QUEUED,
                    progress = 0f,
                    bytes = 0L,
                    totalBytes = -1L,
                    error = null,
                )
                updateStateLocked(items = _state.value.items + (item.song.videoId to queued))
                startJobLocked(item.song)
            }
        }
    }

    override fun close() {
        calls.values.forEach(Call::cancel)
        calls.clear()
        jobs.values.forEach(Job::cancel)
        jobs.clear()
        scope.cancel()
        activeParts.values.forEach { runCatching { Files.deleteIfExists(it) } }
        activeParts.clear()
    }

    private fun isBlockedByMeteredConnection(): Boolean =
        wifiOnlyProvider() && meteredCheck()

    /** Starts what is waiting once the connection stops being metered, or the setting is turned off. */
    private fun watchForUnmeteredLocked() {
        if (meteredWatch != null) return
        meteredWatch = scope.launch {
            while (true) {
                delay(meteredRecheckMillis)
                resumeAllIfUnmetered()
                synchronized(stateLock) {
                    if (_state.value.items.values.none { it.status == OnlineMusicDownloadStatus.PAUSED }) {
                        meteredWatch = null
                        return@launch
                    }
                }
            }
        }
    }

    private fun startJobLocked(song: Song) {
        val videoId = song.videoId
        val job = scope.launch {
            try {
                lane.withPermit {
                    performDownload(song)
                }
            } finally {
                jobs.remove(videoId)
            }
        }
        jobs[videoId] = job
    }

    private suspend fun performDownload(song: Song) {
        val videoId = song.videoId
        var partPath: Path? = null
        var moved = false
        var finalPath: Path? = null
        try {
            currentCoroutineContext().ensureActive()
            if (isBlockedByMeteredConnection()) {
                synchronized(stateLock) {
                    if (videoId !in cancelledIds) {
                        val paused = OnlineMusicDownloadItem(
                            song = song,
                            status = OnlineMusicDownloadStatus.PAUSED,
                        )
                        updateStateLocked(
                            items = _state.value.items + (videoId to paused),
                            waitingForUnmetered = true,
                        )
                        watchForUnmeteredLocked()
                    }
                }
                return
            }

            updateItem(videoId) {
                it.copy(
                    status = OnlineMusicDownloadStatus.DOWNLOADING,
                    progress = 0f,
                    bytes = 0L,
                    totalBytes = -1L,
                    error = null,
                )
            }

            val stream = extractAudio(videoId, qualityProvider().maxBitrateKbps)
                ?: throw IOException("Could not resolve audio stream for $videoId")

            currentCoroutineContext().ensureActive()

            val dir = folderProvider().toPath()
            Files.createDirectories(dir)
            val ext = sanitizeExtension(stream.extension)
            val safeOwner = sanitizeToken(owner).ifBlank { "default" }
            val safeId = sanitizeToken(videoId).ifBlank { "track" }
            val target = dir.resolve("nuvio-yt-$safeOwner-$safeId.$ext")
            finalPath = target
            val partial = dir.resolve("${target.fileName}.part")
            partPath = partial
            activeParts[videoId] = partial

            val request = Request.Builder()
                .url(stream.url)
                .header("User-Agent", DOWNLOAD_USER_AGENT)
                .get()
                .build()
            val call = httpClient.newCall(request)
            calls[videoId] = call
            try {
                currentCoroutineContext().ensureActive()
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Audio download HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IOException("Empty audio response body")
                    val total = body.contentLength()
                    updateItem(videoId) { it.copy(totalBytes = total) }

                    var written = 0L
                    var lastProgressTick = -1f
                    Files.newOutputStream(partial).use { out ->
                        val buffer = ByteArray(32 * 1024)
                        val input = body.byteStream()
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            out.write(buffer, 0, read)
                            written += read
                            val progress = if (total > 0L) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                            if (total <= 0L || progress - lastProgressTick >= 0.01f || written == total) {
                                lastProgressTick = progress
                                updateItem(videoId) {
                                    it.copy(
                                        status = OnlineMusicDownloadStatus.DOWNLOADING,
                                        bytes = written,
                                        totalBytes = total,
                                        progress = progress,
                                    )
                                }
                            }
                        }
                    }
                    if (written <= 0L || (total > 0L && written != total)) {
                        throw IOException("Incomplete audio transfer ($written / $total bytes)")
                    }
                }
            } finally {
                calls.remove(videoId, call)
            }

            currentCoroutineContext().ensureActive()
            moveAtomically(partial, target)
            moved = true
            activeParts.remove(videoId, partial)

            val savedPath = target.toAbsolutePath().toString()
            val completed = OnlineMusicDownloadItem(
                song = song.copy(localPath = savedPath),
                status = OnlineMusicDownloadStatus.COMPLETE,
                progress = 1f,
                bytes = Files.size(target),
                totalBytes = Files.size(target),
                localPath = savedPath,
                error = null,
            )
            synchronized(stateLock) {
                if (videoId in cancelledIds) {
                    runCatching { Files.deleteIfExists(target) }
                } else {
                    val nextItems = _state.value.items + (videoId to completed)
                    updateStateLocked(items = nextItems, error = null)
                    persistLocked(nextItems)
                }
            }
        } catch (cancelled: CancellationException) {
            if (moved) finalPath?.let { runCatching { Files.deleteIfExists(it) } }
            throw cancelled
        } catch (t: Throwable) {
            if (moved) finalPath?.let { runCatching { Files.deleteIfExists(it) } }
            val wasCancelled = videoId in cancelledIds
            if (!wasCancelled) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: "Download failed"
                log.w { "online download failed for $videoId: $message" }
                synchronized(stateLock) {
                    val existing = _state.value.items[videoId]
                    val failed = (existing ?: OnlineMusicDownloadItem(song = song)).copy(
                        status = OnlineMusicDownloadStatus.FAILED,
                        error = message,
                    )
                    updateStateLocked(
                        items = _state.value.items + (videoId to failed),
                        error = message,
                    )
                }
            }
        } finally {
            partPath?.let { path ->
                activeParts.remove(videoId, path)
                runCatching { Files.deleteIfExists(path) }
            }
        }
    }

    private fun moveAtomically(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun updateItem(
        videoId: String,
        transform: (OnlineMusicDownloadItem) -> OnlineMusicDownloadItem,
    ) {
        synchronized(stateLock) {
            if (videoId in cancelledIds) return
            val existing = _state.value.items[videoId] ?: return
            updateStateLocked(items = _state.value.items + (videoId to transform(existing)))
        }
    }

    private fun updateStateLocked(
        items: Map<String, OnlineMusicDownloadItem> = _state.value.items,
        waitingForUnmetered: Boolean = _state.value.waitingForUnmetered,
        error: String? = _state.value.error,
    ) {
        _state.update {
            it.copy(
                items = items,
                waitingForUnmetered = waitingForUnmetered,
                error = error,
            )
        }
    }

    private fun loadPersisted(): Map<String, OnlineMusicDownloadItem> = runCatching {
        val raw = store.rawGet(KEY_DOWNLOADS) ?: return emptyMap()
        val decoded = json.decodeFromString<List<OnlineMusicDownloadItem>>(raw)
        decoded
            .filter { it.status == OnlineMusicDownloadStatus.COMPLETE && it.localPath?.let(::File)?.isFile == true }
            .associateBy { it.song.videoId }
    }.getOrDefault(emptyMap())

    private fun persistLocked(items: Map<String, OnlineMusicDownloadItem>) {
        runCatching {
            val completed = items.values.filter { it.status == OnlineMusicDownloadStatus.COMPLETE }
            val encoded = json.encodeToString(completed)
            store.updateRaw { it[KEY_DOWNLOADS] = encoded }
        }
    }

    private fun sanitizeExtension(ext: String): String =
        ext.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }
            .takeIf { it.length in 2..5 }
            ?: "m4a"

    private fun sanitizeToken(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64)

    companion object {
        private const val TAG = "WindowsOnlineMusicDownloads"
        private const val SHARED = "shared"
        private val perProfile = Regex("""music-online-downloads-(.+)\.properties""")

        /**
         * The list of downloaded songs every profile sees. Earlier versions kept a list per profile:
         * those are merged in here. A song listed twice is kept once, and no file is touched.
         */
        @Synchronized
        fun sharedList(
            dir: Path = DesktopStorage.rootDir,
            open: (String) -> DesktopStorage.Store = DesktopStorage::store,
        ): DesktopStorage.Store {
            val shared = open("music-online-downloads-$SHARED")
            val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
            fun read(store: DesktopStorage.Store): List<OnlineMusicDownloadItem> =
                store.rawGet(KEY_DOWNLOADS)?.let { json.decodeFromString<List<OnlineMusicDownloadItem>>(it) }.orEmpty()
            val owners = dir.toFile().list().orEmpty()
                .mapNotNull { perProfile.matchEntire(it)?.groupValues?.get(1) }
                .filter { it != SHARED }.sorted()
            for (owner in owners) runCatching {
                val old = open("music-online-downloads-$owner")
                val theirs = read(old)
                if (theirs.isEmpty()) return@runCatching
                val all = (read(shared) + theirs)
                    .sortedByDescending { item -> item.localPath?.let(::File)?.isFile == true }
                    .distinctBy { it.song.videoId }
                shared.updateRaw { it[KEY_DOWNLOADS] = json.encodeToString(all) }
                old.updateRaw { it.remove(KEY_DOWNLOADS) }
            }
            return shared
        }
        private const val KEY_DOWNLOADS = "online_music_downloads"
        private const val DOWNLOAD_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

        internal val defaultDownloadClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .addInterceptor(appWebVpn(redirects = true))
                .followRedirects(true)
                .followSslRedirects(true)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }
}
