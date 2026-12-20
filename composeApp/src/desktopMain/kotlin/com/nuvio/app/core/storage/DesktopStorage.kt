// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/core/storage/DesktopStorage.kt
package com.nuvio.app.core.storage

import com.nuvio.app.features.sharing.SharingPlatform
import java.nio.file.StandardCopyOption
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Comparator
import java.util.Locale
import java.util.Properties
import kotlin.io.path.exists

internal object DesktopStorage {
    private val json = Json { ignoreUnknownKeys = true }
    private val stores = mutableMapOf<String, Store>()

    val appDataDir by lazy { resolveAppDataDir() }
    val accounts by lazy { DesktopAccounts(appDataDir) }
    val legacyImageCacheDir: Path
        get() = if (System.getProperty("os.name").startsWith("Windows")) {
            Paths.get(System.getProperty("java.io.tmpdir")).resolve("coil3_desktop_image_cache")
        } else resolveCacheDir().resolve("images")

    private val directories by lazy {
        val cache = runCatching { resolveCacheDir().also { Files.createDirectories(it) } }
            .getOrElse {
                Paths.get(System.getProperty("java.io.tmpdir")).resolve("nuvio-plus-iptv-cache")
                    .also { Files.createDirectories(it) }
            }
        DesktopAccountDirectories(appDataDir, cache, legacyImageCacheDir)
    }

    val rootDir: Path by lazy {
        directories.data(accounts.currentId).also { Files.createDirectories(it) }
    }

    val cacheDir: Path by lazy {
        directories.cache(accounts.currentId).also { Files.createDirectories(it) }
    }

    fun store(name: String): Store = synchronized(stores) {
        stores.getOrPut(name) { Store(name, rootDir.resolve("$name.properties")) }
    }

    fun acquireInstanceLock() = lockDesktopAccountStorage(appDataDir)

    fun completePendingSignOut() {
        accounts.completeSignOut { directories.wipe(it) }
    }

    fun wipe() {
        synchronized(stores) {
            stores.values.forEach(Store::clearInMemory)
            stores.clear()
        }
        directories.wipe(accounts.currentId)
    }

    private fun resolveAppDataDir(): Path {
        val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        val userHome = Paths.get(System.getProperty("user.home").orEmpty())
        return when {
            osName.contains("mac") -> userHome.resolve("Library/Application Support/Nuvio Plus IPTV")
            osName.contains("win") -> {
                val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
                (appData?.let(Paths::get) ?: userHome.resolve("AppData/Roaming")).resolve("NuvioPlusIPTV")
            }
            else -> {
                val xdgConfig = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
                (xdgConfig?.let(Paths::get) ?: userHome.resolve(".config")).resolve("nuvio-plus-iptv")
            }
        }
    }

    private fun resolveCacheDir(): Path {
        val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        val userHome = Paths.get(System.getProperty("user.home").orEmpty())
        return when {
            osName.contains("mac") -> userHome.resolve("Library/Caches/Nuvio Plus IPTV")
            osName.contains("win") -> {
                val localAppData = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                (localAppData?.let(Paths::get) ?: userHome.resolve("AppData/Local")).resolve("NuvioPlusIPTV/Cache")
            }
            else -> {
                val xdgCache = System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }
                (xdgCache?.let(Paths::get) ?: userHome.resolve(".cache")).resolve("nuvio-plus-iptv")
            }
        }
    }

    internal class Store(
        private val name: String,
        private val file: Path,
    ) {
        private val lock = Any()
        private val properties = Properties()
        private var loaded = false

        fun contains(key: String): Boolean = getString(key) != null

        fun getString(key: String): String? = SharingPlatform.visibleValue(name, key, ::rawGet)

        fun putString(key: String, value: String?) {
            SharingPlatform.writeSetting(name, key, value, this)
        }

        internal fun rawGet(key: String): String? = synchronized(lock) {
            ensureLoaded()
            properties.getProperty(key)
        }

        internal fun updateRaw(guard: () -> Unit = {}, write: (MutableMap<String, String>) -> Unit): Boolean =
            synchronized(lock) {
                ensureLoaded()
                val previous = properties.stringPropertyNames().associateWith(properties::getProperty)
                val next = previous.toMutableMap()
                write(next)
                if (previous == next) return@synchronized false
                val contents = Properties().apply { putAll(next) }
                persist(contents, guard)
                properties.clear()
                properties.putAll(contents)
                true
            }

        fun getBoolean(key: String): Boolean? =
            getString(key)?.toBooleanStrictOrNull()

        fun putBoolean(key: String, value: Boolean) {
            putString(key, value.toString())
        }

        fun getInt(key: String): Int? =
            getString(key)?.toIntOrNull()

        fun putInt(key: String, value: Int) {
            putString(key, value.toString())
        }

        fun getFloat(key: String): Float? =
            getString(key)?.toFloatOrNull()

        fun putFloat(key: String, value: Float) {
            putString(key, value.toString())
        }

        fun getStringSet(key: String): Set<String>? =
            getString(key)?.let { payload ->
                runCatching { json.decodeFromString<List<String>>(payload).toSet() }.getOrNull()
            }

        fun putStringSet(key: String, values: Set<String>) {
            putString(key, json.encodeToString(values.toList()))
        }

        fun remove(key: String) { updateRaw { it.remove(key) } }
        fun clear() { updateRaw { it.clear() } }

        fun removeAll(keys: Iterable<String>) { updateRaw { raw -> keys.forEach(raw::remove) } }

        fun clearInMemory() = synchronized(lock) {
            properties.clear()
            loaded = false
        }

        private fun ensureLoaded() {
            if (loaded) return
            loaded = true
            properties.clear()
            if (!file.exists()) return
            runCatching {
                Files.newInputStream(file).use { input ->
                    properties.load(input)
                }
            }
        }

        private fun persist(contents: Properties, guard: () -> Unit) {
            Files.createDirectories(file.parent)
            val temporary = Files.createTempFile(file.parent, "preferences-", ".tmp")
            try {
                temporary.toFile().outputStream().use { output ->
                    contents.store(output, "Nuvio desktop preferences")
                    output.fd.sync()
                }
                guard()
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
    }
}
