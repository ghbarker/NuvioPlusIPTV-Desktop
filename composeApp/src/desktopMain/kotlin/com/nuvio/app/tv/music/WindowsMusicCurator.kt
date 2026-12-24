/*
 * Nuvio One by zoga2o3-ops and contributors.
 * Adapted for Nuvio + IPTV Desktop. See MEDIA_CREDITS.md.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv.music

import com.nuvio.app.core.storage.DesktopStorage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.IsoFields
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.exp
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class MusicTrackListen(
    val videoId: String,
    val title: String,
    val artist: String,
    val artistId: String? = null,
    val thumbnailUrl: String? = null,
    val plays: Int = 1,
    val lastPlayedMs: Long = 0L,
    val firstPlayedMs: Long = 0L,
)

@Serializable
data class MusicCuratedMix(
    val id: String,
    val name: String,
    val artists: List<String>,
    val tracks: List<Song>,
)

@Serializable
data class MusicCuratedFeed(
    val title: String,
    val tracks: List<Song>,
)

@Serializable
data class MusicRelease(
    val title: String,
    val artist: String,
    val year: Int? = null,
    val thumbnailUrl: String? = null,
    val browseId: String,
    val videoId: String? = null,
)

@Serializable
data class MusicRelatedArtist(
    val name: String,
    val browseId: String,
    val thumbnailUrl: String? = null,
)

@Serializable
data class MusicCuration(
    val quickPicks: List<Song> = emptyList(),
    val dailyMixes: List<MusicCuratedMix> = emptyList(),
    val jumpBackIn: List<Song> = emptyList(),
    val onRepeat: List<Song> = emptyList(),
    val forgotten: List<Song> = emptyList(),
    val because: List<MusicCuratedFeed> = emptyList(),
    val discoverWeekly: MusicCuratedMix? = null,
    val releaseRadar: List<MusicRelease> = emptyList(),
    val fansAlsoLike: List<MusicRelatedArtist> = emptyList(),
    val builtAtMs: Long = 0L,
    val fingerprint: String = "",
    /** No online request answered, so only your own songs are here. Never saved. */
    @kotlinx.serialization.Transient val offline: Boolean = false,
) {
    val isEmpty: Boolean
        get() = quickPicks.isEmpty() && dailyMixes.isEmpty() && jumpBackIn.isEmpty() &&
            onRepeat.isEmpty() && forgotten.isEmpty() && because.isEmpty() &&
            discoverWeekly == null && releaseRadar.isEmpty() && fansAlsoLike.isEmpty()

    /** Whether to show this instead of [current]: one built offline only when there's nothing else. */
    fun replaces(current: MusicCuration): Boolean = (!isEmpty && !offline) || current.isEmpty
}

/**
 * Profile-scoped local listening history backed by [DesktopStorage.Store].
 */
internal class MusicListeningHistory(
    private val store: DesktopStorage.Store,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private var tracks: List<MusicTrackListen> = load()

    fun recordPlay(song: Song, atMs: Long = clock()) {
        val title = song.title.trim()
        if (song.videoId.isBlank() || title.isBlank() || !MusicFilters.isYouTubeTrack(song)) return
        val leadArtist = MusicFilters.splitArtistNames(song.artist).firstOrNull() ?: song.artist
        val artist = MusicFilters.cleanArtistName(leadArtist).ifBlank { "Unknown Artist" }
        val artistId = song.artistId ?: song.artists.firstOrNull()?.browseId?.takeIf { it.isNotBlank() }

        synchronized(lock) {
            val existing = tracks.firstOrNull { it.videoId == song.videoId }
            val updated = MusicTrackListen(
                videoId = song.videoId,
                title = title,
                artist = artist,
                artistId = artistId ?: existing?.artistId,
                thumbnailUrl = song.thumbnailUrl ?: existing?.thumbnailUrl ?: thumbnailFor(song.videoId),
                plays = (existing?.plays ?: 0) + 1,
                lastPlayedMs = maxOf(atMs, existing?.lastPlayedMs ?: 0L),
                firstPlayedMs = existing?.firstPlayedMs?.takeIf { it > 0L } ?: atMs,
            )
            tracks = (listOf(updated) + tracks.filterNot { it.videoId == song.videoId })
                .sortedWith(
                    compareByDescending<MusicTrackListen> { it.plays }
                        .thenByDescending { it.lastPlayedMs },
                )
                .keepListens(MAX_TRACKS, updated)
            persistLocked()
        }
    }

    fun topTracks(limit: Int = 100): List<MusicTrackListen> = synchronized(lock) {
        tracks.take(limit.coerceAtLeast(0))
    }

    fun recents(limit: Int = 50): List<MusicTrackListen> = synchronized(lock) {
        tracks.sortedByDescending { it.lastPlayedMs }.take(limit.coerceAtLeast(0))
    }

    fun heardIds(): Set<String> = synchronized(lock) {
        tracks.mapTo(HashSet()) { it.videoId }
    }

    fun allTracks(): List<MusicTrackListen> = synchronized(lock) {
        tracks.toList()
    }

    fun clear() = synchronized(lock) {
        tracks = emptyList()
        store.updateRaw { it.remove(KEY_HISTORY) }
    }

    private fun load(): List<MusicTrackListen> = runCatching {
        val raw = store.rawGet(KEY_HISTORY) ?: return emptyList()
        json.decodeFromString<List<MusicTrackListen>>(raw)
    }.getOrDefault(emptyList())

    private fun persistLocked() {
        runCatching {
            val encoded = json.encodeToString(tracks)
            store.updateRaw { it[KEY_HISTORY] = encoded }
        }
    }

    companion object {
        private const val KEY_HISTORY = "music_listening_history"
        private const val MAX_TRACKS = 1_000

        /**
         * Cuts a list ordered by plays back to [max]. What goes is the one played longest ago in the
         * least-played quarter, never [justPlayed], so that something new can build up plays.
         */
        internal fun List<MusicTrackListen>.keepListens(max: Int, justPlayed: MusicTrackListen): List<MusicTrackListen> {
            var kept = this
            while (kept.size > max) {
                val drop = kept.takeLast(max / 4 + 1).filter { it != justPlayed }.minByOrNull { it.lastPlayedMs } ?: break
                kept = kept - drop
            }
            return kept
        }

        internal fun decayWeight(
            lastPlayedMs: Long,
            nowMs: Long,
            halfLifeDays: Double = 21.0,
        ): Double {
            if (lastPlayedMs <= 0L) return 0.5
            val days = (nowMs - lastPlayedMs).coerceAtLeast(0L) / DAY_MS.toDouble()
            return exp(-days * LN2 / halfLifeDays)
        }

        private const val DAY_MS = 86_400_000L
        private const val LN2 = 0.6931471805599453
        private fun thumbnailFor(videoId: String) = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
    }
}

/**
 * Pure-JVM taste curator for Windows Music: computes taste fingerprints, caches JSON in
 * [DesktopStorage.Store], and builds personal Home & Discover shelves from local history,
 * likes, playlists, and YouTube Music radios / artist overviews.
 */
internal class WindowsMusicCurator(
    private val store: DesktopStorage.Store,
    private val repository: YtMusicRepository,
    val history: MusicListeningHistory = MusicListeningHistory(store),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val cacheJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val radioGate = Semaphore(4)
    private val pageGate = Semaphore(3)
    private val artistIdCache = ConcurrentHashMap<String, String>()

    private data class ArtistTaste(val key: String, val name: String, val weight: Double)

    private class Taste(
        val artists: List<ArtistTaste>,
        val weightOf: Map<String, Double>,
        val heard: Set<String>,
        val liked: Set<String>,
        val ownByArtist: Map<String, List<Song>>,
        val seeds: List<Song>,
        val artistIds: Map<String, String>,
        val fingerprint: String,
    )

    private data class ArtistOverview(
        val releases: List<MusicRelease>,
        val related: List<MusicRelatedArtist>,
    )

    fun fingerprint(
        liked: List<Song> = emptyList(),
        recents: List<Song> = emptyList(),
        playlistSongs: List<Song> = emptyList(),
    ): String = buildTaste(liked, recents, playlistSongs, clock()).fingerprint

    fun loadCached(): MusicCuration? = runCatching {
        val raw = store.rawGet(KEY_CACHE) ?: return null
        cacheJson.decodeFromString<MusicCuration>(raw)
    }.getOrNull()

    fun saveCached(curation: MusicCuration) {
        runCatching {
            val encoded = cacheJson.encodeToString(curation)
            store.updateRaw { it[KEY_CACHE] = encoded }
        }
    }

    fun clearCache() {
        store.updateRaw { it.remove(KEY_CACHE) }
    }

    fun isStale(curation: MusicCuration, currentFingerprint: String? = null): Boolean {
        val now = clock()
        val built = curation.builtAtMs
        if (built <= 0L) return true
        val zone = ZoneId.systemDefault()
        val builtDay = Instant.ofEpochMilli(built).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val expired = builtDay != today || now - built > 6 * HOUR_MS
        return expired || (currentFingerprint != null && curation.fingerprint != currentFingerprint)
    }

    suspend fun build(
        liked: List<Song> = emptyList(),
        recents: List<Song> = emptyList(),
        playlistSongs: List<Song> = emptyList(),
        region: String? = null,
    ): MusicCuration = withContext(Dispatchers.IO) {
        val now = clock()
        val listens = history.allTracks()
        val taste = buildTaste(liked, recents, playlistSongs, now)
        if (taste.artists.isEmpty() && listens.isEmpty()) {
            return@withContext MusicCuration(builtAtMs = now, fingerprint = taste.fingerprint)
        }

        val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        val daySeed = today.toEpochDay()
        val weekSeed = today.get(IsoFields.WEEK_BASED_YEAR) * 100L +
            today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        val dayRandom = Random(daySeed * 31 + taste.fingerprint.hashCode())
        val weekRandom = Random(weekSeed * 31 + taste.artists.take(3).joinToString().hashCode())

        val ownById = (recents + liked + playlistSongs + listens.map(::listenToSong))
            .associateBy { it.videoId }

        // ---- Jump Back In: recent plays, newest first.
        val jumpBackIn = (history.recents(20).map { ownById[it.videoId] ?: listenToSong(it) } + recents)
            .filter(MusicFilters::isYouTubeTrack)
            .distinctBy { it.videoId }
            .take(20)

        // ---- On Repeat: most played within the last 30 days.
        val onRepeat = listens
            .filter { it.plays >= 2 && now - it.lastPlayedMs < 30 * DAY_MS }
            .sortedWith(
                compareByDescending<MusicTrackListen> {
                    it.plays * MusicListeningHistory.decayWeight(it.lastPlayedMs, now)
                }.thenByDescending { it.plays }.thenByDescending { it.lastPlayedMs },
            )
            .take(20)
            .map { ownById[it.videoId] ?: listenToSong(it) }

        // ---- Forgotten favorites: high play count not played in 30+ days, plus older neglected likes.
        val forgottenFromHistory = listens
            .filter { it.plays >= 3 && now - it.lastPlayedMs >= 30 * DAY_MS }
            .sortedByDescending { it.plays }
            .map { ownById[it.videoId] ?: listenToSong(it) }
        val lastPlayedById = listens.associate { it.videoId to it.lastPlayedMs }
        val forgottenFromLikes = liked.drop(30)
            .filter { (lastPlayedById[it.videoId] ?: 0L) < now - 45 * DAY_MS }
            .shuffled(weekRandom)
        val forgotten = (forgottenFromHistory + forgottenFromLikes)
            .distinctBy { it.videoId }
            .take(20)

        // ---- Network seeds: radios for top seeds + artist overviews for top artists.
        val anchors = taste.artists.take(4)
        val anchorSeeds = anchors.mapNotNull { artist -> taste.ownByArtist[artist.key]?.firstOrNull() }
        val quickSeeds = taste.seeds.take(3)
        val recentSeeds = jumpBackIn
            .filter(MusicFilters::isUsable)
            .distinctBy(::artistKey)
            .take(3)
        val edgeSeeds = liked
            .filter { (taste.weightOf[artistKey(it)] ?: 0.0) < 3.0 && MusicFilters.isUsable(it) }
            .shuffled(weekRandom)
            .distinctBy(::artistKey)
            .take(2)
        val radioSeeds = (quickSeeds + anchorSeeds + recentSeeds + edgeSeeds).distinctBy { it.videoId }

        // Stays false when every online request fails, for example with no connection.
        val reached = AtomicBoolean(false)
        val (radios, overviews) = coroutineScope {
            val radioJobs = radioSeeds.associate { seed ->
                seed.videoId to async { runCatching { fetchRadio(seed, region, reached) }.getOrDefault(emptyList()) }
            }
            val overviewJobs = taste.artists.take(6).map { artist ->
                async {
                    runCatching {
                        fetchArtistOverview(artist.name, taste.artistIds[artist.key], region, reached)
                    }.getOrNull()
                }
            }
            radioJobs.mapValues { it.value.await() } to overviewJobs.awaitAll().filterNotNull()
        }

        fun radioOf(seed: Song): List<Song> = radios[seed.videoId].orEmpty()
        val knownArtists = taste.weightOf.filterValues { it >= 1.0 }.keys
        val used = HashSet<String>()

        // ---- Quick Picks: fresh radio tracks interleaved with familiar favorites.
        val freshQuick = pick(
            pool = interleave(*quickSeeds.map { radioOf(it) }.toTypedArray()).shuffled(dayRandom),
            limit = 12,
            perArtist = 2,
            used = used,
        ) { it.videoId in taste.heard }
        val familiarQuick = pick(
            pool = taste.artists.take(8)
                .flatMap { taste.ownByArtist[it.key].orEmpty().take(3) }
                .shuffled(dayRandom),
            limit = 6,
            perArtist = 1,
            used = used,
        )
        val quickPicks = interleave(freshQuick.take(9), familiarQuick).take(15)

        // ---- Daily Mixes: up to 4 artist-cluster mixes.
        val dailyMixes = anchors.mapIndexedNotNull { index, anchor ->
            val seed = taste.ownByArtist[anchor.key]?.firstOrNull() ?: return@mapIndexedNotNull null
            val pool = radioOf(seed)
            val mixUsed = HashSet<String>()
            val own = pick(taste.ownByArtist[anchor.key].orEmpty().shuffled(dayRandom), 8, 8, mixUsed)
            val neighbours = pool.map(::artistKey)
                .filter { it in knownArtists && it != anchor.key }
                .distinct()
            val neighbourOwn = pick(
                neighbours.flatMap { taste.ownByArtist[it].orEmpty().take(2) }.shuffled(dayRandom),
                8, 2, mixUsed,
            )
            val fresh = pick(pool, 12, 2, mixUsed) { it.videoId in taste.heard }
            val tracks = interleave(own, fresh, neighbourOwn).take(30)
            if (tracks.size < 4) return@mapIndexedNotNull null
            val mixArtists = tracks.map {
                MusicFilters.cleanArtistName(
                    MusicFilters.splitArtistNames(it.artist).firstOrNull() ?: it.artist,
                )
            }.filter { it.isNotBlank() }
                .groupingBy { it }.eachCount().entries
                .sortedByDescending { it.value }.map { it.key }
            MusicCuratedMix(
                id = "daily-${index + 1}",
                name = "Daily Mix ${index + 1}",
                artists = (listOf(anchor.name) +
                    mixArtists.filter { MusicFilters.normalizeArtistName(it) != anchor.key })
                    .take(4),
                tracks = tracks,
            )
        }.mapIndexed { idx, mix ->
            mix.copy(id = "daily-${idx + 1}", name = "Daily Mix ${idx + 1}")
        }

        // ---- Because you listened to…
        val becauseUsed = HashSet<String>()
        val because = recentSeeds.mapNotNull { seed ->
            val items = pick(radioOf(seed), 12, 2, becauseUsed) { it.videoId in taste.heard }
            if (items.size < 3) {
                null
            } else {
                val label = MusicFilters.cleanArtistName(
                    MusicFilters.splitArtistNames(seed.artist).firstOrNull() ?: seed.artist,
                ).ifBlank { MusicFilters.cleanSongTitle(seed.title, seed.artist).ifBlank { seed.title } }
                MusicCuratedFeed(
                    title = "Because you listened to $label",
                    tracks = items,
                )
            }
        }

        // ---- Discover Weekly: unheard radio tracks ranked by radio consensus.
        val allRadio = radios.values.flatten()
        val consensus = allRadio.groupingBy(::artistKey).eachCount()
        val discoverPool = allRadio
            .filter { it.videoId !in taste.heard && it.videoId !in taste.liked }
            .distinctBy { it.videoId }
            .shuffled(weekRandom)
            .sortedByDescending {
                (consensus[artistKey(it)] ?: 0) + if (artistKey(it) !in knownArtists) 2 else 0
            }
        val discoverTracks = pick(discoverPool, 30, 2, HashSet())
        val discoverWeekly = discoverTracks.takeIf { it.size >= 4 }?.let { tracks ->
            MusicCuratedMix(
                id = "discover-weekly-$weekSeed",
                name = "Discover Weekly",
                artists = tracks.map {
                    MusicFilters.cleanArtistName(
                        MusicFilters.splitArtistNames(it.artist).firstOrNull() ?: it.artist,
                    )
                }.filter { it.isNotBlank() }.distinct().take(4),
                tracks = tracks,
            )
        }

        // ---- Release Radar: recent albums & singles from top artists.
        val thisYear = today.year
        val releaseRadar = overviews.flatMap { it.releases }
            .filter { it.year == null || it.year >= thisYear - 1 }
            .sortedByDescending { it.year ?: 0 }
            .distinctBy { it.browseId }
            .take(20)

        // ---- Fans also like: related artists excluding already-known ones.
        val relatedCounts = overviews.flatMap { it.related }
            .groupingBy { it.browseId }.eachCount()
        val fansAlsoLike = overviews.flatMap { it.related }
            .distinctBy { it.browseId }
            .filter { MusicFilters.normalizeArtistName(it.name) !in knownArtists }
            .sortedByDescending { relatedCounts[it.browseId] ?: 0 }
            .take(15)

        val curation = MusicCuration(
            quickPicks = quickPicks,
            dailyMixes = dailyMixes,
            jumpBackIn = jumpBackIn,
            onRepeat = onRepeat,
            forgotten = forgotten,
            because = because,
            discoverWeekly = discoverWeekly,
            releaseRadar = releaseRadar,
            fansAlsoLike = fansAlsoLike,
            builtAtMs = now,
            fingerprint = taste.fingerprint,
            offline = !reached.get(),
        )
        if (!curation.offline) saveCached(curation)
        curation
    }

    private fun buildTaste(
        liked: List<Song>,
        recents: List<Song>,
        playlistSongs: List<Song>,
        now: Long,
    ): Taste {
        val weights = HashMap<String, Double>()
        val names = HashMap<String, String>()
        val artistIds = HashMap<String, String>()

        fun add(song: Song, weight: Double) {
            val key = artistKey(song)
            if (key.isBlank()) return
            weights[key] = (weights[key] ?: 0.0) + weight
            names.putIfAbsent(
                key,
                MusicFilters.cleanArtistName(
                    MusicFilters.splitArtistNames(song.artist).firstOrNull() ?: song.artist,
                ),
            )
            val id = song.artistId ?: song.artists.firstOrNull()?.browseId?.takeIf { it.isNotBlank() }
            if (!id.isNullOrBlank()) artistIds.putIfAbsent(key, id)
        }

        val listens = history.topTracks(1_000)
        listens.forEach { track ->
            add(listenToSong(track), 3.0 * track.plays * MusicListeningHistory.decayWeight(track.lastPlayedMs, now))
        }
        liked.forEachIndexed { index, song -> add(song, if (index < 60) 1.6 else 0.8) }
        playlistSongs.forEach { song -> add(song, 0.5) }
        recents.take(20).forEach { song -> add(song, 1.0) }

        val artists = weights.entries
            .sortedByDescending { it.value }
            .map { ArtistTaste(it.key, names[it.key] ?: it.key, it.value) }

        val playsById = listens.associateBy { it.videoId }
        val own = (listens.map(::listenToSong) + recents + liked + playlistSongs)
            .filter(MusicFilters::isYouTubeTrack)
            .distinctBy { it.videoId }
        val likedIds = liked.mapTo(HashSet()) { it.videoId }
        val ownByArtist = own.groupBy(::artistKey).mapValues { (_, items) ->
            items.sortedByDescending { song ->
                val listen = playsById[song.videoId]
                (listen?.let { it.plays * MusicListeningHistory.decayWeight(it.lastPlayedMs, now) } ?: 0.0) +
                    if (song.videoId in likedIds) 0.5 else 0.0
            }
        }

        val seedPool = listens
            .sortedByDescending { it.plays * MusicListeningHistory.decayWeight(it.lastPlayedMs, now) }
            .map { track -> own.firstOrNull { it.videoId == track.videoId } ?: listenToSong(track) } +
            recents + liked
        val seeds = seedPool
            .filter { MusicFilters.isYouTubeTrack(it) && !MusicFilters.isVariant(it.title) }
            .distinctBy(::artistKey)
            .take(12)

        val heard = buildSet {
            addAll(history.heardIds())
            own.forEach { add(it.videoId) }
        }
        val fingerprint = artists.take(6).joinToString("|") { it.key } +
            "#" + seeds.take(4).joinToString("|") { it.videoId } +
            "#" + liked.size + "#" + playlistSongs.size + "#" + listens.sumOf { it.plays }
        return Taste(artists, weights, heard, likedIds, ownByArtist, seeds, artistIds, fingerprint)
    }

    private suspend fun fetchRadio(seed: Song, region: String?, reached: AtomicBoolean): List<Song> = radioGate.withPermit {
        repository.radio(seed.videoId, region = region)
            .onSuccess { reached.set(true) }
            .getOrNull()
            .orEmpty()
            .filter { it.videoId != seed.videoId && MusicFilters.isUsable(it) }
            .distinctBy { it.videoId }
    }

    private suspend fun artistIdFor(name: String, region: String?, reached: AtomicBoolean): String? {
        val want = MusicFilters.normalizeArtistName(name)
        if (want.isBlank()) return null
        artistIdCache[want]?.let { return it }
        val page = repository.searchPage(name, SearchFilter.ARTISTS, region = region)
            .onSuccess { reached.set(true) }.getOrNull() ?: return null
        val id = page.rows
            .filterIsInstance<SearchResult.Browse>()
            .map { it.item }
            .firstOrNull {
                it.type == BrowseType.ARTIST && MusicFilters.normalizeArtistName(it.title) == want
            }
            ?.browseId
            ?.takeIf { it.isNotBlank() }
        if (id != null) artistIdCache[want] = id
        return id
    }

    private suspend fun fetchArtistOverview(
        name: String,
        knownId: String?,
        region: String?,
        reached: AtomicBoolean,
    ): ArtistOverview? = pageGate.withPermit {
        val id = knownId?.takeIf { it.startsWith("UC") } ?: artistIdFor(name, region, reached) ?: return@withPermit null
        val page = repository.artistPage(id, region = region)
            .onSuccess { reached.set(true) }.getOrNull() ?: return@withPermit null
        val releases = page.shelves
            .filter { shelf ->
                val title = shelf.title.lowercase(Locale.ROOT)
                "album" in title || "single" in title || " ep" in title || title.startsWith("ep")
            }
            .flatMap { it.items }
            .mapNotNull { item ->
                val browseId = item.browseId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                MusicRelease(
                    title = item.title,
                    artist = name,
                    year = YEAR_PATTERN.find(item.subtitle)?.value?.toIntOrNull(),
                    thumbnailUrl = item.thumbnailUrl,
                    browseId = browseId,
                    videoId = item.videoId,
                )
            }
            .distinctBy { it.browseId }

        val related = page.shelves
            .filter { shelf ->
                val title = shelf.title.lowercase(Locale.ROOT)
                "also like" in title || "similar" in title || "related" in title
            }
            .flatMap { it.items }
            .mapNotNull { item ->
                val relatedId = item.browseId?.takeIf { it.startsWith("UC") } ?: return@mapNotNull null
                MusicRelatedArtist(item.title, relatedId, item.thumbnailUrl)
            }
            .distinctBy { it.browseId }

        ArtistOverview(releases, related)
    }

    private fun pick(
        pool: List<Song>,
        limit: Int,
        perArtist: Int,
        used: MutableSet<String>,
        exclude: (Song) -> Boolean = { false },
    ): List<Song> {
        val out = ArrayList<Song>()
        val perArtistCount = HashMap<String, Int>()
        for (item in pool) {
            if (out.size >= limit) break
            if (item.videoId in used || exclude(item)) continue
            if (out.any { MusicFilters.sameSong(it, item) }) continue
            val key = artistKey(item)
            if ((perArtistCount[key] ?: 0) >= perArtist) continue
            perArtistCount[key] = (perArtistCount[key] ?: 0) + 1
            out += item
            used += item.videoId
        }
        return out
    }

    private fun <T> interleave(vararg lists: List<T>): List<T> {
        val out = ArrayList<T>()
        val max = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until max) lists.forEach { list -> list.getOrNull(i)?.let(out::add) }
        return out
    }

    private fun artistKey(song: Song): String =
        MusicFilters.normalizeArtistName(
            MusicFilters.splitArtistNames(song.artist).firstOrNull() ?: song.artist,
        )

    private fun listenToSong(track: MusicTrackListen): Song = Song(
        videoId = track.videoId,
        title = track.title,
        artist = track.artist,
        artists = track.artistId?.let { listOf(ArtistRef(track.artist, it)) }.orEmpty(),
        thumbnailUrl = track.thumbnailUrl ?: "https://i.ytimg.com/vi/${track.videoId}/hqdefault.jpg",
        artistId = track.artistId,
        isVideo = false,
    )

    companion object {
        private const val KEY_CACHE = "music_curation_cache"
        private const val DAY_MS = 86_400_000L
        private const val HOUR_MS = 3_600_000L
        private val YEAR_PATTERN = Regex("""\b(19|20)\d{2}\b""")
    }
}

/** Pure-JVM track/artist normalization and filtering helpers shared by [WindowsMusicCurator]. */
internal object MusicFilters {
    fun isVariant(title: String): Boolean =
        variantWords.any { containsWord(title, it) }

    fun looksLikeTalk(title: String): Boolean =
        talkWords.any { containsWord(title, it) }

    private fun containsWord(text: String, word: String): Boolean =
        Regex(
            "(^|[^\\p{L}\\p{N}])${Regex.escape(word)}([^\\p{L}\\p{N}]|$)",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(text)

    fun sameSong(left: Song, right: Song): Boolean {
        val a = significantTitleTokens(left.title)
        val b = significantTitleTokens(right.title)
        if (a.size < 2 || b.size < 2) return songKey(left) == songKey(right)
        val shared = a.count { it in b }
        return shared.toDouble() / minOf(a.size, b.size) >= 0.6
    }

    fun songKey(song: Song): String {
        val tokens = significantTitleTokens(song.title)
        val titleKey = if (tokens.isEmpty()) {
            song.title.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        } else {
            tokens.sorted().joinToString(" ")
        }
        if (titleKey.isBlank()) return ""
        val artist = normalizeArtistName(song.artist)
        return if (tokens.size >= 2) titleKey else "$artist|$titleKey"
    }

    fun significantTitleTokens(title: String): Set<String> =
        title.lowercase(Locale.ROOT)
            .replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .split(' ')
            .filter { it.length >= 3 && it !in titleStopWords }
            .toSet()

    fun isYouTubeTrack(song: Song): Boolean =
        song.videoId.isNotBlank() &&
            !song.videoId.startsWith("local:") &&
            !song.videoId.startsWith("webdav:") &&
            !song.videoId.startsWith("navidrome:")

    fun isUsable(song: Song): Boolean {
        if (!isYouTubeTrack(song)) return false
        if (isVariant(song.title) || looksLikeTalk(song.title)) return false
        val duration = song.durationMillis()
        return duration == 0L || duration in 45_000L..900_000L
    }

    fun cleanArtistName(author: String?): String {
        var value = author.orEmpty().substringBefore(" • ").substringBefore(" · ").trim()
        if (value.isBlank()) return ""
        if (value.endsWith("VEVO", ignoreCase = true) && value.length > 4) {
            value = value.dropLast(4).trim()
        }
        var changed = true
        while (changed) {
            changed = false
            for (suffix in artistSuffixes) {
                if (value.endsWith(suffix)) {
                    value = value.removeSuffix(suffix).trim()
                    changed = true
                }
            }
        }
        return value.ifBlank { author.orEmpty().substringBefore(" • ").trim() }
    }

    fun normalizeArtistName(author: String?): String {
        var value = author.orEmpty().substringBefore(" • ").substringBefore(" · ").lowercase(Locale.ROOT).trim()
        if (value.isBlank()) return ""
        value = value.removeSuffix(" - topic").removeSuffix(" topic").trim()
        if (value.endsWith("vevo")) value = value.removeSuffix("vevo").trim()
        value = value.removeSuffix(" official")
            .removeSuffix(" official audio")
            .removeSuffix(" official video")
            .trim()
        value = value.replace(Regex("[^\\p{L}\\p{N}]+"), " ").replace(Regex("\\s+"), " ").trim()
        return if (value in ignoredArtists) "" else value
    }

    fun splitArtistNames(byline: String?): List<String> {
        val clean = byline?.substringBefore(" • ")?.substringBefore(" · ")?.trim().orEmpty()
        if (clean.isBlank()) return emptyList()
        return clean.split(Regex("\\s*(?:,|&|\\bfeat\\.?|\\bft\\.?|\\band\\b)\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }

    fun cleanSongTitle(title: String, artist: String?): String {
        var text = title
        if (artist != null) {
            val dash = Regex("^\\s*(.+?)\\s+[-–—]\\s+(.+)$").find(text)
            if (dash != null) {
                val left = normalizeArtistName(dash.groupValues[1])
                val wanted = normalizeArtistName(artist)
                if (left.isNotBlank() && wanted.isNotBlank() && (left.contains(wanted) || wanted.contains(left))) {
                    text = dash.groupValues[2]
                }
            }
        }
        text = text.replace(Regex("[\\[(][^)\\]]*[)\\]]"), " ")
        text = text.replace(Regex("\\s+(?:ft\\.?|feat\\.?|featuring)\\s.*$", RegexOption.IGNORE_CASE), "")
        text = text.replace(Regex("[\"'’‘“”`]"), "")
        return text.replace(Regex("\\s+"), " ").trim()
    }

    private val variantWords = listOf(
        "cover", "karaoke", "instrumental", "nightcore", "slowed", "reverb",
        "8d audio", "sped up", "tribute", "made famous", "in the style of",
        "backing track", "live at", "live from", "live on", "remix",
        "choreography", "dance studio", "guitar lesson", "how to play",
        "tiktok", "fortnite", "mashup", "nonstop", "medley", "compilation",
        "party mix", "mega mix", "dj mix", "playlist",
    )

    private val talkWords = listOf(
        "interview", "reaction", "podcast", "behind the scenes", "making of",
        "tutorial", "unboxing", "review", "trailer", "teaser", "performs",
        "late late show", "homefest", "choreography", "dance studio",
        "guitar lesson", "how to play",
    )

    private val artistSuffixes = listOf(
        " - Topic", " - topic", " VEVO", " vevo", " Official", " official",
        " Official Audio", " Official Video", " - Official",
    )

    private val ignoredArtists = setOf(
        "unknown artist", "music", "youtube music", "various artists", "vevo",
    )

    private val titleStopWords = setOf(
        "the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with", "from",
        "official", "video", "audio", "lyrics", "lyric", "music", "feat", "ft",
        "remix", "version", "edit", "hd", "hq", "visualizer", "visualiser",
        "topic", "live", "performance", "full", "album", "explicit", "remaster",
        "remastered", "legendado", "traducao", "tradução", "clipe", "oficial",
    )
}
