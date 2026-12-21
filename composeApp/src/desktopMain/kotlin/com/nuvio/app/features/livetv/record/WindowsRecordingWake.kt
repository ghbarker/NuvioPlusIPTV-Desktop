/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record

import com.nuvio.app.core.storage.DesktopStorage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One per-user Windows task for the next recording. The persisted Live TV
 * schedule remains authoritative, including pre-roll, retries and catch-up. */
internal class WindowsRecordingWake(
    private val marker: Path,
    private val account: String,
    private val apply: (String?, Long) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    companion object {
        const val PREFIX = "--recording-wake="
        const val LEAD = 30_000L
        private fun fingerprint(value: String) = UUID.nameUUIDFromBytes(value.toByteArray()).toString()

        val installed by lazy {
            if (!System.getProperty("os.name").startsWith("Windows")) return@lazy null
            val exe = System.getProperty("jpackage.app-path")?.let(::File)
                ?.takeIf { it.isAbsolute && it.isFile && it.name.equals("Nuvio Plus IPTV.exe", true) }
                ?: return@lazy null
            val root = DesktopStorage.appDataDir
            val scope = fingerprint(root.toAbsolutePath().normalize().toString())
            WindowsRecordingWake(root.resolve("next-recording.wake"), DesktopStorage.accounts.currentId,
                { argument, due -> runTask(scope, exe, argument, due) })
        }

        private fun runTask(scope: String, exe: File, argument: String?, at: Long): Boolean {
            val shell = File(System.getenv("SystemRoot"), "System32/WindowsPowerShell/v1.0/powershell.exe")
            val script = checkNotNull(WindowsRecordingWake::class.java.getResourceAsStream("/recording/recording-task.ps1"))
                .bufferedReader().use { it.readText() }
            // No interpolation into the script. Only the launcher, an opaque wake identifier
            // and a UTC time leave this process. Never store a playlist or login in a task.
            val builder = ProcessBuilder(shell.absolutePath, "-WindowStyle", "Hidden", "-NoProfile",
                "-NonInteractive", "-Command", script)
            builder.environment().apply {
                put("NUVIO_DVR_SCOPE", scope)
                put("NUVIO_DVR_MODE", if (argument == null) "remove" else "set")
                put("NUVIO_DVR_APP", exe.absolutePath)
                put("NUVIO_DVR_WAKE", argument.orEmpty())
                put("NUVIO_DVR_UTC", (at / 1000).toString())
            }
            val process = builder.redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            return try {
                process.waitFor(7, TimeUnit.SECONDS) && process.exitValue() == 0
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        }
    }

    private val worker = ScheduledThreadPoolExecutor(1) { job ->
        Thread(job, "Nuvio recording schedule").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private var change: ScheduledFuture<*>? = null
    private var generation = 0L
    private var requested: Long? = null
    @Volatile private var armed: Long? = null
    @Volatile var failed = false
        private set
    private var closed = false
    private var waking: Long? = null

    private fun argument(at: Long) = PREFIX + fingerprint("$account/$at")

    /** Reject old launches after cancellation, rescheduling or account changes. */
    fun accept(arg: String): Boolean = runCatching {
        val at = Files.readString(marker).toLong()
        if (arg != argument(at) || at > now() + LEAD + 5_000L) return false
        waking = at
        true
    }.getOrDefault(false)

    @Synchronized fun update(at: Long?) {
        if (closed || generation != 0L && requested == at && !failed) return
        requested = at
        armed = null
        failed = false
        val id = ++generation
        change?.cancel(false)
        // Register only after a burst of edits settles. A later cancellation is
        // serialized behind a task update already in flight.
        change = worker.schedule({ reconcile(id, at) }, 180, TimeUnit.MILLISECONDS)
    }

    private fun reconcile(id: Long, at: Long?) {
        val ok = runCatching {
            if (at == null) {
                if (!Files.exists(marker)) true
                else apply(null, 0L).also { if (it) Files.deleteIfExists(marker) }
            } else if (at == waking) {
                true // Already running for this alarm. Do not schedule a second launch.
            } else {
                Files.createDirectories(marker.parent)
                val tmp = Files.createTempFile(marker.parent, "recording", ".tmp")
                try {
                    Files.writeString(tmp, at.toString())
                    Files.move(tmp, marker, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } finally { Files.deleteIfExists(tmp) }
                apply(argument(at), maxOf(at - LEAD, now() + 5_000L))
            }
        }.getOrDefault(false)
        synchronized(this) {
            if (generation == id) {
                armed = if (ok) at else null
                failed = !ok
            }
        }
    }

    // Remain resident when the task is about to fire or has fired already.
    fun covers(at: Long): Boolean = at == armed && at > now() + LEAD + 15_000L

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
            worker.shutdown()
        }
        runCatching { worker.awaitTermination(9, TimeUnit.SECONDS) }
    }
}
