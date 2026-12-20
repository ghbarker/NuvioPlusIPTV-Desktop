// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/menubar/DesktopMenuBarTray.kt
package com.nuvio.app.features.menubar

import co.touchlab.kermit.Logger
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.app.features.settings.AppIconRepository
import java.awt.BasicStroke
import java.awt.Color
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/**
 * The one tray / menu-bar icon. It's shown while the app runs without its window, and Live TV
 * notifications use it instead of adding an icon of their own, so there's never two. Everything
 * here runs on the AWT event thread.
 */
internal object DesktopMenuBarTray {
    private val log = Logger.withTag("DesktopMenuBarTray")

    interface Actions {
        fun open(url: String?)
        fun stop(recordingId: String)
        fun quit()
    }

    val isSupported: Boolean by lazy {
        !GraphicsEnvironment.isHeadless() && runCatching { SystemTray.isSupported() }.getOrDefault(false)
    }

    private var icon: TrayIcon? = null
    private var actions: Actions? = null
    private var model: TrayMenuModel? = null
    private var shownRecording: Boolean? = null
    // A balloon's click (Windows) arrives as the icon's action: open what it was about for a while.
    private var lastNotice: Pair<String?, Long>? = null

    /** True while the persistent icon is up. Read on the event thread. */
    val isShowing: Boolean get() = icon != null

    /**
     * macOS: menu-bar images are templates (AppKit tints them for light and dark menu bars). The
     * JDK reads this once, before the first tray icon, so it's set at startup.
     */
    fun configureBeforeAwt() {
        if (DesktopHostOs.current == DesktopHostOs.MACOS) System.setProperty("apple.awt.enableTemplateImages", "true")
    }

    /** Puts the icon up. On the event thread, returns whether it's up; elsewhere it's queued (true). */
    fun show(actions: Actions): Boolean {
        if (!EventQueue.isDispatchThread()) {
            EventQueue.invokeLater { show(actions) }
            return true
        }
        this.actions = actions
        if (icon != null) return true
        if (!isSupported) return false
        val tray = TrayIcon(iconImage(recording = false), TrayMenuModel.APP_NAME).apply {
            isImageAutoSize = DesktopHostOs.current != DesktopHostOs.MACOS
            addActionListener {
                val notice = lastNotice?.takeIf { System.currentTimeMillis() - it.second < NOTICE_CLICK_MS }
                lastNotice = null
                this@DesktopMenuBarTray.actions?.open(notice?.first)
            }
        }
        val added = runCatching { SystemTray.getSystemTray().add(tray) }
            .onFailure { log.w(it) { "couldn't add the tray icon" } }.isSuccess
        if (added) {
            icon = tray
            shownRecording = false
            model?.let(::apply)
        }
        return added
    }

    fun hide() = onEdt {
        icon?.let { runCatching { SystemTray.getSystemTray().remove(it) } }
        icon = null
        shownRecording = null
        lastNotice = null
    }

    fun update(next: TrayMenuModel) = onEdt {
        if (next == model && icon?.popupMenu != null) return@onEdt
        model = next
        apply(next)
    }

    /** Shows a notification from the persistent icon. False when it isn't up (the caller uses its own). */
    fun notify(title: String, text: String, important: Boolean, openUrl: String?): Boolean {
        check(EventQueue.isDispatchThread())
        val tray = icon ?: return false
        lastNotice = openUrl to System.currentTimeMillis()
        tray.displayMessage(title, text, if (important) TrayIcon.MessageType.INFO else TrayIcon.MessageType.NONE)
        return true
    }

    private fun apply(m: TrayMenuModel) {
        val tray = icon ?: return
        if (shownRecording != m.isRecording) {
            tray.image = iconImage(m.isRecording)
            shownRecording = m.isRecording
        }
        tray.toolTip = m.tooltip
        val menu = PopupMenu()
        fun info(text: String) = menu.add(MenuItem(text).apply { isEnabled = false })
        m.recordingLines.forEach { info(it.text) }
        m.nextLine?.let(::info)
        if (m.recordingLines.isNotEmpty() || m.nextLine != null) menu.addSeparator()
        menu.add(MenuItem("Open ${TrayMenuModel.APP_NAME}").apply { addActionListener { actions?.open(null) } })
        m.stopItems.forEach { line ->
            menu.add(MenuItem(line.text).apply { addActionListener { actions?.stop(line.id) } })
        }
        menu.addSeparator()
        menu.add(MenuItem("Quit ${TrayMenuModel.APP_NAME}").apply { addActionListener { actions?.quit() } })
        tray.popupMenu = menu
    }

    /** The tray image: a monochrome template on macOS, the app icon elsewhere; a red dot while recording. */
    fun iconImage(recording: Boolean): Image =
        if (DesktopHostOs.current == DesktopHostOs.MACOS) {
            BaseMultiResolutionImage(template(18, recording), template(36, recording))
        } else {
            val base = appIcon() ?: fallbackIcon()
            if (recording) withRecordingDot(base) else base
        }

    /** A rounded screen with a play mark; recording adds a filled dot (templates can't be red). */
    private fun template(size: Int, recording: Boolean): BufferedImage = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).apply {
        val g = createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val u = size / 18f
            g.color = Color.BLACK
            g.stroke = BasicStroke(1.6f * u)
            g.drawRoundRect((1.5f * u).toInt(), (3.5f * u).toInt(), (15 * u).toInt(), (11 * u).toInt(), (4 * u).toInt(), (4 * u).toInt())
            g.fillPolygon(
                intArrayOf((7 * u).toInt(), (7 * u).toInt(), (12 * u).toInt()),
                intArrayOf((6.5f * u).toInt(), (11.5f * u).toInt(), (9 * u).toInt()),
                3,
            )
            if (recording) {
                // Cut a ring out of the frame, then the dot, so it reads on any menu bar.
                g.composite = java.awt.AlphaComposite.Clear
                g.fillOval((10.5f * u).toInt(), (9.5f * u).toInt(), (8 * u).toInt(), (8 * u).toInt())
                g.composite = java.awt.AlphaComposite.SrcOver
                g.fillOval((12 * u).toInt(), (11 * u).toInt(), (5.5f * u).toInt(), (5.5f * u).toInt())
            }
        } finally { g.dispose() }
    }

    private fun appIcon(): BufferedImage? = runCatching {
        val key = AppIconRepository.state.value.selected.key
        Thread.currentThread().contextClassLoader.getResourceAsStream("icons/app-icon-$key-transparent.png")?.use(ImageIO::read)
    }.getOrNull()

    private fun withRecordingDot(base: BufferedImage): BufferedImage {
        val size = maxOf(base.width, base.height, 16)
        return BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).apply {
            val g = createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.drawImage(base, 0, 0, size, size, null)
                val d = size * 0.46f
                val x = size - d
                val y = size - d
                g.color = Color.WHITE
                g.fillOval(x.toInt(), y.toInt(), d.toInt(), d.toInt())
                val inset = d * 0.16f
                g.color = Color(0xE5, 0x1E, 0x2A)
                g.fillOval((x + inset).toInt(), (y + inset).toInt(), (d - 2 * inset).toInt(), (d - 2 * inset).toInt())
            } finally { g.dispose() }
        }
    }

    private fun fallbackIcon() = BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB).apply {
        val graphics = createGraphics()
        try {
            graphics.color = Color(0x165BCE)
            graphics.fillRoundRect(1, 1, 22, 22, 8, 8)
            graphics.color = Color.WHITE
            graphics.fillPolygon(intArrayOf(9, 9, 17), intArrayOf(6, 18, 12), 3)
        } finally { graphics.dispose() }
    }

    private fun onEdt(block: () -> Unit) {
        if (EventQueue.isDispatchThread()) block() else EventQueue.invokeLater(block)
    }

    private const val NOTICE_CLICK_MS = 15_000L
}
