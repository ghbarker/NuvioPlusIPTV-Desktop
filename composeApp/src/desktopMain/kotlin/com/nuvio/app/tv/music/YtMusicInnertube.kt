/*
 * BitChord by Kushagra Singh and contributors, via Nuvio One.
 * Adapted for Nuvio + IPTV Desktop. See MEDIA_CREDITS.md.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv.music

import co.touchlab.kermit.Logger
import com.nuvio.app.features.vpn.appWebVpn
import java.io.IOException
import java.time.OffsetDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Pure-JVM Innertube client for YouTube Music (`WEB_REMIX`) and signed-in TV OAuth
 * (`TVHTML5`) browse feeds. All desktop network calls route through `appWebVpn`.
 */
internal class YtMusicInnertube(
    private val client: Call.Factory = defaultClient,
    private val musicBaseUrl: String = MUSIC_BASE,
    private val tvBaseUrl: String = TV_BASE,
    private val visitorBootstrapUrl: String = VISITOR_DATA_URL,
) {
    private val log = Logger.withTag(TAG)
    private val json = Json { ignoreUnknownKeys = true }
    private val visitorMutex = Mutex()

    @Volatile
    private var visitorData: String? = null

    /** Mints or returns the cached per-session YouTube visitorData token. */
    suspend fun ensureVisitorData(refresh: Boolean = false): String? {
        if (!refresh && !visitorData.isNullOrBlank()) return visitorData
        return visitorMutex.withLock {
            if (!refresh && !visitorData.isNullOrBlank()) return@withLock visitorData
            runCatching { fetchVisitorData() }
                .onFailure { if (it is CancellationException) throw it else log.w { "visitorData fetch failed: ${it.message}" } }
                .getOrNull()
                ?.let { visitorData = it }
            visitorData
        }
    }

    suspend fun browse(
        browseId: String,
        params: String? = null,
        region: String? = null,
    ): JsonObject = postMusic("browse", region = region) {
        put("browseId", browseId)
        params?.takeIf { it.isNotBlank() }?.let { put("params", it) }
    }

    suspend fun browseContinuation(
        token: String,
        region: String? = null,
    ): JsonObject = postMusic(
        endpoint = "browse",
        query = mapOf("ctoken" to token, "continuation" to token, "type" to "next"),
        region = region,
    ) {
        put("continuation", token)
    }

    suspend fun search(
        query: String,
        params: String? = null,
        region: String? = null,
    ): JsonObject = postMusic("search", region = region) {
        put("query", query)
        params?.takeIf { it.isNotBlank() }?.let { put("params", it) }
    }

    suspend fun searchContinuation(
        token: String,
        region: String? = null,
    ): JsonObject = postMusic(
        endpoint = "search",
        query = mapOf("ctoken" to token, "continuation" to token, "type" to "next"),
        region = region,
    ) {
        put("continuation", token)
    }

    suspend fun searchSuggestions(
        input: String,
        region: String? = null,
    ): JsonObject = postMusic("music/get_search_suggestions", region = region) {
        put("input", input)
    }

    suspend fun next(
        videoId: String,
        playlistId: String? = null,
        region: String? = null,
    ): JsonObject = postMusic("next", region = region) {
        put("videoId", videoId)
        put("playlistId", playlistId?.takeIf { it.isNotBlank() } ?: "RDAMVM$videoId")
        put("isAudioOnly", true)
    }

    /**
     * Signed-in TV OAuth browse (`FEtopics_music`, `VLLM`, `FEplaylist_aggregation`, `VL<id>`).
     * Decoupled from account storage via [MusicAuthHeader].
     */
    suspend fun browseTvAccount(
        browseId: String? = null,
        auth: MusicAuthHeader,
        region: String? = null,
        continuation: String? = null,
    ): JsonObject {
        val locale = Locale.getDefault()
        val lang = currentLanguage(locale)
        val gl = resolveRegion(region, locale)
        val visitor = ensureVisitorData()
        val payload = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "TVHTML5")
                    put("clientVersion", TV_CLIENT_VERSION)
                    put("clientScreen", "WATCH")
                    put("userAgent", TV_USER_AGENT)
                    put("browserName", "Cobalt")
                    put("browserVersion", TV_COBALT_VERSION)
                    put("acceptLanguage", lang)
                    put("acceptRegion", gl)
                    put("hl", lang)
                    put("gl", gl)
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
            put("racyCheckOk", true)
            put("contentCheckOk", true)
            when {
                !continuation.isNullOrBlank() -> put("continuation", continuation)
                !browseId.isNullOrBlank() -> put("browseId", browseId)
            }
        }

        val url = "$tvBaseUrl/browse".toHttpUrl().newBuilder()
            .addQueryParameter("prettyPrint", "false")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Origin", YOUTUBE_ORIGIN)
            .header("Referer", "$YOUTUBE_ORIGIN/tv")
            .header("User-Agent", TV_USER_AGENT)
            .header("Accept-Language", acceptLanguageHeader(locale))
            .header("Authorization", "Bearer ${auth.accessToken}")
            .apply {
                auth.pageId?.takeIf { it.isNotBlank() }?.let { header("X-Goog-PageId", it) }
                visitor?.let { header("X-Goog-Visitor-Id", it) }
            }
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return executeJson(request)
    }

    private suspend fun postMusic(
        endpoint: String,
        query: Map<String, String> = emptyMap(),
        region: String? = null,
        bodyExtras: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        val locale = Locale.getDefault()
        val hl = currentLanguage(locale)
        val gl = resolveRegion(region, locale)
        val visitor = ensureVisitorData()
        val payload = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", WEB_REMIX_VERSION)
                    put("hl", hl)
                    put("gl", gl)
                    visitor?.let { put("visitorData", it) }
                }
                putJsonObject("user") {
                    put("lockedSafetyMode", false)
                }
                putJsonObject("request") {
                    put("useSsl", true)
                }
            }
            bodyExtras()
        }

        val urlBuilder = "$musicBaseUrl/$endpoint".toHttpUrl().newBuilder()
            .addQueryParameter("prettyPrint", "false")
            .addQueryParameter("hl", hl)
        query.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("Origin", MUSIC_ORIGIN)
            .header("X-Origin", MUSIC_ORIGIN)
            .header("Referer", "$MUSIC_ORIGIN/")
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept-Language", acceptLanguageHeader(locale))
            .header("X-YouTube-Client-Name", WEB_REMIX_CLIENT_ID)
            .header("X-YouTube-Client-Version", WEB_REMIX_VERSION)
            .apply { visitor?.let { header("X-Goog-Visitor-Id", it) } }
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val response = executeJson(request)
        if (visitorData.isNullOrBlank()) {
            response["responseContext"]?.jsonObject
                ?.get("visitorData")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?.let { visitorData = it }
        }
        return response
    }

    private suspend fun fetchVisitorData(): String? {
        val request = Request.Builder()
            .url(visitorBootstrapUrl)
            .header("User-Agent", WEB_USER_AGENT)
            .get()
            .build()
        val body = executeText(request)
        val cleaned = body.substringAfter("\n", body.drop(5)).trim()
        val element = json.parseToJsonElement(cleaned)
        return findVisitorData(element)
    }

    private fun findVisitorData(element: JsonElement): String? = when (element) {
        is JsonArray -> element.firstNotNullOfOrNull(::findVisitorData)
        is JsonPrimitive -> element.contentOrNull?.takeIf { VISITOR_DATA_REGEX.matches(it) }
        else -> null
    }

    private suspend fun executeJson(request: Request): JsonObject {
        val text = withRetry { executeText(request) }
        val trimmed = text.substringAfter(")]}'", text).trim()
        return json.parseToJsonElement(trimmed).jsonObject
    }

    private suspend fun executeText(request: Request): String = withContext(Dispatchers.IO) {
        val call = client.newCall(request)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (!res.isSuccessful) {
                            val snippet = runCatching { res.body?.string()?.take(200) }.getOrNull().orEmpty()
                            if (cont.isActive) {
                                cont.resumeWithException(
                                    IOException("Innertube HTTP ${res.code}: $snippet"),
                                )
                            }
                            return
                        }
                        val body = res.body
                        if (body == null) {
                            if (cont.isActive) cont.resumeWithException(IOException("Empty Innertube body"))
                            return
                        }
                        try {
                            val source = body.source()
                            if (source.request(MAX_RESPONSE_BYTES + 1L)) {
                                if (cont.isActive) {
                                    cont.resumeWithException(IOException("Innertube response exceeded size limit"))
                                }
                                return
                            }
                            val text = source.readUtf8()
                            if (cont.isActive) cont.resume(text)
                        } catch (t: Throwable) {
                            if (cont.isActive) cont.resumeWithException(t)
                        }
                    }
                }
            })
        }
    }

    private suspend fun <T> withRetry(attempts: Int = 2, block: suspend () -> T): T {
        var backoffMs = 400L
        repeat(attempts - 1) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (e.message?.startsWith("Innertube HTTP ") == true) throw e
                log.d { "retrying Innertube call: ${e.message}" }
            }
            delay(backoffMs)
            backoffMs *= 2
        }
        return block()
    }

    private fun currentLanguage(locale: Locale): String {
        val lang = locale.language.ifBlank { "en" }.lowercase(Locale.ROOT)
        val country = locale.country.uppercase(Locale.ROOT)
        return when {
            lang == "zh" && country in setOf("TW", "HK", "MO") -> "zh-TW"
            lang == "zh" -> "zh-CN"
            lang == "pt" && country == "BR" -> "pt-BR"
            else -> lang
        }
    }

    private fun resolveRegion(region: String?, locale: Locale): String =
        region?.trim()?.takeIf { it.length == 2 }?.uppercase(Locale.ROOT)
            ?: locale.country.takeIf { it.length == 2 }?.uppercase(Locale.ROOT)
            ?: "US"

    private fun acceptLanguageHeader(locale: Locale): String {
        val tag = locale.toLanguageTag().ifBlank { "en-US" }
        val lang = locale.language.ifBlank { "en" }
        return listOf(tag, lang, "en")
            .distinct()
            .mapIndexed { index, code -> if (index == 0) code else "$code;q=${"%.1f".format(Locale.ROOT, (1.0 - index * 0.1).coerceAtLeast(0.5))}" }
            .joinToString(",")
    }

    companion object {
        private const val TAG = "YtMusicInnertube"
        private const val MUSIC_BASE = "https://music.youtube.com/youtubei/v1"
        private const val TV_BASE = "https://www.youtube.com/youtubei/v1"
        private const val MUSIC_ORIGIN = "https://music.youtube.com"
        private const val YOUTUBE_ORIGIN = "https://www.youtube.com"
        private const val VISITOR_DATA_URL = "https://www.youtube.com/sw.js_data"
        private const val WEB_REMIX_CLIENT_ID = "67"
        private const val WEB_REMIX_VERSION = "1.20260405.01.00"
        private const val TV_CLIENT_VERSION = "7.20260901.15.00"
        private const val TV_COBALT_VERSION = "22.lts.3.306369-gold"
        private const val MAX_RESPONSE_BYTES = 10L * 1024 * 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val VISITOR_DATA_REGEX = Regex("""Cg[A-Za-z0-9_%-]{40,}""")

        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
        private const val TV_USER_AGENT =
            "Mozilla/5.0 (Linux armeabi-v7a; Android 7.1.2; Fire OS 6.0) Cobalt/22.lts.3.306369-gold " +
                "(unlike Gecko) v8/8.8.278.8-jit gles Starboard/13, Amazon_ATV_mediatek8695_2019/NS6294 " +
                "(Amazon, AFTMM, Wireless) com.amazon.firetv.youtube/22.3.r2.v66.0"

        internal val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .addInterceptor(appWebVpn(redirects = false))
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }
}
