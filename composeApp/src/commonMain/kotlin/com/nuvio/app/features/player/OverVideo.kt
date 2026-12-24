package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Draws its content above the playing video, see-through where the content is. The Windows video
 * is a native window that nothing in the app's own window can draw over, so the Windows app
 * supplies a see-through window for this. Null where the app can simply draw on top.
 */
internal val LocalOverVideo = staticCompositionLocalOf<(@Composable (@Composable () -> Unit) -> Unit)?> { null }
