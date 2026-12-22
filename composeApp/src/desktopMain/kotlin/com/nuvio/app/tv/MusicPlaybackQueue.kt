/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import java.io.File
import kotlin.random.Random

internal enum class MusicRepeatMode(val label: String) {
    Off("Off"), All("All"), One("One")
}

internal data class MusicPlaybackQueue(
    val profile: String?,
    val savedLocal: Boolean,
    val entries: List<MusicEntry>,
    private val originalOrder: List<MusicEntry>? = null
) {
    val shuffled get() = originalOrder != null

    fun adjacent(item: MusicEntry?, direction: Int): MusicEntry? {
        val index = entries.indexOf(item)
        return if (index < 0) null else entries.getOrNull(index + direction)
    }

    fun skipTarget(item: MusicEntry?, direction: Int, repeat: MusicRepeatMode): MusicEntry? {
        if (item !in entries || (direction != -1 && direction != 1)) return null
        return adjacent(item, direction)
            ?: entries.firstOrNull().takeIf { direction == 1 && repeat == MusicRepeatMode.All }
    }

    fun afterEnd(item: MusicEntry, autoplay: Boolean, repeat: MusicRepeatMode): MusicEntry? = when {
        item !in entries -> null
        repeat == MusicRepeatMode.One -> item
        autoplay || repeat == MusicRepeatMode.All -> skipTarget(item, 1, repeat)
        else -> null
    }

    fun toggleShuffle(current: MusicEntry?, random: Random = Random.Default): MusicPlaybackQueue {
        val original = originalOrder
        if (original != null) return copy(entries = original, originalOrder = null)
        val active = entries.firstOrNull { it === current }
        val shuffledEntries = listOfNotNull(active) + entries.filterNot { it === active }.shuffled(random)
        return copy(entries = shuffledEntries, originalOrder = entries)
    }

    fun move(item: MusicEntry, direction: Int): MusicPlaybackQueue {
        val index = entries.indexOf(item)
        val target = index + direction
        if (index < 0 || target !in entries.indices || (direction != -1 && direction != 1)) return this
        return copy(entries = entries.toMutableList().apply { add(target, removeAt(index)) })
    }

    fun without(item: MusicEntry, current: MusicEntry?) =
        if (item === current) this else filterEntries { it !== item }

    fun keepCurrent(current: MusicEntry?) =
        if (current in entries) filterEntries { it === current } else this

    fun filterEntries(predicate: (MusicEntry) -> Boolean) =
        copy(entries = entries.filter(predicate), originalOrder = originalOrder?.filter(predicate))

    fun withLocalFiles(files: List<File>): MusicPlaybackQueue {
        val existing = entries.associateBy { it.file }
        val savedOrder = files.map { existing[it] ?: MusicEntry(it) }
        if (!shuffled) return copy(entries = savedOrder)
        val saved = savedOrder.toHashSet()
        val old = entries.toHashSet()
        return copy(entries = entries.filter { it in saved } + savedOrder.filterNot { it in old },
            originalOrder = savedOrder)
    }
}
