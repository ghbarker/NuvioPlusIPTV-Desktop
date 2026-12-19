package com.nuvio.app.features.updater

import com.nuvio.app.core.storage.DesktopStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

actual object AppUpdaterPlatform {
    actual val isSupported = com.nuvio.app.isWindows
    actual val hasSingleUpdateChannel = true
    actual val releaseSource = AppUpdateReleaseSource(
        owner = "ghbarker", repo = "NuvioPlusIPTV-Desktop", userAgent = "NuvioPlusIPTV-Windows",
    )
    actual val assetSelector = AppUpdateAssetSelector(listOf(".msi"))
    actual val currentVersionName = com.nuvio.app.core.build.AppVersionPolicy.displayVersionName
    actual val isDebugBuild = false
    private val store by lazy { DesktopStorage.store("windows_updates") }
    private val downloads = ConcurrentHashMap<String, String>()

    actual fun getSupportedAbis(): List<String> = emptyList()
    actual fun getIgnoredTag(): String? = store.getString("ignored")
    actual fun setIgnoredTag(tag: String?) { store.putString("ignored", tag) }
    actual fun getUpdateChannel(): String? = UpdateChannel.STABLE.storedValue
    actual fun setUpdateChannel(channel: String) = Unit

    actual fun deleteDownloadedUpdate(path: String) {
        if (downloads.remove(path) != null) runCatching { Files.deleteIfExists(Path.of(path)) }
    }

    internal fun installerUri(url: String, assetName: String): URI {
        val address = URI(url)
        val prefix = "/${releaseSource.owner}/${releaseSource.repo}/releases/download/"
        require(address.scheme == "https" && address.rawAuthority == "github.com" &&
            address.query == null && address.fragment == null &&
            address.path.startsWith(prefix) && address.path.removePrefix(prefix).matches(
                Regex("""v?\d+\.\d+\.\d+/""" + Regex.escape(assetName))) &&
            assetName.matches(Regex("""[a-zA-Z0-9 ._-]+\.msi""", RegexOption.IGNORE_CASE))
        ) { "Unexpected Windows installer location." }
        return address
    }

    internal fun verifyInstaller(file: Path, expected: String) {
        require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) { "Windows installer missing." }
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        check(UpdateChecksum.matches(expected, digest.digest().joinToString("") { "%02x".format(it) })) {
            "The Windows installer did not match the published checksum."
        }
    }

    actual suspend fun downloadUpdateAsset(
        assetUrl: String,
        assetName: String,
        expectedSha256: String?,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): Result<String> = runCatching {
        val context = currentCoroutineContext()
        runInterruptible(Dispatchers.IO) {
            val expected = requireNotNull(UpdateChecksum.fromDigest(expectedSha256)) { "Missing Windows checksum." }
            val request = okhttp3.Request.Builder().url(installerUri(assetUrl, assetName).toString())
                .header("User-Agent", releaseSource.userAgent).build()
            val dir = Files.createDirectories(DesktopStorage.cacheDir.resolve("windows-updates"))
            val file = Files.createTempFile(dir, "NuvioPlusIPTV-", ".msi")
            try {
                val client = com.nuvio.app.features.addons.desktopHttpClient.newBuilder()
                    .callTimeout(20, java.util.concurrent.TimeUnit.MINUTES).build()
                client.newCall(request).execute().use { response ->
                    checkNotNull(response.body).byteStream().use { input ->
                        check(response.code == 200) { "Installer download failed (HTTP ${response.code})." }
                        val total = response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
                        Files.newOutputStream(file).use { output ->
                            val buffer = ByteArray(128 * 1024)
                            var bytes = 0L
                            while (true) {
                                context.ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                bytes += n
                                check(bytes <= 2_147_483_648L) { "Installer exceeds the supported size." }
                                output.write(buffer, 0, n)
                                onProgress(bytes, total)
                            }
                            check(bytes > 0 && (total == null || bytes == total)) { "Incomplete installer." }
                        }
                    }
                }
                verifyInstaller(file, expected)
                context.ensureActive()
                downloads[file.toString()] = expected
                file.toString()
            } catch (error: Throwable) {
                Files.deleteIfExists(file)
                throw error
            }
        }
    }

    actual fun canInstallDownloadedUpdate(): Boolean = isSupported
    actual fun openInstallPermissionSettings() = Unit
    actual fun installDownloadedUpdate(path: String): Result<Unit> = runCatching {
        require(isSupported)
        val checksum = requireNotNull(downloads[path]) { "Download the update again before installing." }
        verifyInstaller(Path.of(path), checksum)
        val installer = Path.of(System.getenv("SystemRoot"), "System32", "msiexec.exe")
        ProcessBuilder(installer.toString(), "/i", path).start()
        Unit
    }
}
