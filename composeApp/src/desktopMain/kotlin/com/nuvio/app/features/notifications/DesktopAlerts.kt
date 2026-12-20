package com.nuvio.app.features.notifications

import java.awt.Desktop
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.SystemTray
import java.awt.TrayIcon
import java.net.URI
import javax.imageio.ImageIO

/** Windows displays transient notifications while this process is open. */
internal object DesktopAlerts {
    private var icon: TrayIcon? = null
    private var latestId: String? = null
    private var latestUrl: String? = null

    val supported: Boolean get() = !GraphicsEnvironment.isHeadless() && SystemTray.isSupported()

    fun show(id: String, title: String, body: String, url: String? = null, quietUpdates: Boolean = false): Boolean {
        if (!supported) return false
        EventQueue.invokeLater {
            val first = latestId != id
            latestId = id
            latestUrl = url
            if (quietUpdates && !first && icon == null) return@invokeLater
            if (com.nuvio.app.features.menubar.DesktopMenuBarTray.notify(title, body, !quietUpdates, url)) return@invokeLater
            val trayIcon = icon ?: createIcon() ?: return@invokeLater
            trayIcon.toolTip = if (quietUpdates) "$title — $body".take(110) else "Nuvio + IPTV"
            if (!quietUpdates || first) trayIcon.displayMessage(title, body, TrayIcon.MessageType.INFO)
        }
        return true
    }

    private fun createIcon(): TrayIcon? = runCatching {
        val image = checkNotNull(javaClass.getResourceAsStream("/icons/nuvio-app-icon-transparent.png")).use(ImageIO::read)
        TrayIcon(image, "Nuvio + IPTV").also { trayIcon ->
            trayIcon.isImageAutoSize = true
            trayIcon.addActionListener { com.nuvio.app.features.menubar.DesktopMenuBarMode.openWindow(latestUrl) }
            SystemTray.getSystemTray().add(trayIcon)
            icon = trayIcon
        }
    }.getOrNull()

    fun cancel(id: String) {
        if (!supported) return
        EventQueue.invokeLater {
            if (latestId == id) {
                latestId = null
                latestUrl = null
                icon?.toolTip = "Nuvio + IPTV"
            }
        }
    }

    fun openSettings() {
        if (supported && Desktop.isDesktopSupported()) runCatching {
            Desktop.getDesktop().browse(URI.create("ms-settings:notifications"))
        }
    }

    fun shutdown() {
        if (!supported) return
        fun remove() {
            icon?.let { SystemTray.getSystemTray().remove(it) }
            icon = null
            latestId = null
            latestUrl = null
        }
        if (EventQueue.isDispatchThread()) remove() else EventQueue.invokeLater(::remove)
    }
}
