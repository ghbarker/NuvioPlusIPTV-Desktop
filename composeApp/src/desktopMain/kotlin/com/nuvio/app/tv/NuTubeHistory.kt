/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class NuTubeHistoryEntry(
    val tile: MediaTile,
    val position: Int,
    val duration: Int,
    val watchedAt: Long,
) {
    val percent get() = if (duration > 0) (100L * position / duration).toInt().coerceIn(0, 100) else 0
    val finished get() = percent >= 95 || (duration > 120 && position >= duration - 20)
    val artwork get() = tile.art.ifBlank { "https://i.ytimg.com/vi/${tile.videoId}/hqdefault.jpg" }
}

/** Device-local history for the account/profile identity already used by the media room. */
internal class NuTubeHistory(private val store: DesktopStorage.Store) {
    private val saved = MutableStateFlow(load())
    val entries = saved.asStateFlow()
    private val unfinished = MutableStateFlow(continueFrom(saved.value))
    val continueWatching = unfinished.asStateFlow()

    fun resume(tile: MediaTile): Int = if (tile.live || tile.upcoming) 0 else saved.value.firstOrNull {
        it.tile.videoId == tile.videoId && !it.finished
    }?.position ?: 0

    @Synchronized fun record(tile: MediaTile, position: Int, duration: Int, watchedAt: Long = System.currentTimeMillis()) {
        val video = historyTile(tile) ?: return
        if (position < 1 || duration < 1) return
        val entry = NuTubeHistoryEntry(video, position.coerceAtMost(duration), duration, watchedAt)
        val previous = saved.value.firstOrNull { it.tile.videoId == video.videoId }
        if (previous != null && (previous.watchedAt > watchedAt || previous.copy(watchedAt = watchedAt) == entry)) return
        replace((listOf(entry) + saved.value.filter { it.tile.videoId != video.videoId })
            .sortedByDescending { it.watchedAt }.take(LIMIT))
    }

    @Synchronized fun remove(tile: MediaTile) {
        val id = tile.videoId ?: return
        replace(saved.value.filterNot { it.tile.videoId == id })
    }

    private fun replace(items: List<NuTubeHistoryEntry>) {
        if (items == saved.value) return
        val raw = if (items.isEmpty()) null else Json.encodeToString(items)
        // Progress still works this session if the profile directory is temporarily unwritable.
        runCatching { store.updateRaw { if (raw == null) it.remove(KEY) else it[KEY] = raw } }
        saved.value = items
        unfinished.value = continueFrom(items)
    }

    private fun load(): List<NuTubeHistoryEntry> {
        val raw = store.rawGet(KEY)?.takeIf { it.length <= 262144 } ?: return emptyList()
        return runCatching { Json.decodeFromString<List<NuTubeHistoryEntry>>(raw) }.getOrNull().orEmpty()
            .asSequence().mapNotNull { entry ->
                val tile = historyTile(entry.tile) ?: return@mapNotNull null
                if (entry.position !in 1..entry.duration) return@mapNotNull null
                entry.copy(tile = tile)
            }.sortedByDescending { it.watchedAt }.distinctBy { it.tile.videoId }.take(LIMIT).toList()
    }

    private fun historyTile(tile: MediaTile) = MediaLinks.safeTile(tile)?.takeIf { it.playable && !it.live && !it.upcoming }

    private fun continueFrom(items: List<NuTubeHistoryEntry>) = items.asSequence()
        .filter { it.position >= 5 && !it.finished }.take(30).toList()

    companion object {
        private const val KEY = "progress"
        private const val LIMIT = 200
        private val profiles = mutableMapOf<String, NuTubeHistory>()

        @Synchronized fun forProfile(profile: String): NuTubeHistory = profiles.getOrPut(profile) {
            NuTubeHistory(DesktopStorage.store("nutube-history-$profile"))
        }
    }
}
