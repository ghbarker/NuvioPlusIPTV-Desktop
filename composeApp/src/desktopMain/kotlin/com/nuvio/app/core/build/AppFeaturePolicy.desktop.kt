package com.nuvio.app.core.build

actual object AppFeaturePolicy {
    actual val downloadsEnabled: Boolean = true
    actual val notificationsEnabled: Boolean get() = com.nuvio.app.features.notifications.DesktopAlerts.supported
    actual val donationActionsEnabled: Boolean = true
    actual val donationProgressEnabled: Boolean = false
    actual val pluginsEnabled: Boolean = true
    actual val supportersContributorsPageEnabled: Boolean = true
    actual val accountDeletionEnabled: Boolean = false
    actual val personalMediaAddonCopyEnabled: Boolean = false
    actual val p2pEnabled: Boolean = com.nuvio.app.isWindows
    actual val externalPlayerSupported: Boolean = true
    actual val usenetEnabled: Boolean get() = com.nuvio.app.features.usenet.DesktopUsenetEngineBinary.isAvailable
    actual val trailerPlaybackMode: TrailerPlaybackMode = TrailerPlaybackMode.IN_APP
    actual val youTubeTrailerPlaybackEnabled: Boolean = true
    actual val heroTrailerPlaybackSupported: Boolean = true
    actual val inAppUpdaterEnabled: Boolean = com.nuvio.app.isWindows
    actual val imdbRatingLogoEnabled: Boolean = true
    actual val mediaPlaybackForegroundServiceEnabled: Boolean = false
    actual val downloadForegroundServiceEnabled: Boolean = false
    actual val customServerConnectionsEnabled: Boolean = true
}
