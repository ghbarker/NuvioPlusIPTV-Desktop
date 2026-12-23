/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.livetv.ui

private const val GUIDE_DAY_MS = 24 * 60 * 60 * 1000L
private const val READ_AHEAD_MS = 2 * 60 * 60 * 1000L

/** In-memory return position. Store only channel identities and viewport coordinates. */
internal data class WindowsGuidePosition(
    val profileGeneration: Long,
    val playlist: String?,
    val openingGroup: String,
    val group: String?,
    val firstChannel: String,
    val firstOffset: Int,
    val channel: String?,
    val programStart: Long?,
    val time: Long?,
) {
    fun matches(profileGeneration: Long, playlist: String?, openingGroup: String, group: String?): Boolean =
        this.profileGeneration == profileGeneration && this.playlist == playlist &&
            this.openingGroup == openingGroup && this.group == group

    fun firstRow(keys: List<String>): Int = keys.indexOf(firstChannel).coerceAtLeast(0)

    fun page(nowSlot: Long, pastSpanMs: Long, futureDays: Int): Int? {
        val savedTime = time ?: return null
        if (savedTime < nowSlot - pastSpanMs || savedTime >= nowSlot + futureDays * GUIDE_DAY_MS) return null
        return ((savedTime - nowSlot).coerceAtLeast(0L) / GUIDE_DAY_MS).toInt()
    }
}

internal data class WindowsGuideReadWindow(val start: Long, val end: Long)

/** Align reads as the mouse moves, with room to reverse direction without waiting on SQLite. */
internal fun windowsGuideReadWindow(
    pageStart: Long,
    pageEnd: Long,
    viewportStart: Long,
    viewportDuration: Long,
): WindowsGuideReadWindow {
    val start = viewportStart.coerceIn(pageStart, pageEnd)
    val block = (start - pageStart) / READ_AHEAD_MS
    val from = pageStart + (block - 1).coerceAtLeast(0L) * READ_AHEAD_MS
    val to = pageStart + (block + 2) * READ_AHEAD_MS + viewportDuration
    return WindowsGuideReadWindow(from, to.coerceAtMost(pageEnd))
}
