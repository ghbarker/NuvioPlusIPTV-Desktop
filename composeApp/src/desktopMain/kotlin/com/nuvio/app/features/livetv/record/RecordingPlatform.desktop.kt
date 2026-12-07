package com.nuvio.app.features.livetv.record

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.livetv.LiveTvAlarms
import com.nuvio.app.features.notifications.DesktopAlarms
import com.nuvio.app.features.notifications.DesktopAlerts
import com.nuvio.app.features.livetv.sports.probe.LiveChannelProbeLease
import com.nuvio.app.features.livetv.stalker.StalkerMediaPolicy
import com.nuvio.app.features.livetv.stalker.StalkerMediaHttp
import java.io.File
import java.io.FileOutputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

internal actual object RecordingPlatform {
    private val root get() = DesktopStorage.rootDir.resolve("livetv/recordings").toFile()
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build()
    }
    actual val available: Boolean = true
    actual fun composeUnicode(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
    actual fun recordingsRoot(): String = root.also {
        check((it.isDirectory || it.mkdirs()) && Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS))
    }.absolutePath
    actual fun storageChoices(): List<RecordingStorageChoice> =
        listOf(RecordingStorageChoice("", "", root.absolutePath, usableSpace()))
    actual fun usableSpaceAt(path: String): Long =
        if (sameRecordingStorage(path, root.path)) usableSpace() else 0L
    actual fun sameRecordingStorage(a: String, b: String): Boolean {
        fun managed(path: String): Boolean {
            val file = File(path).absoluteFile
            return file == root.absoluteFile || ownsRecordingDirectory(path, file.name)
        }
        return managed(a) && managed(b)
    }
    actual suspend fun moveRecording(recording: LiveTvRecording, destinationId: String, current: () -> Boolean,
        progress: (Long, Long) -> Unit, publish: (String) -> Boolean): RecordingMoveResult =
        error("No other local recording folder is configured")

    actual fun listRecordingDirs(): List<String> = root.listFiles().orEmpty()
        .filter { !it.name.startsWith('.') && ownsRecordingDirectory(it.path, it.name) }
        .map { it.absolutePath }

    actual fun ownsRecordingDirectory(path: String, id: String): Boolean = runCatching {
        if (id.isBlank() || id in setOf(".", "..") || id.any { it in "/\\:" || it.code < 32 }) return false
        val base = root.toPath().toAbsolutePath()
        val child = File(path).toPath().toAbsolutePath()
        child == base.resolve(id) && Files.isDirectory(base, LinkOption.NOFOLLOW_LINKS) &&
            Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS) &&
            child.toRealPath() == base.toRealPath().resolve(id)
    }.getOrDefault(false)

    actual fun readText(path: String): String? = runCatching { File(path).readText() }.getOrNull()
    actual fun writeText(path: String, text: String) = saveText(File(path), null, text)
    actual fun replaceText(path: String, expected: String, text: String) = saveText(File(path), expected, text)

    private fun saveText(file: File, expected: String?, text: String) {
        file.parentFile?.mkdirs()
        val temp = File.createTempFile("nuvio-rec-", ".tmp", file.parentFile)
        try {
            FileOutputStream(temp).use { output ->
                output.write(text.encodeToByteArray())
                output.fd.sync()
            }
            if (expected != null) check(file.isFile && file.readText() == expected) { RecordingRename.CHANGED }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }

    actual fun exists(path: String): Boolean = File(path).exists()
    actual fun deleteDir(path: String) {
        val folder = File(path)
        check(ownsRecordingDirectory(path, folder.name)) { "Recording directory is not owned by this app" }
        // Walk does not follow symbolic links. It deletes a link entry instead of its target.
        Files.walk(folder.toPath()).use { entries ->
            entries.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
        }
    }
    actual fun dirSize(path: String): Long = File(path).listFiles().orEmpty().sumOf { if (it.isFile) it.length() else 0L }
    actual fun fileSize(path: String): Long = File(path).takeIf { it.isFile }?.length() ?: 0L
    actual fun usableSpace(): Long = DesktopStorage.rootDir.toFile().usableSpace
    actual fun playUrl(path: String): String = File(path).toURI().toASCIIString()

    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    actual suspend fun download(url: String, headers: Map<String, String>, path: String, append: Boolean, shouldStop: () -> Boolean, mediaPolicy: com.nuvio.app.features.livetv.stalker.StalkerMediaPolicy?, onProgress: (Long) -> Unit) =
        LiveChannelProbeLease.withMediaReader {
        withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) header(k, v) } }.get().build()
            val target = File(path).also { it.parentFile?.mkdirs() }
            val call = (mediaPolicy?.let(StalkerMediaHttp::calls) ?: http).newCall(request)
            // The IO job owns its call through body consumption; cancellation must interrupt read().
            val cancellation = coroutineContext[Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
                if (it != null) call.cancel()
            }
            try {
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
                            while (!shouldStop()) {
                                mediaPolicy?.headersFor(response.request.url.toString())
                                val n = input.read(buf)
                                if (n < 0) break
                                if (n == 0) continue
                                out.write(buf, 0, n)
                                total += n
                                onProgress(total)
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
            } finally { cancellation?.dispose() }
        }
        }

    private const val MAX_PLAYLIST_BYTES = 1024L * 1024
    private val HLS_TYPES = setOf("application/vnd.apple.mpegurl", "application/x-mpegurl", "application/mpegurl",
        "application/m3u8", "audio/mpegurl", "audio/x-mpegurl")

    actual suspend fun fetchText(url: String, headers: Map<String, String>, mediaPolicy: com.nuvio.app.features.livetv.stalker.StalkerMediaPolicy?): String = LiveChannelProbeLease.withMediaReader { withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) header(k, v) } }.get().build()
        try {
            (mediaPolicy?.let(StalkerMediaHttp::calls) ?: http).newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw RecordingHttpError(response.code)
                response.body?.let(::readPlaylistText) ?: throw IllegalStateException("Empty response")
            }
        } catch (e: RecordingHttpError) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(describe(e), e)
        }
    } }

    actual suspend fun fetchTextAt(url: String, headers: Map<String, String>, mediaPolicy: com.nuvio.app.features.livetv.stalker.StalkerMediaPolicy?): Pair<String, String> = LiveChannelProbeLease.withMediaReader { withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).apply { headers.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) header(k, v) } }.get().build()
        try {
            (mediaPolicy?.let(StalkerMediaHttp::calls) ?: http).newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw RecordingHttpError(response.code)
                val body = response.body ?: throw IllegalStateException("Empty response")
                readPlaylistText(body) to response.request.url.toString()
            }
        } catch (e: RecordingHttpError) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(describe(e), e)
        }
    } }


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

    actual fun keepAlive(active: Boolean) = Unit

    actual fun scheduleAlarm(id: String, atMs: Long) {
        DesktopAlarms.schedule(id, atMs) { LiveTvAlarms.fire(id) }
    }
    actual fun scheduleCalendarAlarm(id: String, atMs: Long, current: () -> Boolean): Boolean =
        DesktopAlarms.schedule(id, atMs, current) { LiveTvAlarms.fire(id) }
    actual fun cancelAlarm(id: String) = DesktopAlarms.cancel(id)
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
