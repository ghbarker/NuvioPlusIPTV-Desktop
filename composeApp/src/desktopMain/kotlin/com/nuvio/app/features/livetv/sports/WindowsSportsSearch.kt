/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.sports

import com.nuvio.app.core.build.AppVersionPolicy
import com.nuvio.app.features.livetv.data.CatchupUrlBuilder
import com.nuvio.app.features.livetv.data.EpgStore
import com.nuvio.app.features.livetv.data.LiveTvDirs
import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.model.EpgProgram
import java.io.DataOutputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.HexFormat
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Windows adaptation of Brian's startup reuse in homelessbrian/NuvioPlusIPTV@f67d90a01.
 * Only the expensive full search is reusable. Guide events and fast picks still run.
 * This snapshot belongs to one scan, separate from matches.json which also contains
 * partial results and user-initiated searches. It never contains channel URLs or headers.
 */
internal class WindowsSportsSearch(
    private val revision: () -> String? = { EpgStore.sportsRevision() },
    private val read: () -> String? = {
        if (LiveTvFiles.size(LiveTvDirs.SPORTS, FILE) in 1L..LIMIT)
            LiveTvFiles.readSmall(LiveTvDirs.SPORTS, FILE) else null
    },
    private val write: (String) -> Unit = { LiveTvFiles.writeSmall(LiveTvDirs.SPORTS, FILE, it) },
) : SportsSearchCache {
    @Serializable
    private data class Hit(
        val index: Int,
        val score: Int,
        val reason: String,
        val program: EpgProgram?,
        val quality: String?,
        val evidence: String?,
        val doubtful: Boolean = false,
    )

    @Serializable
    private data class Snapshot(val at: Long, val games: Map<String, List<Hit>>)

    override fun search(
        input: SportsMatcher.Input,
        profile: Int,
        exclusions: List<String>,
        allowReuse: Boolean,
        scan: () -> SportsMatcher.Result,
    ): SportsMatcher.Result {
        if (!input.readGuide || input.onlyEventId != null || input.requestedIds.isNotEmpty() ||
            input.channels.isEmpty() || input.events.isEmpty()) return scan()
        val guide = optional { revision()?.takeIf { it.isNotBlank() } } ?: return scan()
        val key = optional { signature(input, profile, exclusions, guide) } ?: return scan()
        if (allowReuse) {
            optional { restore(input, key)?.takeIf { revision() == guide } }?.let { return it }
        }
        // A cache failure must never swallow a real search failure or run it twice.
        val result = scan()
        optional {
            if (revision() == guide) {
                val text = if (result.complete && result.matches.isNotEmpty()) encode(input, key, result) else null
                write(text.orEmpty())
            }
        }
        return result
    }

    private fun encode(input: SportsMatcher.Input, key: String, result: SportsMatcher.Result): String? {
        val indices = HashMap<String, Int>(input.channels.size)
        input.channels.forEachIndexed { n, ch -> if (indices.put(ch.key, n) != null) return null }
        val games = linkedMapOf<String, List<Hit>>()
        var count = 0
        var characters = 0L
        for ((event, matches) in result.matches) {
            // Portal archive identity and availability must always be verified afresh.
            if (matches.any { it.channel.stalker != null || it.program?.stalkerProgramId != null ||
                    it.program?.stalkerSourceIdentity != null }) return null
            count += matches.size
            if (count > MAX_HITS) return null
            games[event] = matches.map { m ->
                val reason = m.how.encode()
                val show = m.program
                // Stop before building a large temporary string for an oversized guide.
                characters += reason.length + m.guideEvidenceTitle.orEmpty().length +
                    show?.title.orEmpty().length + show?.description.orEmpty().length
                if (characters > LIMIT) return null
                Hit(indices.getValue(m.channel.key), m.score, reason, show, m.quality, m.guideEvidenceTitle, m.doubtful)
            }
        }
        val body = Json.encodeToString(Snapshot(input.now, games))
        if (body.length > LIMIT || body.toByteArray().size + HEADER > LIMIT) return null
        return key + checksum(body) + body
    }

    private fun restore(input: SportsMatcher.Input, key: String): SportsMatcher.Result? {
        val text = read() ?: return null
        if (text.length <= HEADER || text.length > LIMIT || !text.startsWith(key)) return null
        val body = text.substring(HEADER)
        if (text.substring(key.length, HEADER) != checksum(body)) return null
        val snapshot = Json.decodeFromString<Snapshot>(body)
        if (snapshot.at <= 0 || input.now - snapshot.at !in 0 until FOUR_HOURS || snapshot.games.isEmpty()) return null
        val events = input.events.associateBy { it.id }
        val games = snapshot.games.mapValues { (id, hits) ->
            val event = events[id] ?: return null
            hits.map { hit ->
                val channel = input.channels.getOrNull(hit.index) ?: return null
                if (channel.stalker != null) return null
                val replay = channel.catchup?.let {
                    CatchupUrlBuilder.isAvailable(it, hit.program?.startMs ?: event.startMs, input.now)
                } == true
                ChannelMatch(channel, hit.score, MatchReason.decode(hit.reason), hit.program, hit.quality, replay, hit.evidence, hit.doubtful)
            }
        }
        return SportsMatcher.Result(games, "Sports: reused the full channel search for ${games.size} games", reusedFrom = snapshot.at)
    }

    // Length-prefix each field. Only the digest is saved. Score and clock updates do
    // not change search terms. Order matters for ties, and even an unchanged channel
    // key can have a different title, group, replay capability or observed quality.
    private fun signature(input: SportsMatcher.Input, profile: Int, exclusions: List<String>, guide: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val out = DataOutputStream(DigestOutputStream(OutputStream.nullOutputStream(), md).buffered())
        fun field(s: String?) {
            if (s == null) out.writeInt(-1) else {
                val bytes = s.toByteArray()
                out.writeInt(bytes.size)
                out.write(bytes)
            }
        }
        val zone = ZoneId.systemDefault()
        field("sports-v2")
        field(AppVersionPolicy.displayVersionName)
        out.writeInt(AppVersionPolicy.displayVersionCode)
        out.writeInt(profile)
        field(guide)
        field(zone.id)
        field(Instant.ofEpochMilli(input.now).atZone(zone).toLocalDate().toString())
        out.writeLong(input.shiftMs)
        field(input.settings.toJson())
        field(input.channelRanking?.toString())
        out.writeInt(exclusions.size)
        exclusions.forEach(::field)
        out.writeInt(input.channels.size)
        for (ch in input.channels) {
            field(ch.key)
            field(ch.sourceId)
            field(ch.sourceName)
            field(ch.groupId)
            field(ch.group)
            field(ch.name)
            field(input.quality[ch.key])
            field(ch.catchup?.type)
            out.writeInt(ch.catchup?.days ?: 0)
            out.writeBoolean(ch.stalker != null)
        }
        out.writeInt(input.events.size)
        for (ev in input.events) {
            field(ev.id)
            field(ev.leagueId)
            field(ev.source.name)
            field(ev.state.name)
            field(ev.title)
            field(ev.subtitle)
            field(ev.word)
            out.writeLong(ev.startMs)
            out.writeLong(ev.endMs ?: 0)
            out.writeBoolean(ev.hasTime)
            // Keep the matcher's moving network, guide and multi-day boundaries.
            val offset = ev.startMs - input.now
            out.writeBoolean(offset >= -8 * HOUR)
            out.writeInt(offset.compareTo(-5 * HOUR))
            out.writeBoolean(offset <= SportsMatcher.AHEAD_MS)
            if (!ev.hasTime && ev.endMs != null) {
                out.writeLong(input.now / (15 * 60_000))
                out.writeBoolean(ev.endMs!! + 24 * HOUR < input.now)
                out.writeBoolean(ev.startMs >= input.now)
            }
            for (side in listOf(ev.away, ev.home)) {
                val team = side?.team
                field(team?.id)
                field(team?.name)
                field(team?.fullName)
                field(team?.abbr)
                field(team?.location)
            }
            out.writeInt(ev.broadcasts.size)
            ev.broadcasts.forEach(::field)
            out.writeInt(ev.guideHits.size)
            for ((channel, show) in ev.guideHits) {
                field(channel)
                out.writeLong(show.startMs)
                out.writeLong(show.stopMs)
                field(show.title)
            }
        }
        out.flush()
        return HexFormat.of().formatHex(md.digest())
    }

    private fun checksum(body: String) =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.toByteArray()))

    private inline fun <T> optional(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val FILE = "windows-sports-pass-v1.cache"
        const val LIMIT = 4L * 1024 * 1024
        const val MAX_HITS = 12_000
        const val HEADER = 128
        const val HOUR = 3_600_000L
        const val FOUR_HOURS = 4 * HOUR
    }
}
