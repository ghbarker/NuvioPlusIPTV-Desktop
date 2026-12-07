package com.nuvio.app.features.updater

import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.updates_not_available
import org.jetbrains.compose.resources.getString

actual object AppUpdaterPlatform {
    actual val isSupported: Boolean = false
    actual val hasSingleUpdateChannel: Boolean = true
    actual val releaseSource = AppUpdateReleaseSource(
        owner = "homelessbrian", repo = "NuvioPlusIPTV-Mobile", userAgent = "NuvioPlusIPTV-Windows",
    )
    actual val assetSelector = AppUpdateAssetSelector(listOf(".msi"))
    actual val currentVersionName = com.nuvio.app.core.build.AppVersionPolicy.displayVersionName
    actual val isDebugBuild: Boolean = false

    actual fun getSupportedAbis(): List<String> = emptyList()

    actual fun getIgnoredTag(): String? = null

    actual fun setIgnoredTag(tag: String?) = Unit

    actual fun getUpdateChannel(): String? = null

    actual fun setUpdateChannel(channel: String) = Unit

    actual fun deleteDownloadedUpdate(path: String) = Unit

    actual suspend fun downloadUpdateAsset(
        assetUrl: String,
        assetName: String,
        expectedSha256: String?,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): Result<String> = Result.failure(IllegalStateException(getString(Res.string.updates_not_available)))

    actual fun canInstallDownloadedUpdate(): Boolean = false

    actual fun openInstallPermissionSettings() = Unit

    actual fun installDownloadedUpdate(path: String): Result<Unit> =
        Result.failure(IllegalStateException(runBlocking { getString(Res.string.updates_not_available) }))
}
