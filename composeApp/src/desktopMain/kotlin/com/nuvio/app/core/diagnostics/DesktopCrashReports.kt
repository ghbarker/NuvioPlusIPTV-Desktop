package com.nuvio.app.core.diagnostics

import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.desktop.DesktopHostOs
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.Collections
import java.util.IdentityHashMap

/** Local diagnostics for the Windows Crash Report dialog. Nothing here is sent or backed up. */
internal object DesktopCrashReports {
    val supported: Boolean get() = DesktopHostOs.current == DesktopHostOs.WINDOWS
    @Volatile private var store: DesktopCrashReportStore? = null

    @Synchronized
    fun install() {
        if (!supported || store != null) return
        val reports = runCatching { DesktopCrashReportStore(DesktopStorage.cacheDir.resolve("crash-reports")) }.getOrNull()
            ?: return
        if (runCatching { installHandler(reports) }.isFailure) return
        store = reports
        runCatching {
            reports.startSession(System.currentTimeMillis())?.let { session ->
                try {
                    Runtime.getRuntime().addShutdownHook(Thread({ runCatching { session.close() } }, "nuvio-crash-report"))
                } catch (failure: Exception) {
                    session.close()
                    throw failure
                }
            }
        }
    }

    private fun installHandler(reports: DesktopCrashReportStore) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (error !is ThreadDeath) runCatching { reports.saveException(exceptionReport(thread, error)) }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else if (error !is ThreadDeath) {
                System.err.println("Uncaught JVM exception on thread ${thread.threadId()}. See Crash Report for details.")
            }
        }
    }

    private fun exceptionReport(thread: Thread, error: Throwable): String = buildString {
        val runtime = Runtime.getRuntime()
        appendLine("SAVED WINDOWS JVM EXCEPTION")
        appendLine("When: ${Instant.now()}")
        appendLine("Build: ${AppVersionConfig.VERSION_NAME} (${AppVersionConfig.VERSION_CODE})")
        appendLine("Thread ID: ${thread.threadId()}")
        appendLine("Java heap: ${(runtime.totalMemory() - runtime.freeMemory()) / MIB} MiB used; ${runtime.maxMemory() / MIB} MiB limit")
        appendLine("Exception messages and source paths are omitted.")
        append(windowsCrashFrames(error))
    }

    fun load(): String? = store?.load()
}

/** A single Windows process owns the session marker, even when several app windows are launched. */
internal class DesktopCrashReportStore(private val directory: Path) {
    @Synchronized
    fun saveException(report: String) = write("exception.txt", report)

    @Synchronized
    fun load(): String? = listOfNotNull(read("exception.txt"), read("interrupted-session.txt"))
        .joinToString("\n\n---\n\n").ifBlank { null }

    fun startSession(startedAtMs: Long): AutoCloseable? {
        prepareDirectory()
        val channel = FileChannel.open(directory.resolve("session.lock"), StandardOpenOption.CREATE,
            StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)
        try {
            val lock = runCatching { channel.tryLock() }.getOrNull()
            if (lock == null) {
                channel.close()
                return null
            }
            read("running-session.txt")?.toLongOrNull()?.takeIf { it > 0L }?.let { started ->
                write("interrupted-session.txt", buildString {
                    appendLine("PREVIOUS WINDOWS SESSION")
                    appendLine("Started: ${Instant.ofEpochMilli(started)}")
                    appendLine("The previous session ended without recording a normal shutdown.")
                    appendLine("Windows exit cause and memory usage at exit are unavailable.")
                })
            }
            write("running-session.txt", startedAtMs.toString())
            return AutoCloseable {
                channel.use {
                    if (lock.isValid) Files.deleteIfExists(directory.resolve("running-session.txt"))
                }
            }
        } catch (failure: Throwable) {
            runCatching { channel.close() }
            throw failure
        }
    }

    private fun prepareDirectory() {
        Files.createDirectories(directory)
        check(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS))
    }

    private fun read(name: String): String? = runCatching {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return null
        Files.newInputStream(directory.resolve(name), LinkOption.NOFOLLOW_LINKS).use { input ->
            val bytes = input.readNBytes(MAX_REPORT_CHARS * 4 + 1)
            check(bytes.size <= MAX_REPORT_CHARS * 4)
            bytes.toString(Charsets.UTF_8).take(MAX_REPORT_CHARS)
        }
    }.getOrNull()

    private fun write(name: String, value: String) {
        prepareDirectory()
        val temp = Files.createTempFile(directory, "$name-", ".tmp")
        try {
            Files.writeString(temp, value.take(MAX_REPORT_CHARS), StandardOpenOption.WRITE, StandardOpenOption.SYNC)
            Files.move(temp, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

/** Do not format a throwable or frame with toString: messages and file names may contain user data. */
internal fun windowsCrashFrames(error: Throwable): String = buildString {
    val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
    fun appendError(current: Throwable, label: String, depth: Int) {
        if (depth >= 8 || length >= MAX_REPORT_CHARS || !seen.add(current)) return
        appendLine(label + current.javaClass.name.crashIdentifier())
        val frames = current.stackTrace
        for (i in 0 until minOf(frames.size, 32)) {
            if (length >= MAX_REPORT_CHARS) break
            val frame = frames[i]
            appendLine("  at ${frame.className.crashIdentifier()}.${frame.methodName.crashIdentifier()} (line ${frame.lineNumber})")
        }
        if (frames.size > 32) appendLine("  (remaining frames omitted)")
        current.suppressed.take(2).forEach { appendError(it, "Suppressed: ", depth + 1) }
        current.cause?.let { appendError(it, "Caused by: ", depth + 1) }
    }
    appendError(error, "", 0)
}.take(MAX_REPORT_CHARS)

private fun String.crashIdentifier() = takeIf { CRASH_IDENTIFIER.matches(it) } ?: "[omitted]"

private val CRASH_IDENTIFIER = Regex("[A-Za-z0-9_.$<>-]{1,180}")
private const val MAX_REPORT_CHARS = 24_000
private const val MIB = 1024L * 1024L
