/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.features.vpn.appWebVpn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.OffsetDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Windows adapter for the TV Innertube feeds used by Nuvio One and SmartTube. See MEDIA_CREDITS.md. */
internal class VideoHomeFeed(
    private val client: Call.Factory = OkHttpClient.Builder()
        .addInterceptor(appWebVpn(redirects = false))
        .followRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val browseUrl: String = "https://www.youtube.com/youtubei/v1/browse",
    private val searchUrl: String = "https://www.youtube.com/youtubei/v1/search",
    private val nextUrl: String = "https://www.youtube.com/youtubei/v1/next",
) {

    data class Row(
        val title: String,
        val cards: List<MediaTile>,
        val next: Cursor? = null,
        val shorts: Boolean = false,
    )
    data class Cursor(val token: String, val visitor: String?)
    data class Batch(val rows: List<Row>, val next: Cursor? = null, val signIn: Boolean = false)
    data class RowBatch(val cards: List<MediaTile>, val next: Cursor? = null)
    data class VideoMeta(
        val videoId: String,
        val title: String,
        val author: String,
        val channelId: String?,
        val liveChatKey: String?,
        val isLive: Boolean,
    )

    suspend fun load(region: String, accessToken: String?, cursor: Cursor?): Batch? =
        loadBrowse("default", region, accessToken, pageId = null, cursor = cursor)

    suspend fun loadBrowse(
        browseId: String,
        region: String,
        accessToken: String?,
        pageId: String? = null,
        cursor: Cursor? = null,
        params: String? = null,
    ): Batch? {
        val request = buildBrowseRequest(region, accessToken, pageId, cursor, browseId = browseId, params = params)
        return client.newCall(request).readMusicResponse<Batch?>(null) { response ->
            if (!response.isSuccessful) return@readMusicResponse null
            val source = response.body.source()
            if (source.request(5L * 1024 * 1024 + 1)) return@readMusicResponse null
            decode(source.readUtf8(), cursor?.visitor)
        }
    }

    suspend fun loadSearch(
        query: String,
        region: String,
        accessToken: String?,
        pageId: String? = null,
        cursor: Cursor? = null,
    ): Batch? {
        if (cursor == null && query.isBlank()) return null
        val request = buildSearchRequest(query, region, accessToken, pageId, cursor)
        return client.newCall(request).readMusicResponse<Batch?>(null) { response ->
            if (!response.isSuccessful) return@readMusicResponse null
            val source = response.body.source()
            if (source.request(5L * 1024 * 1024 + 1)) return@readMusicResponse null
            decodeSearch(source.readUtf8(), cursor?.visitor)
        }
    }

    suspend fun loadChannel(
        channelId: String,
        region: String,
        accessToken: String?,
        pageId: String? = null,
        cursor: Cursor? = null,
    ): Batch? {
        val cleanId = channelId.removePrefix("/channel/").trim()
        if (cleanId.isBlank() && cursor == null) return null
        return loadBrowse(cleanId, region, accessToken, pageId, cursor)
    }

    suspend fun loadPlaylist(
        playlistId: String,
        region: String,
        accessToken: String?,
        pageId: String? = null,
        cursor: Cursor? = null,
    ): Batch? {
        val cleanId = playlistId.removePrefix("/playlist?list=").trim()
        if (cleanId.isBlank() && cursor == null) return null
        val browseId = if (cleanId.startsWith("VL")) cleanId else "VL$cleanId"
        return loadBrowse(browseId, region, accessToken, pageId, cursor)
    }

    suspend fun loadShorts(
        region: String,
        accessToken: String?,
        pageId: String? = null,
        cursor: Cursor? = null,
    ): Batch? {
        val direct = loadBrowse("FEshorts", region, accessToken, pageId, cursor)
        if (direct != null && (direct.rows.isNotEmpty() || direct.signIn || cursor != null)) {
            return direct
        }
        return loadSearch("#shorts", region, accessToken, pageId, cursor)
    }

    suspend fun loadVideoMetadata(
        videoId: String,
        region: String,
        accessToken: String?,
        pageId: String? = null,
    ): VideoMeta? {
        if (!videoId.matches(Regex("[A-Za-z0-9_-]{11}"))) return null
        val request = buildNextRequest(videoId, region, accessToken, pageId)
        return client.newCall(request).readMusicResponse<VideoMeta?>(null) { response ->
            if (!response.isSuccessful) return@readMusicResponse null
            val source = response.body.source()
            if (source.request(5L * 1024 * 1024 + 1)) return@readMusicResponse null
            decodeVideoMetadata(videoId, source.readUtf8())
        }
    }

    suspend fun loadRow(
        region: String,
        accessToken: String?,
        cursor: Cursor,
        forceShorts: Boolean = false,
        pageId: String? = null,
    ): RowBatch? {
        val request = buildBrowseRequest(region, accessToken, pageId, cursor, browseId = null, params = null)
        return client.newCall(request).readMusicResponse<RowBatch?>(null) { response ->
            if (!response.isSuccessful) return@readMusicResponse null
            val source = response.body.source()
            if (source.request(5L * 1024 * 1024 + 1)) return@readMusicResponse null
            decodeRow(source.readUtf8(), cursor.visitor, forceShorts)
        }
    }

    private fun tvContext(region: String, visitor: String?): JsonObject {
        val locale = Locale.getDefault()
        val lang = locale.language.ifBlank { "en" }
        return buildJsonObject {
            putJsonObject("client") {
                put("clientName", "TVHTML5")
                put("clientVersion", TV_CLIENT_VERSION)
                put("clientScreen", "WATCH")
                put("userAgent", TV_USER_AGENT)
                put("browserName", "Cobalt")
                put("browserVersion", TV_COBALT_VERSION)
                put("acceptLanguage", lang)
                put("acceptRegion", region)
                put("hl", locale.toLanguageTag())
                put("gl", region)
                put("utcOffsetMinutes", OffsetDateTime.now().offset.totalSeconds / 60)
                put("webpSupport", false)
                put("animatedWebpSupport", true)
                visitor?.let { put("visitorData", it) }
                putJsonObject("tvAppInfo") {
                    put("appQuality", "TV_APP_QUALITY_FULL_ANIMATION")
                    put("zylonLeftNav", true)
                }
            }
            putJsonObject("user") {
                put("enableSafetyMode", false)
                put("lockedSafetyMode", false)
            }
        }
    }

    private fun buildPost(url: String, body: JsonObject, accessToken: String?, pageId: String?): Request =
        Request.Builder().url(url)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/tv")
            .header("User-Agent", TV_USER_AGENT)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .apply {
                if (!accessToken.isNullOrBlank()) {
                    header("Authorization", "Bearer $accessToken")
                    if (!pageId.isNullOrBlank()) header("X-Goog-PageId", pageId)
                }
            }
            .build()

    private fun buildBrowseRequest(
        region: String,
        accessToken: String?,
        pageId: String?,
        cursor: Cursor?,
        browseId: String?,
        params: String?,
    ): Request {
        val body = buildJsonObject {
            put("context", tvContext(region, cursor?.visitor))
            put("racyCheckOk", true)
            put("contentCheckOk", true)
            if (cursor == null && browseId != null) {
                put("browseId", browseId)
                if (!params.isNullOrBlank()) put("params", params)
            } else if (cursor != null) {
                put("continuation", cursor.token)
            }
        }
        return buildPost(browseUrl, body, accessToken, pageId)
    }

    private fun buildSearchRequest(
        query: String,
        region: String,
        accessToken: String?,
        pageId: String?,
        cursor: Cursor?,
    ): Request {
        val body = buildJsonObject {
            put("context", tvContext(region, cursor?.visitor))
            put("racyCheckOk", true)
            put("contentCheckOk", true)
            if (cursor != null) put("continuation", cursor.token)
            else put("query", query.trim().take(160))
        }
        return buildPost(searchUrl, body, accessToken, pageId)
    }

    private fun buildNextRequest(
        videoId: String,
        region: String,
        accessToken: String?,
        pageId: String?,
    ): Request {
        val body = buildJsonObject {
            put("context", tvContext(region, null))
            put("racyCheckOk", true)
            put("contentCheckOk", true)
            put("videoId", videoId)
        }
        return buildPost(nextUrl, body, accessToken, pageId)
    }

    companion object {
        private const val TV_CLIENT_VERSION = "7.20260901.15.00"
        private const val TV_COBALT_VERSION = "22.lts.3.306369-gold"
        private const val TV_USER_AGENT =
            "Mozilla/5.0 (Linux armeabi-v7a; Android 7.1.2; Fire OS 6.0) Cobalt/22.lts.3.306369-gold " +
                "(unlike Gecko) v8/8.8.278.8-jit gles Starboard/13, Amazon_ATV_mediatek8695_2019/NS6294 " +
                "(Amazon, AFTMM, Wireless) com.amazon.firetv.youtube/22.3.r2.v66.0"
        private const val OPTIMAL_RES_THUMBNAIL_INDEX = 3
        private const val TVHTML5_SHELF_SHORTS = "TVHTML5_SHELF_RENDERER_TYPE_SHORTS"

        private val priority = listOf("recommended", "recently uploaded", "continue watching", "trending", "live", "music")
        internal fun rank(title: String): Int =
            priority.indexOfFirst { title.contains(it, ignoreCase = true) }.takeIf { it >= 0 } ?: priority.size

        internal fun decode(json: String, priorVisitor: String? = null): Batch? {
            val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
            val tvBrowseContent = root.obj("contents")?.obj("tvBrowseRenderer")?.obj("content")
            val secondaryNavSurface = tvBrowseContent?.obj("tvSecondaryNavRenderer")
                ?.objects("sections").orEmpty()
                .flatMap { it.obj("tvSecondaryNavSectionRenderer")?.objects("tabs").orEmpty() }
                .mapNotNull { it.obj("tabRenderer") }
                .let { tabs ->
                    tabs.firstOrNull { it.bool("selected") == true } ?: tabs.firstOrNull()
                }
                ?.obj("content")?.obj("tvSurfaceContentRenderer")?.obj("content")
            val twoColContent = root.obj("contents")?.obj("twoColumnBrowseResultsRenderer")
                ?.objects("tabs").orEmpty()
                .mapNotNull { it.obj("tabRenderer") }
                .let { tabs ->
                    tabs.firstOrNull { it.bool("selected") == true } ?: tabs.firstOrNull()
                }
                ?.obj("content")
            val initial = tvBrowseContent?.obj("tvSurfaceContentRenderer")?.obj("content")
                ?: secondaryNavSurface
                ?: twoColContent
            val continuation = root.obj("continuationContents")
            val surface = initial ?: continuation?.obj("tvSurfaceContentContinuation")?.obj("content")
            val section = surface?.obj("sectionListRenderer") ?: continuation?.obj("sectionListContinuation")
            val grid = surface?.obj("gridRenderer") ?: continuation?.obj("gridContinuation")
            val playlistList = surface?.obj("playlistVideoListRenderer")
                ?: continuation?.obj("playlistVideoListContinuation")
            val itemSectionCont = continuation?.obj("itemSectionContinuation")
            if (section == null && grid == null && playlistList == null && itemSectionCont == null) return null
            val visitor = root.obj("responseContext")?.str("visitorData") ?: priorVisitor
            val sections = section?.objects("contents").orEmpty()
            val rows = buildList {
                sections.forEach { entry ->
                    decodeSectionEntry(entry, visitor)?.let(::addAll)
                }
            }.ifEmpty {
                val container = grid ?: playlistList ?: itemSectionCont
                val rawItems = container?.objects("items").orEmpty().ifEmpty { container?.objects("contents").orEmpty() }
                val cards = rawItems.mapNotNull { card(it, false) }.distinctBy { it.path }
                if (cards.isEmpty()) emptyList() else listOf(Row(gridTitle(grid), cards))
            }
            // Keep vertical section-list paging strictly separate from per-row horizontal continuations.
            val next = section?.nextToken()
                ?: sections.firstNotNullOfOrNull { it.commandToken() }
                ?: grid?.nextToken()
                ?: playlistList?.nextToken()
                ?: itemSectionCont?.nextToken()
            val hasSignInNudge = rows.isEmpty() && (
                sections.any { it.obj("feedNudgeRenderer") != null } ||
                    root.obj("contents")?.obj("tvBrowseRenderer")?.obj("content")
                        ?.obj("tvSurfaceContentRenderer")?.obj("content")
                        ?.obj("sectionListRenderer")?.objects("contents").orEmpty()
                        .any { it.obj("feedNudgeRenderer") != null }
                )
            return Batch(
                rows = rows,
                next = next?.let { Cursor(it, visitor) },
                signIn = hasSignInNudge,
            )
        }

        internal fun decodeSearch(text: String, priorVisitor: String? = null): Batch? {
            val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            val visitor = root.obj("responseContext")?.str("visitorData") ?: priorVisitor
            val contents = root.obj("contents")
            val continuation = root.obj("continuationContents")
            val section = contents?.obj("sectionListRenderer")
                ?: contents?.obj("twoColumnSearchResultsRenderer")?.obj("primaryContents")?.obj("sectionListRenderer")
                ?: contents?.obj("tvBrowseRenderer")?.obj("content")?.obj("tvSurfaceContentRenderer")?.obj("content")
                    ?.obj("sectionListRenderer")
                ?: continuation?.obj("sectionListContinuation")
            val grid = contents?.obj("gridRenderer") ?: continuation?.obj("gridContinuation")
            if (section == null && grid == null) return null
            val sections = section?.objects("contents").orEmpty()
            val rows = buildList {
                sections.forEach { entry ->
                    decodeSectionEntry(entry, visitor)?.let(::addAll)
                }
            }.ifEmpty {
                val cards = grid?.objects("items").orEmpty().mapNotNull { card(it, false) }.distinctBy { it.path }
                if (cards.isEmpty()) emptyList() else listOf(Row(gridTitle(grid), cards))
            }
            val next = section?.nextToken()
                ?: sections.firstNotNullOfOrNull { it.commandToken() }
                ?: grid?.nextToken()
            return Batch(rows = rows, next = next?.let { Cursor(it, visitor) }, signIn = false)
        }

        internal fun decodeVideoMetadata(videoId: String, text: String): VideoMeta? {
            val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            val singleCol = root.obj("contents")?.obj("singleColumnWatchNextResults")
            val twoCol = root.obj("contents")?.obj("twoColumnWatchNextResults")

            val liveChatRenderer = singleCol?.obj("conversationBar")?.obj("liveChatRenderer")
                ?: twoCol?.obj("conversationBar")?.obj("liveChatRenderer")
            val liveChatKey = liveChatRenderer?.objects("continuations").orEmpty().firstNotNullOfOrNull { cont ->
                cont.obj("reloadContinuationData")?.str("continuation")
                    ?: cont.obj("timedContinuationData")?.str("continuation")
                    ?: cont.obj("invalidationContinuationData")?.str("continuation")
            }?.takeIf { it.isNotBlank() }

            val itemContents = singleCol?.obj("results")?.obj("results")?.objects("contents").orEmpty()
                .flatMap { it.obj("itemSectionRenderer")?.objects("contents").orEmpty() }
            val videoMetadata = itemContents.firstNotNullOfOrNull {
                it.obj("videoMetadataRenderer") ?: it.obj("musicWatchMetadataRenderer")
            }
            val twoColContents = twoCol?.obj("results")?.obj("results")?.objects("contents").orEmpty()
            val primaryInfo = twoColContents.firstNotNullOfOrNull { it.obj("videoPrimaryInfoRenderer") }
            val secondaryInfo = twoColContents.firstNotNullOfOrNull { it.obj("videoSecondaryInfoRenderer") }
            val replayVideo = singleCol?.obj("autoplay")?.obj("autoplay")?.obj("replayVideoRenderer")
                ?.obj("pivotVideoRenderer")
            val transportOwner = root.obj("transportControls")?.obj("transportControlsRenderer")
                ?.obj("channelButton")?.obj("videoOwnerRenderer")
            val owner = videoMetadata?.obj("owner")?.obj("videoOwnerRenderer")
                ?: secondaryInfo?.obj("owner")?.obj("videoOwnerRenderer")
                ?: transportOwner

            val title = videoMetadata?.obj("title").label()
                .ifBlank { primaryInfo?.obj("title").label() }
                .ifBlank { replayVideo?.obj("title").label() }
            val author = owner?.obj("title").label()
                .ifBlank { replayVideo?.obj("shortBylineText").label() }
                .ifBlank { videoMetadata?.obj("byline").label() }
            val channelId = owner?.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")
                ?: owner?.obj("subscribeButton")?.obj("subscribeButtonRenderer")?.str("channelId")
                ?: replayVideo?.obj("shortBylineText")?.objects("runs").orEmpty()
                    .firstNotNullOfOrNull { it.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId") }
            val isLive = videoMetadata?.obj("viewCount")?.obj("videoViewCountRenderer")?.bool("isLive") == true ||
                primaryInfo?.obj("viewCount")?.obj("videoViewCountRenderer")?.bool("isLive") == true ||
                liveChatKey != null

            if (title.isBlank() && author.isBlank() && liveChatKey == null && !isLive) return null
            return VideoMeta(
                videoId = videoId,
                title = title,
                author = author,
                channelId = channelId?.takeIf { it.isNotBlank() },
                liveChatKey = liveChatKey,
                isLive = isLive,
            )
        }

        private fun decodeSectionEntry(entry: JsonObject, visitor: String?): List<Row>? {
            entry.obj("itemSectionRenderer")?.let { itemSection ->
                val nested = itemSection.objects("contents")
                val nestedRows = mutableListOf<Row>()
                val directCards = mutableListOf<MediaTile>()
                nested.forEach { child ->
                    when {
                        child.obj("shelfRenderer") != null || child.obj("gridRenderer") != null ||
                            child.obj("playlistVideoListRenderer") != null -> {
                            decodeSectionEntry(child, visitor)?.let(nestedRows::addAll)
                        }
                        else -> card(child, false)?.let(directCards::add)
                    }
                }
                if (directCards.isNotEmpty()) {
                    val next = itemSection.nextToken()?.let { Cursor(it, visitor) }
                    nestedRows.add(Row("", directCards.distinctBy { it.path }, next, false))
                }
                return nestedRows.takeIf { it.isNotEmpty() }
            }
            entry.obj("playlistVideoListRenderer")?.let { playlist ->
                val cards = playlist.objects("contents").mapNotNull { card(it, false) }.distinctBy { it.path }
                if (cards.isEmpty()) return null
                val next = playlist.nextToken()?.let { Cursor(it, visitor) }
                return listOf(Row("", cards, next, false))
            }
            val shelf = entry.obj("shelfRenderer")
            val list = shelf?.obj("content")
            val horizontal = list?.obj("horizontalListRenderer")
            val items = horizontal ?: list?.obj("expandedShelfContentsRenderer")
                ?: list?.obj("gridRenderer") ?: entry.obj("gridRenderer")
            val title = shelfTitle(shelf, entry.obj("gridRenderer"))
            val shortsShelf = shelf?.str("tvhtml5ShelfRendererType") == TVHTML5_SHELF_SHORTS ||
                title.trim().equals("Shorts", ignoreCase = true)
            val rawItems = items?.objects("items").orEmpty().ifEmpty { items?.objects("contents").orEmpty() }
            val cards = rawItems.mapNotNull { card(it, shortsShelf) }.distinctBy { it.path }
            val rowNext = (horizontal ?: list?.obj("gridRenderer") ?: entry.obj("gridRenderer"))
                ?.nextToken()?.let { Cursor(it, visitor) }
            return if (cards.isEmpty()) null else listOf(Row(title, cards, rowNext, shortsShelf))
        }

        internal fun decodeRow(json: String, priorVisitor: String? = null, forceShorts: Boolean = false): RowBatch? {
            val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
            val continuation = root.obj("continuationContents") ?: return null
            val container = continuation.obj("horizontalListContinuation")
                ?: continuation.obj("gridContinuation")
                ?: continuation.obj("playlistVideoListContinuation")
                ?: continuation.obj("tvSurfaceContentContinuation")?.obj("content")?.obj("gridRenderer")
                ?: return null
            val visitor = root.obj("responseContext")?.str("visitorData") ?: priorVisitor
            val rawItems = container.objects("items").ifEmpty { container.objects("contents") }
            val cards = rawItems.mapNotNull { card(it, forceShorts) }.distinctBy { it.path }
            val next = container.nextToken()?.let { Cursor(it, visitor) }
            return RowBatch(cards, next)
        }

        private fun shelfTitle(shelf: JsonObject?, grid: JsonObject?): String {
            val shelfHeader = shelf?.obj("headerRenderer")?.obj("shelfHeaderRenderer")
            return shelf?.obj("title").label().ifBlank {
                shelfHeader?.obj("title").label().ifBlank {
                    shelfHeader?.obj("avatarLockup")?.obj("avatarLockupRenderer")?.obj("title").label()
                        .ifBlank { gridTitle(grid) }
                }
            }
        }

        private fun gridTitle(grid: JsonObject?): String =
            grid?.obj("showMoreText").label().ifBlank { grid?.obj("showFewerText").label() }

        private fun card(item: JsonObject, forceShorts: Boolean = false): MediaTile? {
            val tile = item.obj("tileRenderer")
            val video = item.obj("videoRenderer") ?: item.obj("gridVideoRenderer")
                ?: item.obj("compactVideoRenderer") ?: item.obj("pivotVideoRenderer")
                ?: item.obj("playlistVideoRenderer") ?: item.obj("reelItemRenderer")
            val music = item.obj("tvMusicVideoRenderer")
            val playlistItem = item.obj("playlistRenderer") ?: item.obj("gridPlaylistRenderer")
            val channelItem = item.obj("channelRenderer") ?: item.obj("gridChannelRenderer")
            val lockup = item.obj("lockupViewModel")
            val shorts = item.obj("shortsLockupViewModel")
            val metadata = tile?.obj("metadata")?.obj("tileMetadataRenderer")
            val lockupMetadata = lockup?.obj("metadata")?.obj("lockupMetadataViewModel")
            val header = tile?.obj("header")?.obj("tileHeaderRenderer")
            val trackHeader = tile?.obj("header")?.obj("trackTileHeaderRenderer")
            val showMenu = tile?.obj("onLongPressCommand")?.obj("showMenuCommand")
            val lockupCommand = lockup?.obj("rendererContext")?.obj("commandContext")?.obj("onTap")?.obj("innertubeCommand")
            val shortsCommand = shorts?.obj("onTap")?.obj("innertubeCommand")
            val endpoint = tile?.obj("onSelectCommand") ?: video?.obj("navigationEndpoint")
                ?: music?.obj("navigationEndpoint") ?: playlistItem?.obj("navigationEndpoint")
                ?: channelItem?.obj("navigationEndpoint") ?: lockupCommand
            val type = tile?.str("contentType") ?: lockup?.str("contentType").orEmpty()
            val id = tile?.str("contentId") ?: lockup?.str("contentId")
            val videoId = endpoint?.obj("watchEndpoint")?.str("videoId") ?: video?.str("videoId")
                ?: endpoint?.obj("reelWatchEndpoint")?.str("videoId")
                ?: shortsCommand?.obj("reelWatchEndpoint")?.str("videoId")
                ?: id.takeIf { type.endsWith("_VIDEO") || type.endsWith("_SHORT") }
            val playlist = endpoint?.obj("watchPlaylistEndpoint")?.str("playlistId")
                ?: playlistItem?.str("playlistId")
                ?: endpoint?.obj("watchEndpoint")?.str("playlistId").takeIf { type.endsWith("_PLAYLIST") }
                ?: id.takeIf { type.endsWith("_PLAYLIST") }
            val channelId = endpoint?.obj("browseEndpoint")?.str("browseId")
                ?: channelItem?.str("channelId")
                ?: id.takeIf { type.endsWith("_CHANNEL") }
            val overlays = (header ?: video)?.objects("thumbnailOverlays").orEmpty()
            val badges = overlays.mapNotNull { it.obj("thumbnailOverlayTimeStatusRenderer") }
            val lockupThumb = lockup?.obj("contentImage")?.let { image ->
                image.obj("thumbnailViewModel")
                    ?: image.obj("collectionThumbnailViewModel")?.obj("primaryThumbnail")?.obj("thumbnailViewModel")
            }
            val lockupBadge = lockupThumb?.objects("overlays").orEmpty()
                .flatMap { overlay ->
                    overlay.obj("thumbnailOverlayBadgeViewModel")?.objects("thumbnailBadges").orEmpty() +
                        overlay.obj("thumbnailBottomOverlayViewModel")?.objects("badges").orEmpty()
                }
                .firstNotNullOfOrNull { it.obj("thumbnailBadgeViewModel") }
            val isLive = badges.any { it.str("style") == "LIVE" } ||
                video?.objects("badges").orEmpty().any {
                    it.obj("metadataBadgeRenderer")?.str("style") == "BADGE_STYLE_TYPE_LIVE_NOW" ||
                        it.obj("liveBadge") != null
                } ||
                lockupBadge?.str("badgeStyle") in setOf("LIVE", "THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE")
            val isShort = !isLive && (
                forceShorts ||
                    tile?.str("style") == "TILE_STYLE_YTLR_SHORTS" ||
                    shorts != null ||
                    item.obj("reelItemRenderer") != null ||
                    type.endsWith("_SHORT") ||
                    endpoint?.obj("reelWatchEndpoint") != null ||
                    badges.any { it.str("style") == "SHORTS" }
                )
            val path = when {
                type.endsWith("_PLAYLIST") && playlist != null -> "/playlist?list=$playlist"
                videoId != null -> if (isShort) "/shorts/$videoId" else "/watch?v=$videoId"
                playlist != null -> "/playlist?list=$playlist"
                channelId?.startsWith("UC") == true -> "/channel/$channelId"
                else -> return null
            }
            val title = metadata?.obj("title").label()
                .ifBlank { overlays.firstNotNullOfOrNull { it.obj("tileMetadataRenderer")?.obj("title") }.label() }
                .ifBlank { trackHeader?.obj("title").label() }
                .ifBlank { showMenu?.obj("title").label() }
                .ifBlank { video?.obj("title").label() }
                .ifBlank { video?.obj("headline").label() }
                .ifBlank { music?.obj("primaryText").label() }
                .ifBlank { playlistItem?.obj("title").label() }
                .ifBlank { channelItem?.obj("title").label() }
                .ifBlank { lockupMetadata?.obj("title").label() }
                .ifBlank { shorts?.obj("overlayMetadata")?.obj("primaryText").label() }
            val (tileAuthorText, tileMetaText) = tileMetadata(metadata)
            val (lockupAuthorText, lockupMetaText) = lockupMetadata(lockupMetadata)
            val author = tileAuthorText
                .ifBlank { video?.obj("ownerText").label() }
                .ifBlank { video?.obj("shortBylineText").label() }
                .ifBlank { video?.obj("longBylineText").label() }
                .ifBlank { music?.obj("secondaryText").label() }
                .ifBlank { lockupAuthorText }
                .ifBlank { shorts?.obj("overlayMetadata")?.obj("secondaryText").label() }
                .ifBlank { channelItem?.obj("subscriberCountText").label() }
            val videoMeta = listOf(
                video?.obj("shortViewCountText").label().ifBlank { video?.obj("viewCountText").label() },
                video?.obj("publishedTimeText").label(),
            ).filter(String::isNotBlank).joinToString(" · ")
            val meta = tileMetaText
                .ifBlank { videoMeta }
                .ifBlank { lockupMetaText }
            val percentWatched = overlays.firstNotNullOfOrNull {
                it.obj("thumbnailOverlayResumePlaybackRenderer")?.int("percentDurationWatched")
            } ?: lockupThumb?.objects("overlays").orEmpty().firstNotNullOfOrNull {
                it.obj("thumbnailOverlayProgressBarViewModel")?.int("startPercent")
            } ?: 0
            val duration = badges.firstOrNull()?.obj("text").label()
                .ifBlank { trackHeader?.obj("duration").label() }
                .ifBlank { video?.obj("lengthText").label() }
                .ifBlank { music?.obj("lengthText").label() }
                .ifBlank { playlistItem?.obj("videoCountText").label() }
                .ifBlank { lockupBadge?.str("text").orEmpty() }
            val thumbnails = (header ?: trackHeader ?: video ?: music ?: playlistItem ?: channelItem)
                ?.obj("thumbnail")?.objects("thumbnails")
                ?: playlistItem?.objects("thumbnails")?.firstOrNull()?.objects("thumbnails")
                ?: lockupThumb?.obj("image")?.objects("sources")
                ?: shorts?.obj("thumbnail")?.objects("sources")
                ?: shortsCommand?.obj("reelWatchEndpoint")?.obj("thumbnail")?.objects("thumbnails")
            val art = optimalThumbnailUrl(thumbnails)
            val ownerChannel = extractChannelPath(tile, showMenu, video, channelId)
            val isUpcoming = !isLive && (
                badges.any { it.str("style") == "UPCOMING" } ||
                    video?.obj("upcomingEventData") != null
                )
            return MediaLinks.safeTile(
                MediaTile(
                    path = path,
                    title = title,
                    author = author,
                    duration = duration,
                    art = art,
                    live = isLive,
                    upcoming = isUpcoming,
                    channel = ownerChannel,
                    meta = meta,
                    percentWatched = percentWatched,
                ),
            )
        }

        private fun optimalThumbnailUrl(thumbnails: List<JsonObject>?): String {
            val urls = thumbnails.orEmpty().mapNotNull { it.str("url")?.takeIf(String::isNotBlank) }
            if (urls.isEmpty()) return ""
            val chosen = urls.getOrElse(OPTIMAL_RES_THUMBNAIL_INDEX) { urls.last() }
            return if (chosen.startsWith("//")) "https:$chosen" else chosen
        }

        private fun tileMetadata(metadata: JsonObject?): Pair<String, String> {
            val nonEmpty = metadata?.objects("lines").orEmpty().mapNotNull { line ->
                val parts = line.obj("lineRenderer")?.objects("items").orEmpty()
                    .mapNotNull { it.obj("lineItemRenderer")?.obj("text")?.label()?.trim()?.takeIf(String::isNotEmpty) }
                if (parts.isNotEmpty()) parts.joinToString(" · ") else null
            }
            val author = nonEmpty.firstOrNull().orEmpty()
            val meta = nonEmpty.drop(1).joinToString(" · ")
            return author to meta
        }

        private fun lockupMetadata(lockupMetadata: JsonObject?): Pair<String, String> {
            val nonEmpty = lockupMetadata?.obj("metadata")?.obj("contentMetadataViewModel")
                ?.objects("metadataRows").orEmpty().mapNotNull { row ->
                    val parts = row.objects("metadataParts").mapNotNull {
                        it.obj("text").label().trim().takeIf(String::isNotEmpty)
                    }
                    if (parts.isNotEmpty()) parts.joinToString(" · ") else null
                }
            val author = nonEmpty.firstOrNull().orEmpty()
            val meta = nonEmpty.drop(1).joinToString(" · ")
            return author to meta
        }

        private fun extractChannelPath(
            tile: JsonObject?,
            showMenu: JsonObject?,
            video: JsonObject?,
            directChannelId: String?,
        ): String {
            val fromMenu = (tile?.obj("menu") ?: showMenu?.obj("menu"))
                ?.obj("menuRenderer")?.objects("items").orEmpty()
                .firstNotNullOfOrNull {
                    it.obj("menuNavigationItemRenderer")?.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")
                }
            val fromByline = (video?.obj("shortBylineText") ?: video?.obj("longBylineText"))
                ?.objects("runs").orEmpty()
                .firstNotNullOfOrNull { it.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId") }
            val id = listOf(directChannelId, fromByline, fromMenu)
                .firstOrNull { it != null && it.startsWith("UC") }
                ?: return ""
            return "/channel/$id"
        }

        private fun JsonObject.nextToken() = objects("continuations").firstNotNullOfOrNull {
            it.obj("nextContinuationData")?.str("continuation")
                ?: it.obj("nextRadioContinuationData")?.str("continuation")
                ?: it.obj("reloadContinuationData")?.str("continuation")
        } ?: objects("items").firstNotNullOfOrNull { it.commandToken() }

        private fun JsonObject.commandToken() =
            obj("continuationItemRenderer")?.obj("continuationEndpoint")?.obj("continuationCommand")?.str("token")

        private fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.int(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        private fun JsonObject.bool(key: String) = (get(key) as? JsonPrimitive)?.booleanOrNull
        private fun JsonObject.obj(key: String) = get(key) as? JsonObject
        private fun JsonObject.objects(key: String) = (get(key) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        private fun JsonObject?.label(): String = this?.str("simpleText") ?: this?.str("content")
            ?: this?.objects("runs").orEmpty().joinToString("") { it.str("text").orEmpty() }
    }
}
