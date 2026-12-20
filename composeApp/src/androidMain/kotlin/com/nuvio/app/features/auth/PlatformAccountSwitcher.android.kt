// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/androidMain/kotlin/com/nuvio/app/features/auth/PlatformAccountSwitcher.android.kt
package com.nuvio.app.features.auth

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal actual fun PlatformAccountSwitcher(modifier: Modifier, signingIn: Boolean) = Unit

@Composable
internal actual fun PlatformProfilePickerAccountSwitcher(modifier: Modifier, enabled: Boolean) = Unit

@Composable
internal actual fun PlatformSidebarAccountSwitcher() = Unit
