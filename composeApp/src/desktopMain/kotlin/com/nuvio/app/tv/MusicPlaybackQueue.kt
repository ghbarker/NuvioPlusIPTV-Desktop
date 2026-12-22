/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import java.io.File

internal data class MusicPlaybackQueue(
    val profile: String?,
    val savedLocal: Boolean,
    val entries: List<MusicEntry>
) {
    fun adjacent(item: MusicEntry?, direction: Int): MusicEntry? {
        val index = entries.indexOf(item)
        return if (index < 0) null else entries.getOrNull(index + direction)
    }

    fun without(item: MusicEntry, current: MusicEntry?) =
        if (item === current) this else copy(entries = entries - item)

    fun keepCurrent(current: MusicEntry?) =
        if (current in entries) copy(entries = listOfNotNull(current)) else this

    fun withLocalFiles(files: List<File>): MusicPlaybackQueue {
        val existing = entries.associateBy { it.file }
        return copy(entries = files.map { existing[it] ?: MusicEntry(it) })
    }
}
