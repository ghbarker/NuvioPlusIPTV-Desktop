// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/menubar/DesktopLoginItem.kt
package com.nuvio.app.features.menubar

import co.touchlab.kermit.Logger
import com.nuvio.app.features.player.desktop.DesktopHostOs
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * "Open at login (in the menu bar)": registers the installed app to start at login with
 * [DesktopMenuBarPolicy.BACKGROUND_ARG].
 *  - macOS: a LaunchAgent in ~/Library/LaunchAgents running the app bundle's launcher
 *    (SMAppService needs a signed helper, so it isn't used).
 *  - Windows: a value under HKCU\Software\Microsoft\Windows\CurrentVersion\Run.
 *  - Linux: ~/.config/autostart/nuvio-plus-iptv.desktop.
 * The registration itself is the state: there's no separate preference to drift out of sync.
 * Paths and the registry runner are injectable so tests never touch the real ones.
 */
internal class DesktopLoginItem(
    private val os: DesktopHostOs = DesktopHostOs.current,
    private val home: File = File(System.getProperty("user.home")),
    /** The installed app's launcher, resolved at runtime; null when not running from an installed build. */
    private val launcher: () -> String? = ::installedLauncher,
    private val registry: Registry = Registry.System,
    private val xdgConfigHome: String? = System.getenv("XDG_CONFIG_HOME"),
) {
    interface Registry {
        fun query(key: String, name: String): Boolean
        fun set(key: String, name: String, data: String): Boolean
        fun delete(key: String, name: String): Boolean

        /** reg.exe, arguments passed as a list (no shell). */
        object System : Registry {
            override fun query(key: String, name: String) = run("query", key, "/v", name)
            override fun set(key: String, name: String, data: String) = run("add", key, "/v", name, "/t", "REG_SZ", "/d", data, "/f")
            override fun delete(key: String, name: String) = run("delete", key, "/v", name, "/f")
            private fun run(vararg args: String): Boolean = runCatching {
                val process = ProcessBuilder(listOf("reg") + args).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS) && process.exitValue() == 0
            }.getOrDefault(false)
        }
    }

    /** Offered only on an installed build (there's a launcher to point at) on a known OS. */
    val isAvailable: Boolean get() = os != DesktopHostOs.UNKNOWN && launcher() != null

    fun isEnabled(): Boolean = when (os) {
        DesktopHostOs.MACOS -> launchAgentFile().isFile
        DesktopHostOs.LINUX -> autostartFile().isFile
        DesktopHostOs.WINDOWS -> registry.query(RUN_KEY, VALUE_NAME)
        else -> false
    }

    /** Returns whether the change took effect. */
    fun setEnabled(enabled: Boolean): Boolean = runCatching {
        if (!enabled) return@runCatching when (os) {
            DesktopHostOs.MACOS -> launchAgentFile().let { !it.exists() || it.delete() }
            DesktopHostOs.LINUX -> autostartFile().let { !it.exists() || it.delete() }
            DesktopHostOs.WINDOWS -> !registry.query(RUN_KEY, VALUE_NAME) || registry.delete(RUN_KEY, VALUE_NAME)
            else -> false
        }
        val path = launcher() ?: return@runCatching false
        when (os) {
            DesktopHostOs.MACOS -> write(launchAgentFile(), launchAgentPlist(path))
            DesktopHostOs.LINUX -> write(autostartFile(), autostartEntry(path))
            DesktopHostOs.WINDOWS -> registry.set(RUN_KEY, VALUE_NAME, runCommand(path))
            else -> false
        }
    }.onFailure { log.w(it) { "couldn't change the login item" } }.getOrDefault(false)

    fun launchAgentFile(): File = home.resolve("Library/LaunchAgents/$LAUNCH_AGENT_LABEL.plist")

    fun autostartFile(): File {
        val config = xdgConfigHome?.takeIf { it.isNotBlank() && File(it).isAbsolute }?.let(::File) ?: home.resolve(".config")
        return config.resolve("autostart/$AUTOSTART_FILE")
    }

    private fun write(file: File, text: String): Boolean {
        file.parentFile.mkdirs()
        val temp = File(file.parentFile, ".${file.name}.tmp")
        temp.writeText(text, StandardCharsets.UTF_8)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        return true
    }

    companion object {
        private val log = Logger.withTag("DesktopLoginItem")
        const val LAUNCH_AGENT_LABEL = "com.nuvio.plus.iptv.desktop.loginitem"
        const val AUTOSTART_FILE = "nuvio-plus-iptv.desktop"
        const val RUN_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run"
        const val VALUE_NAME = "Nuvio Plus IPTV"

        /**
         * The installed launcher: jpackage sets jpackage.app-path to the app's own executable
         * (inside the .app on macOS, the .exe on Windows, bin/ on Linux). An AppImage runs from a
         * temporary mount, so its stable path comes from APPIMAGE. Null when run from Gradle.
         */
        fun installedLauncher(): String? {
            System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() && File(it).isFile }?.let { return it }
            return System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() && File(it).isFile }
        }

        fun launchAgentPlist(launcher: String): String = """
            |<?xml version="1.0" encoding="UTF-8"?>
            |<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            |<plist version="1.0">
            |<dict>
            |    <key>Label</key>
            |    <string>$LAUNCH_AGENT_LABEL</string>
            |    <key>ProgramArguments</key>
            |    <array>
            |        <string>${xml(launcher)}</string>
            |        <string>${DesktopMenuBarPolicy.BACKGROUND_ARG}</string>
            |    </array>
            |    <key>RunAtLoad</key>
            |    <true/>
            |    <key>ProcessType</key>
            |    <string>Interactive</string>
            |    <key>LimitLoadToSessionType</key>
            |    <string>Aqua</string>
            |</dict>
            |</plist>
            |""".trimMargin()

        fun autostartEntry(launcher: String): String = """
            |[Desktop Entry]
            |Type=Application
            |Name=Nuvio+IPTV
            |Comment=Keeps scheduled recordings and reminders running in the system tray
            |Exec=${desktopExecQuote(launcher)} ${DesktopMenuBarPolicy.BACKGROUND_ARG}
            |Terminal=false
            |NoDisplay=true
            |X-GNOME-Autostart-enabled=true
            |""".trimMargin()

        fun runCommand(launcher: String): String = "\"$launcher\" ${DesktopMenuBarPolicy.BACKGROUND_ARG}"

        private fun xml(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")

        /** Desktop Entry spec: quote the program, escape ", `, $ and \ inside, and double % (field codes). */
        fun desktopExecQuote(arg: String): String {
            val escaped = buildString {
                arg.forEach { c ->
                    when (c) {
                        '"', '`', '$', '\\' -> append('\\').append(c)
                        '%' -> append("%%")
                        else -> append(c)
                    }
                }
            }
            // The .desktop parser unescapes \\ once more for string values.
            return "\"" + escaped.replace("\\", "\\\\") + "\""
        }
    }
}
