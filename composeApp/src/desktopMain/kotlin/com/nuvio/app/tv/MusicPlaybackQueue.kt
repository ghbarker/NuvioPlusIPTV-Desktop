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

internal const val musicQueueLimit = 2000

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

    fun enqueueLocal(file: File, current: MusicEntry?, playNext: Boolean): MusicPlaybackQueue {
        if (current?.file == file) return this
        val existing = entries.firstOrNull { it.file == file }
        if (existing == null && entries.size >= musicQueueLimit || existing != null && !playNext) return this
        val entry = existing ?: MusicEntry(file)
        fun insert(order: List<MusicEntry>): List<MusicEntry> {
            val reordered = order.filterNot { it === entry }.toMutableList()
            val at = if (playNext) reordered.indexOf(current) + 1 else reordered.size
            reordered.add(at, entry)
            return reordered
        }
        return copy(entries = insert(entries), originalOrder = originalOrder?.let(::insert))
    }

    fun replaceUpcoming(current: MusicEntry, mix: List<MusicEntry>): MusicPlaybackQueue {
        val index = entries.indexOf(current)
        if (index < 0) return this
        val room = musicQueueLimit - 1 - mix.size
        val before = entries.take(index).filterNot { prior -> mix.any { it.sameTrack(prior) } }.takeLast(room.coerceAtLeast(0))
        return if (mix.isEmpty()) this else copy(entries = before + current + mix, originalOrder = null)
    }

    fun savedFiles(): List<File>? = (originalOrder ?: entries).mapNotNull { it.file }.takeIf { savedLocal }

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

private fun MusicEntry.sameTrack(other: MusicEntry): Boolean =
    when {
        onlineSong != null || other.onlineSong != null ->
            onlineSong?.videoId != null && onlineSong.videoId == other.onlineSong?.videoId
        file != null -> file == other.file
        else -> source === other.source && remote?.remoteId == other.remote?.remoteId
    }
