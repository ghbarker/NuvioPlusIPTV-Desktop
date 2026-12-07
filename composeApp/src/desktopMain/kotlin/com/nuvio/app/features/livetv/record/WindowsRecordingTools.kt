package com.nuvio.app.features.livetv.record

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private fun attributes(path: Path) =
    Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)

internal fun recordingFileProof(file: File): String {
    val path = file.toPath().toAbsolutePath().normalize()
    val attr = attributes(path)
    check(attr.isRegularFile && path.toRealPath() == path) { "Recording file is not a regular owned file" }
    return "${attr.fileKey()}:${attr.creationTime()}:${attr.size()}:${attr.lastModifiedTime()}"
}

internal fun replaceRecordingFileAtomically(from: File, to: File) {
    Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

/** Executes only tools bundled in the Compose application resources, using a fixed executable and an argument vector. */
internal object WindowsRecordingTools {
    fun executable(name: String): Path? {
        val root = System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }
            ?: return null
        return runCatching {
            val tool = Path.of(root).toAbsolutePath().normalize().resolve("recording-tools").resolve(name)
            tool.takeIf { attributes(it).isRegularFile && it.toRealPath() == it }
        }.getOrNull()
    }

    data class Result(val exitCode: Int, val output: String)

    suspend fun run(
        tool: Path,
        args: List<String>,
        work: Path,
        budgetMs: Long,
        current: () -> Boolean,
        capture: Int = 0,
        tick: () -> Unit = {},
        onProgressLine: ((String) -> Unit)? = null,
    ): Result = coroutineScope {
        ensureActive()
        if (!current()) throw CancellationException("Recording work is no longer current")
        val process = ProcessBuilder(listOf(tool.toString()) + args)
            .directory(work.toFile())
            .redirectOutput(if (capture > 0 || onProgressLine != null) ProcessBuilder.Redirect.PIPE else ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        try {
            process.outputStream.close()
            val output = async(Dispatchers.IO) {
                if (onProgressLine != null) {
                    process.inputStream.bufferedReader().useLines { lines -> lines.forEach(onProgressLine) }
                    return@async ""
                }
                if (capture == 0) return@async ""
                process.inputStream.use { input ->
                    val content = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        check(content.size() + count <= capture) { "Recording tool response is too large" }
                        content.write(buffer, 0, count)
                    }
                    content.toString(Charsets.UTF_8)
                }
            }
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMs)
            while (process.isAlive) {
                ensureActive()
                if (!current()) throw CancellationException("Recording work is no longer current")
                check(System.nanoTime() < deadline) { "Recording tool timed out" }
                tick()
                delay(150)
            }
            if (!current()) throw CancellationException("Recording work is no longer current")
            Result(process.exitValue(), output.await())
        } finally {
            // Keep the owner's storage lease until this exact child has finished touching the files.
            withContext(NonCancellable + Dispatchers.IO) {
                if (process.isAlive) process.destroyForcibly()
                process.waitFor()
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
            }
        }
    }
}
