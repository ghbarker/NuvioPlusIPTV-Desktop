package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.roundToIntRect
import com.nuvio.app.core.ui.PlatformBackHandler

/**
 * Draws its content above the playing video, see-through where the content is. The Windows video
 * is a native window that nothing in the app's own window can draw over, so the Windows app
 * supplies a see-through window for this. Null where the app can simply draw on top.
 */
internal val LocalOverVideo = staticCompositionLocalOf<(@Composable (@Composable () -> Unit) -> Unit)?> { null }

/** False while [OverVideoHere] draws: its window is clicked but never takes the keyboard from the player. */
internal val LocalOverVideoTakesKeys = staticCompositionLocalOf { true }

/**
 * A layer over a video that doesn't fill the window: [content] is laid out in the place this box
 * takes up, above the native picture. Mouse only, so the keyboard stays with whatever had it.
 */
@Composable
internal fun OverVideoHere(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val overVideo = LocalOverVideo.current
    if (overVideo == null) {
        Box(modifier, content = content)
        return
    }
    var place by remember { mutableStateOf(IntRect.Zero) }
    Box(modifier.onGloballyPositioned { place = it.boundsInWindow().roundToIntRect() })
    // A player kept alive out of sight is a dot: there is nothing to draw over.
    if (place.width <= 1 || place.height <= 1) return
    CompositionLocalProvider(LocalOverVideoTakesKeys provides false) {
        overVideo {
            val size = with(LocalDensity.current) { DpSize(place.width.toDp(), place.height.toDp()) }
            Box(Modifier.offset { place.topLeft }.size(size).clipToBounds(), content = content)
        }
    }
}

/**
 * A [DropdownMenu] for a button beside a video: the menu opens over the picture, which would
 * otherwise hide it. Put it in the same box as its button.
 */
@Composable
internal fun BoxScope.MenuOverVideo(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val overVideo = LocalOverVideo.current
    if (overVideo == null) {
        DropdownMenu(expanded, onDismiss, content = content)
        return
    }
    var place by remember { mutableStateOf(IntRect.Zero) }
    Box(Modifier.matchParentSize().onGloballyPositioned { place = it.boundsInWindow().roundToIntRect() })
    if (!expanded) return
    overVideo {
        PlatformBackHandler(enabled = true, onBack = onDismiss)
        // Barely there rather than clear: Windows lets clicks on clear pixels through to the app.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.01f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }) {
            val size = with(LocalDensity.current) { DpSize(place.width.toDp(), place.height.toDp()) }
            Box(Modifier.offset { place.topLeft }.size(size)) { DropdownMenu(true, onDismiss, content = content) }
        }
    }
}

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
