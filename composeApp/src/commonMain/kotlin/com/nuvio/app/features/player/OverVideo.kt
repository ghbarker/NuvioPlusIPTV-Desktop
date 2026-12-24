package com.nuvio.app.features.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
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

/** As [LocalOverVideo], but the keyboard stays with the player: for chat and buttons shown while watching. */
internal val LocalOverVideoNoFocus = staticCompositionLocalOf<(@Composable (@Composable () -> Unit) -> Unit)?> { null }

/** Draws [content] over the video that fills this box, wherever in the window the box is. */
@Composable
internal fun BoxScope.OverPlayer(content: @Composable BoxScope.() -> Unit) {
    val overVideo = LocalOverVideoNoFocus.current
    if (overVideo == null) {
        content()
        return
    }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Spacer(Modifier.matchParentSize().onGloballyPositioned { bounds = it.boundsInWindow() })
    overVideo {
        val density = LocalDensity.current
        Box(Modifier.offset { IntOffset(bounds.left.toInt(), bounds.top.toInt()) }
            .size(with(density) { bounds.width.toDp() }, with(density) { bounds.height.toDp() }), content = content)
    }
}
