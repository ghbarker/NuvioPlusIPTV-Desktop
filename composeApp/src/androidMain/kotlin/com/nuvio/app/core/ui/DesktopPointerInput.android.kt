// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/androidMain/kotlin/com/nuvio/app/core/ui/DesktopPointerInput.android.kt
package com.nuvio.app.core.ui

import androidx.compose.ui.Modifier

internal actual fun Modifier.onDesktopMouseBack(onBack: () -> Unit): Modifier = this
internal actual fun Modifier.consumeDesktopMouseNavigation(): Modifier = this
internal actual fun Modifier.onDesktopScroll(onScroll: () -> Unit): Modifier = this

internal actual fun Modifier.onDesktopSecondaryClick(onClick: () -> Unit): Modifier = this

internal actual fun Modifier.onDesktopHorizontalWheel(scrollBy: (Float) -> Unit): Modifier = this
