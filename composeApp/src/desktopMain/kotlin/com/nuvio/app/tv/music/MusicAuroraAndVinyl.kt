/*
 * Nuvio One by zoga2o3-ops, samde and contributors.
 * Adapted for Nuvio + IPTV Desktop. See MEDIA_CREDITS.md.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv.music

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.tv.MusicCover
import com.nuvio.app.tvTarget
import java.io.File
import kotlin.math.abs

internal val MusicSurfaceCanvas = Color(0xFF0C0E13)
internal val MusicSurfaceCard = Color(0xFF151923)
internal val MusicSurfaceRaised = Color(0xFF1E2432)
internal val MusicBorderColor = Color.White.copy(alpha = 0.10f)
internal val MusicTextSecondary = Color(0xFFB8BEC9)
internal val MusicTextMuted = Color(0xFF838B99)

private val AuroraSwatchPairs: List<Pair<Color, Color>> = listOf(
    Color(0xFF3E2F6B) to Color(0xFF1F6E7A),
    Color(0xFF6B2D48) to Color(0xFF2E4E7E),
    Color(0xFF23595E) to Color(0xFF4D3673),
    Color(0xFF6D4327) to Color(0xFF2A4D69),
    Color(0xFF2A5C45) to Color(0xFF33497B),
    Color(0xFF5A2E5C) to Color(0xFF275B6B),
    Color(0xFF3A4E7A) to Color(0xFF5E3958),
    Color(0xFF613434) to Color(0xFF29565E),
)

/**
 * Deterministic rich two-tone tint derived from [seed] blended with the active theme [accent].
 */
internal fun musicAuroraColors(seed: String?, accent: Color): Pair<Color, Color> {
    val clean = seed?.trim().orEmpty()
    if (clean.isEmpty()) {
        val primary = lerp(Color(0xFF222836), accent, 0.36f)
        val secondary = lerp(Color(0xFF182230), accent, 0.22f)
        return primary to secondary
    }
    var hash = 1125899906842597L
    for (ch in clean) {
        hash = 31L * hash + ch.code
    }
    val idx = (abs(hash) % AuroraSwatchPairs.size).toInt()
    val (baseFirst, baseSecond) = AuroraSwatchPairs[idx]
    val first = lerp(baseFirst, accent, 0.28f)
    val second = lerp(baseSecond, accent, 0.22f)
    return first to second
}

/** Soft multi-stop aurora wash behind the hero banner and Now Playing screen. */
@Composable
internal fun MusicAuroraBackground(
    seed: String?,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val (first, second) = remember(seed, accent) { musicAuroraColors(seed, accent) }
    Box(
        modifier
            .background(MusicSurfaceCanvas)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        first.copy(alpha = 0.34f),
                        MusicSurfaceCanvas.copy(alpha = 0.92f),
                        second.copy(alpha = 0.24f),
                    ),
                ),
            ),
    )
}

/** Spinning grooved vinyl record that peeks out from behind square artwork. */
@Composable
internal fun MusicVinyl(
    colors: Pair<Color, Color>,
    modifier: Modifier = Modifier,
    spinning: Boolean = true,
) {
    val transition = rememberInfiniteTransition(label = "musicVinyl")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 26_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "musicVinylAngle",
    )
    Canvas(
        modifier.graphicsLayer {
            rotationZ = if (spinning) angle else 0f
        },
    ) {
        val radius = size.minDimension / 2f
        drawCircle(Color(0xFF0A0A0C), radius)
        for (ring in 1..18) {
            drawCircle(
                color = Color.White.copy(alpha = 0.025f + (ring % 3) * 0.012f),
                radius = radius * (ring / 20f),
                style = Stroke(width = 1.1f),
            )
        }
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(colors.first, colors.second),
                center = center,
                radius = radius * 0.36f,
            ),
            radius = radius * 0.36f,
        )
        drawCircle(Color(0xFF0B0B0D), radius = radius * 0.075f)
    }
}

/** Animated 3-bar equalizer indicator; pauses into a calm static shape when paused. */
@Composable
internal fun MusicPlayingIndicator(
    playing: Boolean,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val transition = rememberInfiniteTransition(label = "nowPlayingIndicator")
    val fast by transition.animateFloat(
        initialValue = 0.30f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(420, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "indicatorFast",
    )
    val medium by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(360, delayMillis = 70, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "indicatorMedium",
    )
    val slow by transition.animateFloat(
        initialValue = 0.38f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(520, delayMillis = 140, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "indicatorSlow",
    )
    val bars = if (playing) listOf(fast, medium, slow) else listOf(0.42f, 0.72f, 0.52f)
    Row(
        modifier = modifier.height(14.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        bars.forEach { fraction ->
            Box(
                Modifier
                    .width(2.5.dp)
                    .fillMaxHeight(fraction.coerceIn(0.2f, 1f))
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
    }
}

/** Renders remote URL artwork via Coil, local audio sidecar art via [MusicCover], or a styled placeholder. */
@Composable
internal fun MusicArtworkBox(
    url: String?,
    localFile: File? = null,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    circular: Boolean = false,
) {
    val shape = if (circular) CircleShape else RoundedCornerShape(cornerRadius)
    val accent = MaterialTheme.colorScheme.primary
    val (first, second) = remember(url, localFile, accent) {
        musicAuroraColors(url ?: localFile?.name, accent)
    }
    val imageUrl = remember(url) { url.artworkAt(544) }

    Box(
        modifier
            .clip(shape)
            .background(Color(0xFF141821))
            .background(
                Brush.linearGradient(
                    listOf(
                        first.copy(alpha = 0.55f),
                        second.copy(alpha = 0.35f),
                        Color(0xFF101218),
                    ),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.08f), shape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            !imageUrl.isNullOrBlank() -> AsyncImage(
                model = imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            localFile != null -> MusicCover(
                source = null,
                coverId = null,
                file = localFile,
                modifier = Modifier.fillMaxSize(),
            )
            else -> Icon(
                Icons.Outlined.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.76f),
                modifier = Modifier.fillMaxSize(0.38f),
            )
        }
    }
}

/** Circular download button with animated/determinate Canvas arc progress ring. */
@Composable
internal fun DownloadProgressRingButton(
    progress: Float?,
    downloaded: Boolean,
    failed: Boolean,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val errorColor = MaterialTheme.colorScheme.error
    var focused by remember { mutableStateOf(false) }
    val spinTransition = rememberInfiniteTransition(label = "downloadRingSpin")
    val spinAngle by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "downloadRingSpinAngle",
    )
    val icon = when {
        downloaded -> Icons.Outlined.DownloadDone
        active -> Icons.Outlined.Close
        failed -> Icons.Outlined.Refresh
        else -> Icons.Outlined.Download
    }
    val label = when {
        downloaded -> "Downloaded"
        active -> "Cancel download"
        failed -> "Retry download"
        else -> "Download track"
    }
    val showRing = progress != null || active
    val determinate = progress != null && (!active || progress > 0f)

    Box(
        modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(
                when {
                    focused -> MusicSurfaceRaised
                    downloaded -> accent.copy(alpha = 0.22f)
                    failed -> errorColor.copy(alpha = 0.20f)
                    else -> Color.White.copy(alpha = 0.09f)
                },
            )
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = when {
                    focused -> accent
                    downloaded -> accent.copy(alpha = 0.6f)
                    failed -> errorColor.copy(alpha = 0.6f)
                    else -> Color.White.copy(alpha = 0.16f)
                },
                shape = CircleShape,
            )
            .drawBehind {
                if (showRing) {
                    val stroke = 2.6.dp.toPx()
                    val inset = stroke / 2f
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    drawArc(
                        color = Color.White.copy(alpha = 0.20f),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke),
                    )
                    if (determinate) {
                        val sweep = 360f * (progress ?: 0f).coerceIn(0f, 1f)
                        drawArc(
                            color = accent,
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    } else {
                        drawArc(
                            color = accent,
                            startAngle = spinAngle - 90f,
                            sweepAngle = 110f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                }
            }
            .tvTarget(label)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = when {
                downloaded -> accent
                failed -> errorColor
                focused -> Color.White
                else -> Color.White.copy(alpha = 0.86f)
            },
            modifier = Modifier.size(18.dp),
        )
    }
}
