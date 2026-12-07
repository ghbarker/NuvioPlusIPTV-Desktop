package com.nuvio.app.features.downloads

import com.nuvio.app.features.addons.desktopHttpClient
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.ondemand.PlaylistDownloadUnavailableException
import com.nuvio.app.features.livetv.ondemand.playlistDownloadItem
import com.nuvio.app.features.livetv.ondemand.playlistDownloadSourceAllowed
import com.nuvio.app.features.livetv.stalker.StalkerGateway
import com.nuvio.app.features.livetv.stalker.StalkerMediaHttp
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicReference

private val folderDownloadClient by lazy {
    desktopHttpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
}

private val redirectCodes = setOf(301, 302, 303, 307, 308)

internal fun writableDesktopDownloadFolder(folder: DownloadFolder): Path? =
    runCatching {
        val uri = URI(folder.treeUri)
        if (!uri.scheme.equals("file", true) || uri.rawQuery != null || uri.rawFragment != null) return null
        Paths.get(uri).toRealPath().takeIf { Files.isDirectory(it) && Files.isWritable(it) }
    }.getOrNull()

internal fun startDesktopFolderDownload(
    scope: CoroutineScope,
    item: DownloadItem,
    onProgress: (Long, Long?) -> Unit,
    onSuccess: (String, Long?) -> Unit,
    onFailure: (String) -> Unit,
    onPaused: () -> Unit,
): DownloadsTaskHandle {
    val activeCall = AtomicReference<Call?>()
    val job = scope.launch {
        try {
            val folder = item.folder?.let(::writableDesktopDownloadFolder) ?: throw FolderDownloadException(
                "The download folder is unavailable. Reconnect the drive or choose a writable folder.",
            )
            val destination = folder.resolve(item.fileName).normalize()
            if (destination.parent != folder || Files.exists(destination)) {
                throw FolderDownloadException("The selected folder already has this file or cannot use this filename.")
            }

            val source = item.playlistSource
            var checkedPreferences = LiveTvPreferences.rawData.value
            fun permitted(): Boolean {
                if (source == null) return true
                if (source.profileId != LiveTvPreferences.activeProfile.value ||
                    source.profileId != ProfileRepository.activeProfileId) return false
                val current = LiveTvPreferences.rawData.value
                return current === checkedPreferences ||
                    playlistDownloadSourceAllowed(source).also { if (it) checkedPreferences = current }
            }

            // Resolve signed portal links for each attempt. Only the catalogue identity survives a pause or restart.
            val resolved = source?.let {
                val (video, episode) = playlistDownloadItem(it)
                if (episode != null && (episode.season != item.seasonNumber || episode.episode != item.episodeNumber)) {
                    throw PlaylistDownloadUnavailableException()
                }
                val ref = (if (episode == null) video.stalker else episode.stalker)
                    ?: throw PlaylistDownloadUnavailableException()
                StalkerGateway.resolve(video.playlistId, ref, probeMimeType = false)
            }
            val calls = resolved?.let { StalkerMediaHttp.calls(it.mediaPolicy) } ?: folderDownloadClient
            val uri = (resolved?.url ?: item.sourceUrl).toHttpUrlOrNull()?.takeIf {
                it.username.isEmpty() && it.password.isEmpty() && !isUnsupportedPlaylistFile(it, null)
            } ?: throw unsupportedDownloadFile()
            fun ensurePermission() {
                if (!permitted()) throw PlaylistDownloadUnavailableException()
                resolved?.mediaPolicy?.headersFor(uri.toString())
            }

            val watcher = source?.let { request ->
                launch(Dispatchers.Default) {
                    combine(LiveTvPreferences.rawData, LiveTvPreferences.activeProfile, ProfileRepository.state) { _, _, _ -> Unit }
                        .collect {
                            if (!playlistDownloadSourceAllowed(request)) activeCall.get()?.cancel()
                        }
                }
            }
            var temporary: Path? = null
            try {
                ensurePermission()
                val pending = Files.createTempFile(folder, ".nuvio-download-", ".part").also { temporary = it }
                val bytes = openFolderDownload(
                    calls, uri, item.sourceHeaders.takeIf { source == null }.orEmpty(), activeCall,
                ).use { response ->
                    writeFolderDownload(response, pending, onProgress, ::ensurePermission)
                }
                currentCoroutineContext().ensureActive()
                ensurePermission()
                Files.move(pending, destination)
                onSuccess(destination.toUri().toString(), bytes)
            } finally {
                watcher?.cancel()
                activeCall.getAndSet(null)?.cancel()
                temporary?.let { runCatching { Files.deleteIfExists(it) } }
            }
        } catch (cancelled: CancellationException) {
            onPaused()
            throw cancelled
        } catch (unavailable: PlaylistDownloadUnavailableException) {
            onFailure(unavailable.message.orEmpty())
        } catch (failure: FolderDownloadException) {
            onFailure(failure.message.orEmpty())
        } catch (_: Exception) {
            try {
                currentCoroutineContext().ensureActive()
            } catch (cancelled: CancellationException) {
                onPaused()
                throw cancelled
            }
            onFailure("Could not finish the download. Check the provider and available disk space, then retry.")
        }
    }
    return object : DownloadsTaskHandle {
        override fun cancel() {
            job.cancel()
            activeCall.get()?.cancel()
        }
    }
}

private suspend fun openFolderDownload(
    calls: Call.Factory,
    origin: HttpUrl,
    headers: Map<String, String>,
    activeCall: AtomicReference<Call?>,
): Response {
    var target = origin
    repeat(6) { hops ->
        val request = Request.Builder().url(target).apply {
            if (origin.sameDownloadOrigin(target)) headers.forEach { (name, value) ->
                if (!name.equals("Range", true) && !name.equals("If-Range", true)) header(name, value)
            }
            header("Accept-Encoding", "identity")
        }.build()
        val call = calls.newCall(request)
        activeCall.set(call)
        currentCoroutineContext().ensureActive()
        val response = call.execute()
        if (response.code !in redirectCodes) return response
        val next = response.use { reply -> reply.header("Location")?.let(target::resolve) }
        if (hops == 5 || next == null || (target.isHttps && !next.isHttps) ||
            next.username.isNotEmpty() || next.password.isNotEmpty()) {
            throw FolderDownloadException("The download provider returned an unsafe redirect.")
        }
        target = next
    }
    throw FolderDownloadException("The download provider redirected too many times.")
}

private suspend fun writeFolderDownload(
    response: Response,
    temporary: Path,
    onProgress: (Long, Long?) -> Unit,
    ensurePermission: () -> Unit,
): Long {
    if (response.code != 200) throw FolderDownloadException("The provider returned HTTP ${response.code} for this download.")
    val encoding = response.header("Content-Encoding")
    if (response.header("Content-Range") != null || (encoding != null && !encoding.equals("identity", true)) ||
        isUnsupportedPlaylistFile(response.request.url, response.header("Content-Type"))) throw unsupportedDownloadFile()

    val prefix = response.peekBody(512).bytes()
    val text = prefix.decodeToString().trimStart('\uFEFF', ' ', '\r', '\n', '\t')
    if (prefix.isEmpty() || text.startsWith("#EXT", true) || text.startsWith("<") ||
        text.startsWith("{") || text.startsWith("[") || prefix.all { it in 9..13 || it in 32..126 }) throw unsupportedDownloadFile()

    val body = response.body ?: throw unsupportedDownloadFile()
    val total = body.contentLength().takeIf { it > 0L }
    var bytes = 0L
    var lastProgress = System.nanoTime()
    onProgress(bytes, total)
    Files.newOutputStream(temporary).use { output ->
        val input = body.byteStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            ensurePermission()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            bytes += read
            val now = System.nanoTime()
            if (now - lastProgress >= 1_000_000_000L) {
                lastProgress = now
                onProgress(bytes, total)
            }
        }
    }
    if (bytes <= 0L || (total != null && bytes != total)) throw IOException("The download ended before the file finished.")
    onProgress(bytes, total)
    return bytes
}

private fun unsupportedDownloadFile() = FolderDownloadException("The provider must supply a complete downloadable video file.")

private class FolderDownloadException(message: String) : IOException(message)
