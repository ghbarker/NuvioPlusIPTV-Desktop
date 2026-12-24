/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record

/** The part of a file an HLS piece is (#EXT-X-BYTERANGE, or BYTERANGE in #EXT-X-MAP). */
internal data class HlsByteRange(val offset: Long, val length: Long) {
    val end: Long get() = offset + length
    val header: String get() = "bytes=$offset-${end - 1}"

    companion object {
        /** "length[@offset]"; without an offset it carries on at [nextOffset]. */
        fun parse(value: String, nextOffset: Long): HlsByteRange? {
            val length = value.substringBefore('@').trim().toLongOrNull()?.takeIf { it > 0 } ?: return null
            val offset = if ('@' in value) value.substringAfter('@').trim().toLongOrNull()?.takeIf { it >= 0 } ?: return null else nextOffset
            return HlsByteRange(offset, length)
        }
    }
}

/** Copies [input] to [write], or only [range] of it; [whole]: the server sent the file from its start. */
internal inline fun copyRecording(
    range: HlsByteRange?,
    whole: Boolean,
    buffer: ByteArray,
    shouldStop: () -> Boolean,
    read: (ByteArray, Int) -> Int,
    write: (ByteArray, Int) -> Unit,
) {
    var skip = if (range != null && whole) range.offset else 0L
    var left = range?.length ?: Long.MAX_VALUE
    while (left > 0) {
        if (shouldStop()) return
        val n = read(buffer, minOf(if (skip > 0) skip else left, buffer.size.toLong()).toInt())
        if (n < 0) break
        if (n == 0) continue
        if (skip > 0) { skip -= n; continue }
        write(buffer, n)
        if (range != null) left -= n
    }
    if (range != null && left > 0) error("Incomplete byte range")
}
