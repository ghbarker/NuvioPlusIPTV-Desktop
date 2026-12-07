package com.nuvio.app.features.livetv.record

import com.nuvio.app.core.storage.DesktopStorage
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal actual object RecordingCommercialPlatform {
    actual fun available() = WindowsRecordingTools.executable("comskip.exe") != null
    actual fun supports(recording: LiveTvRecording) = RecordingCommercialFiles.supports(recording)
    actual fun environmentReady() = RecordingOptimizationPlatform.foreground.value

    actual suspend fun markers(recording: LiveTvRecording, current: () -> Boolean): List<CommercialBreak> =
        withContext(Dispatchers.IO) { RecordingCommercialFiles.markers(recording, current) }

    actual suspend fun scan(
        recording: LiveTvRecording, current: () -> Boolean, progress: (Int) -> Unit,
    ): RecordingCommercialPublication = withContext(Dispatchers.IO) {
        val tool = checkNotNull(WindowsRecordingTools.executable("comskip.exe")) { "Windows commercial detector is missing" }
        val admitted = { current() && environmentReady() }
        val input = RecordingCommercialFiles.input(recording, admitted)
        val edl = WindowsCommercialScanner.scan(tool, input.media, (recording.durationSec * 1000).toLong(), admitted)
        currentCoroutineContext().ensureActive()
        progress(99)
        RecordingCommercialFiles.publication(recording, input, edl, admitted)
    }

    actual suspend fun commit(
        recording: LiveTvRecording, publication: RecordingCommercialPublication, current: () -> Boolean,
    ): Boolean = withContext(Dispatchers.IO) { RecordingCommercialFiles.commit(recording, publication, current) }
}

internal object WindowsCommercialScanner {
    private const val MIN_FREE_BYTES = 64L * 1024 * 1024
    private const val MAX_SCRATCH_BYTES = 16L * 1024 * 1024

    suspend fun scan(tool: Path, media: File, durationMs: Long, current: () -> Boolean): String {
        val mediaProof = recordingFileProof(media)
        val parent = Files.createDirectories(DesktopStorage.cacheDir.resolve("commercial-scans").toAbsolutePath().normalize())
        check(parent.toRealPath() == parent && parent.toFile().usableSpace >= MIN_FREE_BYTES)
        val work = Files.createTempDirectory(parent, "scan-")
        val ownership = directoryIdentity(work)
        try {
            // Comskip opens only the managed recording and writes its output in this unique work directory.
            Files.writeString(work.resolve("comskip.ini"),
                "output_edl=1\nedl_skip_field=0\nedl_offset=0\noutput_default=1\nverbose=0\n")
            val status = WindowsRecordingTools.run(
                tool, listOf("--threads=2", "--ini=comskip.ini", "--output=.", media.absolutePath),
                work, RecordingCommercialScanProof.budgetMs(durationMs), current, tick = {
                    check(directoryIdentity(work) == ownership && work.toFile().usableSpace >= MIN_FREE_BYTES)
                    scratchFiles(work)
                },
            )
            check(status.exitCode == 0 && current() && recordingFileProof(media) == mediaProof)
            check(directoryIdentity(work) == ownership)
            scratchFiles(work)
            val stem = media.nameWithoutExtension
            val summary = readSmall(work.resolve("$stem.txt"), RecordingCommercialMetadata.MAX_INFO_BYTES)
                .lineSequence().first()
            val sidecar = work.resolve("$stem.edl")
            val edl = if (Files.exists(sidecar, LinkOption.NOFOLLOW_LINKS))
                readSmall(sidecar, RecordingCommercials.MAX_EDL_BYTES) else ""
            return RecordingCommercialScanProof.verified(summary, edl, durationMs)
        } finally {
            // Child retirement precedes cleanup. Leave any replaced workspace or unexpected links alone.
            runCatching {
                check(directoryIdentity(work) == ownership)
                for (file in scratchFiles(work, checkBounds = false)) {
                    check(directoryIdentity(work) == ownership)
                    recordingFileProof(file.toFile())
                    Files.delete(file)
                }
                check(directoryIdentity(work) == ownership)
                Files.delete(work)
            }
        }
    }

    private fun directoryIdentity(dir: Path): Pair<Any?, java.nio.file.attribute.FileTime> {
        val attributes = Files.readAttributes(dir, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        check(attributes.isDirectory && dir.toRealPath() == dir)
        return attributes.fileKey() to attributes.creationTime()
    }

    private fun scratchFiles(dir: Path, checkBounds: Boolean = true): List<Path> {
        val files = Files.list(dir).use { it.limit(33).toList() }
        check(files.size <= 32)
        var bytes = 0L
        for (file in files) {
            recordingFileProof(file.toFile())
            bytes += Files.size(file)
            if (checkBounds) check(bytes <= MAX_SCRATCH_BYTES) { "Commercial scan scratch exceeds its bound" }
        }
        return files
    }

    private fun readSmall(file: Path, limit: Int): String {
        val proof = recordingFileProof(file.toFile())
        val bytes = Files.newInputStream(file).use { it.readNBytes(limit + 1) }
        check(bytes.size <= limit && proof == recordingFileProof(file.toFile()))
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }
}
