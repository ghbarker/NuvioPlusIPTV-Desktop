/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.features.livetv.ui.DragRow
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.TvChoice
import com.nuvio.app.tvTarget
import java.io.File
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Bound decoded artwork across the browser and detail screens. Keys retain the
// source identity so equal provider IDs from different accounts cannot mix.
private object MusicCoverCache {
    private val images = object : LinkedHashMap<Any, ImageBitmap>(48, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, ImageBitmap>?) = size > 48
    }
    @Synchronized fun get(key: Any) = images[key]
    @Synchronized fun put(key: Any, image: ImageBitmap) { images[key] = image }
}

internal fun decodeCover(bytes: ByteArray): ImageBitmap? = runCatching {
    ImageIO.createImageInputStream(bytes.inputStream()).use { input ->
        val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
        try {
            reader.input = input
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            if (width !in 1..12000 || height !in 1..12000) return null
            val sample = ((maxOf(width, height) + 319) / 320).coerceAtLeast(1)
            val params = reader.defaultReadParam.apply { setSourceSubsampling(sample, sample, 0, 0) }
            val image = reader.read(0, params)
            val encoded = ByteArrayOutputStream()
            ImageIO.write(image, "png", encoded)
            decodeMusicArtwork(encoded.toByteArray())
        } finally { reader.dispose() }
    }
}.getOrNull()

@Composable
internal fun MusicCover(source: MusicServer?, coverId: String?, file: File?, modifier: Modifier) {
    val key = remember(source, coverId, file) {
        when {
            source != null && !coverId.isNullOrBlank() -> Triple(source, coverId, 160)
            file != null -> file to file.lastModified()
            else -> null
        }
    }
    val art by produceState<ImageBitmap?>(null, key) {
        if (key == null) { value = null; return@produceState }
        value = MusicCoverCache.get(key) ?: run {
            val image = when {
                source != null && coverId != null -> source.artwork(coverId, 160)?.readMusicResponse<ImageBitmap?>(null) { response ->
                    if (!response.isSuccessful) null else {
                        val bytes = response.body.byteStream().readNBytes(musicArtworkLimit + 1)
                        bytes.takeIf { it.size in 1..musicArtworkLimit }?.let(::decodeCover)
                    }
                }
                file != null -> withContext(Dispatchers.IO) {
                    localArtworkFiles(file).firstNotNullOfOrNull {
                        readMusicSidecar(it, musicArtworkLimit)?.let(::decodeCover)
                    }
                }
                else -> null
            }
            if (image != null) MusicCoverCache.put(key, image)
            image
        }
    }
    MusicArt(art, modifier)
}

@Composable
internal fun MusicHomeShelves(
    shelf: MusicShelf, onOpenAlbum: (String) -> Unit, onPlay: (List<LibraryTrack>, Int) -> Unit,
    onLibrary: () -> Unit,
) {
    val recent = remember(shelf) { shelf.tracks.values.filter { it.lastPlayed > 0 }.sortedByDescending { it.lastPlayed }.take(20) }
    val onRepeat = remember(shelf) { shelf.tracks.values.filter { it.plays >= 2 }.sortedByDescending { it.plays }.take(20) }
    val liked = remember(shelf) { shelf.tracks.values.filter { it.liked }.sortedByDescending { it.added }.take(20) }
    val recentlyAdded = remember(shelf) { shelf.tracks.values.sortedByDescending { it.added }.take(20) }
    val albums = remember(shelf) {
        shelf.grouped(shelf.tracks.values.filter { it.album.isNotBlank() })
            .sortedByDescending { group -> group.maxOf { it.added } }.take(20)
    }
    val hero = recent.firstOrNull() ?: shelf.tracks.values.maxByOrNull { it.added }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(vertical = 16.dp)) {
        if (hero == null) item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tx(Res.string.wct_music), style = MaterialTheme.typography.headlineLarge)
                Text(tx(Res.string.wct_your_recently_played_songs_albums_and_fa),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TvChoice(tx(Res.string.wct_open_library), false, Icons.Outlined.LibraryMusic, click = onLibrary)
            }
        } else item {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    MusicCover(null, null, hero.path?.let(::File), Modifier.size(112.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (recent.isNotEmpty()) tx(Res.string.wct_recently_played) else tx(Res.string.wct_recently_added),
                            style = MaterialTheme.typography.labelLarge)
                        Text(hero.title, style = MaterialTheme.typography.headlineSmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (hero.artist.isNotBlank()) Text(hero.artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TvChoice(tx(Res.string.wct_play), true, Icons.Outlined.PlayArrow) { onPlay(listOf(hero), 0) }
                    }
                }
            }
        }
        fun tracks(title: String, songs: List<LibraryTrack>) {
            if (songs.isEmpty()) return
            item { Text(title, style = MaterialTheme.typography.titleLarge) }
            item {
                DragRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(songs, key = { _, song -> "$title:${song.id}" }) { index, song ->
                        MusicShelfTile(song.title, song.artist, song.path?.let(::File)) { onPlay(songs, index) }
                    }
                }
            }
        }
        tracks(tx(Res.string.wct_continue_listening), recent)
        tracks(tx(Res.string.wct_on_repeat), onRepeat)
        if (albums.isNotEmpty()) {
            item { Text(tx(Res.string.wct_albums), style = MaterialTheme.typography.titleLarge) }
            item {
                DragRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(albums, key = { it.first().albumKey }) { group ->
                        val first = group.first()
                        MusicShelfTile(first.album, first.albumArtist.ifBlank { first.artist }, first.path?.let(::File)) {
                            onOpenAlbum(first.albumKey)
                        }
                    }
                }
            }
        }
        tracks(tx(Res.string.wct_liked_songs), liked)
        if (recent.isEmpty() && liked.isEmpty()) tracks(tx(Res.string.wct_recently_added), recentlyAdded)
        item { TvChoice(tx(Res.string.wct_open_library), false, Icons.Outlined.LibraryMusic, click = onLibrary) }
    }
}

@Composable
private fun MusicShelfTile(title: String, subtitle: String, file: File?, open: () -> Unit) {
    Column(Modifier.width(148.dp).tvTarget(title).clickable(onClick = open).padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MusicCover(null, null, file, Modifier.size(140.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
