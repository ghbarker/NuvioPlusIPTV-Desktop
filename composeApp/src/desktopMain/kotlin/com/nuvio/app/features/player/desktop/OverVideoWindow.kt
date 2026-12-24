package com.nuvio.app.features.player.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.nuvio.app.features.player.LocalOverVideo
import com.nuvio.app.features.player.LocalOverVideoNoFocus
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.window.DialogWindow
import com.nuvio.app.core.ui.ComposePopupFocus
import com.nuvio.app.core.ui.DesktopEscapeShortcut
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
    val overVideo: @Composable (@Composable () -> Unit) -> Unit = { layer -> OverVideoWindow(window, content = layer) }
    val overVideoNoFocus: @Composable (@Composable () -> Unit) -> Unit = { layer ->
        OverVideoWindow(window, takesKeyboard = false, content = layer)
    }
    CompositionLocalProvider(
        LocalOverVideo provides overVideo.takeIf { DesktopHostOs.current == DesktopHostOs.WINDOWS },
        LocalOverVideoNoFocus provides overVideoNoFocus.takeIf { DesktopHostOs.current == DesktopHostOs.WINDOWS },
        content = content,
    )
}

/**
 * A see-through window kept exactly over [owner]'s contents. An owned window always sits above
 * its owner, native video included, and it follows the owner when minimised.
 */
@Composable
internal fun OverVideoWindow(owner: Window, takesKeyboard: Boolean = true, content: @Composable () -> Unit) {
    DialogWindow(
        create = {
            ComposeDialog(owner, Dialog.ModalityType.MODELESS).apply {
                isUndecorated = true
                isTransparent = true
                // Chat or a button over a video leaves the keyboard to the player.
                focusableWindowState = takesKeyboard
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
            // Full screen (F11) hands the keyboard to the window underneath: take it back once it settles.
            val refocus = javax.swing.Timer(300) {
                if (takesKeyboard && dialog.isShowing && owner.isFocused) { dialog.toFront(); dialog.requestFocus() }
            }.apply { isRepeats = false }
            val follow = object : ComponentAdapter() {
                override fun componentMoved(event: ComponentEvent) = dialog.coverOwner(owner)
                override fun componentResized(event: ComponentEvent) {
                    dialog.coverOwner(owner)
                    refocus.restart()
                }
            }
            owner.addComponentListener(follow)
            pane.addComponentListener(follow)
            dialog.coverOwner(owner)
            onDispose {
                refocus.stop()
                owner.removeComponentListener(follow)
                pane.removeComponentListener(follow)
            }
        }
        // The app moves focus itself on arrow keys: without this, in the window underneath.
        val focus = LocalFocusManager.current
        DisposableEffect(focus) {
            if (takesKeyboard) ComposePopupFocus.push(focus)
            onDispose { if (takesKeyboard) ComposePopupFocus.pop(focus) }
        }
        content()
    }
}

private fun Window.coverOwner(owner: Window) {
    val pane = (owner as RootPaneContainer).contentPane
    if (pane.isShowing) bounds = Rectangle(pane.locationOnScreen, pane.size)
}
