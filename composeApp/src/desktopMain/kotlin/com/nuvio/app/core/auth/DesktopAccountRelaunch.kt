// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/core/auth/DesktopAccountRelaunch.kt
package com.nuvio.app.core.auth

import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object DesktopAccountRelaunch {
    private const val WaitArgument = "--nuvio-account-relaunch="
    private val requestedState = MutableStateFlow(false)
    val requested = requestedState.asStateFlow()

    fun request(closeOnFailure: Boolean = false) {
        try {
            startReplacement()
        } finally {
            if (closeOnFailure) requestedState.value = true
        }
    }

    private fun startReplacement() {
        check(!requestedState.value)
        val process = ProcessHandle.current()
        val handoff = "$WaitArgument${process.pid()},${process.info().startInstant().orElse(null)}"
        val command = launchCommand() + handoff
        ProcessBuilder(command).apply {
            // An AppImage must remount itself; the old instance's mount disappears on exit.
            if (command.first() == System.getenv("APPIMAGE")) {
                val oldWorkingDirectory = environment().remove("OWD")?.let(::File)
                directory(oldWorkingDirectory?.takeIf(File::isDirectory) ?: File(System.getProperty("user.home")))
                listOf("APPIMAGE", "APPDIR", "ARGV0").forEach { environment().remove(it) }
            }
            redirectOutput(ProcessBuilder.Redirect.DISCARD)
            redirectError(ProcessBuilder.Redirect.DISCARD)
        }.start()
        requestedState.value = true
    }

    fun waitForPreviousInstance(args: Array<String>): Boolean {
        val handoff = args.firstOrNull { it.startsWith(WaitArgument) } ?: return true
        val (pid, start) = handoff.removePrefix(WaitArgument).split(',', limit = 2).takeIf { it.size == 2 }
            ?: return false
        val previous = ProcessHandle.of(pid.toLongOrNull()?.takeIf { it > 0 } ?: return false).orElse(null)
            ?: return true
        if (previous.pid() == ProcessHandle.current().pid()) return false
        val expectedStart = runCatching { Instant.parse(start) }.getOrNull()
        if (expectedStart != null && previous.info().startInstant().orElse(null) != expectedStart) return true
        return runCatching { previous.onExit().get(30, TimeUnit.SECONDS) }.isSuccess
    }

    private fun launchCommand(): List<String> {
        val executable = ProcessHandle.current().info().command().orElse(null)
        for (candidate in listOf(System.getenv("APPIMAGE"), System.getProperty("jpackage.app-path"), executable)) {
            if (candidate.isNullOrBlank()) continue
            val path = Path.of(candidate)
            if (Files.isRegularFile(path) && Files.isExecutable(path) &&
                path.fileName.toString().lowercase() !in setOf("java", "java.exe", "javaw.exe")
            ) return listOf(path.toAbsolutePath().toString())
        }
        // Gradle/IDE JVM runs do not have a packaged launcher.
        return listOf(requireNotNull(executable)) + ManagementFactory.getRuntimeMXBean().inputArguments +
            listOf("-cp", System.getProperty("java.class.path"), "com.nuvio.app.MainKt")
    }
}
