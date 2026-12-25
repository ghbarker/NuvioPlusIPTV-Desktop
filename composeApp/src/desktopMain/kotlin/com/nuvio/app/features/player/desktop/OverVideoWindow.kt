package com.nuvio.app.features.player.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.nuvio.app.features.player.LocalOverVideo
import com.nuvio.app.features.player.LocalOverVideoTakesKeys
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.window.DialogWindow
import com.nuvio.app.core.ui.ComposePopupFocus
import com.nuvio.app.core.ui.DesktopEscapeShortcut
import com.nuvio.app.core.ui.composeKeyTarget
import java.awt.Dialog
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.JDialog
import javax.swing.RootPaneContainer

/** The Windows video is a native window; panels over it need one of their own. */
@Composable
internal fun WithOverVideo(window: Window, content: @Composable () -> Unit) {
    val overVideo: @Composable (@Composable () -> Unit) -> Unit = { layer -> OverVideoWindow(window, layer) }
    CompositionLocalProvider(
        LocalOverVideo provides overVideo.takeIf { DesktopHostOs.current == DesktopHostOs.WINDOWS },
        content = content,
    )
}

/**
 * A see-through window kept exactly over [owner]'s contents. An owned window always sits above
 * its owner, native video included, and it follows the owner when minimised.
 */
@Composable
internal fun OverVideoWindow(owner: Window, content: @Composable () -> Unit) {
    // Read once: a window that has started taking keys, or not, stays that way.
    val takesKeys = LocalOverVideoTakesKeys.current
    DialogWindow(
        create = {
            ComposeDialog(owner, Dialog.ModalityType.MODELESS).apply {
                isUndecorated = true
                isTransparent = true
                focusableWindowState = takesKeys
                // Alt+F4 here means "close what's on screen", not "hide this window and leave it open".
                defaultCloseOperation = JDialog.DO_NOTHING_ON_CLOSE
                addWindowListener(object : WindowAdapter() {
                    override fun windowClosing(event: WindowEvent) {
                        DesktopEscapeShortcut.onBack?.invoke()
                    }
                })
                coverOwner(owner)
            }
        },
        dispose = ComposeDialog::dispose,
    ) {
        DisposableEffect(window) {
            val dialog = window
            val pane = (owner as RootPaneContainer).contentPane
            // Full screen (F11) and a newly picked channel's player hand the keyboard to the window
            // underneath, which this one covers: take it back once that settles.
            val takeBack = java.awt.event.ActionListener {
                // With a popup open above the panel, the keyboard is the popup's.
                val top = owner.ownedWindows.lastOrNull { it is ComposeDialog && it.isShowing && it.focusableWindowState }
                if (dialog.isShowing && top === dialog && (owner.isFocused || dialog.isFocused)) {
                    dialog.toFront()
                    // The surface that draws the panel, not the window round it: that takes no keys.
                    composeKeyTarget(dialog)?.requestFocusInWindow()
                }
            }
            val refocus = javax.swing.Timer(300, takeBack).apply { isRepeats = false }
            // Sooner for a player that takes it: keys pressed until then are lost.
            val regain = javax.swing.Timer(100, takeBack).apply { isRepeats = false }
            val follow = object : ComponentAdapter() {
                override fun componentMoved(event: ComponentEvent) = dialog.coverOwner(owner)
                override fun componentResized(event: ComponentEvent) {
                    dialog.coverOwner(owner)
                    if (takesKeys) refocus.restart()
                }
            }
            val keepKeys = object : WindowAdapter() {
                override fun windowGainedFocus(event: WindowEvent) = regain.restart()
            }
            if (takesKeys) owner.addWindowFocusListener(keepKeys)
            owner.addComponentListener(follow)
            pane.addComponentListener(follow)
            dialog.coverOwner(owner)
            onDispose {
                refocus.stop()
                regain.stop()
                owner.removeWindowFocusListener(keepKeys)
                owner.removeComponentListener(follow)
                pane.removeComponentListener(follow)
            }
        }
        // The app moves focus itself on arrow keys: without this, in the window underneath.
        val focus = LocalFocusManager.current
        DisposableEffect(focus) {
            if (takesKeys) ComposePopupFocus.push(focus)
            onDispose { if (takesKeys) ComposePopupFocus.pop(focus) }
        }
        content()
    }
}

private fun Window.coverOwner(owner: Window) {
    val pane = (owner as RootPaneContainer).contentPane
    if (pane.isShowing) bounds = Rectangle(pane.locationOnScreen, pane.size)
}
