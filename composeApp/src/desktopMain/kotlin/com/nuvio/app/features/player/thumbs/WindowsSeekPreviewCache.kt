package com.nuvio.app.features.player.thumbs

import com.nuvio.app.features.livetv.record.WindowsRecordingTools
import com.nuvio.app.features.livetv.record.recordingFileProof
import com.nuvio.app.features.livetv.record.replaceRecordingFileAtomically
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException

internal class WindowsSeekPreviewCache(
    private val root: Path,
    private val executable: (String) -> Path? = WindowsRecordingTools::executable,
) {
    private data class Media(val identity: String, val height: Int, val hdr: Boolean, val transportStream: Boolean)
    private var inspected: Media? = null

    suspend fun load(
        path: String,
        positionMs: Long,
        include4k: Boolean,
        limitBytes: Long,
        current: () -> Boolean,
    ): Result {
        val media = localVideo(path) ?: return Result.Unavailable
        val identity = media.toString() + '\n' + recordingFileProof(media.toFile())
        if (!current()) throw CancellationException("Seek preview retired")
        val details = inspected?.takeIf { it.identity == identity } ?: inspect(media, identity, current)
            ?.also { inspected = it } ?: return Result.Unavailable
        if (!include4k && (details.height > 1088 || details.hdr)) return Result.LargeVideo
        val name = digest("v2\n$identity\n$positionMs") + ".jpg"
        val file = root.resolve(name)
        read(file)?.let { image ->
            runCatching { Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis())) }
            return Result.Image(image)
        }
        val ffmpeg = executable("ffmpeg.exe") ?: return Result.Unavailable
        ensureOwnedCache()
        val scratch = Files.createTempFile(root, "frame-", ".tmp")
        try {
            // A TS input seek can land on a keyframe after the requested time.
            val prerollMs = if (details.transportStream) minOf(positionMs, 10_000L) else 0L
            fun seconds(milliseconds: Long) = String.format(Locale.ROOT, "%.3f", milliseconds / 1000.0)
            val result = WindowsRecordingTools.run(ffmpeg, listOf(
                "-hide_banner", "-loglevel", "error", "-nostdin", "-threads", "1",
                "-protocol_whitelist", "file", "-format_whitelist", FORMATS,
                "-ss", seconds(positionMs - prerollMs), "-i", media.toString(), "-ss", seconds(prerollMs),
                "-map", "0:V:0", "-frames:v", "1", "-an", "-sn", "-dn",
                "-filter_threads", "1", "-vf", "scale=240:136:force_original_aspect_ratio=decrease:force_divisible_by=2",
                "-c:v", "mjpeg", "-threads", "1", "-q:v", "4", "-f", "image2", "-update", "1", "-y", scratch.toString(),
            ), root, 4_000, current)
            if (result.exitCode != 0 || !current() || identity != media.toString() + '\n' + recordingFileProof(media.toFile())) {
                return Result.Unavailable
            }
            val image = read(scratch) ?: return Result.Unavailable
            trim(limitBytes - image.size, reserveEntry = true)
            if (current()) replaceRecordingFileAtomically(scratch.toFile(), file.toFile())
            return Result.Image(image)
        } finally {
            Files.deleteIfExists(scratch)
        }
    }

    private suspend fun inspect(media: Path, identity: String, current: () -> Boolean): Media? {
        val ffprobe = executable("ffprobe.exe") ?: return null
        ensureOwnedCache()
        val status = WindowsRecordingTools.run(ffprobe, listOf(
            "-v", "error", "-protocol_whitelist", "file", "-format_whitelist", FORMATS,
            "-select_streams", "V:0", "-show_entries", "stream=height,color_transfer:format=format_name",
            "-of", "default=nw=1", media.toString(),
        ), root, 3_000, current, capture = 2_048)
        if (status.exitCode != 0) return null
        val fields = status.output.lineSequence().mapNotNull { line ->
            line.indexOf('=').takeIf { it > 0 }?.let { line.substring(0, it) to line.substring(it + 1).trim() }
        }.toMap()
        val height = fields["height"]?.toIntOrNull()?.takeIf { it in 1..4_320 } ?: return null
        return Media(identity, height, fields["color_transfer"] in setOf("smpte2084", "arib-std-b67"), fields["format_name"] == "mpegts")
    }

    fun savedBytes(): Long = entries().sumOf { Files.size(it) }

    fun clear() {
        (entries() + scratchFiles()).forEach { Files.deleteIfExists(it) }
    }

    fun trim(limitBytes: Long, reserveEntry: Boolean = false) {
        val files = entries()
            .map { Triple(it, Files.size(it), Files.getLastModifiedTime(it, LinkOption.NOFOLLOW_LINKS)) }
            .sortedBy { it.third }
        var bytes = files.sumOf { it.second }
        var count = files.size
        for ((file, size, _) in files) {
            if (bytes <= limitBytes && count <= MAX_ENTRIES - if (reserveEntry) 1 else 0) break
            if (Files.deleteIfExists(file)) {
                bytes -= size
                count--
            }
        }
    }

    private fun ensureOwnedCache() {
        Files.createDirectories(root)
        if (root.toRealPath() != root) throw IOException("Seek preview cache is not local")
    }

    private fun entries(): List<Path> = cacheFiles { CACHE_NAME.matches(it) }
    private fun scratchFiles(): List<Path> = cacheFiles { it.startsWith("frame-") && it.endsWith(".tmp") }

    private fun cacheFiles(match: (String) -> Boolean): List<Path> {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) || root.toRealPath() != root) return emptyList()
        return Files.list(root).use { files ->
            files.filter { match(it.fileName.toString()) && Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.toList()
        }
    }

    private fun read(file: Path): ByteArray? {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) !in 4L..MAX_FRAME_BYTES) return null
        val bytes = Files.newInputStream(file).use { it.readNBytes(MAX_FRAME_BYTES + 1) }
        if (bytes.size !in 4..MAX_FRAME_BYTES) return null
        val bounds = bytes.size
        return bytes.takeIf {
            it[0] == 0xff.toByte() && it[1] == 0xd8.toByte() &&
                it[bounds - 2] == 0xff.toByte() && it[bounds - 1] == 0xd9.toByte()
        }
    }

    sealed interface Result {
        data class Image(val bytes: ByteArray) : Result
        data object LargeVideo : Result
        data object Unavailable : Result
    }

    companion object {
        private const val FORMATS = "mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,mpegts,mpeg,avi,flv,asf"
        private const val MAX_FRAME_BYTES = 80 * 1024
        private const val MAX_ENTRIES = 4096
        private val CACHE_NAME = Regex("[0-9a-f]{64}\\.jpg")
        private val DRIVE_ROOT = Regex("[A-Za-z]:\\\\")
        private val FILE_EXTENSION = setOf("mp4", "m4v", "mkv", "webm", "mov", "3gp", "ts", "mts", "m2ts", "mpg", "mpeg", "avi", "flv", "wmv", "asf")

        private fun digest(value: String) =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

        fun localVideo(raw: String): Path? = runCatching {
            val path = if (raw.startsWith("file:", ignoreCase = true)) {
                val uri = URI(raw)
                if (uri.rawAuthority != null || uri.rawQuery != null || uri.rawFragment != null) return null
                Path.of(uri)
            } else Path.of(raw)
            val drive = path.root?.toString()?.takeIf(DRIVE_ROOT::matches) ?: return null
            val driveType = Kernel32.INSTANCE.GetDriveType(drive)
            if (driveType != WinBase.DRIVE_REMOVABLE && driveType != WinBase.DRIVE_FIXED) return null
            val normalized = path.normalize()
            if (normalized.fileName.toString().substringAfterLast('.').lowercase() !in FILE_EXTENSION) return null
            var component = normalized.root
            for (part in normalized) {
                component = component.resolve(part)
                val flags = Kernel32.INSTANCE.GetFileAttributes(component.toString())
                if (flags == WinBase.INVALID_FILE_ATTRIBUTES || flags and WinNT.FILE_ATTRIBUTE_REPARSE_POINT != 0) return null
            }
            normalized.takeIf { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) && it.toRealPath() == it }
        }.getOrNull()
    }
}
