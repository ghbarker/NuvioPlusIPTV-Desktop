/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.app.tv

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.app.LocalWindowsTvLayout
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.components.DesktopDetailHero
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.io.File
import kotlin.test.Test

/** Opt-in, offscreen screenshots using artwork supplied outside the repository. */
class VisualPolishCaptureTest {
    @Test fun captureDetailsAndMusic() = runBlocking {
        val folder = System.getenv("NUVIO_VISUAL_POLISH_DIR")?.let(::File) ?: return@runBlocking
        withContext(Dispatchers.Main) {
            suspend fun capture(name: String, content: @Composable () -> Unit) {
                val scene = ImageComposeScene(1366, 768, Density(1f)) {
                    CompositionLocalProvider(LocalWindowsTvLayout provides true) {
                        NuvioTheme(darkTheme = true) { content() }
                    }
                }
                try {
                    repeat(30) { scene.render(System.nanoTime()).close(); delay(50) }
                    scene.render(System.nanoTime()).use { frame ->
                        frame.encodeToData()?.use { data -> File(folder, name).writeBytes(data.bytes) }
                            ?: error("Could not encode screenshot")
                    }
                } finally { scene.close() }
            }
            val art = SkiaImage.makeFromEncoded(File(folder, "interstellar-backdrop.jpg").readBytes())
            try {
                val bitmap = art.toComposeImageBitmap()
                capture("windows-details.png") {
                    Box(Modifier.fillMaxSize().background(Color(0xff10131a))) {
                        Image(bitmap, null, Modifier.fillMaxWidth().height(620.dp), contentScale = ContentScale.Crop)
                        Box(Modifier.fillMaxWidth().height(620.dp).background(Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xff10131a)))))
                        DesktopDetailHero(MetaDetails("fixture", "movie", "Interstellar",
                            description = "A team of explorers travels beyond this galaxy to discover whether mankind has a future among the stars.",
                            releaseInfo = "2014", runtime = "2h 49m", genres = listOf("Adventure", "Science Fiction")),
                            showOverallRatings = true, isMdbListActive = false, playButtonLabel = "Play",
                            isPrimaryPlayEnabled = true, isSaved = false, isWatched = false, ratingOrder = emptyList(), onHeightChanged = {},
                            heroTrailerSourceUrl = null, heroTrailerReady = false, heroTrailerMuted = true,
                            onHeroTrailerMuteToggle = {}, onPlayClick = {}, onPlayLongClick = null,
                            onShuffleClick = {}, shuffleEnabled = false, onWatchedClick = {}, onSaveClick = {},
                            onSaveLongClick = null, tvHeight = 768.dp)
                    }
                }
            } finally { art.close() }
            val albums = listOf("Random Access Memories" to "Daft Punk", "Rumours" to "Fleetwood Mac",
                "Kind of Blue" to "Miles Davis", "OK Computer" to "Radiohead")
            val tracks = albums.mapIndexed { index, (album, artist) ->
                LibraryTrack("fixture-$index", album, artist, album, source = File(folder, "album${index + 1}/track.mp3").path,
                    added = 10L - index, lastPlayed = if (index == 0) 1 else 0)
            }
            capture("windows-music.png") {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Box(Modifier.fillMaxSize().background(Color(0xff10131a)).padding(24.dp)) {
                        MusicHomeShelves(MusicShelf(tracks.associateBy { it.id }), {}, { _, _ -> }, {})
                    }
                }
            }
        }
    }
}
