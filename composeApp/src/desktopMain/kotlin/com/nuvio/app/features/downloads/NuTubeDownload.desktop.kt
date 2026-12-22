/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.downloads

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.trailer.InAppYouTubeExtractor
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.app.features.livetv.record.WindowsRecordingTools
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

internal fun startNuTubeDownload(
    scope: CoroutineScope, item: DownloadItem,
    onProgress: (Long, Long?) -> Unit, onSuccess: (String, Long?) -> Unit,
    onFailure: (String) -> Unit, onPaused: () -> Unit,
): DownloadsTaskHandle {
    val job = scope.launch {
        var lease: WindowsPlaybackVpn.Lease? = null
        val temporary = mutableListOf<Path>()
        try {
            val id = item.videoId.removePrefix("nutube:")
            require(item.videoId == "nutube:$id" && id.matches(Regex("[A-Za-z0-9_-]{11}")))
            val ticket = WindowsPlaybackVpn.current()
            if (ticket.enabled) lease = WindowsPlaybackVpn.acquire(ticket)
            val extractor = InAppYouTubeExtractor()
            val watch = "https://www.youtube.com/watch?v=$id"
            val height = item.nuTubeDownloadHeight ?: 0
            val source = extractor.extractDownloadTracks(watch, height)
                ?: error("No downloadable video format is available.")
            val base = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
                .readTimeout(35, TimeUnit.SECONDS).build()
            val client = lease?.session?.protect(base) ?: base
            val folder = item.folder?.let(::writableDesktopDownloadFolder)
                ?: if (item.folder == null) Files.createDirectories(DesktopStorage.rootDir.resolve("downloads"))
                else error("The download folder is unavailable.")
            val target = folder.resolve(item.fileName).normalize()
            require(target.parent == folder.normalize() && !Files.exists(target))
            fun temp(): Path = Files.createTempFile(folder, "nutube-", ".part").also { temporary.add(it) }
            suspend fun transfer(raw: String, destination: Path, previous: Long = 0): Long {
                WindowsPlaybackVpn.requireCurrent(ticket)
                val url = raw.toHttpUrlOrNull()?.takeIf {
                    it.isHttps && (it.host == "googlevideo.com" || it.host.endsWith(".googlevideo.com")) &&
                        it.username.isEmpty() && it.password.isEmpty()
                } ?: error("The video provider did not return a supported file.")
                return client.newCall(Request.Builder().url(url).header("Referer", "https://www.youtube.com/").build())
                .execute().use { response ->
                    if (!response.isSuccessful || response.code != 200) error("The video file is unavailable.")
                    val body = response.body
                    val type = body.contentType()?.let { "${it.type}/${it.subtype}" }.orEmpty()
                    if (type !in setOf("video/mp4", "audio/mp4", "application/octet-stream")) error("The provider did not return an MP4 file.")
                    val total = body.contentLength().takeIf { it > 0 }
                    body.byteStream().use { input ->
                        Files.newOutputStream(destination).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var count = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                WindowsPlaybackVpn.requireCurrent(ticket)
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                                count += n
                                onProgress(previous + count, if (previous == 0L) null else total?.plus(previous))
                            }
                            if (count == 0L || total != null && count != total) error("The download was incomplete.")
                            count
                        }
                    }
                }
            }
            val result = temp()
            if (source.audioUrl != null) {
                val video = temp()
                val audio = temp()
                val videoBytes = transfer(source.videoUrl, video)
                transfer(source.audioUrl, audio, videoBytes)
                try {
                    val context = currentCoroutineContext()
                    val ffmpeg = WindowsRecordingTools.executable("ffmpeg.exe")
                    if (ffmpeg != null) {
                        val merged = WindowsRecordingTools.run(
                            ffmpeg,
                            listOf("-nostdin", "-v", "error", "-y", "-i", video.toString(), "-i", audio.toString(),
                                "-map", "0:v:0", "-map", "1:a:0", "-c", "copy", "-movflags", "+faststart",
                                "-f", "mp4", result.toString()),
                            folder, 30 * 60 * 1000L, { WindowsPlaybackVpn.isCurrent(ticket) },
                        )
                        check(merged.exitCode == 0 && Files.size(result) > 0)
                    } else WindowsMp4Mux.merge(video.toFile(), audio.toFile(), result.toFile()) {
                            context.ensureActive()
                            WindowsPlaybackVpn.requireCurrent(ticket)
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    // Some providers use fragmented MP4. Keep a playable combined fallback.
                    val combined = extractor.extractProgressiveDownload(watch, height)
                        ?: error("These tracks cannot be merged and no combined MP4 is available.")
                    transfer(combined.videoUrl, result)
                }
            } else transfer(source.videoUrl, result)
            WindowsPlaybackVpn.requireCurrent(ticket)
            Files.move(result, target)
            temporary.remove(result)
            onSuccess(target.toUri().toString(), Files.size(target))
        } catch (cancelled: CancellationException) {
            onPaused()
            throw cancelled
        } catch (_: Exception) {
            onFailure("NuTube download failed. The requested MP4 may be unavailable or the playback route may have changed.")
        } finally {
            temporary.forEach { runCatching { Files.deleteIfExists(it) } }
            lease?.close()
        }
    }
    return object : DownloadsTaskHandle { override fun cancel() { job.cancel() } }
}
