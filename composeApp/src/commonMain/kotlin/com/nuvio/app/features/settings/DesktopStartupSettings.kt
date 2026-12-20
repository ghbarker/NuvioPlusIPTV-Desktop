// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/commonMain/kotlin/com/nuvio/app/features/settings/DesktopStartupSettings.kt
package com.nuvio.app.features.settings

/**
 * Desktop-only Startup rows. The desktop app registers [openAtLogin] at startup (menu-bar mode);
 * it stays null on Android and iOS, so nothing shows there.
 */
internal object DesktopStartupSettings {
    interface Toggle {
        val isAvailable: Boolean
        fun isEnabled(): Boolean
        /** Returns whether the change took effect. */
        fun setEnabled(enabled: Boolean): Boolean
    }

    /** "Open at login (in the menu bar)". */
    var openAtLogin: Toggle? = null
}
