package com.nuvio.app.core.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.dp
import com.nuvio.app.isDesktop
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_next
import nuvio.composeapp.generated.resources.action_previous
import org.jetbrains.compose.resources.stringResource

/**
 * A sideways row with left and right buttons on desktop, so it can be paged with the mouse.
 * The buttons only show while there is something further that way. Elsewhere it is just the row.
 */
@Composable
internal fun ArrowScrollRow(
    state: ScrollableState,
    modifier: Modifier = Modifier,
    row: @Composable () -> Unit,
) {
    if (!isDesktop) {
        Box(modifier) { row() }
        return
    }
    var width by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    fun page(direction: Int) {
        scope.launch { state.animateScrollBy(direction * width.coerceAtLeast(1) * 0.8f, tween(240)) }
    }
    Box(modifier.onSizeChanged { width = it.width }) {
        row()
        if (state.canScrollBackward) ScrollArrow(forward = false) { page(-1) }
        if (state.canScrollForward) ScrollArrow(forward = true) { page(1) }
    }
}

@Composable
private fun BoxScope.ScrollArrow(forward: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.align(if (forward) Alignment.CenterEnd else Alignment.CenterStart)
            .size(34.dp)
            .focusProperties { canFocus = false }
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (forward) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
            contentDescription = stringResource(if (forward) Res.string.action_next else Res.string.action_previous),
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }
}
