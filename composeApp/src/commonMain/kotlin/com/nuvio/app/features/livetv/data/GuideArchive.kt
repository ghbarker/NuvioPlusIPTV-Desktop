/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.PlaylistSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64

/** Decode only bounded, past listings. Some panels send plain text in both fields. */
internal fun xtreamPastRows(body: String, shift: Long, from: Long, until: Long): List<EpgProgram> {
    fun text(raw: String): String {
        val trimmed = raw.trim()
        return runCatching {
            Base64.decode(trimmed).decodeToString(throwOnInvalidSequence = true)
                .takeIf { value -> value.none { it.code < 32 && !it.isWhitespace() } }?.trim()
        }.getOrNull() ?: trimmed
    }
    val rows = (Json.parseToJsonElement(body) as? JsonObject)?.get("epg_listings") as? JsonArray ?: return emptyList()
    return rows.mapNotNull { entry ->
        val obj = entry as? JsonObject ?: return@mapNotNull null
        fun time(key: String) = obj.optString(key).toLongOrNull()?.takeIf { it in 1..32_503_680_000L }?.let { it * 1000 + shift }
        val start = time("start_timestamp") ?: return@mapNotNull null
        val end = time("stop_timestamp") ?: time("end_timestamp") ?: return@mapNotNull null
        if (end <= start || end <= from || end > until) return@mapNotNull null
        val title = text(obj.optString("title")).ifBlank { return@mapNotNull null }
        EpgProgram(start, end, title, text(obj.optString("description")).ifBlank { null })
    }.distinctBy { it.startMs }.sortedBy { it.startMs }
}

/** Owned by a single Guide viewport. Never writes provider data into another profile or the EPG database. */
internal class GuideArchive(private val client: XtreamClient = XtreamClient()) {
    private val backoff = mutableMapOf<String, Long>()
    private val histories = linkedMapOf<String, Pair<Long, List<EpgProgram>>>()
    private val emptyUntil = linkedMapOf<String, Long>()

    suspend fun missing(channel: LiveChannel, source: PlaylistSource, from: Long, until: Long,
                        existing: List<EpgProgram>): List<EpgProgram> {
        val now = LiveTvClock.nowMs()
        val days = channel.catchup?.days ?: return emptyList()
        if (days <= 0 || !source.liveEnabled || !source.isXtream || !source.useEmbeddedEpg ||
            channel.sourceId != source.id || now < (backoff[source.id] ?: 0L)) return emptyList()
        val start = maxOf(from, now - days * 86_400_000L)
        val end = minOf(until, now)
        if (start >= end || !needsArchive(start, end, existing)) return emptyList()
        val id = XtreamClient.xtreamLink.matchEntire(channel.url)?.groupValues?.get(4) ?: return emptyList()
        // A playlist can keep its display key while switching the underlying stream.
        val key = "${channel.key}:$id:${LiveTvRepository.guideShiftMs(channel)}:$days"
        if (now < (emptyUntil[key] ?: 0L)) return emptyList()
        val cached = histories[key]?.takeIf { now - it.first in 0 until 900_000L }
        val history = cached?.second ?: try {
            delay(180)
            val shift = LiveTvRepository.guideShiftMs(channel)
            val rows = withTimeoutOrNull(8_000L) {
                withContext(Dispatchers.Default) {
                    val url = source.xtreamApiUrl() + "&action=get_simple_data_table&stream_id=$id"
                    val body = client.getText(url, source.effectiveUserAgent, 4 * 1024 * 1024)
                    xtreamPastRows(body, shift, now - days * 86_400_000L, now)
                }
            } ?: run {
                backoff[source.id] = now + 15_000L
                return emptyList()
            }
            if (rows.isEmpty()) {
                if (emptyUntil.size >= 48) emptyUntil.remove(emptyUntil.keys.first())
                emptyUntil[key] = now + 15_000L
                return emptyList()
            }
            if (histories.size >= 48) histories.remove(histories.keys.first())
            histories[key] = now to rows
            rows
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is HttpStatusException && e.code in setOf(401, 403, 429)) {
                backoff[source.id] = now + 300_000L
            } else {
                if (emptyUntil.size >= 48) emptyUntil.remove(emptyUntil.keys.first())
                emptyUntil[key] = now + 15_000L
            }
            return emptyList()
        }
        return history.filter { row -> row.stopMs > start && row.startMs < end &&
            existing.none { it.startMs < row.stopMs && it.stopMs > row.startMs } }
    }
}

internal fun needsArchive(start: Long, end: Long, existing: List<EpgProgram>): Boolean {
    var through = start
    for (row in existing) {
        if (through >= end) return false
        if (row.startMs > through) return true
        through = maxOf(through, row.stopMs)
    }
    return through < end
}
