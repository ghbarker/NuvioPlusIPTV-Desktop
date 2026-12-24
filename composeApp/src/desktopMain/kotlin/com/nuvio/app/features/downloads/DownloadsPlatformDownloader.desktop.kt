package com.nuvio.app.features.downloads

import com.nuvio.app.core.storage.DesktopStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.path.createDirectories

private val desktopDownloadHttpClient by lazy {
    com.nuvio.app.features.addons.desktopHttpClient.newBuilder()
        .retryOnConnectionFailure(false)
        .build()
}

/** How a torrent download gets its local stream. Replaced in tests, which have no peers. */
internal var openTorrentDownload: suspend (
    item: DownloadItem,
    source: DownloadTorrentSource,
    partialBytes: () -> Long,
    transfer: suspend (streamUrl: String) -> Long?,
) -> Long? = { item, source, partialBytes, transfer -> transferFromTorrentStream(item, source, partialBytes, transfer) }

internal actual object DownloadsPlatformDownloader {
    private val downloadsDir: File
        get() = File(DesktopStorage.rootDir.resolve("downloads").also { it.createDirectories() }.toUri())

    actual fun restoreItem(item: DownloadItem): DownloadItem =
        if (item.status == DownloadStatus.Downloading) {
            item.copy(status = DownloadStatus.Paused, errorMessage = null)
        } else {
            item
        }

    /** The transfer writing each file. A cancelled one can hold it for a moment longer. */
    private val writers = ConcurrentHashMap<String, Job>()

    actual fun start(
        request: DownloadPlatformRequest,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
        onSuccess: (localFileUri: String, totalBytes: Long?) -> Unit,
        onFailure: (message: String) -> Unit,
        onPaused: () -> Unit,
    ): DownloadsTaskHandle {
        // Whoever cancels has already marked the download paused or removed it. A late report from
        // this transfer would be taken for the one that replaced it, and pause that.
        val cancelled = AtomicBoolean()
        val handle = startTransfer(
            request,
            { bytes, total -> if (!cancelled.get()) onProgress(bytes, total) },
            { uri, total -> if (!cancelled.get()) onSuccess(uri, total) },
            { message -> if (!cancelled.get()) onFailure(message) },
            { if (!cancelled.get()) onPaused() },
        )
        return object : DownloadsTaskHandle {
            override fun cancel() {
                cancelled.set(true)
                handle.cancel()
            }
        }
    }

    private fun startTransfer(
        request: DownloadPlatformRequest,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
        onSuccess: (localFileUri: String, totalBytes: Long?) -> Unit,
        onFailure: (message: String) -> Unit,
        onPaused: () -> Unit,
    ): DownloadsTaskHandle {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        if (request.item.nuTubeDownloadHeight != null) {
            return startNuTubeDownload(scope, request.item, onProgress, onSuccess, onFailure, onPaused)
        }
        if (request.item.folder != null || request.item.playlistSource != null ||
            request.sourceUrl.startsWith("stalker:", ignoreCase = true)) {
            return startDesktopFolderDownload(scope, request.item, onProgress, onSuccess, onFailure, onPaused)
        }

        val activeCall = AtomicReference<okhttp3.Call?>()
        val fileName = request.destinationFileName
        var previous: Job? = null
        val writer = scope.launch(start = CoroutineStart.LAZY) {
            // Two writers on one partial file would mix their bytes.
            withContext(NonCancellable) { previous?.join() }
            val destination = File(downloadsDir, request.destinationFileName)
            val tempFile = File(downloadsDir, "${request.destinationFileName}.part")

            // Dropped connections are retried in place (resuming from the .part file) with backoff.
            // The retry budget resets whenever an attempt makes progress, so long downloads survive
            // periodic disconnects and only fail after repeated attempts that receive nothing.
            var failedAttemptsWithoutProgress = 0
            while (true) {
                val bytesBeforeAttempt = tempFile.partialLength()
                try {
                    val source = request.item.torrentSource
                    val totalBytes = if (source == null) {
                        transferToTempFile(request, tempFile, activeCall, onProgress)
                    } else {
                        openTorrentDownload(request.item, source, tempFile::partialLength) { streamUrl ->
                            val localRequest = DownloadPlatformRequest(
                                request.item.copy(sourceUrl = streamUrl, sourceHeaders = emptyMap()),
                            )
                            transferToTempFile(localRequest, tempFile, activeCall, onProgress)
                        }
                    }

                    if (destination.exists()) {
                        destination.delete()
                    }
                    if (!tempFile.renameTo(destination)) {
                        tempFile.copyTo(destination, overwrite = true)
                        tempFile.delete()
                    }

                    val finalSize = destination.length()
                    onSuccess(destination.toURI().toString(), totalBytes ?: finalSize)
                    return@launch
                } catch (error: CancellationException) {
                    onPaused()
                    throw error
                } catch (error: IOException) {
                    currentCoroutineContext().ensureActive()
                    if (tempFile.partialLength() > bytesBeforeAttempt) {
                        failedAttemptsWithoutProgress = 0
                    }
                    failedAttemptsWithoutProgress++
                    if (failedAttemptsWithoutProgress > MaxTransientRetries) {
                        onFailure(error.message?.takeIf { it.isNotBlank() && it != "closed" } ?: "Connection lost")
                        return@launch
                    }
                    delay(retryDelayMs(failedAttemptsWithoutProgress))
                } catch (error: Throwable) {
                    onFailure(error.message ?: "Download failed")
                    return@launch
                }
            }
        }

        previous = writers.put(fileName, writer)
        writer.invokeOnCompletion { writers.remove(fileName, writer) }
        writer.start()

        return DesktopDownloadsTaskHandle(job, activeCall)
    }

    actual fun removeFile(localFileUri: String?): Boolean {
        if (localFileUri.isNullOrBlank()) return false
        val file = localFileUri.toLocalFileOrNull() ?: return false
        return runCatching { file.delete() }.getOrDefault(false)
    }

    actual fun removePartialFile(destinationFileName: String): Boolean {
        val tempFile = File(downloadsDir, "$destinationFileName.part")
        if (!tempFile.exists()) return true
        if (runCatching { tempFile.delete() }.getOrDefault(false)) return true
        // Windows keeps a file that is still being written. It goes when its transfer ends.
        val writer = writers[destinationFileName] ?: return false
        writer.invokeOnCompletion { runCatching { tempFile.delete() } }
        return true
    }

    actual fun resolveLocalFileUri(localFileUri: String?, destinationFileName: String): String? {
        localFileUri
            ?.toLocalFileOrNull()
            ?.takeIf { it.exists() }
            ?.let { return it.toURI().toString() }

        val fileName = destinationFileName.trim().takeIf { it.isNotBlank() }
            ?: localFileUri?.toLocalFileOrNull()?.name?.takeIf { it.isNotBlank() }
            ?: return null
        return File(downloadsDir, fileName).takeIf { it.exists() }?.toURI()?.toString()
    }

    actual fun openDownloadsDirectory(): Boolean {
        val selected = playlistDownloadFolder(com.nuvio.app.features.profiles.ProfileRepository.activeProfileId)
        val directory = if (selected == null) downloadsDir else writableDesktopDownloadFolder(selected)?.toFile() ?: return false
        val desktop = runCatching { Desktop.getDesktop() }.getOrNull()

        if (desktop != null && Desktop.isDesktopSupported() && desktop.isSupported(Desktop.Action.OPEN)) {
            val opened = runCatching { desktop.open(directory) }.isSuccess
            if (opened) return true
        }

        return openDirectoryWithPlatformCommand(directory)
    }

    /** Downloads into [tempFile], resuming from its current length when possible. Returns the total size if known. */
    private suspend fun transferToTempFile(
        request: DownloadPlatformRequest,
        tempFile: File,
        activeCall: AtomicReference<okhttp3.Call?>,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): Long? {
        var resumeFromBytes = tempFile.partialLength()
        var response = sendDownloadRequest(request, resumeFromBytes.takeIf { it > 0L }, activeCall)

        if (resumeFromBytes > 0L && (response.code == 416 ||
                response.code == 206 && response.contentRange()?.start != resumeFromBytes)
        ) {
            response.close()
            resumeFromBytes = 0L
            response = sendDownloadRequest(request, null, activeCall)
        }

        val statusCode = response.code
        val freshRangeEndExclusive = if (statusCode == 206 && resumeFromBytes == 0L) {
            val range = response.contentRange()
            if (range == null || range.start != 0L || range.total == null) {
                response.close()
                error("Download server returned an unusable byte range for a full request")
            }
            range.end + 1L
        } else {
            null
        }
        if (statusCode !in 200..299) {
            response.close()
            if (statusCode == 408 || statusCode == 429 || statusCode in 500..599) {
                throw IOException("Download failed with HTTP $statusCode")
            }
            error("Download failed with HTTP $statusCode")
        }

        val isPartialResume = statusCode == 206 && resumeFromBytes > 0L
        val appendToTemp = isPartialResume
        val startingBytes = if (appendToTemp) resumeFromBytes else 0L
        if (!appendToTemp && tempFile.exists()) {
            tempFile.delete()
        }

        val totalBytes = resolveTotalBytes(
            startingBytes = startingBytes,
            isPartialResume = isPartialResume,
            contentRangeHeader = response.header("Content-Range"),
            contentLength = response.header("Content-Length")?.toLongOrNull(),
        )
        var downloadedBytes = startingBytes
        onProgress(downloadedBytes, totalBytes)
        var lastProgressAtNanos = System.nanoTime()

        checkNotNull(response.body).byteStream().use { input ->
            FileOutputStream(tempFile, appendToTemp).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    currentCoroutineContext().ensureActive()
                    if (read <= 0) break
                    if (freshRangeEndExclusive != null && read > freshRangeEndExclusive - downloadedBytes) {
                        throw IOException("Download server returned more bytes than its Content-Range")
                    }
                    output.write(buffer, 0, read)
                    downloadedBytes += read.toLong()
                    val now = System.nanoTime()
                    if (now - lastProgressAtNanos >= ProgressIntervalNanos) {
                        lastProgressAtNanos = now
                        onProgress(downloadedBytes, totalBytes)
                    }
                }
                output.flush()
            }
        }
        onProgress(downloadedBytes, totalBytes)

        // A server that ends the stream early would otherwise leave a truncated file marked as completed.
        if (totalBytes != null && downloadedBytes < totalBytes) {
            throw IOException("Connection closed after $downloadedBytes of $totalBytes bytes")
        }
        return totalBytes
    }

    private suspend fun sendDownloadRequest(
        request: DownloadPlatformRequest,
        rangeStart: Long?,
        activeCall: AtomicReference<okhttp3.Call?>,
    ): okhttp3.Response {
        val builder = okhttp3.Request.Builder().url(request.sourceUrl)
        request.sourceHeaders.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) {
                builder.header(key, value)
            }
        }
        if (rangeStart != null && rangeStart > 0L) {
            builder.header("Range", "bytes=$rangeStart-")
        }
        val call = desktopDownloadHttpClient.newCall(builder.build())
        activeCall.set(call)
        currentCoroutineContext().ensureActive()
        return call.execute()
    }
}

private fun openDirectoryWithPlatformCommand(directory: File): Boolean {
    val osName = System.getProperty("os.name").orEmpty().lowercase()
    val command = when {
        osName.contains("mac") -> listOf("open", directory.absolutePath)
        osName.contains("win") -> listOf("explorer", directory.absolutePath)
        else -> listOf("xdg-open", directory.absolutePath)
    }
    return runCatching { ProcessBuilder(command).start() }.isSuccess
}

private class DesktopDownloadsTaskHandle(
    private val job: Job,
    private val activeCall: AtomicReference<okhttp3.Call?>,
) : DownloadsTaskHandle {
    override fun cancel() {
        job.cancel()
        // A stalled provider would otherwise keep the file open until the read times out.
        activeCall.get()?.cancel()
    }
}

private const val MaxTransientRetries = 10
private const val ProgressIntervalNanos = 1_000_000_000L
private const val MaxRetryDelayMs = 30_000L

/** 2s, 4s, 8s, 16s, then capped at 30s. */
private fun retryDelayMs(failedAttempts: Int): Long =
    (1_000L shl failedAttempts.coerceIn(1, 5)).coerceAtMost(MaxRetryDelayMs)

private fun File.partialLength(): Long =
    takeIf { it.exists() }?.length()?.coerceAtLeast(0L) ?: 0L

private fun String.toLocalFileOrNull(): File? =
    runCatching {
        if (startsWith("file:")) {
            File(URI(this))
        } else {
            File(this)
        }
    }.getOrNull()

private fun resolveTotalBytes(
    startingBytes: Long,
    isPartialResume: Boolean,
    contentRangeHeader: String?,
    contentLength: Long?,
): Long? {
    parseContentRangeTotal(contentRangeHeader)?.let { return it }
    val normalizedLength = contentLength?.takeIf { it > 0L } ?: return null
    return if (isPartialResume && startingBytes > 0L) {
        startingBytes + normalizedLength
    } else {
        normalizedLength
    }
}

private data class ContentRange(val start: Long, val end: Long, val total: Long?)

private val ContentRangePattern = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

private fun okhttp3.Response.contentRange(): ContentRange? {
    val header = header("Content-Range")?.trim() ?: return null
    val (firstByte, lastByte, totalBytes) = ContentRangePattern.matchEntire(header)?.destructured ?: return null
    val start = firstByte.toLongOrNull() ?: return null
    val end = lastByte.toLongOrNull() ?: return null
    val total = if (totalBytes == "*") null else totalBytes.toLongOrNull() ?: return null
    if (end < start || (total != null && end >= total)) return null
    return ContentRange(start, end, total)
}

private fun parseContentRangeTotal(headerValue: String?): Long? {
    val value = headerValue?.trim().orEmpty()
    if (value.isBlank()) return null
    val slashIndex = value.lastIndexOf('/')
    if (slashIndex == -1 || slashIndex == value.lastIndex) return null
    val totalPart = value.substring(slashIndex + 1).trim()
    if (totalPart == "*") return null
    return totalPart.toLongOrNull()?.takeIf { it > 0L }
}
