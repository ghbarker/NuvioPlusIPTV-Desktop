package com.nuvio.app.features.trailer

import kotlinx.coroutines.CancellationException
import co.touchlab.kermit.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val TRAILER_EXTRACTOR_TAG = "InAppYouTubeExtractor"
internal const val TRAILER_REQUEST_TIMEOUT_MS = 20_000L

private const val EXTRACTOR_TIMEOUT_MS = 30_000L
private const val PREFERRED_SEPARATE_CLIENT = "visionos"

private val VIDEO_ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")
private val API_KEY_REGEX = Regex("\"INNERTUBE_API_KEY\":\"([^\"]+)\"")
private val VISITOR_DATA_REGEX = Regex("\"VISITOR_DATA\":\"([^\"]+)\"")
private val QUALITY_LABEL_REGEX = Regex("(\\d{2,4})p")

private data class YouTubeClient(
    val key: String,
    val id: String,
    val version: String,
    val userAgent: String,
    val context: JsonObject,
    val priority: Int,
)

private data class WatchConfig(
    val apiKey: String?,
    val visitorData: String?,
)

internal data class StreamCandidate(
    val client: String,
    val priority: Int,
    val url: String,
    val score: Double,
    val hasN: Boolean,
    val height: Int,
    val fps: Int,
    val ext: String,
    // Only meaningful for audio candidates: false means this format is an
    // alternate-language dub track, not the video's original/default audio.
    // Always true for video/progressive candidates, so it never affects them.
    val isDefaultAudioTrack: Boolean = true,
    val videoCodec: String = "",
)

private data class ManifestBestVariant(
    val url: String,
    val width: Int,
    val height: Int,
    val bandwidth: Long,
)

internal data class ManifestCandidate(
    val client: String,
    val priority: Int,
    val manifestUrl: String,
    val selectedVariantUrl: String,
    val height: Int,
    val bandwidth: Long,
)

internal data class TrailerRequestResponse(
    val ok: Boolean,
    val status: Int,
    val statusText: String,
    val url: String,
    val body: String,
)

private val JSON = Json { ignoreUnknownKeys = true }

private val CLIENTS = listOf(
    YouTubeClient(
        key = "visionos",
        id = "101",
        version = "1.02",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/26.0 Safari/605.1.15",
        context = jsonObjectOf(
            "clientName" to "VISIONOS",
            "clientVersion" to "1.02",
            "deviceMake" to "Apple",
            "deviceModel" to "RealityDevice17,1",
            "osName" to "visionOS",
            "osVersion" to "26.5.23O471",
            "hl" to "en",
            "gl" to "US",
        ),
        priority = 0,
    ),
    YouTubeClient(
        key = "android",
        id = "3",
        version = "20.10.35",
        userAgent = "com.google.android.youtube/20.10.35 (Linux; U; Android 14; en_US) gzip",
        context = jsonObjectOf(
            "clientName" to "ANDROID",
            "clientVersion" to "20.10.35",
            "osName" to "Android",
            "osVersion" to "14",
            "platform" to "MOBILE",
            "androidSdkVersion" to 34,
            "hl" to "en",
            "gl" to "US",
        ),
        priority = 1,
    ),
    YouTubeClient(
        key = "ios",
        id = "5",
        version = "20.10.1",
        userAgent = "com.google.ios.youtube/20.10.1 (iPhone16,2; U; CPU iOS 17_4 like Mac OS X)",
        context = jsonObjectOf(
            "clientName" to "IOS",
            "clientVersion" to "20.10.1",
            "deviceModel" to "iPhone16,2",
            "osName" to "iPhone",
            "osVersion" to "17.4.0.21E219",
            "platform" to "MOBILE",
            "hl" to "en",
            "gl" to "US",
        ),
        priority = 2,
    ),
)

class InAppYouTubeExtractor {
    private val log = Logger.withTag(TRAILER_EXTRACTOR_TAG)

    suspend fun extractPlaybackSource(youtubeUrl: String, preferredHeight: Int = 0, preferredCodec: String = "auto"): TrailerPlaybackSource? =
        extract(youtubeUrl, singleUrl = false, preferredHeight = preferredHeight, preferredCodec = preferredCodec)

    /** A self-contained MP4 only. Never save a video-only stream as a playable download. */
    suspend fun extractProgressiveDownload(youtubeUrl: String, height: Int): TrailerPlaybackSource? =
        extract(youtubeUrl, singleUrl = true, preferredHeight = height, preferredCodec = "avc", progressiveOnly = true)

    /** Prefer separate AVC/AAC tracks for higher-quality offline files. */
    suspend fun extractDownloadTracks(youtubeUrl: String, height: Int): TrailerPlaybackSource? =
        extract(youtubeUrl, singleUrl = true, preferredHeight = height, preferredCodec = "avc", downloadTracks = true)

    /**
     * Returns one URL that carries both video and audio, for players that take a
     * single source: the HLS master playlist (every quality, audio as a
     * rendition), or a progressive file when there is no playlist. The adaptive
     * formats are skipped because their audio is a separate file.
     */
    suspend fun extractSingleUrl(youtubeUrl: String): String? =
        extract(youtubeUrl, singleUrl = true)?.videoUrl

    /**
     * Resolves the best audio-only stream under [maxBitrateKbps], falling back to
     * the lowest available bitrate when all streams exceed the cap.
     */
    suspend fun extractAudioStream(
        videoId: String,
        maxBitrateKbps: Int = Int.MAX_VALUE,
    ): AudioStreamResult? = extractAudioStreams(videoId, maxBitrateKbps).firstOrNull()

    /**
     * Every direct audio stream found, best first, so a player can move on when one is refused.
     * [onFailure] gets short reasons (no URLs or keys) that are safe to show on screen.
     */
    suspend fun extractAudioStreams(
        videoId: String,
        maxBitrateKbps: Int = Int.MAX_VALUE,
        onFailure: (String) -> Unit = {},
    ): List<AudioStreamResult> = withContext(Dispatchers.Default) {
        if (videoId.isBlank()) return@withContext emptyList()

        runCatching {
            withTimeout(EXTRACTOR_TIMEOUT_MS) {
                extractAudioStreamsInternal(videoId, maxBitrateKbps, onFailure)
            }
        }.onFailure {
            log.w { "Audio extraction failed (${it::class.simpleName})" }
            // These messages are written in this class and name only the step and HTTP status.
            onFailure((it as? IllegalStateException)?.message ?: it::class.simpleName ?: "request failed")
        }.getOrDefault(emptyList())
    }

    private suspend fun extractAudioStreamsInternal(
        input: String,
        maxBitrateKbps: Int,
        onFailure: (String) -> Unit,
    ): List<AudioStreamResult> {
        val videoId = extractVideoId(input) ?: return emptyList()
        val watchUrl = "https://www.youtube.com/watch?v=$videoId&hl=en"
        val watchResponse = TrailerExtractionPlatform.performRequest(
            url = watchUrl,
            method = "GET",
            headers = TrailerExtractionPlatform.defaultHeaders,
            body = null,
            timeoutMillis = TRAILER_REQUEST_TIMEOUT_MS,
        )
        if (!watchResponse.ok) {
            throw IllegalStateException("Failed to fetch watch page (${watchResponse.status})")
        }
        val watchConfig = getWatchConfig(watchResponse.body)
        val apiKey = watchConfig.apiKey
            ?: throw IllegalStateException("Unable to extract INNERTUBE_API_KEY")

        val candidates = mutableListOf<AudioFormatCandidate>()
        for (client in CLIENTS) {
            runCatching {
                val playerResponse = fetchPlayerResponse(
                    apiKey = apiKey,
                    videoId = videoId,
                    client = client,
                    visitorData = watchConfig.visitorData,
                )
                val streamingData = playerResponse.objectValue("streamingData") ?: run {
                    val status = playerResponse.objectValue("playabilityStatus")?.stringValue("status")
                    onFailure("${client.key}: ${status ?: "no streams"}")
                    return@runCatching
                }
                val before = candidates.size
                for (format in streamingData.listObjectValue("adaptiveFormats")) {
                    val url = format.stringValue("url") ?: continue
                    val mimeType = format.stringValue("mimeType").orEmpty()
                    val hasAudio = mimeType.contains("audio/") || mimeType.startsWith("audio/")
                    val hasVideo = mimeType.contains("video/")
                    if (!hasAudio || hasVideo) continue

                    val bitrateBps = format.numberValue("averageBitrate")
                        ?: format.numberValue("bitrate")
                        ?: 0.0
                    val bitrateKbps = (bitrateBps / 1_000.0).toInt().coerceAtLeast(0)
                    val isDefaultAudioTrack = format.objectValue("audioTrack")
                        ?.booleanValue("audioIsDefault") ?: true

                    candidates += AudioFormatCandidate(
                        url = url,
                        mimeType = mimeType,
                        extension = audioExtensionForMime(mimeType),
                        bitrateKbps = bitrateKbps,
                        isDefaultAudioTrack = isDefaultAudioTrack,
                        hasN = hasNParam(url),
                        clientPriority = client.priority,
                        userAgent = client.userAgent,
                        client = client.key,
                    )
                }
                if (candidates.size == before) onFailure("${client.key}: no direct audio link")
            }.onFailure {
                if (it is CancellationException) throw it
                val status = Regex("""\((\d{3})\)""").find(it.message.orEmpty())?.groupValues?.get(1)
                onFailure("${client.key}: " + (status?.let { code -> "HTTP $code" } ?: it::class.simpleName))
            }
        }

        val chosen = selectAudioFormat(candidates, maxBitrateKbps) ?: return emptyList()
        // The best pick first, then one from each other client.
        val others = candidates.filter { it.clientPriority != chosen.clientPriority }
            .groupBy { it.clientPriority }.toList().sortedBy { it.first }
            .mapNotNull { selectAudioFormat(it.second, maxBitrateKbps) }
        return (listOf(chosen) + others).map {
            AudioStreamResult(
                url = it.url,
                mimeType = it.mimeType,
                extension = it.extension,
                bitrateKbps = it.bitrateKbps,
                userAgent = it.userAgent,
                client = it.client,
            )
        }
    }

    private suspend fun extract(
        youtubeUrl: String,
        singleUrl: Boolean,
        preferredHeight: Int = 0,
        preferredCodec: String = "auto",
        progressiveOnly: Boolean = false,
        downloadTracks: Boolean = false,
    ): TrailerPlaybackSource? = withContext(Dispatchers.Default) {
        if (youtubeUrl.isBlank()) return@withContext null

        runCatching {
            withTimeout(EXTRACTOR_TIMEOUT_MS) {
                extractPlaybackSourceInternal(youtubeUrl, singleUrl, preferredHeight, preferredCodec, progressiveOnly, downloadTracks)
            }
        }.onFailure {
            log.w { "Trailer extraction failed (${it::class.simpleName})" }
        }.getOrNull()
    }

    private suspend fun extractPlaybackSourceInternal(
        youtubeUrl: String,
        singleUrl: Boolean,
        preferredHeight: Int,
        preferredCodec: String,
        progressiveOnly: Boolean,
        downloadTracks: Boolean,
    ): TrailerPlaybackSource? {
        val videoId = extractVideoId(youtubeUrl) ?: return null

        val watchUrl = "https://www.youtube.com/watch?v=$videoId&hl=en"
        val watchResponse = TrailerExtractionPlatform.performRequest(
            url = watchUrl,
            method = "GET",
            headers = TrailerExtractionPlatform.defaultHeaders,
            body = null,
            timeoutMillis = TRAILER_REQUEST_TIMEOUT_MS,
        )
        if (!watchResponse.ok) {
            throw IllegalStateException("Failed to fetch watch page (${watchResponse.status})")
        }

        val watchConfig = getWatchConfig(watchResponse.body)
        val apiKey = watchConfig.apiKey
            ?: throw IllegalStateException("Unable to extract INNERTUBE_API_KEY")

        val progressive = mutableListOf<StreamCandidate>()
        val adaptiveVideo = mutableListOf<StreamCandidate>()
        val adaptiveAudio = mutableListOf<StreamCandidate>()
        val manifestUrls = mutableListOf<Triple<String, Int, String>>()
        val captionsByClient = mutableMapOf<String, List<TrailerCaption>>()

        for (client in CLIENTS) {
            runCatching {
                val playerResponse = fetchPlayerResponse(
                    apiKey = apiKey,
                    videoId = videoId,
                    client = client,
                    visitorData = watchConfig.visitorData,
                )
                if (com.nuvio.app.isWindows && !singleUrl) {
                    captionsByClient[client.key] = parseTrailerCaptions(playerResponse)
                }

                val streamingData = playerResponse.objectValue("streamingData") ?: return@runCatching
                val hlsManifestUrl = streamingData.stringValue("hlsManifestUrl")
                if (!hlsManifestUrl.isNullOrBlank()) {
                    manifestUrls += Triple(client.key, client.priority, hlsManifestUrl)
                }

                for (format in streamingData.listObjectValue("formats")) {
                    val url = format.stringValue("url") ?: continue
                    val mimeType = format.stringValue("mimeType").orEmpty()
                    if (!mimeType.contains("video/") && mimeType.isNotBlank()) continue

                    val height = pictureQuality(format.numberValue("width"),
                        format.numberValue("height")
                            ?: parseQualityLabel(format.stringValue("qualityLabel"))?.toDouble()
                            ?: 0.0
                        ).toInt()
                    val fps = (format.numberValue("fps") ?: 0.0).toInt()
                    val bitrate = format.numberValue("bitrate")
                        ?: format.numberValue("averageBitrate")
                        ?: 0.0

                    progressive += StreamCandidate(
                        client = client.key,
                        priority = client.priority,
                        url = url,
                        score = videoScore(height, fps, bitrate),
                        hasN = hasNParam(url),
                        height = height,
                        fps = fps,
                        ext = if (mimeType.contains("webm")) "webm" else "mp4",
                        videoCodec = videoCodecFamily(mimeType),
                    )
                }

                for (format in streamingData.listObjectValue("adaptiveFormats")) {
                    val url = format.stringValue("url") ?: continue
                    val mimeType = format.stringValue("mimeType").orEmpty()
                    val hasVideo = mimeType.contains("video/")
                    val hasAudio = mimeType.contains("audio/") || mimeType.startsWith("audio/")

                    if (hasVideo) {
                        val height = pictureQuality(format.numberValue("width"),
                            format.numberValue("height")
                                ?: parseQualityLabel(format.stringValue("qualityLabel"))?.toDouble()
                                ?: 0.0
                            ).toInt()
                        val fps = (format.numberValue("fps") ?: 0.0).toInt()
                        val bitrate = format.numberValue("bitrate")
                            ?: format.numberValue("averageBitrate")
                            ?: 0.0

                        adaptiveVideo += StreamCandidate(
                            client = client.key,
                            priority = client.priority,
                            url = url,
                            score = videoScore(height, fps, bitrate),
                            hasN = hasNParam(url),
                            height = height,
                            fps = fps,
                            ext = if (mimeType.contains("webm")) "webm" else "mp4",
                            videoCodec = videoCodecFamily(mimeType),
                        )
                    } else if (hasAudio) {
                        val bitrate = format.numberValue("bitrate")
                            ?: format.numberValue("averageBitrate")
                            ?: 0.0
                        val audioSampleRate = format.numberValue("audioSampleRate") ?: 0.0
                        // Multi-language uploads (common for major-studio trailers)
                        // expose each dub as a separate adaptiveFormats entry with an
                        // audioTrack.audioIsDefault flag. Formats with no audioTrack
                        // are the only audio for that video, so treat them as default.
                        val isDefaultAudioTrack = format.objectValue("audioTrack")
                            ?.booleanValue("audioIsDefault") ?: true

                        adaptiveAudio += StreamCandidate(
                            client = client.key,
                            priority = client.priority,
                            url = url,
                            score = audioScore(bitrate, audioSampleRate),
                            hasN = hasNParam(url),
                            height = 0,
                            fps = 0,
                            ext = if (mimeType.contains("webm")) "webm" else "m4a",
                            isDefaultAudioTrack = isDefaultAudioTrack,
                        )
                    }
                }
            }
        }

        if (downloadTracks) {
            val video = pickBestForClient(
                preferVideoHeight(adaptiveVideo.filter { it.ext == "mp4" && it.videoCodec == "avc" }, preferredHeight),
                PREFERRED_SEPARATE_CLIENT,
            )
            val audio = pickBestForClient(adaptiveAudio.filter { it.ext == "m4a" && it.isDefaultAudioTrack }, PREFERRED_SEPARATE_CLIENT)
            if (video != null && audio != null) return TrailerPlaybackSource(video.url, audio.url)
            return sortCandidates(preferVideoHeight(progressive.filter { it.ext == "mp4" }, preferredHeight))
                .firstOrNull()?.let { TrailerPlaybackSource(it.url) }
        }
        if (manifestUrls.isEmpty() && progressive.isEmpty() && adaptiveVideo.isEmpty() && adaptiveAudio.isEmpty()) {
            return null
        }

        var bestManifest: ManifestCandidate? = null
        for ((clientKey, priority, manifestUrl) in manifestUrls) {
            runCatching {
                val variant = parseHlsManifest(manifestUrl) ?: return@runCatching
                val candidate = ManifestCandidate(
                    client = clientKey,
                    priority = priority,
                    manifestUrl = manifestUrl,
                    selectedVariantUrl = variant.url,
                    height = variant.height,
                    bandwidth = variant.bandwidth,
                )
                if (
                    bestManifest == null ||
                    candidate.height > bestManifest.height ||
                    (candidate.height == bestManifest.height && candidate.bandwidth > bestManifest.bandwidth)
                ) {
                    bestManifest = candidate
                }
            }
        }

        val bestProgressive = sortCandidates(preferVideoHeight(preferVideoCodec(progressive, preferredCodec), preferredHeight)).firstOrNull()
        if (progressiveOnly) return bestProgressive?.let { TrailerPlaybackSource(videoUrl = it.url) }
        if (singleUrl) {
            return singleUrlSource(bestManifest, bestProgressive)
        }
        val bestVideo = pickBestForClient(preferVideoHeight(preferVideoCodec(adaptiveVideo, preferredCodec), preferredHeight), PREFERRED_SEPARATE_CLIENT)
        val bestAudio = pickBestForClient(adaptiveAudio, PREFERRED_SEPARATE_CLIENT)

        val source = TrailerExtractionPlatform.buildPlaybackSource(
            bestManifest = bestManifest,
            bestProgressive = bestProgressive,
            bestVideo = bestVideo,
            bestAudio = bestAudio,
        ) ?: return null
        val preferredClient = bestVideo?.client ?: bestProgressive?.client ?: bestManifest?.client
        val captions = preferredClient?.let { captionsByClient[it] }.orEmpty().ifEmpty {
            CLIENTS.firstNotNullOfOrNull { captionsByClient[it.key]?.takeIf { tracks -> tracks.isNotEmpty() } }.orEmpty()
        }
        return source.copy(captions = captions)
    }

    private suspend fun singleUrlSource(
        bestManifest: ManifestCandidate?,
        bestProgressive: StreamCandidate?,
    ): TrailerPlaybackSource? {
        selectSingleUrlManifest(bestManifest)?.let { return TrailerPlaybackSource(videoUrl = it) }
        return TrailerExtractionPlatform.buildPlaybackSource(
            bestManifest = null,
            bestProgressive = bestProgressive,
            bestVideo = null,
            bestAudio = null,
        )
    }

    /**
     * The master playlist rather than the best variant: YouTube's variant
     * playlists carry video only, with audio as a separate rendition that only
     * the master playlist links.
     */
    internal fun selectSingleUrlManifest(bestManifest: ManifestCandidate?): String? =
        bestManifest?.manifestUrl?.takeIf { it.isNotBlank() }

    private suspend fun fetchPlayerResponse(
        apiKey: String,
        videoId: String,
        client: YouTubeClient,
        visitorData: String?,
    ): JsonObject {
        val endpoint = "https://www.youtube.com/youtubei/v1/player?key=${encodeUrlComponent(apiKey)}"

        val headers = buildMap {
            putAll(TrailerExtractionPlatform.defaultHeaders)
            put("content-type", "application/json")
            put("origin", "https://www.youtube.com")
            put("x-youtube-client-name", client.id)
            put("x-youtube-client-version", client.version)
            put("user-agent", client.userAgent)
            if (!visitorData.isNullOrBlank()) put("x-goog-visitor-id", visitorData)
        }

        val payload = jsonObjectOf(
            "videoId" to videoId,
            "contentCheckOk" to true,
            "racyCheckOk" to true,
            "context" to jsonObjectOf("client" to client.context),
            "playbackContext" to jsonObjectOf("contentPlaybackContext" to contentPlaybackContext()),
        )

        val response = TrailerExtractionPlatform.performRequest(
            url = endpoint,
            method = "POST",
            headers = headers,
            body = payload.toString(),
            timeoutMillis = TRAILER_REQUEST_TIMEOUT_MS,
        )

        if (!response.ok) {
            val preview = response.body.take(200)
            throw IllegalStateException("player API ${client.key} failed (${response.status}): $preview")
        }

        val parsed = JSON.parseToJsonElement(response.body)
        return parsed as? JsonObject ?: JsonObject(emptyMap())
    }

    private suspend fun parseHlsManifest(manifestUrl: String): ManifestBestVariant? {
        val response = TrailerExtractionPlatform.performRequest(
            url = manifestUrl,
            method = "GET",
            headers = TrailerExtractionPlatform.defaultHeaders,
            body = null,
            timeoutMillis = TRAILER_REQUEST_TIMEOUT_MS,
        )
        if (!response.ok) {
            throw IllegalStateException("Failed to fetch HLS manifest (${response.status})")
        }

        val lines = response.body
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toList()

        var bestVariant: ManifestBestVariant? = null
        for (index in lines.indices) {
            val line = lines[index]
            if (!line.startsWith("#EXT-X-STREAM-INF:")) continue

            val attrs = parseHlsAttributeList(line)
            val nextLine = lines.getOrNull(index + 1) ?: continue
            if (nextLine.startsWith("#")) continue

            val resolution = attrs["RESOLUTION"].orEmpty()
            val (width, height) = parseResolution(resolution)
            val bandwidth = attrs["BANDWIDTH"]?.toLongOrNull() ?: 0L

            val candidate = ManifestBestVariant(
                url = absolutizeUrl(manifestUrl, nextLine),
                width = width,
                height = height,
                bandwidth = bandwidth,
            )

            if (
                bestVariant == null ||
                candidate.height > bestVariant.height ||
                (candidate.height == bestVariant.height && candidate.bandwidth > bestVariant.bandwidth) ||
                (
                    candidate.height == bestVariant.height &&
                        candidate.bandwidth == bestVariant.bandwidth &&
                        candidate.width > bestVariant.width
                    )
            ) {
                bestVariant = candidate
            }
        }

        return bestVariant
    }

    private fun extractVideoId(input: String): String? {
        val trimmed = input.trim()
        if (VIDEO_ID_REGEX.matches(trimmed)) return trimmed

        val parsed = parseUrl(trimmed) ?: return null

        if (parsed.host.endsWith("youtu.be")) {
            val id = parsed.pathSegments.firstOrNull()
            if (!id.isNullOrBlank() && VIDEO_ID_REGEX.matches(id)) {
                return id
            }
        }

        val queryId = parsed.query["v"]?.firstOrNull()
        if (!queryId.isNullOrBlank() && VIDEO_ID_REGEX.matches(queryId)) {
            return queryId
        }

        if (parsed.pathSegments.size >= 2) {
            val first = parsed.pathSegments[0]
            val second = parsed.pathSegments[1]
            if ((first == "embed" || first == "shorts" || first == "live") && VIDEO_ID_REGEX.matches(second)) {
                return second
            }
        }

        return null
    }

    private fun getWatchConfig(html: String): WatchConfig {
        val apiKey = API_KEY_REGEX.find(html)?.groupValues?.getOrNull(1)
        val visitorData = VISITOR_DATA_REGEX.find(html)?.groupValues?.getOrNull(1)
        return WatchConfig(apiKey = apiKey, visitorData = visitorData)
    }

    private fun parseHlsAttributeList(line: String): Map<String, String> {
        val index = line.indexOf(':')
        if (index == -1) return emptyMap()

        val raw = line.substring(index + 1)
        val out = LinkedHashMap<String, String>()
        val key = StringBuilder()
        val value = StringBuilder()
        var inKey = true
        var inQuote = false

        for (ch in raw) {
            if (inKey) {
                if (ch == '=') {
                    inKey = false
                } else {
                    key.append(ch)
                }
                continue
            }

            if (ch == '"') {
                inQuote = !inQuote
                continue
            }

            if (ch == ',' && !inQuote) {
                val parsedKey = key.toString().trim()
                if (parsedKey.isNotEmpty()) {
                    out[parsedKey] = value.toString().trim()
                }
                key.clear()
                value.clear()
                inKey = true
                continue
            }

            value.append(ch)
        }

        val lastKey = key.toString().trim()
        if (lastKey.isNotEmpty()) {
            out[lastKey] = value.toString().trim()
        }

        return out
    }

    private fun parseResolution(raw: String): Pair<Int, Int> {
        val parts = raw.split('x')
        if (parts.size != 2) return 0 to 0
        val width = parts[0].toIntOrNull() ?: 0
        val height = parts[1].toIntOrNull() ?: 0
        return width to height
    }

    private fun parseQualityLabel(label: String?): Int? {
        if (label.isNullOrBlank()) return null
        return QUALITY_LABEL_REGEX.find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun hasNParam(url: String): Boolean {
        return parseUrl(url)?.query?.get("n")?.firstOrNull()?.isNotBlank() == true
    }

    private fun videoScore(height: Int, fps: Int, bitrate: Double): Double {
        return height * 1_000_000_000.0 + fps * 1_000_000.0 + bitrate
    }

    private fun audioScore(bitrate: Double, audioSampleRate: Double): Double {
        return bitrate * 1_000_000.0 + audioSampleRate
    }

    internal fun sortCandidates(items: List<StreamCandidate>): List<StreamCandidate> {
        return items.sortedWith(
            compareBy<StreamCandidate> { if (it.isDefaultAudioTrack) 0 else 1 }
                .thenByDescending { it.score }
                .thenBy { if (it.hasN) 1 else 0 }
                .thenBy { containerPreference(it.ext) }
                .thenBy { it.priority },
        )
    }

    // Prefer the highest available format at or below the requested size. If none
    // exists, retain the smallest available format so playback can still start.
    internal fun videoCodecFamily(mime: String): String = when {
        mime.contains("avc1", true) || mime.contains("avc3", true) -> "avc"
        mime.contains("vp9", true) || mime.contains("vp09", true) -> "vp9"
        mime.contains("av01", true) -> "av1"
        else -> ""
    }

    internal fun preferVideoCodec(items: List<StreamCandidate>, codec: String): List<StreamCandidate> {
        if (codec !in setOf("avc", "vp9", "av1")) return items
        return items.filter { it.videoCodec == codec }.ifEmpty { items }
    }

    /** A quality is the picture's short side: on an upright video, where 1080p is 1080 x 1920, its width. */
    internal fun pictureQuality(width: Double?, height: Double): Double =
        if (width != null && width > 0 && width < height) width else height

    internal fun preferVideoHeight(items: List<StreamCandidate>, height: Int): List<StreamCandidate> {
        if (height <= 0 || items.isEmpty()) return items
        val known = items.filter { it.height > 0 }
        if (known.isEmpty()) return items
        val selected = known.filter { it.height <= height }.maxOfOrNull { it.height }
            ?: known.minOf { it.height }
        return known.filter { it.height == selected }
    }

    private fun pickBestForClient(items: List<StreamCandidate>, clientKey: String): StreamCandidate? {
        val sameClient = items.filter { it.client == clientKey }
        if (sameClient.isNotEmpty()) {
            return sortCandidates(sameClient).firstOrNull()
        }
        return sortCandidates(items).firstOrNull()
    }

    private fun containerPreference(ext: String): Int {
        return when (ext.lowercase()) {
            "mp4", "m4a" -> 0
            "webm" -> 1
            else -> 2
        }
    }

    private fun absolutizeUrl(baseUrl: String, maybeRelative: String): String {
        if (maybeRelative.startsWith("http://") || maybeRelative.startsWith("https://")) {
            return maybeRelative
        }
        if (maybeRelative.startsWith('/')) {
            val scheme = baseUrl.substringBefore("://", "https")
            val host = baseUrl.substringAfter("://", "").substringBefore('/')
            return if (host.isNotBlank()) "$scheme://$host$maybeRelative" else maybeRelative
        }
        val baseDir = baseUrl.substringBeforeLast('/', missingDelimiterValue = baseUrl)
        return "$baseDir/$maybeRelative"
    }

    private fun encodeUrlComponent(value: String): String {
        return value
            .replace("%", "%25")
            .replace("+", "%2B")
            .replace(" ", "%20")
            .replace("&", "%26")
            .replace("=", "%3D")
    }
}

data class AudioStreamResult(
    val url: String,
    val mimeType: String,
    val extension: String,
    val bitrateKbps: Int,
    // YouTube expects the link to be fetched by the same kind of client that asked for it.
    val userAgent: String = "",
    val client: String = "",
)

internal data class AudioFormatCandidate(
    val url: String,
    val mimeType: String,
    val extension: String,
    val bitrateKbps: Int,
    val isDefaultAudioTrack: Boolean = true,
    val hasN: Boolean = false,
    val clientPriority: Int = 0,
    // YouTube expects the link to be fetched by the same kind of client that asked for it.
    val userAgent: String = "",
    val client: String = "",
)

internal fun selectAudioFormat(
    formats: List<AudioFormatCandidate>,
    maxBitrateKbps: Int,
): AudioFormatCandidate? {
    if (formats.isEmpty()) return null
    val defaultPool = formats.filter { it.isDefaultAudioTrack }.ifEmpty { formats }
    val knownBitrate = defaultPool.filter { it.bitrateKbps > 0 }.ifEmpty { defaultPool }
    val cap = maxBitrateKbps.coerceAtLeast(1)
    val withinCap = knownBitrate.filter { it.bitrateKbps in 1..cap }
    return if (withinCap.isNotEmpty()) {
        withinCap.sortedWith(
            compareByDescending<AudioFormatCandidate> { it.bitrateKbps }
                .thenBy { if (it.hasN) 1 else 0 }
                .thenBy { audioCodecPreference(it.mimeType, it.extension) }
                .thenBy { it.clientPriority },
        ).firstOrNull()
    } else {
        knownBitrate.sortedWith(
            compareBy<AudioFormatCandidate> { if (it.bitrateKbps > 0) it.bitrateKbps else Int.MAX_VALUE }
                .thenBy { if (it.hasN) 1 else 0 }
                .thenBy { audioCodecPreference(it.mimeType, it.extension) }
                .thenBy { it.clientPriority },
        ).firstOrNull()
    }
}

private fun audioCodecPreference(mimeType: String, extension: String): Int {
    val lowerMime = mimeType.lowercase()
    val lowerExt = extension.lowercase()
    return when {
        "opus" in lowerMime || lowerExt == "opus" -> 0
        "mp4a" in lowerMime || "aac" in lowerMime || lowerExt == "m4a" -> 1
        "webm" in lowerMime || lowerExt == "webm" -> 2
        "ogg" in lowerMime || lowerExt == "ogg" -> 3
        else -> 4
    }
}

private fun audioExtensionForMime(mimeType: String): String {
    val lower = mimeType.lowercase()
    return when {
        "webm" in lower -> "webm"
        "mp4" in lower || "m4a" in lower || "aac" in lower -> "m4a"
        "ogg" in lower -> "ogg"
        "mpeg" in lower || "mp3" in lower -> "mp3"
        else -> "m4a"
    }
}

private data class ParsedUrl(
    val host: String,
    val pathSegments: List<String>,
    val query: Map<String, List<String>>,
)

private fun parseUrl(input: String): ParsedUrl? {
    val trimmed = input.trim()
    if (trimmed.isBlank()) return null

    val normalized = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        trimmed
    } else {
        "https://$trimmed"
    }

    val withoutFragment = normalized.substringBefore('#')
    val withoutScheme = withoutFragment.substringAfter("://", withoutFragment)
    val host = withoutScheme.substringBefore('/').substringBefore('?').lowercase()
    if (host.isBlank()) return null

    val pathAndQuery = withoutScheme.removePrefix(host)
    val path = when {
        pathAndQuery.startsWith("/") -> pathAndQuery.substringBefore('?')
        pathAndQuery.startsWith("?") || pathAndQuery.isBlank() -> "/"
        else -> "/${pathAndQuery.substringBefore('?')}"
    }
    val queryString = withoutFragment.substringAfter('?', "")
    val query = LinkedHashMap<String, MutableList<String>>()
    queryString.split('&')
        .filter { it.isNotBlank() }
        .forEach { pair ->
            val key = pair.substringBefore('=').trim()
            if (key.isBlank()) return@forEach
            val value = pair.substringAfter('=', "")
            query.getOrPut(key) { mutableListOf() }.add(value)
        }

    return ParsedUrl(
        host = host,
        pathSegments = path.trim('/').split('/').filter { it.isNotBlank() },
        query = query,
    )
}

private fun JsonObject.objectValue(key: String): JsonObject? {
    return this[key] as? JsonObject
}

internal fun parseTrailerCaptions(response: JsonObject): List<TrailerCaption> =
    response.objectValue("captions")?.objectValue("playerCaptionsTracklistRenderer")
        ?.listObjectValue("captionTracks").orEmpty().mapNotNull { track ->
            val url = track.stringValue("baseUrl")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val language = track.stringValue("languageCode")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = track.objectValue("name")
            val label = name?.stringValue("simpleText")
                ?: name?.listObjectValue("runs")?.joinToString("") { it.stringValue("text").orEmpty() }?.takeIf { it.isNotBlank() }
                ?: language
            TrailerCaption(url, language, label, track.stringValue("kind") == "asr")
        }.distinctBy { it.language to it.generated }.take(100)

private fun JsonObject.listObjectValue(key: String): List<JsonObject> {
    return (this[key] as? JsonArray)
        ?.mapNotNull { it as? JsonObject }
        .orEmpty()
}

private fun JsonObject.stringValue(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return if (primitive.isString) primitive.content else primitive.toString().trim('"')
}

private fun JsonObject.numberValue(key: String): Double? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return primitive.toString().trim('"').toDoubleOrNull()
}

private fun JsonObject.booleanValue(key: String): Boolean? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return primitive.content.toBooleanStrictOrNull()
}

internal fun contentPlaybackContext(): JsonObject = jsonObjectOf(
    "html5Preference" to "HTML5_PREF_WANTS",
    "isInlinePlaybackNoAd" to true.takeIf { com.nuvio.app.isWindows },
)

private fun jsonObjectOf(vararg pairs: Pair<String, Any?>): JsonObject {
    val mapped = LinkedHashMap<String, JsonElement>()
    pairs.forEach { (key, value) ->
        value?.let { mapped[key] = toJsonElement(it) }
    }
    return JsonObject(mapped)
}

private fun toJsonElement(value: Any): JsonElement {
    return when (value) {
        is JsonElement -> value
        is JsonObject -> value
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Int -> JsonPrimitive(value)
        is Long -> JsonPrimitive(value)
        is Double -> JsonPrimitive(value)
        is Float -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value.toDouble())
        is Map<*, *> -> {
            val map = LinkedHashMap<String, JsonElement>()
            value.forEach { (key, nestedValue) ->
                val parsedKey = key?.toString() ?: return@forEach
                if (nestedValue != null) {
                    map[parsedKey] = toJsonElement(nestedValue)
                }
            }
            JsonObject(map)
        }
        is List<*> -> JsonArray(value.mapNotNull { it?.let(::toJsonElement) })
        else -> JsonPrimitive(value.toString())
    }
}
