// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/commonMain/kotlin/com/nuvio/app/core/ui/DesktopPointerInput.kt
package com.nuvio.app.core.ui

import androidx.compose.ui.Modifier

internal expect fun Modifier.onDesktopMouseBack(onBack: () -> Unit): Modifier
internal expect fun Modifier.consumeDesktopMouseNavigation(): Modifier
internal expect fun Modifier.onDesktopScroll(onScroll: () -> Unit): Modifier

internal expect fun Modifier.onDesktopSecondaryClick(onClick: () -> Unit): Modifier

internal expect fun Modifier.onDesktopHorizontalWheel(scrollBy: (Float) -> Unit): Modifier
