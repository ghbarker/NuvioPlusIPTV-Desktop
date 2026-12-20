// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/commonMain/kotlin/com/nuvio/app/features/auth/PlatformAccountSwitcher.kt
package com.nuvio.app.features.auth

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal expect fun PlatformAccountSwitcher(modifier: Modifier = Modifier, signingIn: Boolean = false)

@Composable
internal expect fun PlatformProfilePickerAccountSwitcher(modifier: Modifier, enabled: Boolean)

@Composable
internal expect fun PlatformSidebarAccountSwitcher()
