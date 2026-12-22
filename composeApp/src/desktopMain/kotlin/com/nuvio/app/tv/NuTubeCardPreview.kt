/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.nuvio.app.features.livetv.record.WindowsRecordingTools
import com.nuvio.app.features.player.desktop.DesktopMediaRelay
import com.nuvio.app.features.trailer.InAppYouTubeExtractor
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

private val previewDecoder = Mutex()
internal fun nuTubePreviewUrl(raw: String) = raw.toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
        (it.host == "googlevideo.com" || it.host.endsWith(".googlevideo.com"))
}

/** Short silent previews are decoded only after focus settles. No provider URLs reach FFmpeg. */
private suspend fun loadPreview(id: String, ticket: WindowsPlaybackVpn.Ticket): ImageBitmap? =
    withContext(Dispatchers.IO) {
        previewDecoder.withLock {
            val tool = WindowsRecordingTools.executable("ffmpeg.exe") ?: return@withLock null
            if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) return@withLock null
            var lease: WindowsPlaybackVpn.Lease? = null
            var relay: DesktopMediaRelay? = null
            var folder: java.nio.file.Path? = null
            try {
                WindowsPlaybackVpn.requireCurrent(ticket)
                if (ticket.enabled) lease = WindowsPlaybackVpn.acquire(ticket)
                val source = InAppYouTubeExtractor().extractProgressiveDownload(
                    "https://www.youtube.com/watch?v=$id", 360
                ) ?: return@withLock null
                val url = nuTubePreviewUrl(source.videoUrl) ?: return@withLock null
                val base = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
                    .readTimeout(20, TimeUnit.SECONDS).build()
                val client = lease?.session?.protect(base) ?: base
                val transport = Call.Factory { request ->
                    client.newCall(request.newBuilder().header("Referer", "https://www.youtube.com/").build())
                }
                relay = DesktopMediaRelay.open(url.toString(), transport, { candidate ->
                    WindowsPlaybackVpn.requireCurrent(ticket)
                    check(candidate.host == url.host && candidate.isHttps)
                })
                folder = Files.createTempDirectory("nuvio-preview-")
                val sheet = folder.resolve("sheet.jpg")
                val result = WindowsRecordingTools.run(tool, listOf(
                    "-nostdin", "-v", "error", "-y", "-http_proxy", "", "-i", relay.url,
                    "-t", "8", "-an", "-vf",
                    "fps=2,scale=240:136:force_original_aspect_ratio=decrease,pad=240:136:(ow-iw)/2:(oh-ih)/2,tile=4x4",
                    "-frames:v", "1", "-f", "image2", sheet.toString()
                ), folder, 30_000, { WindowsPlaybackVpn.isCurrent(ticket) })
                if (result.exitCode != 0 || !Files.isRegularFile(sheet) || Files.size(sheet) > 2_000_000) return@withLock null
                Image.makeFromEncoded(Files.readAllBytes(sheet)).use {
                    check(it.width == 960 && it.height == 544)
                    Bitmap.makeFromImage(it).asComposeImageBitmap()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } finally {
                relay?.close()
                lease?.close()
                folder?.let { dir ->
                    runCatching { Files.deleteIfExists(dir.resolve("sheet.jpg")); Files.deleteIfExists(dir) }
                }
            }
        }
    }

@Composable
internal fun NuTubeCardPreview(id: String, active: Boolean) {
    val ticket by WindowsPlaybackVpn.changes.collectAsState()
    var sheet by remember(id, ticket) { mutableStateOf<ImageBitmap?>(null) }
    var frame by remember(id, ticket) { mutableIntStateOf(0) }
    LaunchedEffect(id, active, ticket) {
        sheet = null
        frame = 0
        if (!active) return@LaunchedEffect
        delay(1500)
        sheet = loadPreview(id, ticket) ?: return@LaunchedEffect
        repeat(60) {
            frame = it % 16
            delay(500)
        }
        sheet = null
    }
    val image = sheet ?: return
    Canvas(Modifier.fillMaxSize()) {
        drawImage(image, srcOffset = IntOffset((frame % 4) * 240, (frame / 4) * 136),
            srcSize = IntSize(240, 136), dstOffset = IntOffset.Zero,
            dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)))
    }
}
