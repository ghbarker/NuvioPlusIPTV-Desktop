/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.material3.Text
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import com.nuvio.app.*
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.home.components.HomeHeroTrailerMuteButton
import com.nuvio.app.features.home.components.HomeHeroTrailerSources
import com.nuvio.app.features.home.components.HomePosterHoverTrailer
import com.nuvio.app.features.trailer.TrailerPlaybackSource
import kotlinx.coroutines.delay

internal val LocalHomeSelection = staticCompositionLocalOf<((MetaPreview) -> Unit)?> { null }

@Composable
internal fun TvHomeHero(item: MetaPreview?, modifier: Modifier, open: ((MetaPreview) -> Unit)?, enableTrailers: Boolean = true) {
    val video = LocalTvSurface.current?.playing == true
    val black = Color(0xff0b0b0e)
    BoxWithConstraints(modifier.background(black)) {
        if (video) {
            TvPreviewSlot(Modifier.align(Alignment.CenterEnd).widthIn(max = maxWidth * .55f).heightIn(max = maxHeight * .96f).aspectRatio(16f / 9f))
        } else if (item != null) {
            AsyncImage(item.banner ?: item.landscapePoster ?: item.poster, null,
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.73f), contentScale = ContentScale.Crop)
            if (enableTrailers && AppFeaturePolicy.heroTrailerPlaybackSupported && LocalScreenActive.current &&
                rememberPosterCardStyleUiState().homeHeroTrailerEnabled) {
                key(item.type, item.id) {
                    TvHeroTrailer(item, Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.73f))
                }
            }
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                0f to black, .29f to black, .71f to Color.Transparent
            )).background(Brush.verticalGradient(.55f to Color.Transparent, 1f to black)))
        }
        if (item != null) {
            val compact = maxHeight < 285.dp
            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(if (video) .43f else .51f)
                .padding(horizontal = 24.dp).tvTarget(item.id, first = true)
                .clickable(enabled = open != null) { open?.invoke(item) }.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp)) {
                Text(item.name, color = Color.White, fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 30.sp else 42.sp, lineHeight = if (compact) 34.sp else 46.sp,
                    maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
                val line = listOfNotNull(item.releaseInfo, item.imdbRating?.let { "★ $it" },
                    item.runtime, item.genres.take(3).joinToString("  ·  ")).filter { it.isNotBlank() }
                if (line.isNotEmpty()) Text(line.joinToString("   "), color = Color(0xfff5e4ae),
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.description?.let {
                    Text(it, fontSize = if (compact) 15.sp else 17.sp, lineHeight = 22.sp,
                        color = Color(0xffdbdbde), maxLines = if (compact) 2 else 4, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun TvHeroTrailer(item: MetaPreview, modifier: Modifier) {
    var source by remember { mutableStateOf<TrailerPlaybackSource?>(null) }
    var muted by remember { mutableStateOf(true) }
    // The selection key cancels both the delay and lookup when browsing quickly.
    LaunchedEffect(Unit) {
        delay(800)
        source = try {
            HomeHeroTrailerSources.resolve(item)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    val current = source ?: return
    Box(modifier) {
        HomePosterHoverTrailer(current, !muted, 0, Modifier.fillMaxSize()) { source = null }
        HomeHeroTrailerMuteButton(muted, { muted = !muted },
            Modifier.align(Alignment.TopEnd).padding(16.dp))
    }
}
