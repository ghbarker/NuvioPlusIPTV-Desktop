// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopTest/kotlin/com/nuvio/app/features/menubar/DesktopLoginItemTest.kt
package com.nuvio.app.features.menubar

import com.nuvio.app.features.player.desktop.DesktopHostOs
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class DesktopLoginItemTest {
    private val home: File = Files.createTempDirectory("nuvio-login-item-").toFile()

    @AfterTest fun cleanUp() { home.deleteRecursively() }

    private class FakeRegistry : DesktopLoginItem.Registry {
        val values = mutableMapOf<Pair<String, String>, String>()
        override fun query(key: String, name: String) = (key to name) in values
        override fun set(key: String, name: String, data: String): Boolean { values[key to name] = data; return true }
        override fun delete(key: String, name: String) = values.remove(key to name) != null
    }

    @Test fun macosWritesAndRemovesALaunchAgentInTheGivenHome() {
        val launcher = "/Applications/Nuvio+IPTV.app/Contents/MacOS/Nuvio+IPTV"
        val item = DesktopLoginItem(DesktopHostOs.MACOS, home, { launcher }, FakeRegistry(), null)
        assertTrue(item.isAvailable)
        assertFalse(item.isEnabled())
        assertTrue(item.setEnabled(true))
        val file = home.resolve("Library/LaunchAgents/com.nuvio.plus.iptv.desktop.loginitem.plist")
        assertEquals(file, item.launchAgentFile())
        assertTrue(item.isEnabled())
        val plist = file.readText()
        assertTrue("<string>com.nuvio.plus.iptv.desktop.loginitem</string>" in plist)
        assertTrue("<string>$launcher</string>\n        <string>--background</string>" in plist)
        assertTrue("<key>RunAtLoad</key>\n    <true/>" in plist)
        assertFalse("KeepAlive" in plist, "a Quit from the menu bar must stay quit")
        assertTrue(item.setEnabled(false))
        assertFalse(file.exists())
        assertFalse(item.isEnabled())
        assertTrue(item.setEnabled(false), "turning off twice is fine")
    }

    @Test fun plistEscapesTheLauncherPath() {
        val plist = DesktopLoginItem.launchAgentPlist("/Users/a&b/<Apps>/Nuvio.app/Contents/MacOS/Nuvio")
        assertTrue("<string>/Users/a&amp;b/&lt;Apps&gt;/Nuvio.app/Contents/MacOS/Nuvio</string>" in plist)
    }

    @Test fun linuxWritesAnAutostartEntryUnderConfig() {
        val launcher = "/opt/nuvio+iptv/bin/Nuvio+IPTV"
        val item = DesktopLoginItem(DesktopHostOs.LINUX, home, { launcher }, FakeRegistry(), null)
        assertTrue(item.setEnabled(true))
        val file = home.resolve(".config/autostart/nuvio-plus-iptv.desktop")
        assertEquals(file, item.autostartFile())
        val entry = file.readText()
        assertTrue(entry.startsWith("[Desktop Entry]\n"))
        assertTrue("\nType=Application\n" in entry)
        assertTrue("\nExec=\"$launcher\" --background\n" in entry)
        assertTrue("\nX-GNOME-Autostart-enabled=true\n" in entry)
        assertTrue(item.isEnabled())
        assertTrue(item.setEnabled(false))
        assertFalse(file.exists())
    }

    @Test fun linuxFollowsXdgConfigHomeAndQuotesExec() {
        val config = home.resolve("xdg").absolutePath
        val item = DesktopLoginItem(DesktopHostOs.LINUX, home, { "/home/me/Apps/Nuvio \"beta\" 100%.AppImage" }, FakeRegistry(), config)
        assertTrue(item.setEnabled(true))
        val entry = File(config, "autostart/nuvio-plus-iptv.desktop").readText()
        assertTrue("\nExec=\"/home/me/Apps/Nuvio \\\\\"beta\\\\\" 100%%.AppImage\" --background\n" in entry, entry)
        // A relative XDG_CONFIG_HOME is ignored, as the spec says.
        assertEquals(home.resolve(".config/autostart/nuvio-plus-iptv.desktop"),
            DesktopLoginItem(DesktopHostOs.LINUX, home, { "/x" }, FakeRegistry(), "relative").autostartFile())
    }

    @Test fun windowsSetsAndDeletesTheRunValue() {
        val registry = FakeRegistry()
        val launcher = "C:\\Program Files\\Nuvio+IPTV\\Nuvio+IPTV.exe"
        val item = DesktopLoginItem(DesktopHostOs.WINDOWS, home, { launcher }, registry, null)
        assertTrue(item.setEnabled(true))
        val key = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run" to "Nuvio Plus IPTV"
        assertEquals("\"C:\\Program Files\\Nuvio+IPTV\\Nuvio+IPTV.exe\" --background", registry.values[key])
        assertTrue(item.isEnabled())
        assertTrue(item.setEnabled(false))
        assertTrue(registry.values.isEmpty())
        assertFalse(item.isEnabled())
        assertTrue(home.listFiles().isNullOrEmpty(), "nothing written to the home folder on Windows")
    }

    @Test fun unavailableWithoutAnInstalledLauncher() {
        val item = DesktopLoginItem(DesktopHostOs.MACOS, home, { null }, FakeRegistry(), null)
        assertFalse(item.isAvailable)
        assertFalse(item.setEnabled(true))
        assertFalse(item.launchAgentFile().exists())
    }
}
