/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.LegacyDesktopAccount
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.serialization.json.Json

/** Folder registrations never enter account sync. A second account gets its own subdirectory. */
internal object DesktopRecordingFolders {
    private val store by lazy { DesktopStorage.store("desktop_recording_folders") }
    private const val KEY = "roots"

    private fun read(): List<String> = store.rawGet(KEY)?.let { Json.decodeFromString<List<String>>(it) }.orEmpty()

    // The recording writer checks ownership of every segment. Avoid drive enumeration,
    // JSON parsing and free-space checks on that path. Switching accounts restarts the app.
    @Volatile private var registered: List<RecordingStorageChoice>? = null

    fun roots(): List<RecordingStorageChoice> = registered ?: synchronized(this) {
        registered ?: buildList {
            val local = DesktopStorage.rootDir.resolve("livetv/recordings").toFile()
            add(RecordingStorageChoice("", "", local.path, 0L))
            for (path in runCatching { read() }.getOrDefault(emptyList())) {
                val root = File(path)
                if (root.isAbsolute) add(choice(root))
            }
        }.also { registered = it }
    }

    fun choices(): List<RecordingStorageChoice> = roots().mapNotNull {
        val root = File(it.root)
        if (it.id.isNotEmpty() && !unlinkedEntry(root, true)) return@mapNotNull null
        RecordingStorageChoice(it.id, it.label, it.root, if (root.exists()) root.usableSpace else root.parentFile.usableSpace)
    }

    private fun choice(root: File): RecordingStorageChoice {
        val uuid = UUID.nameUUIDFromBytes(root.path.toByteArray(Charsets.UTF_8))
        return RecordingStorageChoice(checkNotNull(RecordingStorageSelection.volumeId(uuid.toString())),
            root.path, root.path, 0L)
    }

    @Synchronized fun register(directory: File): RecordingStorageChoice {
        val root = prepare(directory, DesktopStorage.accounts.currentId)
        val paths = read()
        if (root.path !in paths) {
            val next = Json.encodeToString(paths + root.path)
            store.updateRaw { it[KEY] = next }
            check(store.rawGet(KEY) == next)
            registered = null
        }
        return choice(root)
    }

    internal fun prepare(directory: File, account: String): File {
        val parent = directory.canonicalFile
        check(unlinkedEntry(parent, true) && parent.canWrite())
        val name = if (account == LegacyDesktopAccount) "Nuvio Recordings" else "Nuvio Recordings - $account"
        val root = if (parent.name == name) parent else File(parent, name)
        check((root.mkdir() || unlinkedEntry(root, true)) && root.canWrite())
        val probe = Files.createTempFile(root.toPath(), ".nuvio-write-", ".tmp")
        Files.delete(probe)
        return root
    }
}
