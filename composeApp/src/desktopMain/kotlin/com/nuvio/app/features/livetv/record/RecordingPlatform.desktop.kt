// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/livetv/record/RecordingPlatform.desktop.kt
package com.nuvio.app.features.livetv.record

import com.nuvio.app.features.livetv.data.LiveTvDirs
import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.LiveTvAlarms
import com.nuvio.app.features.notifications.DesktopAlerts
import com.nuvio.app.features.livetv.sports.probe.LiveChannelProbeLease
import com.nuvio.app.features.livetv.stalker.StalkerMediaPolicy
import com.nuvio.app.features.livetv.stalker.StalkerMediaHttp
import com.nuvio.app.features.livetv.stalker.withWindowsPlaybackCalls
import java.io.File
import java.io.FileOutputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

internal actual object RecordingPlatform {
    private val storage = DesktopRecordingStorage()
    private const val ALARMS = "desktop-recording-alarms.json"
    private val alarms = DesktopRecordingAlarms(
        load = { LiveTvFiles.readSmall(LiveTvDirs.STATE, ALARMS) },
        save = { check(LiveTvFiles.writeSmallAtomic(LiveTvDirs.STATE, ALARMS, it)) { "Could not save recording alarms" } },
        fire = LiveTvAlarms::dispatch,
        onNextRecording = { WindowsRecordingWake.installed?.update(it) },
    )

    fun start(onlyRecordings: Boolean = false) = alarms.start(onlyRecordings)
    fun nextRecording() = alarms.nextRecording()
    fun scheduledOutsideApp() = nextRecording()?.let { WindowsRecordingWake.installed?.covers(it) } == true
    /** Every Live TV alarm still waiting (recordings, reminders, sports), read by the menu-bar mode. */
    val queuedAlarms get() = alarms.queued
    val startingAlarms get() = alarms.starting
    fun stopAlarms() = alarms.close()
    fun close() {
        stopAlarms()
        WindowsRecordingWake.installed?.close()
        DesktopRecordingSleep.close()
    }
    private val http by lazy {
        OkHttpClient.Builder().addInterceptor(com.nuvio.app.features.vpn.appWebVpn()).connectTimeout(20, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build()
    }
    actual val available: Boolean = true
    actual fun composeUnicode(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
    actual fun recordingsRoot(): String = runCatching {
        storage.captureRoot(LiveTvPreferences.currentSettings().recordingStorage).absolutePath
    }.getOrDefault("")
    actual fun listRecordingDirs() = storage.directories()
    actual fun readText(path: String) = storage.readText(path)
    actual fun writeText(path: String, text: String) = storage.writeText(path, text)
    actual fun replaceText(path: String, expected: String, text: String) = storage.writeText(path, text, expected)
    actual fun exists(path: String): Boolean = path.isNotBlank() && java.nio.file.Files.exists(File(path).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
    actual fun deleteDir(path: String) = storage.delete(path)
    actual fun dirSize(path: String) = storage.dirSize(path)
    actual fun fileSize(path: String) = storage.fileSize(path)
    actual fun usableSpace() = storage.free(recordingsRoot())
    actual fun playUrl(path: String): String = File(path).toPath().toUri().toASCIIString()
    actual fun storageChoices() = desktopRecordingChoices()
    actual fun usableSpaceAt(path: String) = storage.free(path)
    actual fun sameRecordingStorage(a: String, b: String) = storage.sameRoot(a, b)
    actual fun ownsRecordingDirectory(path: String, id: String) = storage.owns(path, id)
    actual suspend fun moveRecording(recording: LiveTvRecording, destinationId: String, current: () -> Boolean,
        progress: (Long, Long) -> Unit, publish: (String) -> Boolean): RecordingMoveResult = withContext(Dispatchers.IO) {
        DesktopRecordingMove(storage).move(recording, destinationId, { ensureActive(); current() }, progress, publish)
    }

    actual suspend fun download(
        url: String,
        headers: Map<String, String>,
        path: String,
        append: Boolean,
        shouldStop: () -> Boolean,
        mediaPolicy: StalkerMediaPolicy?,
        range: HlsByteRange?,
        onProgress: (Long) -> Unit,
    ) = LiveChannelProbeLease.withMediaReader {
        withContext(Dispatchers.IO) {
            val request = mediaRequest(url, if (range == null) headers else headers + ("Range" to range.header))
            val target = storage.writableFile(path)
            try {
                withWindowsPlaybackCalls(url, headers, mediaPolicy, { mediaPolicy?.let(StalkerMediaHttp::calls) ?: http }) { calls, requireCurrent ->
                    val call = calls.newCall(request)
                    call.execute().use { response ->
                        if (!response.isSuccessful) throw RecordingHttpError(response.code)
                        val body = response.body ?: throw IllegalStateException("Empty response")
                        val source = body.source()
                        // Inspect the response being saved, not another HEAD/GET. Peeking leaves the
                        // binary prefix in the same source for the ordinary stream copy below.
                        source.request(512)
                        val bytes = source.buffer.clone().readByteArray(minOf(source.buffer.size, 512L))
                        val prefix = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
                        val type = body.contentType()?.toString()?.substringBefore(';')?.lowercase().orEmpty()
                        val binary = (bytes.size > 376 && listOf(0, 188, 376).all { bytes[it] == 0x47.toByte() }) ||
                            (bytes.size >= 8 && bytes.copyOfRange(4, 8).toString(Charsets.US_ASCII) in setOf("ftyp", "styp")) ||
                            (bytes.size >= 4 && bytes.take(4) == listOf(0x1a, 0x45, 0xdf, 0xa3).map { it.toByte() })
                        val hlsHint = type in HLS_TYPES ||
                            response.request.url.encodedPath.endsWith(".m3u8", ignoreCase = true)
                        if (!binary && prefix.startsWith("#EXTM3U")) {
                            if (source.request(MAX_PLAYLIST_BYTES + 1)) throw RecordingContentError("The provider's HLS playlist is too large")
                            val text = source.readUtf8().removePrefix("\uFEFF").trimStart()
                            if (!text.startsWith("#EXTM3U")) throw RecordingContentError("The provider returned an invalid HLS playlist")
                            throw RecordingHlsResponse(text, response.request.url.toString())
                        }
                        val text = prefix.none { it == '\uFFFD' || (it.code < 32 && !it.isWhitespace()) }
                        val jsonStart = prefix.drop(1).trimStart().firstOrNull()
                        val json = (prefix.startsWith("{") && jsonStart in listOf('"', '}')) ||
                            (prefix.startsWith("[") && jsonStart in listOf('"', '{', '[', ']'))
                        if (!binary && text && (hlsHint || type == "text/html" || type == "application/json" || type == "text/json" ||
                            prefix.startsWith("<!doctype html", ignoreCase = true) || prefix.startsWith("<html", ignoreCase = true) || json)) {
                            throw RecordingContentError(if (hlsHint) "The provider returned an invalid HLS playlist"
                                else "The provider returned an error page instead of video")
                        }
                        body.byteStream().use { input ->
                            FileOutputStream(target, append).buffered(256 * 1024).use { out ->
                                val buf = ByteArray(64 * 1024)
                                var total = if (append) fileSize(path) else 0L
                                copyRecording(range, whole = response.code != 206, buf, shouldStop, read = { b, most ->
                                    mediaPolicy?.headersFor(response.request.url.toString())
                                    input.read(b, 0, most).also { requireCurrent() }
                                }) { b, n ->
                                    out.write(b, 0, n)
                                    total += n
                                    onProgress(total)
                                }
                            }
                        }
                    }
                }
            } catch (e: RecordingHlsResponse) {
                throw e
            } catch (e: RecordingContentError) {
                throw e
            } catch (e: RecordingHttpError) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                throw IllegalStateException(describe(e), e)
            }
        }
    }

    private const val MAX_PLAYLIST_BYTES = 1024L * 1024
    private val HLS_TYPES = setOf("application/vnd.apple.mpegurl", "application/x-mpegurl", "application/mpegurl",
        "application/m3u8", "audio/mpegurl", "audio/x-mpegurl")

    actual suspend fun fetchText(
        url: String, headers: Map<String, String>, mediaPolicy: StalkerMediaPolicy?,
    ): String = fetchTextAt(url, headers, mediaPolicy).first

    actual suspend fun fetchTextAt(
        url: String, headers: Map<String, String>, mediaPolicy: StalkerMediaPolicy?,
    ): Pair<String, String> = LiveChannelProbeLease.withMediaReader {
        withContext(Dispatchers.IO) {
            val request = mediaRequest(url, headers)
            try {
                withWindowsPlaybackCalls(url, headers, mediaPolicy, { mediaPolicy?.let(StalkerMediaHttp::calls) ?: http }) { calls, _ ->
                    calls.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw RecordingHttpError(response.code)
                        val body = response.body ?: throw IllegalStateException("Empty response")
                        readPlaylistText(body) to response.request.url.toString()
                    }
                }
            } catch (e: RecordingHttpError) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw IllegalStateException(describe(e), e)
            }
        }
    }

    private fun mediaRequest(url: String, headers: Map<String, String>): Request =
        Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> if (name.isNotBlank() && value.isNotBlank()) header(name, value) }
        }.get().build()

    private fun readPlaylistText(body: okhttp3.ResponseBody): String {
        val source = body.source()
        if (source.request(MAX_PLAYLIST_BYTES + 1)) throw RecordingContentError("The provider's HLS playlist is too large")
        return source.readUtf8()
    }

    private fun describe(e: Exception): String = when (e) {
        is UnknownHostException -> "Couldn't find the provider's server"
        is SocketTimeoutException -> "The provider stopped sending (timeout)"
        is java.net.ConnectException -> "Couldn't connect to the provider's server"
        else -> "The recording connection could not be opened"
    }

    actual fun keepAlive(active: Boolean) = DesktopRecordingSleep.setActive(active)
    actual fun scheduleAlarm(id: String, atMs: Long) = alarms.schedule(id, atMs)
    actual fun scheduleCalendarAlarm(id: String, atMs: Long, current: () -> Boolean) =
        alarms.scheduleIfCurrent(id, atMs, current)
    actual fun cancelAlarm(id: String) = alarms.cancel(id)
    actual fun canScheduleExact(): Boolean = true
    actual fun requestExactAlarms() = Unit
    actual fun notificationsAllowed(): Boolean = DesktopAlerts.supported
    actual fun notify(id: String, title: String, text: String) {
        DesktopAlerts.show(id, title, text)
    }
    actual fun notifyReminder(id: String, title: String, text: String, openUrl: String?, important: Boolean) {
        DesktopAlerts.show(id, title, text, openUrl)
    }
    actual fun cancelNotification(id: String) = DesktopAlerts.cancel(id)
    actual fun online(): Boolean = true
}
