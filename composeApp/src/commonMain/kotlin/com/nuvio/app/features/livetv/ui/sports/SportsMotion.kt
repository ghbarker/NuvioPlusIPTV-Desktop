package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.livetv.sports.SportsRepository

/** Sports pages only: the Calendar draws the same cards and keeps its artwork. */
internal val LocalPlainGameRows = compositionLocalOf { false }

/** Applies Plain Game Rows and Jump Between Cards to the page inside. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SportsRowStyle(content: @Composable () -> Unit) {
    val settings by SportsRepository.settings.collectAsStateWithLifecycle()
    val current = LocalBringIntoViewSpec.current
    val spec = remember(current, settings.jumpBetweenCards) {
        if (settings.jumpBetweenCards) JumpIntoView(current) else current
    }
    CompositionLocalProvider(
        LocalPlainGameRows provides settings.plainGameRows,
        LocalBringIntoViewSpec provides spec,
        content = content,
    )
}

/** Stops where [base] would, without the slide. */
@OptIn(ExperimentalFoundationApi::class)
private class JumpIntoView(private val base: BringIntoViewSpec) : BringIntoViewSpec {
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override val scrollAnimationSpec: AnimationSpec<Float> = snap()
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        base.calculateScrollDistance(offset, size, containerSize)
}
