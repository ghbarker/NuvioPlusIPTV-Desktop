/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.app.tv

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import com.nuvio.app.tv.music.BrowseType
import com.nuvio.app.tv.music.HomeShelf
import com.nuvio.app.tv.music.MusicCuratedMix
import com.nuvio.app.tv.music.MusicCuration
import com.nuvio.app.tv.music.OnlineMusicDownloadsState
import com.nuvio.app.tv.music.ShelfItem
import com.nuvio.app.tv.music.Song
import com.nuvio.app.tv.music.UnifiedAccountLibraryState
import com.nuvio.app.tv.music.UnifiedDetailState
import com.nuvio.app.tv.music.UnifiedExploreState
import com.nuvio.app.tv.music.UnifiedHomeState
import com.nuvio.app.tv.music.UnifiedMusicContent
import com.nuvio.app.tv.music.UnifiedMusicTab
import com.nuvio.app.tv.music.UnifiedSearchState
import com.nuvio.app.tv.music.musicAuroraColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class UnifiedMusicScreenTest {
    private val testColorScheme = darkColorScheme(
        primary = Color(0xFF87DCFB),
        onPrimary = Color(0xFF0A1922),
        background = Color(0xFF0C0E13),
        surface = Color(0xFF151923),
        surfaceVariant = Color(0xFF1E2432),
        onBackground = Color.White,
        onSurface = Color.White,
        onSurfaceVariant = Color(0xFFB8BEC9),
    )

    @Test
    fun musicAuroraColorsIsDeterministicAndNonTransparent() {
        val accent = Color(0xFF87DCFB)
        val first = musicAuroraColors("album-midnight-horizon", accent)
        val repeat = musicAuroraColors("album-midnight-horizon", accent)
        assertEquals(first, repeat)
        assertTrue(first.first.alpha > 0.9f)
        assertTrue(first.second.alpha > 0.9f)

        val fallback = musicAuroraColors(null, accent)
        assertEquals(fallback, musicAuroraColors("   ", accent))
        assertTrue(fallback.first.alpha > 0.9f)
        assertNotEquals(first, fallback)
    }

    @Test
    fun unifiedMusicTabsIncludeAllSixTvTabs() {
        assertEquals(
            listOf("Home", "Discover", "Explore", "Library", "Local", "Search"),
            UnifiedMusicTab.entries.map { it.label },
        )
        assertEquals(6, UnifiedMusicTab.entries.size)
    }

    @Test
    fun rendersUnifiedMusicHomeOffscreenAndCapturesScreenshotWhenRequested() = runBlocking {
        withContext(Dispatchers.Main) {
            val quickPicks = listOf(
                Song(videoId = "qp000000001", title = "Midnight Signal", artist = "The Midnight", durationText = "4:12"),
                Song(videoId = "qp000000002", title = "Sunset Boulevard", artist = "FM-84", durationText = "3:58"),
                Song(videoId = "qp000000003", title = "Neon Overdrive", artist = "Timecop1983", durationText = "4:35"),
                Song(videoId = "qp000000004", title = "Electric Rain", artist = "Gunship", durationText = "4:05"),
                Song(videoId = "qp000000005", title = "Nightcall", artist = "Kavinsky", durationText = "4:18"),
            )
            val dailyMixes = listOf(
                MusicCuratedMix("daily-1", "Daily Mix 1", listOf("The Midnight", "FM-84", "Timecop1983"), quickPicks),
                MusicCuratedMix("daily-2", "Daily Mix 2", listOf("Gunship", "Kavinsky"), quickPicks.reversed()),
            )
            val onRepeat = listOf(
                Song(videoId = "or000000001", title = "Los Angeles", artist = "The Midnight", durationText = "5:02"),
                Song(videoId = "or000000002", title = "Running in the Night", artist = "FM-84", durationText = "4:30"),
            )
            val homeShelf = HomeShelf(
                title = "Featured Albums & Singles",
                subtitle = "YouTube Music",
                items = listOf(
                    ShelfItem(
                        title = "Endless Summer",
                        subtitle = "The Midnight · Album",
                        videoId = "hero0000001",
                        browseId = "MPREb_endless",
                        type = BrowseType.ALBUM,
                    ),
                    ShelfItem(
                        title = "Atlas",
                        subtitle = "FM-84 · Album",
                        browseId = "MPREb_atlas",
                        type = BrowseType.ALBUM,
                    ),
                    ShelfItem(
                        title = "Night Drive",
                        subtitle = "Timecop1983 · Album",
                        browseId = "MPREb_nightdrive",
                        type = BrowseType.ALBUM,
                    ),
                    ShelfItem(
                        title = "Dark All Day",
                        subtitle = "Gunship · Album",
                        browseId = "MPREb_darkallday",
                        type = BrowseType.ALBUM,
                    ),
                ),
            )
            val homeState = UnifiedHomeState(
                shelves = listOf(homeShelf),
                curation = MusicCuration(
                    quickPicks = quickPicks,
                    dailyMixes = dailyMixes,
                    onRepeat = onRepeat,
                ),
            )

            val scene = ImageComposeScene(1280, 720, Density(1f)) {
                MaterialTheme(colorScheme = testColorScheme) {
                    UnifiedMusicContent(
                        selectedTab = UnifiedMusicTab.Home,
                        onSelectTab = {},
                        onOpenSideRail = {},
                        activeTitle = "Midnight Signal",
                        activeArtist = "The Midnight",
                        activeArtworkUrl = null,
                        activeLocalFile = null,
                        isPlaying = true,
                        onOpenNowPlaying = {},
                        partyRunning = false,
                        onOpenParty = {},
                        accountName = "Nuvio Listener",
                        accountAvatar = null,
                        onOpenAccount = {},
                        onOpenSettings = {},
                        homeState = homeState,
                        exploreState = UnifiedExploreState(),
                        searchState = UnifiedSearchState(),
                        accountLibraryState = UnifiedAccountLibraryState(signedIn = true),
                        detailState = UnifiedDetailState(),
                        downloadState = OnlineMusicDownloadsState(),
                        likedOnlineSongs = emptyList(),
                        onShelfItemClick = { _, _ -> },
                        onHeroDetails = {},
                        onPlaySongs = { _, _ -> },
                        onPlayMix = {},
                        onLoadMoreHome = {},
                        onRetryHome = {},
                        onMoodClick = {},
                        onMoodBack = {},
                        onRetryExplore = {},
                        onOpenRelease = {},
                        onOpenArtist = {},
                        onOpenBrowseItem = {},
                        onUpdateSearchQuery = {},
                        onSubmitSearch = {},
                        onSelectSearchFilter = {},
                        onLoadMoreSearch = {},
                        onCloseDetail = {},
                        onDownloadSong = {},
                        onDownloadAll = {},
                        onSignInClick = {},
                        onRetryLibrary = {},
                    )
                }
            }
            try {
                repeat(3) { scene.render(System.nanoTime()).close() }
                captureAndVerifyPng(scene, System.getenv("NUVIO_MUSIC_LAYOUT_SCREENSHOT"))
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun auditPictures() = runBlocking {
        withContext(Dispatchers.Main) {
            val quickPicks = listOf(
                Song(videoId = "qp000000001", title = "Midnight Signal", artist = "The Midnight", durationText = "4:12"),
                Song(videoId = "qp000000002", title = "Sunset Boulevard", artist = "FM-84", durationText = "3:58"),
                Song(videoId = "qp000000003", title = "Neon Overdrive", artist = "Timecop1983", durationText = "4:35"),
                Song(videoId = "qp000000004", title = "Electric Rain", artist = "Gunship", durationText = "4:05"),
                Song(videoId = "qp000000005", title = "Nightcall", artist = "Kavinsky", durationText = "4:18"),
            )
            val dailyMixes = listOf(
                MusicCuratedMix("daily-1", "Daily Mix 1", listOf("The Midnight", "FM-84", "Timecop1983"), quickPicks),
                MusicCuratedMix("daily-2", "Daily Mix 2", listOf("Gunship", "Kavinsky"), quickPicks.reversed()),
            )
            val onRepeat = listOf(
                Song(videoId = "or000000001", title = "Los Angeles", artist = "The Midnight", durationText = "5:02"),
                Song(videoId = "or000000002", title = "Running in the Night", artist = "FM-84", durationText = "4:30"),
            )
            val homeShelf = HomeShelf(
                title = "Featured Albums & Singles",
                subtitle = "YouTube Music",
                items = listOf(
                    ShelfItem(
                        title = "Endless Summer",
                        subtitle = "The Midnight · Album",
                        videoId = "hero0000001",
                        browseId = "MPREb_endless",
                        type = BrowseType.ALBUM,
                    ),
                    ShelfItem(
                        title = "Atlas",
                        subtitle = "FM-84 · Album",
                        browseId = "MPREb_atlas",
                        type = BrowseType.ALBUM,
                    ),
                    ShelfItem(
                        title = "Night Drive",
                        subtitle = "Timecop1983 · Album",
                        browseId = "MPREb_nightdrive",
                        type = BrowseType.ALBUM,
                    ),
                    ShelfItem(
                        title = "Dark All Day",
                        subtitle = "Gunship · Album",
                        browseId = "MPREb_darkallday",
                        type = BrowseType.ALBUM,
                    ),
                ),
            )
            val homeState = UnifiedHomeState(
                shelves = listOf(homeShelf),
                curation = MusicCuration(
                    quickPicks = quickPicks,
                    dailyMixes = dailyMixes,
                    onRepeat = onRepeat,
                ),
            )

            val scene = ImageComposeScene(1920, 1080, Density(2f)) {
                MaterialTheme(colorScheme = testColorScheme) {
                    UnifiedMusicContent(
                        selectedTab = UnifiedMusicTab.Home,
                        onSelectTab = {},
                        onOpenSideRail = {},
                        activeTitle = "Midnight Signal",
                        activeArtist = "The Midnight",
                        activeArtworkUrl = null,
                        activeLocalFile = null,
                        isPlaying = true,
                        onOpenNowPlaying = {},
                        partyRunning = false,
                        onOpenParty = {},
                        accountName = "Nuvio Listener",
                        accountAvatar = null,
                        onOpenAccount = {},
                        onOpenSettings = {},
                        homeState = homeState,
                        exploreState = UnifiedExploreState(),
                        searchState = UnifiedSearchState(),
                        accountLibraryState = UnifiedAccountLibraryState(signedIn = true),
                        detailState = UnifiedDetailState(),
                        downloadState = OnlineMusicDownloadsState(),
                        likedOnlineSongs = emptyList(),
                        onShelfItemClick = { _, _ -> },
                        onHeroDetails = {},
                        onPlaySongs = { _, _ -> },
                        onPlayMix = {},
                        onLoadMoreHome = {},
                        onRetryHome = {},
                        onMoodClick = {},
                        onMoodBack = {},
                        onRetryExplore = {},
                        onOpenRelease = {},
                        onOpenArtist = {},
                        onOpenBrowseItem = {},
                        onUpdateSearchQuery = {},
                        onSubmitSearch = {},
                        onSelectSearchFilter = {},
                        onLoadMoreSearch = {},
                        onCloseDetail = {},
                        onDownloadSong = {},
                        onDownloadAll = {},
                        onSignInClick = {},
                        onRetryLibrary = {},
                    )
                }
            }
            try {
                repeat(3) { scene.render(System.nanoTime()).close() }
                scene.render(System.nanoTime()).use { frame ->
                    val full = javax.imageio.ImageIO.read(frame.encodeToData(EncodedImageFormat.PNG)!!.bytes.inputStream())
                    val small = java.awt.image.BufferedImage(960, 540, java.awt.image.BufferedImage.TYPE_INT_RGB)
                    small.createGraphics().apply { drawImage(full, 0, 0, 960, 540, null); dispose() }
                    val out = java.io.ByteArrayOutputStream()
                    javax.imageio.ImageIO.write(small, "jpg", out)
                    java.util.Base64.getEncoder().encodeToString(out.toByteArray()).chunked(4000)
                        .forEach { println("PICTURE music-200 $it") }
                }
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun rendersUpgradedNowPlayingOffscreenAndCapturesScreenshotWhenRequested() = runBlocking {
        withContext(Dispatchers.Main) {
            val scene = ImageComposeScene(1280, 720, Density(1f)) {
                MaterialTheme(colorScheme = testColorScheme) {
                    MusicNowPlayingPreviewSurface(
                        title = "Midnight Signal",
                        artist = "The Midnight",
                        album = "Endless Summer",
                        sourceLabel = "YOUTUBE MUSIC",
                        artworkUrl = null,
                        playing = true,
                        positionSec = 78,
                        durationSec = 252,
                        downloadProgress = 0.68f,
                    )
                }
            }
            try {
                repeat(3) { scene.render(System.nanoTime()).close() }
                captureAndVerifyPng(scene, System.getenv("NUVIO_MUSIC_NP_SCREENSHOT"))
            } finally {
                scene.close()
            }
        }
    }

    private fun captureAndVerifyPng(scene: ImageComposeScene, outputPath: String?) {
        scene.render(System.nanoTime()).use { image ->
            val encoded = assertNotNull(image.encodeToData(EncodedImageFormat.PNG))
            encoded.use { data ->
                val bytes = data.bytes
                assertTrue(bytes.size > 1_000, "Expected non-trivial PNG output, got ${bytes.size} bytes")
                if (!outputPath.isNullOrBlank()) {
                    val file = File(outputPath)
                    file.parentFile?.mkdirs()
                    file.writeBytes(bytes)
                }
            }
        }
    }
}
