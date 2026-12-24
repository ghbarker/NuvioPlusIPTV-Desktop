package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.nuvio.app.core.ui.PlatformBackHandler

/**
 * Draws its content above the playing video, see-through where the content is. The Windows video
 * is a native window that nothing in the app's own window can draw over, so the Windows app
 * supplies a see-through window for this. Null where the app can simply draw on top.
 */
internal val LocalOverVideo = staticCompositionLocalOf<(@Composable (@Composable () -> Unit) -> Unit)?> { null }

/**
 * Shows a popup above the live preview when there is one, which would otherwise hide it.
 * Escape closes the popup: without its own handler the app would take the key for the page behind.
 */
@Composable
internal fun AbovePreview(onDismiss: () -> Unit, popup: @Composable () -> Unit) {
    val closing: @Composable () -> Unit = {
        PlatformBackHandler(enabled = true, onBack = onDismiss)
        popup()
    }
    val overVideo = LocalOverVideo.current
    if (overVideo != null && LivePane.launchId != null) overVideo(closing) else closing()
}
