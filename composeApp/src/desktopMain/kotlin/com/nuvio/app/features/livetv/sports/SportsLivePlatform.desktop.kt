package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.notifications.DesktopAlerts

internal actual object SportsLivePlatform {
    private const val ID = "sports-live-score"
    actual val supported: Boolean get() = DesktopAlerts.supported
    actual fun show(title: String, text: String, openUrl: String?): Boolean =
        DesktopAlerts.show(ID, title, text, openUrl, quietUpdates = true)
    actual fun stop() = DesktopAlerts.cancel(ID)
    actual fun openNotificationSettings() = DesktopAlerts.openSettings()
}
