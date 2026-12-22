/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import java.io.File

private const val musicMixSize = 30

internal fun musicDiscover(shelf: MusicShelf): Map<String, List<LibraryTrack>> {
    val tracks = shelf.tracks.values.filter { song -> song.path?.let(::File)?.let(::supportedAudio) == true }
    val knownArtists = tracks.asSequence().filter { it.liked || it.lastPlayed > 0 || it.plays > 0 }
        .map { artistKey(it.artist) }.filter(String::isNotEmpty).toSet()
    val unheard = tracks.asSequence().filter { it.lastPlayed == 0L && it.plays == 0 && !it.liked }
        .sortedByDescending { it.added }.toList()
    val (familiar, other) = unheard.partition { artistKey(it.artist) in knownArtists }
    return linkedMapOf(
        "From your artists" to variedArtists(familiar),
        "New to you" to variedArtists(other),
    ).filterValues { it.isNotEmpty() }
}

private fun variedArtists(tracks: List<LibraryTrack>): List<LibraryTrack> {
    val artists = ArrayDeque(tracks.groupBy { artistKey(it.artist).ifEmpty { it.id } }.values.map { it.iterator() })
    return buildList {
        while (artists.isNotEmpty() && size < musicMixSize) {
            val songs = artists.removeFirst()
            add(songs.next())
            if (songs.hasNext()) artists.addLast(songs)
        }
    }
}

internal fun musicMix(seed: MusicEntry, track: LibraryTrack, shelf: MusicShelf, queue: MusicPlaybackQueue): List<MusicEntry> {
    val byPath = shelf.tracks.values.flatMap { song -> listOfNotNull(song.source, song.copy).map { it to song } }.toMap()
    val queued = queue.entries.asSequence().filter { it.source === seed.source || it.source == null }
        .mapNotNull { entry ->
            val song = entry.remote?.song ?: byPath[entry.path] ?: entry.file?.let(LibraryTrack::local)
            song?.let { entry to it }
        }
    val library = shelf.tracks.values.asSequence().mapNotNull { song ->
        val file = song.path?.let(::File)?.takeIf(::supportedAudio) ?: return@mapNotNull null
        MusicEntry(file) to song
    }
    val artist = artistKey(track.artist)
    val album = track.albumKey.trim().lowercase()
    return (queued + library).filter { (entry, song) ->
        entry !== seed && song.id != track.id && (seed.file == null || entry.file != seed.file)
    }
        .map { (entry, song) ->
            val rank = when {
                artist.isNotEmpty() && artistKey(song.artist) == artist -> 2
                album.isNotEmpty() && song.albumKey.trim().lowercase() == album -> 1
                else -> 0
            }
            Triple(entry, song, rank)
        }.filter { it.third > 0 }
        .sortedWith(compareByDescending<Triple<MusicEntry, LibraryTrack, Int>> { it.third }
            .thenBy { it.second.albumKey.trim().lowercase() == album }
            .thenByDescending { it.second.liked }.thenBy { it.second.lastPlayed })
        .distinctBy { it.second.id }.take(musicMixSize).map { it.first }.toList()
}

private fun artistKey(artist: String) = artist.trim().lowercase()
