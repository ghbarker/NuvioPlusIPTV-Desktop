package com.nuvio.app.features.player.thumbs

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.livetv.record.WindowsRecordingTools
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image

actual object SeekThumbsPlatform {
    actual val supported: Boolean by lazy {
        System.getProperty("os.name").startsWith("Windows") &&
            WindowsRecordingTools.executable("ffmpeg.exe") != null &&
            WindowsRecordingTools.executable("ffprobe.exe") != null
    }

    private data class Session(val path: String, val key: String, val durationMs: Long, val include4k: Boolean) {
        fun bucket(position: Long): Long {
            val interval = (durationMs / 300L).coerceIn(10_000L, 60_000L) / 1000L * 1000L
            return position.coerceIn(0L, (durationMs - 1L).coerceAtLeast(0L)) / interval * interval
        }
    }

    private data class Request(val session: Session, val bucket: Long, val generation: Long)
    private data class Picture(val request: Request, val image: ImageBitmap, val dataUri: String)

    private val lock = Any()
    private val disk = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = MutableStateFlow<Request?>(null)
    private val preferences by lazy { DesktopStorage.store("windows_seek_thumbnails") }
    private val cache by lazy { WindowsSeekPreviewCache(DesktopStorage.cacheDir.resolve("seek-thumbnails").toAbsolutePath().normalize()) }
    private val values by lazy {
        MutableStateFlow(SeekThumbValues(
            enabled = preferences.rawGet("enabled").toBoolean(),
            include4k = preferences.rawGet("include_4k").toBoolean(),
            storageMb = preferences.rawGet("storage_mb")?.toIntOrNull()?.takeIf(SEEK_THUMB_STORAGE_CHOICES::contains) ?: 50,
        ))
    }
    private val settingsFlow by lazy { values.asStateFlow() }
    actual val settings: StateFlow<SeekThumbValues> get() = settingsFlow

    private val revisions = MutableStateFlow(0)
    actual val version: StateFlow<Int> = revisions.asStateFlow()
    private val status = MutableStateFlow<String?>(null)
    actual val message: StateFlow<String?> = status.asStateFlow()

    private var session: Session? = null
    private var picture: Picture? = null
    private var generation = 0L
    @Volatile private var pendingClear = false

    init {
        scope.launch {
            requests.collectLatest { request ->
                if (request == null) return@collectLatest
                // Fast drag moves get coalesced before a decoder starts.
                delay(180L)
                val result = try {
                    disk.withLock {
                        cache.load(request.session.path, request.bucket, request.session.include4k, storageLimit()) {
                            requests.value == request && !pendingClear
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    WindowsSeekPreviewCache.Result.Unavailable
                }
                val decoded = (result as? WindowsSeekPreviewCache.Result.Image)?.let { frame ->
                    runCatching {
                        val image = Image.makeFromEncoded(frame.bytes).use {
                            check(it.width in 1..240 && it.height in 1..136)
                            Bitmap.makeFromImage(it).asComposeImageBitmap()
                        }
                        Picture(request, image, "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(frame.bytes))
                    }.getOrNull()
                }
                synchronized(lock) {
                    if (requests.value == request) {
                        picture = decoded
                        status.value = when {
                            decoded != null -> null
                            result == WindowsSeekPreviewCache.Result.LargeVideo -> SeekThumbMessages.FOUR_K_OFF
                            else -> NO_FRAME
                        }
                        revisions.value++
                    }
                }
            }
        }
    }

    actual fun updateSettings(change: (SeekThumbValues) -> SeekThumbValues) {
        synchronized(lock) {
            val before = values.value
            val updated = change(before)
            val next = updated.copy(
                whenToMake = SeekThumbWhen.SEEKING,
                storageMb = updated.storageMb.takeIf(SEEK_THUMB_STORAGE_CHOICES::contains) ?: 50,
                lastLowMemoryAt = 0L,
            )
            if (next == before) return
            preferences.updateRaw { raw ->
                raw["enabled"] = next.enabled.toString()
                raw["include_4k"] = next.include4k.toString()
                raw["storage_mb"] = next.storageMb.toString()
            }
            values.value = next
            if (next.enabled != before.enabled || next.include4k != before.include4k) reset(null)
            if (next.storageMb < before.storageMb) {
                scope.launch { disk.withLock { runCatching { cache.trim(storageLimit()) } } }
            }
        }
    }

    actual fun isLowMemoryDevice(): Boolean = false
    private fun storageLimit() = values.value.storageMb.toLong() * 1024L * 1024L

    actual fun open(source: SeekThumbSource, durationMs: Long, videoHeight: Int, playback: SeekThumbPlayback) =
        synchronized(lock) {
            val settings = values.value
            if (!supported || !settings.enabled || durationMs <= 0L) {
                reset(null)
                return@synchronized
            }
            if (source !is SeekThumbSource.Local) {
                reset("Seek previews are available for local downloads and recordings")
                return@synchronized
            }
            if (!settings.include4k && videoHeight > 1088) {
                reset(SeekThumbMessages.FOUR_K_OFF)
                return@synchronized
            }
            val current = session
            if (current?.key == source.key && current.path == source.path && current.include4k == settings.include4k) return@synchronized
            reset(null)
            session = Session(source.path, source.key, durationMs, settings.include4k)
        }

    actual fun unsupported(reason: String) = synchronized(lock) { reset(reason) }

    actual fun close() = synchronized(lock) { reset(null) }

    private fun reset(reason: String?) {
        session = null
        if (requests.value != null || picture != null) {
            requests.value = null
            picture = null
            revisions.value++
        }
        status.value = reason
    }

    actual fun want(positionMs: Long) {
        synchronized(lock) {
            val current = session ?: return
            val bucket = current.bucket(positionMs)
            if (requests.value?.bucket == bucket) return
            picture = null
            status.value = SeekThumbMessages.MAKING
            requests.value = Request(current, bucket, ++generation)
        }
    }

    internal fun stopSeeking() {
        synchronized(lock) {
            if (requests.value == null) return
            requests.value = null
            status.value = null
            picture = null
        }
    }

    private fun pictureAt(positionMs: Long) = synchronized(lock) {
        picture?.takeIf { found ->
            val current = session
            current != null && found.request.session == current && found.request.bucket == current.bucket(positionMs)
        }
    }

    actual fun frame(positionMs: Long): ImageBitmap? = pictureAt(positionMs)?.image
    internal fun nativeFrame(positionMs: Long): String? = pictureAt(positionMs)?.dataUri

    actual fun savedBytes(): Long = if (pendingClear) 0 else cache.savedBytes()

    actual fun clearAll() {
        synchronized(lock) {
            pendingClear = true
            stopSeeking()
            revisions.value++
        }
        scope.launch {
            try {
                disk.withLock { cache.clear() }
            } finally {
                pendingClear = false
            }
        }
    }

    private const val NO_FRAME = "No seek preview for this video"
}
