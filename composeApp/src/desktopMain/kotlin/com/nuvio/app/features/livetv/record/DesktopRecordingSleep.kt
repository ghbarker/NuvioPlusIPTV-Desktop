// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/livetv/record/DesktopRecordingSleep.kt
package com.nuvio.app.features.livetv.record

import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary
import java.util.concurrent.Executors

internal object DesktopRecordingSleep {
    private interface Kernel32 : StdCallLibrary {
        fun SetThreadExecutionState(flags: Int): Int
    }

    private const val CONTINUOUS = Int.MIN_VALUE
    private const val SYSTEM_REQUIRED = 1
    private val worker = Executors.newSingleThreadExecutor { work -> Thread(work, "Nuvio recording sleep inhibitor").apply { isDaemon = true } }
    private var closed = false
    // These are read and written only on the executor, including the Windows per-thread flag.
    private var helper: Process? = null
    private var windowsActive = false
    private val kernel by lazy { Native.load("kernel32", Kernel32::class.java) }

    @Synchronized fun setActive(active: Boolean) {
        if (!closed) worker.execute { apply(active) }
    }

    @Synchronized fun close() {
        if (closed) return
        closed = true
        worker.submit { apply(false) }.let { final ->
            worker.shutdown()
            runCatching { final.get(2, java.util.concurrent.TimeUnit.SECONDS) }
        }
    }

    private fun apply(active: Boolean) {
        runCatching {
            when (DesktopHostOs.current) {
                DesktopHostOs.WINDOWS -> if (active != windowsActive) {
                    if (kernel.SetThreadExecutionState(CONTINUOUS or (if (active) SYSTEM_REQUIRED else 0)) != 0) windowsActive = active
                }
                else -> if (!active) {
                    helper?.let { runCatching { it.outputStream.close() }; it.destroy() }
                    helper = null
                } else if (helper?.isAlive != true) {
                    val command = when (DesktopHostOs.current) {
                        DesktopHostOs.MACOS -> listOf("/usr/bin/caffeinate", "-i", "-w", ProcessHandle.current().pid().toString())
                        // cat exits when this JVM's stdin pipe closes, even after an abrupt exit.
                        DesktopHostOs.LINUX -> listOf("systemd-inhibit", "--what=idle:sleep", "--mode=block", "--who=Nuvio+IPTV",
                            "--why=Live TV recording", "cat")
                        else -> return
                    }
                    helper = ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start()
                }
            }
        }
    }
}
