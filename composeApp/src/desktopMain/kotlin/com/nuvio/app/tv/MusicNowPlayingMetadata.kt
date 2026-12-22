/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

internal data class MusicLyric(val text: String, val startMs: Long? = null)

internal const val musicLyricsLimit = 256 * 1024
internal const val musicArtworkLimit = 4 * 1024 * 1024
private val lyricStamp = Regex("\\[(\\d{1,4}):([0-5]\\d)(?:[.:](\\d{1,3}))?]")
private val lyricOffset = Regex("^\\[offset:([+-]?\\d+)]$", RegexOption.IGNORE_CASE)
private val lyricTag = Regex("^\\[[a-z]{1,16}:.*]$", RegexOption.IGNORE_CASE)

internal fun parseMusicLyrics(content: String): List<MusicLyric>? {
    val rawLines = content.removePrefix("\uFEFF").lineSequence().map(String::trim).toList()
    val offset = rawLines.firstNotNullOfOrNull {
        lyricOffset.matchEntire(it)?.groupValues?.get(1)?.toLongOrNull()
    }?.coerceIn(-86_400_000L, 86_400_000L) ?: 0L
    val timed = rawLines.flatMap { raw ->
        var end = 0
        buildList {
            while (true) {
                val stamp = lyricStamp.matchAt(raw, end) ?: break
                val (minutes, seconds, fraction) = stamp.destructured
                add((minutes.toLong() * 60_000 + seconds.toLong() * 1_000 +
                    fraction.padEnd(3, '0').toLong() + offset).coerceAtLeast(0L))
                end = stamp.range.last + 1
                while (end < raw.length && raw[end].isWhitespace()) end++
            }
        }.let { stamps ->
            val text = raw.substring(end)
            stamps.map { start -> MusicLyric(text, start) }
        }
    }
    if (timed.any { it.text.isNotBlank() }) return timed.sortedBy { it.startMs }.distinct()
    return rawLines.filter { it.isNotBlank() && !lyricTag.matches(it) && !lyricStamp.matches(it) }
        .map { MusicLyric(it) }.takeIf { it.isNotEmpty() }
}

internal fun activeMusicLyric(lyrics: List<MusicLyric>, positionMs: Long): Int {
    if (lyrics.firstOrNull()?.startMs == null) return -1
    var first = 0
    var last = lyrics.size
    while (first < last) {
        val middle = (first + last) ushr 1
        if (checkNotNull(lyrics[middle].startMs) <= positionMs) first = middle + 1 else last = middle
    }
    return first - 1
}

internal fun readLocalMusicLyrics(file: File): List<MusicLyric>? =
    sequenceOf("lrc", "txt").mapNotNull { extension ->
        readMusicSidecar(file.resolveSibling("${file.nameWithoutExtension}.$extension"), musicLyricsLimit)
            ?.decodeToString()?.let(::parseMusicLyrics)
    }.firstOrNull()

internal fun localArtworkFiles(file: File): Sequence<File> =
    sequenceOf(file.nameWithoutExtension, "cover", "folder").distinct().flatMap { name ->
        sequenceOf("jpg", "jpeg", "png", "webp").map { extension -> file.resolveSibling("$name.$extension") }
    }

internal fun readMusicSidecar(file: File, limit: Int): ByteArray? = runCatching {
    if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return null
    file.inputStream().use { it.readNBytes(limit + 1) }.takeIf { it.size in 1..limit }
}.getOrNull()
