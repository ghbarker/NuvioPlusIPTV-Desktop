/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.tv.music.ArtistPage
import com.nuvio.app.tv.music.BrowseType
import com.nuvio.app.tv.music.HomeShelf
import com.nuvio.app.tv.music.MusicListeningHistory
import com.nuvio.app.tv.music.ShelfItem
import com.nuvio.app.tv.music.Song
import com.nuvio.app.tv.music.WindowsMusicCurator
import com.nuvio.app.tv.music.YtMusicRepository
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class WindowsMusicCuratorTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun store(name: String = "curator-test") =
        DesktopStorage.Store(name, temp.root.toPath().resolve("$name.properties"))

    @Test
    fun listeningHistoryPersistsAcrossInstancesAndAppliesDecayWeighting() {
        val now = 1_750_000_000_000L
        val dayMs = 86_400_000L
        val backingStore = store("history-persist")

        val history = MusicListeningHistory(backingStore, clock = { now })
        val trackA = Song(videoId = "trkA0000001", title = "Dawnlight", artist = "Solaris", artistId = "UC_solaris")
        val trackB = Song(videoId = "trkB0000002", title = "Nightfall", artist = "Vesper", artistId = "UC_vesper")

        history.recordPlay(trackA, atMs = now - 5 * dayMs)
        history.recordPlay(trackA, atMs = now - 1 * dayMs)
        history.recordPlay(trackB, atMs = now)

        val reloaded = MusicListeningHistory(backingStore, clock = { now })
        assertEquals(setOf("trkA0000001", "trkB0000002"), reloaded.heardIds())
        val top = reloaded.topTracks(10)
        assertEquals("trkA0000001", top[0].videoId)
        assertEquals(2, top[0].plays)
        assertEquals(now - 5 * dayMs, top[0].firstPlayedMs)
        assertEquals(now - 1 * dayMs, top[0].lastPlayedMs)

        val recents = reloaded.recents(10)
        assertEquals(listOf("trkB0000002", "trkA0000001"), recents.map { it.videoId })

        val w0 = MusicListeningHistory.decayWeight(now, now, halfLifeDays = 21.0)
        val w21 = MusicListeningHistory.decayWeight(now - 21 * dayMs, now, halfLifeDays = 21.0)
        val w42 = MusicListeningHistory.decayWeight(now - 42 * dayMs, now, halfLifeDays = 21.0)
        assertTrue(abs(w0 - 1.0) < 0.001)
        assertTrue(abs(w21 - 0.5) < 0.01)
        assertTrue(abs(w42 - 0.25) < 0.01)
    }

    @Test
    fun buildProducesPersonalHomeDiscoverShelvesAndCachesRoundTrip() = runBlocking {
        val now = 1_760_000_000_000L
        val dayMs = 86_400_000L
        val backingStore = store("curator-full")
        val history = MusicListeningHistory(backingStore, clock = { now })

        val recentHot1 = Song("hot00000001", "Neon Horizon", "Solaris", artistId = "UC_solaris", durationText = "3:30")
        val recentHot2 = Song("hot00000002", "Silver Echo", "Vesper", artistId = "UC_vesper", durationText = "3:45")
        val forgottenFav = Song("old00000003", "Amber Skies", "Kairo", artistId = "UC_kairo", durationText = "4:00")

        // Frequent recent plays -> On Repeat & Jump Back In (recentHot2 played most recently)
        repeat(4) { i -> history.recordPlay(recentHot1, atMs = now - (4 - i) * dayMs) }
        repeat(3) { i -> history.recordPlay(recentHot2, atMs = now - (2 - i) * dayMs) }
        // High play count 45 days ago -> Forgotten Favorites
        repeat(5) { history.recordPlay(forgottenFav, atMs = now - 45 * dayMs) }

        val freshBySeed = mapOf(
            "hot00000001" to listOf(
                Song("radA0000001", "Starlight Drift", "Nova", durationText = "3:20"),
                Song("radA0000002", "Glass Harbor", "Zephyr", durationText = "3:40"),
                Song("radA0000003", "Velvet Pulse", "Aether", durationText = "3:50"),
                Song("radA0000004", "Chromatic Rain", "Lyra", durationText = "3:15"),
                Song("radA0000005", "Quiet Satellites", "Helios", durationText = "4:05"),
            ),
            "hot00000002" to listOf(
                Song("radB0000001", "Midnight Harbor", "Nova", durationText = "3:25"),
                Song("radB0000002", "Paper Lanterns", "Orchid", durationText = "3:35"),
                Song("radB0000003", "Driftwood Coast", "Cinder", durationText = "3:55"),
                Song("radB0000004", "Cobalt Dreams", "Mirage", durationText = "3:10"),
                Song("radB0000005", "Soft Thunder", "Boreal", durationText = "4:12"),
            ),
            "old00000003" to listOf(
                Song("radC0000001", "Golden Tide", "Nova", durationText = "3:30"),
                Song("radC0000002", "Warm Static", "Lumen", durationText = "3:18"),
                Song("radC0000003", "Northern Lights", "Tundra", durationText = "3:42"),
                Song("radC0000004", "Copper Horizon", "Sable", durationText = "3:51"),
            ),
        )

        val currentYear = java.time.Instant.ofEpochMilli(now)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalDate().year

        val fakeRepo = object : YtMusicRepository() {
            override suspend fun radio(videoId: String, region: String?): Result<List<Song>> =
                Result.success(freshBySeed[videoId].orEmpty())

            override suspend fun artistPage(browseId: String, region: String?): Result<ArtistPage> =
                Result.success(
                    ArtistPage(
                        browseId = browseId,
                        name = if (browseId == "UC_solaris") "Solaris" else "Vesper",
                        shelves = listOf(
                            HomeShelf(
                                title = "Albums",
                                items = listOf(
                                    ShelfItem(
                                        title = "New Release $browseId",
                                        subtitle = "Album • $currentYear",
                                        browseId = "MPREb_$browseId",
                                        type = BrowseType.ALBUM,
                                    ),
                                ),
                            ),
                            HomeShelf(
                                title = "Fans might also like",
                                items = listOf(
                                    ShelfItem(
                                        title = "Aurora Echo",
                                        subtitle = "Artist",
                                        browseId = "UC_aurora",
                                        type = BrowseType.ARTIST,
                                    ),
                                ),
                            ),
                        ),
                    ),
                )
        }

        val curator = WindowsMusicCurator(
            store = backingStore,
            repository = fakeRepo,
            history = history,
            clock = { now },
        )

        val curation = curator.build(liked = listOf(recentHot1, recentHot2))
        assertFalse(curation.isEmpty)

        // Jump Back In: newest plays first
        assertEquals(listOf("hot00000002", "hot00000001", "old00000003"), curation.jumpBackIn.map { it.videoId })

        // On Repeat: frequent plays within 30 days (excludes 45-day-old track)
        assertEquals(setOf("hot00000001", "hot00000002"), curation.onRepeat.map { it.videoId }.toSet())

        // Forgotten favorites: high play count older than 30 days
        assertEquals(listOf("old00000003"), curation.forgotten.map { it.videoId })

        // Quick Picks populated
        assertTrue(curation.quickPicks.isNotEmpty())

        // Daily Mixes populated
        assertTrue(curation.dailyMixes.isNotEmpty())
        assertEquals("Daily Mix 1", curation.dailyMixes.first().name)

        // Because you listened to... populated
        assertTrue(curation.because.isNotEmpty())
        assertTrue(curation.because.first().title.startsWith("Because you listened to "))

        // Discover Weekly excludes all heard tracks
        val discover = assertNotNull(curation.discoverWeekly)
        assertEquals("Discover Weekly", discover.name)
        assertTrue(discover.tracks.isNotEmpty())
        val heard = history.heardIds()
        assertTrue(discover.tracks.none { it.videoId in heard })

        // Release Radar & Fans Also Like
        assertTrue(curation.releaseRadar.any { it.browseId == "MPREb_UC_solaris" })
        assertEquals(listOf("UC_aurora"), curation.fansAlsoLike.map { it.browseId })

        // Cache round-trip & staleness
        val loaded = assertNotNull(curator.loadCached())
        assertEquals(curation.fingerprint, loaded.fingerprint)
        assertEquals(curation.jumpBackIn.map { it.videoId }, loaded.jumpBackIn.map { it.videoId })
        assertEquals(curation.onRepeat.map { it.videoId }, loaded.onRepeat.map { it.videoId })
        assertEquals(curation.forgotten.map { it.videoId }, loaded.forgotten.map { it.videoId })
        assertEquals(curation.discoverWeekly?.tracks?.map { it.videoId }, loaded.discoverWeekly?.tracks?.map { it.videoId })
        assertFalse(curator.isStale(loaded, currentFingerprint = curation.fingerprint))
        assertTrue(curator.isStale(loaded, currentFingerprint = "different-fingerprint"))
    }
}
