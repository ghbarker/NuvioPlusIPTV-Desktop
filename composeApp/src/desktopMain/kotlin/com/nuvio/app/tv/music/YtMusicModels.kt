/*
 * BitChord by Kushagra Singh and contributors, via Nuvio One.
 * Adapted for Nuvio + IPTV Desktop. See MEDIA_CREDITS.md.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv.music

import java.util.Locale
import kotlinx.serialization.Serializable

/** One credited artist on a track or release. */
@Serializable
data class ArtistRef(
    val name: String,
    val browseId: String? = null,
)

/** A playable YouTube Music or local downloaded track. */
@Serializable
data class Song(
    val videoId: String,
    val title: String,
    val artist: String,
    val artists: List<ArtistRef> = emptyList(),
    val albumId: String? = null,
    val albumName: String? = null,
    val thumbnailUrl: String? = null,
    val durationText: String? = null,
    val durationSeconds: Int? = durationText.parseDurationSeconds(),
    val artistId: String? = null,
    val isVideo: Boolean = false,
    val localPath: String? = null,
)

@Serializable
enum class BrowseType {
    SONG,
    ALBUM,
    ARTIST,
    PLAYLIST,
    VIDEO,
    OTHER,
}

@Serializable
enum class ShelfLayout {
    CAROUSEL,
    TWO_ROW,
    QUICK_PICKS,
}

@Serializable
data class ShelfItem(
    val title: String,
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
    val videoId: String? = null,
    val browseId: String? = null,
    val type: BrowseType = BrowseType.OTHER,
    val artistId: String? = null,
    val albumId: String? = null,
    val albumName: String? = null,
    val durationText: String? = null,
) {
    fun toSong(): Song? {
        val id = videoId?.takeIf { it.isNotBlank() } ?: return null
        return Song(
            videoId = id,
            title = title,
            artist = subtitle.artistFromSubtitle().ifBlank { "Unknown artist" },
            artists = artistId?.let { listOf(ArtistRef(subtitle.artistFromSubtitle().ifBlank { title }, it)) }.orEmpty(),
            albumId = albumId,
            albumName = albumName,
            thumbnailUrl = thumbnailUrl,
            durationText = durationText,
            durationSeconds = durationText.parseDurationSeconds(),
            artistId = artistId,
            isVideo = type == BrowseType.VIDEO,
        )
    }
}

@Serializable
data class HomeShelf(
    val title: String,
    val items: List<ShelfItem>,
    val layout: ShelfLayout = ShelfLayout.CAROUSEL,
    val continuation: String? = null,
    val subtitle: String = "",
    val moreBrowseId: String? = null,
    val moreParams: String? = null,
)

@Serializable
data class HomeFeed(
    val shelves: List<HomeShelf>,
    val continuation: String? = null,
)

@Serializable
data class MoodGenre(
    val title: String,
    val browseId: String,
    val params: String? = null,
    val stripeColor: Long? = null,
    val thumbnailUrl: String? = null,
)

@Serializable
data class MoodGenreSection(
    val title: String,
    val items: List<MoodGenre>,
)

enum class SearchFilter(val label: String, val params: String?) {
    ALL("All", null),
    SONGS("Songs", "EgWKAQIIAWoKEAkQChAFEAMQBA=="),
    VIDEOS("Videos", "EgWKAQIQAWoKEAkQChAFEAMQBA=="),
    ALBUMS("Albums", "EgWKAQIYAWoKEAkQChAFEAMQBA=="),
    ARTISTS("Artists", "EgWKAQIgAWoKEAkQChAFEAMQBA=="),
    PLAYLISTS("Playlists", "EgWKAQIoAWoKEAkQChAFEAMQBA=="),
}

sealed interface SearchResult {
    data class TopTrack(val song: Song) : SearchResult
    data class Track(val song: Song) : SearchResult
    data class Browse(val item: ShelfItem) : SearchResult
}

data class SearchPage(
    val rows: List<SearchResult>,
    val continuation: String? = null,
)

data class ArtistPage(
    val browseId: String,
    val name: String,
    val description: String? = null,
    val thumbnailUrl: String? = null,
    val songs: List<Song> = emptyList(),
    val shelves: List<HomeShelf> = emptyList(),
    val moreSongsBrowseId: String? = null,
    val subscriberCountText: String? = null,
    val monthlyListenerCount: String? = null,
)

data class DetailPage(
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
    val type: BrowseType = BrowseType.OTHER,
    val songs: List<Song> = emptyList(),
    val description: String? = null,
    val sections: List<HomeShelf> = emptyList(),
    val continuation: String? = null,
)

data class TrackLinks(
    val albumId: String? = null,
    val albumName: String? = null,
    val artistId: String? = null,
    val artistName: String? = null,
)

@Serializable
enum class MusicAudioQuality(
    val label: String,
    val shortLabel: String,
    val maxBitrateKbps: Int,
) {
    LOW("Low (~96 kbps)", "Low", 110),
    MEDIUM("Medium (~192 kbps)", "Medium", 210),
    HIGH("High (Best available)", "High", Int.MAX_VALUE),
}

/** Decoupled OAuth bearer credentials for signed-in TV browse requests. */
data class MusicAuthHeader(
    val accessToken: String,
    val pageId: String? = null,
)

/** Rewrites Google artwork URL sizing hints (`=w...-h...`, `=w...`, `=s...`) cleanly. */
fun Song.artworkAt(sizePx: Int = 544): String? = thumbnailUrl.artworkAt(sizePx)

/** Rewrites Google artwork URL sizing hints (`=w...-h...`, `=w...`, `=s...`) cleanly. */
fun String?.artworkAt(sizePx: Int = 544): String? {
    val raw = this?.takeIf { it.isNotBlank() } ?: return null
    val px = sizePx.coerceAtLeast(32)
    val normalized = if (raw.startsWith("//")) "https:$raw" else raw
    if (!isGoogleImageHost(normalized)) {
        return normalized.replace(SIZE_HINT_WH, "w$px-h$px")
    }
    val withWh = when {
        SIZE_HINT_WH.containsMatchIn(normalized) -> normalized.replace(SIZE_HINT_WH, "w$px-h$px")
        PARAM_WIDTH_ONLY.containsMatchIn(normalized) -> normalized.replace(PARAM_WIDTH_ONLY, "=w$px-h$px")
        PARAM_SIZE_HINT.containsMatchIn(normalized) -> normalized.replace(PARAM_SIZE_HINT, "=s$px")
        else -> normalized
    }
    return withWh
}

fun Song.durationMillis(): Long =
    durationSeconds?.takeIf { it > 0 }?.let { it * 1_000L } ?: durationText.durationMillis()

fun String?.durationMillis(): Long = (parseDurationSeconds() ?: 0) * 1_000L

fun String?.parseDurationSeconds(): Int? {
    val parts = this?.trim()?.takeIf { it.isNotEmpty() }?.split(':') ?: return null
    val numbers = parts.map { it.trim().toIntOrNull() ?: return null }
    val seconds = when (numbers.size) {
        2 -> numbers[0] * 60 + numbers[1]
        3 -> numbers[0] * 3_600 + numbers[1] * 60 + numbers[2]
        else -> return null
    }
    return seconds.takeIf { it >= 0 }
}

/** Drops shelves whose browsable items mostly repeat shelves already shown. */
fun List<HomeShelf>.withoutRepeatsOf(existing: List<HomeShelf>): List<HomeShelf> {
    val shown = existing.toMutableList()
    return filter { shelf ->
        val keys = shelf.items.mapNotNullTo(HashSet()) { it.browseId }
        val repeat = keys.isNotEmpty() && shown.any { other ->
            val otherKeys = other.items.mapNotNullTo(HashSet()) { it.browseId }
            val shared = otherKeys.count { it in keys }
            shared > 0 && shared >= 0.6 * minOf(shelf.items.size, other.items.size)
        }
        if (!repeat) shown += shelf
        !repeat
    }
}

internal fun String.artistFromSubtitle(): String {
    val parts = split(" • ", " · ").map(String::trim).filter { it.isNotBlank() }
    return parts.firstOrNull { part ->
        val low = part.lowercase(Locale.ROOT)
        low !in SUBTITLE_TYPE_WORDS && !SUBTITLE_TALLY.matches(part) && !SUBTITLE_DURATION.matches(part)
    } ?: trim()
}

private fun isGoogleImageHost(url: String): Boolean {
    val host = url.substringAfter("://", "")
        .ifEmpty { url.substringAfter("//", "") }
        .substringBefore('/')
        .substringBefore(':')
        .substringBefore('?')
        .lowercase(Locale.ROOT)
    return host == "ggpht.com" || host.endsWith(".ggpht.com") ||
        host == "googleusercontent.com" || host.endsWith(".googleusercontent.com")
}

private val SIZE_HINT_WH = Regex("""w\d+-h\d+""")
private val PARAM_WIDTH_ONLY = Regex("""=w\d+(?=-|$)""")
private val PARAM_SIZE_HINT = Regex("""=s\d+""")
private val SUBTITLE_DURATION = Regex("""\d+:\d{2}(?::\d{2})?""")
private val SUBTITLE_TALLY = Regex(
    """[\d.,]+\s*[KMB]?\s+(plays|views|likes|songs|tracks|subscribers|hours?|minutes?|seconds?)\b.*""",
    RegexOption.IGNORE_CASE,
)
private val SUBTITLE_TYPE_WORDS = setOf(
    "song", "video", "album", "single", "ep", "artist", "playlist", "podcast", "episode",
)
