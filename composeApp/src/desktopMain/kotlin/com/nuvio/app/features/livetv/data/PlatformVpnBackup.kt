package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.vpn.WindowsVpnProfiles

internal actual fun exportVpnBackup(legacySnapshot: String?): String? = WindowsVpnProfiles.export(legacySnapshot)

internal actual fun restoreVpnBackup(value: String): Boolean {
    WindowsVpnProfiles.restore(value)
    return true
}

internal actual fun observeVpnBackupChanges(onChange: () -> Unit) = WindowsVpnProfiles.observe(onChange)