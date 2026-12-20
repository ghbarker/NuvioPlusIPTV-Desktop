// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/commonMain/kotlin/com/nuvio/app/core/ui/DesktopScrollbar.kt
package com.nuvio.app.core.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

@Composable
internal expect fun DesktopHorizontalScrollbar(state: LazyListState, modifier: Modifier)

@Composable
internal expect fun NuvioDesktopVerticalScrollbar(
    state: LazyListState,
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
)

@Composable
internal expect fun NuvioDesktopVerticalScrollbar(
    state: LazyGridState,
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
)

@Composable
internal expect fun NuvioDesktopVerticalScrollbar(
    state: ScrollState,
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
)

@Composable
internal expect fun NuvioDesktopHorizontalScrollbar(state: ScrollState, modifier: Modifier = Modifier)
