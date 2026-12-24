// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/core/storage/DesktopAccounts.kt
package com.nuvio.app.core.storage

import com.nuvio.app.core.deeplink.desktopLaunchLinksFile
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID
import kotlin.Comparator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val LegacyDesktopAccount = "legacy"
private const val AccountsDir = "accounts"
private const val AccountsFile = "desktop-accounts.json"
private const val InstanceLock = ".desktop-instance.lock"
private val preservedLegacyEntries = setOf(AccountsDir, AccountsFile, InstanceLock, desktopLaunchLinksFile, "saved-recordings", "saved-downloads")
// As on the TV, signing out keeps the Live TV setup, recordings and downloads of this PC's own
// (first) slot. An added account's slot goes with its account.
private val keptOnSignOut = setOf(
    "livetv", "livetv-settings.dat", "livetv-device-settings.dat", "databases", "offline-network-recordings",
    "livetv_dns.properties", "livetv_drive_sync.properties", "windows_live_cache.properties",
    "desktop_recording_folders.properties", "downloads", "nuvio_downloads.properties", "playlist_download_folders.properties",
)
private val keptPrefixes = listOf("music-library-", "music-online-downloads-")
private val accountIdPattern = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
private fun isAccountId(id: String) = id == LegacyDesktopAccount || accountIdPattern.matches(id)

@Serializable
internal data class SavedDesktopAccount(
    val id: String,
    val userId: String,
    val email: String?,
    val server: String,
)

@Serializable
internal data class DesktopAccountList(
    val selected: String = LegacyDesktopAccount,
    val accounts: List<SavedDesktopAccount> = emptyList(),
    val pendingWipe: String? = null,
    val legacyAuthMigrated: Boolean = false,
)

internal class DesktopAccountDirectories(private val data: Path, private val cache: Path, private val legacyImages: Path? = null) {
    fun data(id: String): Path = accountPath(data, id)
    fun cache(id: String): Path = accountPath(cache, id)

    // An added account's downloads are moved aside, not deleted.
    private fun detachDownloads(id: String) {
        val downloads = data(id).resolve("downloads")
        if (!Files.isDirectory(downloads, NOFOLLOW_LINKS)) return
        if (!Files.list(downloads).use { it.findAny().isPresent }) return
        val archive = data.resolve("saved-downloads")
        if (!Files.exists(archive, NOFOLLOW_LINKS)) Files.createDirectory(archive)
        check(Files.isDirectory(archive, NOFOLLOW_LINKS))
        Files.move(downloads, archive.resolve(UUID.randomUUID().toString()))
    }

    // Sign-out clears private app state. Preserve completed and partial media offline,
    // outside all selectable account roots. Do not copy it or scan it for a new sign-in.
    private fun detachRecordings(id: String) {
        val live = data(id).resolve("livetv")
        if (!Files.isDirectory(live, NOFOLLOW_LINKS)) return
        val recordings = live.resolve("recordings")
        if (!Files.isDirectory(recordings, NOFOLLOW_LINKS)) return
        if (!Files.list(recordings).use { it.findAny().isPresent }) return
        val archive = data.resolve("saved-recordings")
        if (!Files.exists(archive, NOFOLLOW_LINKS)) Files.createDirectory(archive)
        check(Files.isDirectory(archive, NOFOLLOW_LINKS))
        // Same filesystem. If the directory can't be moved, don't proceed with deletion.
        Files.move(recordings, archive.resolve(UUID.randomUUID().toString()))
    }

    fun wipe(id: String) {
        if (id != LegacyDesktopAccount) {
            detachRecordings(id)
            detachDownloads(id)
        }
        for (root in setOf(data(id), cache(id))) {
            if (!Files.exists(root, NOFOLLOW_LINKS)) continue
            if (id == LegacyDesktopAccount) {
                Files.list(root).use { entries ->
                    entries.filter { entry ->
                        val name = entry.fileName.toString()
                        name !in preservedLegacyEntries &&
                            !(root == data(id) && (name in keptOnSignOut || keptPrefixes.any(name::startsWith)))
                    }
                        .forEach(::deleteTree)
                }
            } else {
                deleteTree(root)
            }
        }
        if (id == LegacyDesktopAccount && legacyImages != null && Files.exists(legacyImages, NOFOLLOW_LINKS)) {
            deleteTree(legacyImages)
        }
    }

    private fun accountPath(base: Path, id: String): Path {
        require(isAccountId(id))
        if (id == LegacyDesktopAccount) return base
        val parent = base.resolve(AccountsDir)
        val slot = parent.resolve(id)
        // Do not use a junction/symlink as an account directory or follow one during a wipe.
        for (path in listOf(parent, slot)) {
            require(!Files.exists(path, NOFOLLOW_LINKS) || Files.isDirectory(path, NOFOLLOW_LINKS))
        }
        return slot
    }

    private fun deleteTree(path: Path) {
        Files.walk(path).use { entries ->
            entries.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }
}

internal class DesktopAccounts(private val root: Path) {
    private val file = root.resolve(AccountsFile)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutableState = MutableStateFlow(read())
    val state = mutableState.asStateFlow()
    // Paths and repository singletons are pinned to this slot until the JVM exits.
    val currentId = state.value.selected

    @Synchronized
    fun remember(userId: String, email: String?, server: String) {
        val current = state.value
        val account = SavedDesktopAccount(currentId, userId, email, server)
        val existing = current.accounts.firstOrNull { it.id == currentId }
        if (existing == account) return
        require(canUseIdentity(userId, server))
        commit(current.copy(accounts = current.accounts.filterNot { it.id == currentId } + account))
    }

    fun canUseIdentity(userId: String, server: String): Boolean {
        val accounts = state.value.accounts
        val existing = accounts.firstOrNull { it.id == currentId }
        return (existing == null || existing.userId == userId && existing.server == server) &&
            accounts.none { it.id != currentId && it.userId == userId && it.server == server }
    }

    fun hasSavedIdentity(): Boolean = state.value.accounts.any { it.id == currentId }

    @Synchronized
    fun switchTo(id: String, relaunch: () -> Unit) {
        val current = state.value
        require(current.accounts.any { it.id == id })
        if (id != currentId) selectAndRelaunch(current.copy(selected = id), relaunch)
    }

    @Synchronized
    fun add(relaunch: () -> Unit) {
        selectAndRelaunch(state.value.copy(selected = UUID.randomUUID().toString()), relaunch)
    }

    @Synchronized
    fun queueSignOut() {
        val current = state.value
        check(current.pendingWipe == null)
        val remaining = current.accounts.filterNot { it.id == currentId }
        val next = remaining.firstOrNull()?.id ?: LegacyDesktopAccount
        commit(current.copy(selected = next, accounts = remaining, pendingWipe = currentId, legacyAuthMigrated = true))
    }

    // Run before starting any repositories, after the old process released SQLite, mpv and caches.
    @Synchronized
    fun completeSignOut(wipe: (String) -> Unit) {
        val current = state.value
        val id = current.pendingWipe ?: return
        wipe(id)
        commit(current.copy(pendingWipe = null))
    }

    @Synchronized
    fun completeLegacyAuthMigration() {
        commit(state.value.copy(legacyAuthMigrated = true))
    }

    private fun selectAndRelaunch(next: DesktopAccountList, relaunch: () -> Unit) {
        val previous = state.value
        commit(next)
        try {
            relaunch()
        } catch (error: Exception) {
            commit(previous)
            throw error
        }
    }

    private fun read(): DesktopAccountList {
        if (Files.notExists(file)) return DesktopAccountList()
        return json.decodeFromString<DesktopAccountList>(Files.readString(file)).also { list ->
            require(isAccountId(list.selected) && list.accounts.all { isAccountId(it.id) })
            require(list.accounts.map { it.id }.distinct().size == list.accounts.size)
            require(list.pendingWipe == null || (isAccountId(list.pendingWipe) &&
                list.accounts.none { it.id == list.pendingWipe }))
        }
    }

    private fun commit(next: DesktopAccountList) {
        if (next == state.value) return
        writeDesktopAccountFile(file, json.encodeToString(next))
        mutableState.value = next
    }
}

// The index and legacy tree are shared by all desktop launches for this install.
// Keep the lock file in place so another process cannot lock a different inode.
internal fun lockDesktopAccountStorage(root: Path): FileChannel? {
    Files.createDirectories(root)
    val channel = FileChannel.open(root.resolve(InstanceLock), CREATE, WRITE, NOFOLLOW_LINKS)
    try {
        if (channel.tryLock() != null) return channel
    } catch (_: OverlappingFileLockException) {
        // Same-process contention is possible in tests.
    } catch (error: Exception) {
        channel.close()
        throw error
    }
    channel.close()
    return null
}

// Both the index (which contains emails) and session files are private on POSIX.
internal fun writeDesktopAccountFile(file: Path, contents: String) {
    Files.createDirectories(file.parent)
    val permissions = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
    val temporary = if (Files.getFileStore(file.parent).supportsFileAttributeView("posix")) {
        Files.createTempFile(file.parent, ".account-", ".tmp", permissions)
    } else {
        Files.createTempFile(file.parent, ".account-", ".tmp")
    }
    try {
        Files.writeString(temporary, contents)
        Files.move(temporary, file, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temporary)
    }
}
