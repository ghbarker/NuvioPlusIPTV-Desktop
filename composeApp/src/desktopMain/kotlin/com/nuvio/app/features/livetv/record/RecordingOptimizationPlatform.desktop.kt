package com.nuvio.app.features.livetv.record

import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.features.livetv.data.optString
import com.nuvio.app.features.livetv.data.parseObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs

internal actual object RecordingOptimizationPlatform {
    actual val foreground: StateFlow<Boolean> = AppForegroundMonitor.events()
        .map { it == AppVisibility.Foreground }
        .stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Default), SharingStarted.Eagerly, false)

    actual fun unavailableReason(): String? =
        if (WindowsRecordingTools.executable("ffmpeg.exe") == null || WindowsRecordingTools.executable("ffprobe.exe") == null)
            "This build does not include the Windows HEVC recording tools"
        else null

    actual suspend fun convert(recording: LiveTvRecording, progress: (Int) -> Unit): RecordingOptimizationState =
        withContext(Dispatchers.IO) {
            val encoder = WindowsRecordingTools.executable("ffmpeg.exe") ?: return@withContext skipped()
            val inspector = WindowsRecordingTools.executable("ffprobe.exe") ?: return@withContext skipped()
            val owns = { RecordingPlatform.ownsRecordingDirectory(recording.dir, recording.id) }
            check(owns() && recording.status == RecordingStatus.DONE) { "Recording folder changed" }
            val directory = File(recording.dir).canonicalFile
            check(directory.toPath().toRealPath() == directory.toPath() && owns())
            val transaction = RecordingOptimizationCommit()
            if (transaction.recover(recording)) return@withContext completed()

            check(RecordingCommercialMetadata.sidecarName(recording.fileName) != null) { "Unsupported recording file" }
            val source = File(directory, recording.fileName)
            check(source.parentFile == directory)
            val proof = recordingFileProof(source)
            val bytes = source.length()
            val modified = source.lastModified()
            if (directory.usableSpace - (256L shl 20) < bytes)
                return@withContext skipped("Not enough temporary space; the original recording was kept")

            val original = transaction.readInfo(directory)
            val saved = LiveTvRecording.fromJson(parseObject(original), recording.dir)
            check(saved?.id == recording.id && saved.startedAtMs == recording.startedAtMs &&
                saved.fileName == recording.fileName && saved.status == RecordingStatus.DONE)
            val current = { owns() && RecordingOptimization.canRun() }
            val part = File(directory, "hevc-${UUID.randomUUID()}.part.mp4")
            var prepared: RecordingOptimizationCommit.Prepared? = null
            try {
                val result = WindowsHevcEncoding.transcode(encoder, inspector, source.toPath(), part.toPath(), current, progress)
                if (result != null) return@withContext skipped(result)
                ensureActive()
                if (!current()) throw CancellationException("Playback or recording started")
                check(recordingFileProof(source) == proof) { "Recording changed during conversion" }
                val ready = transaction.prepare(recording, source, part, original, bytes, modified).also { prepared = it }
                val caller = coroutineContext[Job]
                withContext(NonCancellable) {
                    withContext(Dispatchers.Main.immediate) {
                        if (caller?.isActive != true || !current()) throw CancellationException("Playback or recording started")
                        check(LiveTvRecorder.optimized(recording, ready.media.name, ready.bytes) {
                            check(recordingFileProof(source) == proof)
                            transaction.commit(ready)
                        }) { "Recording changed during conversion" }
                    }
                    transaction.recover(recording)
                }
                completed()
            } finally {
                if (owns()) {
                    part.delete()
                    prepared?.let(transaction::discard)
                }
            }
        }

    private fun completed() = RecordingOptimizationState("DONE", 100, "Converted to HEVC")
    private fun skipped(message: String = unavailableReason() ?: "Recording conversion is unavailable") =
        RecordingOptimizationState("SKIPPED", message = message)
}

/** Null indicates a smaller file with a complete, compatible presentation timeline. */
internal object WindowsHevcEncoding {
    private data class Media(val seconds: Double, val streams: List<JsonObject>) {
        val video: JsonObject? get() = streams.singleOrNull { it.optString("codec_type") == "video" }
    }

    private val geometry = listOf("width", "height", "sample_aspect_ratio", "pix_fmt", "r_frame_rate", "field_order")
    private val color = listOf("color_range", "color_space", "color_transfer", "color_primaries")
    private const val localRecordingFormats = "mpegts,mov,matroska,avi,mpeg"

    suspend fun transcode(
        encoder: Path, inspector: Path, source: Path, output: Path,
        current: () -> Boolean, progress: (Int) -> Unit,
    ): String? {
        check(source.parent == output.parent && !Files.exists(output, LinkOption.NOFOLLOW_LINKS))
        val before = inspect(inspector, source, current) ?: return "The original recording could not be inspected"
        val video = before.video ?: return "Conversion needs a recording with one video track"
        if (video.optString("codec_name") == "hevc") return "The recording is already HEVC"
        if (video.optString("color_transfer") in setOf("smpte2084", "arib-std-b67") ||
            video.optString("field_order") !in setOf("progressive", "unknown", "") ||
            video.optString("closed_captions") == "1" ||
            before.streams.any { it.optString("codec_type") !in setOf("video", "audio", "subtitle") })
            return "Conversion could not preserve the original recording's video or tracks"

        val encoded = WindowsRecordingTools.run(
            encoder, listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-n", "-xerror",
                "-protocol_whitelist", "file", "-format_whitelist", localRecordingFormats, "-i", source.toString(), "-map", "0", "-map_metadata", "0",
                "-c", "copy", "-c:v", "libx265", "-preset", "fast", "-crf", "24",
                "-x265-params", "pools=2:frame-threads=2:log-level=error", "-tag:v", "hvc1",
                "-fps_mode", "passthrough", "-stats_period", "1", "-progress", "pipe:1", "-nostats", "-movflags", "+faststart",
                "-f", "mp4", output.toString()),
            source.parent, (before.seconds * 12_000).toLong().coerceIn(5 * 60_000L, 24 * 60 * 60_000L),
            current, tick = {
                check(source.toFile().usableSpace >= (128L shl 20)) { "Not enough temporary space" }
            }, onProgressLine = { line ->
                if (line.startsWith("out_time_us=")) line.substringAfter('=').toLongOrNull()?.let { micros ->
                    progress((micros / (before.seconds * 10_000)).toInt().coerceIn(0, 99))
                }
            },
        )
        if (encoded.exitCode != 0 || !Files.isRegularFile(output, LinkOption.NOFOLLOW_LINKS))
            return "Conversion could not preserve the original recording"
        val bytes = Files.size(output)
        if (bytes <= 0 || bytes >= Files.size(source)) return "The converted file did not save space"
        val after = inspect(inspector, output, current) ?: return "The converted recording could not be verified"
        val converted = after.video ?: return "The converted recording could not be verified"
        val sameVideo = converted.optString("codec_name") == "hevc" && geometry.all {
            video.optString(it).ifBlank { "unknown" } == converted.optString(it).ifBlank { "unknown" }
        } && color.all {
            // MP4 can state the source's implicit default explicitly.
            video.optString(it) in setOf("", "unknown", "unspecified") || video.optString(it) == converted.optString(it)
        }
        val originalTracks = before.streams.filter { it !== video }.map(::trackIdentity)
        val convertedTracks = after.streams.filter { it !== converted }.map(::trackIdentity)
        val similarDuration = abs(before.seconds - after.seconds) <= minOf(2.0, before.seconds * 0.03).coerceAtLeast(0.5)
        if (!sameVideo || originalTracks != convertedTracks || !similarDuration)
            return "The converted recording did not preserve the original tracks or timeline"
        val decoded = WindowsRecordingTools.run(
            encoder, listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-xerror",
                "-protocol_whitelist", "file", "-i", output.toString(), "-t", "2", "-map", "0:v:0", "-f", "null", "-"),
            source.parent, 60_000L, current,
        )
        return if (decoded.exitCode == 0) null else "The converted recording did not decode"
    }

    private fun trackIdentity(track: JsonObject): List<String> =
        listOf("codec_type", "codec_name", "channels", "sample_rate").map { track.optString(it) }

    private suspend fun inspect(probe: Path, media: Path, current: () -> Boolean): Media? {
        val result = WindowsRecordingTools.run(probe,
            listOf("-v", "error", "-protocol_whitelist", "file", "-format_whitelist", localRecordingFormats,
                "-show_streams", "-show_format", "-of", "json", media.toString()),
            media.parent, 60_000L, current, capture = 512 * 1024)
        if (result.exitCode != 0) return null
        return runCatching {
            val info = parseObject(result.output)
            val duration = info["format"]?.jsonObject?.optString("duration")?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it > 0 } ?: return null
            val streams = info["streams"]?.jsonArray?.map { it.jsonObject } ?: return null
            Media(duration, streams)
        }.getOrNull()
    }
}
