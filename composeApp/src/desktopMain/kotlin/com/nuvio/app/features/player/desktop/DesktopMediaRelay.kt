package com.nuvio.app.features.player.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gives the native player a short-lived, opaque loopback address. All HTTP requests to providers
 * including manifests, segments, redirects and keys remain in the scoped Kotlin transport.
 * For this local URL native playback must use stream-lavf-o=http_proxy= to keep an inherited
 * FFmpeg HTTP proxy from receiving the local access token.
 */
internal class DesktopMediaRelay private constructor(
    origin: HttpUrl,
    private val transport: Call.Factory,
    private val checkRoute: (HttpUrl) -> Unit,
    private val allowHttpsDowngrade: Boolean,
    streamType: String?,
) : Closeable {
    private enum class Kind(val suffix: String) { PLAYLIST(".m3u8"), MEDIA(".ts"), ENCRYPTED(".ts"), KEY(".key") }
    private class Resource(val url: HttpUrl, val kind: Kind, val secure: Boolean) {
        @Volatile var rangeAllowed = false
    }

    // Personal music servers supply one audio file. Never follow nested playlist references
    // or accept a seek response until the first open validated that file.
    private val singleAudio = streamType == "single-audio"
    private val token = UUID.randomUUID().toString()
    private val running = AtomicBoolean(true)
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 16)
    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    private val inFlight = ConcurrentHashMap.newKeySet<Call>()
    private val slots = Semaphore(12)
    private val urls = mutableMapOf<Triple<HttpUrl, Kind, Boolean>, String>()
    private val resources = LinkedHashMap<String, Resource>(16, 0.75f, true)
    private val lock = Any()
    private val authority = "127.0.0.1:${server.address.port}"
    private val root = register(origin, kind(origin, streamType), origin.isHttps)
    val url: String = address(root)

    @Volatile private var requests = 0
    @Volatile private var answer = ""

    /** What the player asked for and got, for an error message. Holds no URL, header value or body. */
    fun summary(): String = if (requests == 0) "the player never reached the relay"
        else "relay asked $requests times, last $answer"

    init {
        try {
            server.executor = executor
            server.createContext("/", ::handle)
            server.start()
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    private fun address(resource: String) = "http://$authority/$token/$resource"

    private fun register(url: HttpUrl, kind: Kind, secure: Boolean): String = synchronized(lock) {
        val key = Triple(url, kind, secure)
        urls[key]?.let { prior -> resources[prior]?.let { return@synchronized prior } }
        if (resources.size >= MAX_RESOURCES) {
            val old = resources.entries.first { it.key != root }
            urls.remove(Triple(old.value.url, old.value.kind, old.value.secure))
            resources.remove(old.key)
        }
        val id = UUID.randomUUID().toString() + kind.suffix
        urls[key] = id
        resources[id] = Resource(url, kind, secure)
        id
    }

    private fun lookup(exchange: HttpExchange): Resource? {
        if (exchange.requestHeaders.getFirst("Host") != authority ||
            exchange.requestHeaders.containsKey("Origin") ||
            exchange.requestURI.rawQuery != null) return null
        val path = exchange.requestURI.rawPath
        val prefix = "/$token/"
        if (!path.startsWith(prefix)) return null
        return synchronized(lock) { resources[path.removePrefix(prefix)] }
    }

    private fun handle(exchange: HttpExchange) {
        var thrown = ""
        requests++
        try {
            if (!running.get()) return reject(exchange, 404)
            val resource = lookup(exchange) ?: return reject(exchange, 404)
            if (exchange.requestMethod !in setOf("GET", "HEAD")) return reject(exchange, 405)
            val ranges = exchange.requestHeaders["Range"].orEmpty()
            val range = ranges.singleOrNull()
            if (ranges.isNotEmpty() && (range == null || !validRange(range))) return reject(exchange, 416)
            if (!slots.tryAcquire()) return reject(exchange, 503)
            try { relay(exchange, resource, range) } finally { slots.release() }
        } catch (failure: Exception) {
            thrown = " " + failure::class.simpleName.orEmpty()
            // No provider URL, response header, credentials or body are returned on an error.
            if (exchange.responseCode == -1) runCatching { reject(exchange, 502) }
        } finally {
            val asked = exchange.requestHeaders.getFirst("Range")?.take(40) ?: "no range"
            answer = "${exchange.responseCode} for $asked$thrown"
            exchange.close()
        }
    }

    private fun relay(exchange: HttpExchange, resource: Resource, range: String?) {
        if (resource.secure && !resource.url.isHttps && !allowHttpsDowngrade) throw IOException("Insecure media resource.")
        val request = Request.Builder().url(resource.url).header("Accept-Encoding", "identity").apply {
            if (exchange.requestMethod == "HEAD") head()
            if (resource.kind in setOf(Kind.MEDIA, Kind.ENCRYPTED)) range?.let { header("Range", it) }
        }.build()
        checkRoute(resource.url)
        val call = transport.newCall(request)
        inFlight += call
        try {
            if (!running.get()) return
            call.execute().use { reply ->
                if (!reply.isSuccessful) return reject(exchange, reply.code.takeIf { it in listOf(403, 404, 410, 416) } ?: 502)
                val type = reply.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase().orEmpty()
                val finalUrl = reply.request.url
                checkRoute(finalUrl)
                if (type == "application/dash+xml" || finalUrl.encodedPath.endsWith(".mpd", true)) {
                    return reject(exchange, 415)
                }
                val body = reply.body ?: return reject(exchange, 502)
                if (exchange.requestMethod == "HEAD") {
                    val contentType = if (isPlaylist(resource, finalUrl, type)) "application/vnd.apple.mpegurl" else "application/octet-stream"
                    exchange.responseHeaders.set("Content-Type", contentType)
                    reply.header("Content-Length")?.takeIf { it.toLongOrNull() != null }?.let {
                        exchange.responseHeaders.set("Content-Length", it)
                    }
                    return reject(exchange, reply.code)
                }

                if (resource.kind == Kind.KEY) {
                    val bytes = body.byteStream().readNBytes(17)
                    if (bytes.size != 16) return reject(exchange, 415)
                    return sendBytes(exchange, "application/octet-stream", bytes)
                }

                val prefix = reply.peekBody(2048).bytes()
                val playlist = isPlaylist(resource, finalUrl, type) || prefix.decodeToString().trimStart('\uFEFF', ' ', '\r', '\n', '\t').startsWith("#EXTM3U")
                if (singleAudio && (playlist || type.startsWith("text/") ||
                    type == "application/json" || type == "application/xml")) return reject(exchange, 415)
                if (playlist) {
                    if (reply.code != 200) return reject(exchange, 415)
                    val bytes = body.byteStream().readNBytes(MAX_PLAYLIST_BYTES + 1)
                    if (bytes.size > MAX_PLAYLIST_BYTES) return reject(exchange, 415)
                    val rewritten = rewritePlaylist(bytes.decodeToString(), finalUrl, resource.secure || finalUrl.isHttps)
                    return sendBytes(exchange, "application/vnd.apple.mpegurl", rewritten.encodeToByteArray())
                }

                // A playlist-driven byte-range may start inside a fragmented MP4/CMAF file.
                // Ordinary seek requests must either have a prior validated open or identify a media format.
                val approved = resource.kind == Kind.ENCRYPTED ||
                    (if (singleAudio) looksLikeAudio(prefix) else looksLikeMedia(prefix)) ||
                    (reply.code == 206 && resource.rangeAllowed)
                if (!approved) return reject(exchange, 415)
                resource.rangeAllowed = true
                exchange.responseHeaders.set("Content-Type", "application/octet-stream")
                exchange.responseHeaders.set("Cache-Control", "no-store")
                if (reply.code == 206) {
                    val contentRange = reply.header("Content-Range")?.takeIf { CONTENT_RANGE.matches(it) }
                        ?: return reject(exchange, 502)
                    exchange.responseHeaders.set("Content-Range", contentRange)
                }
                reply.header("Accept-Ranges")?.takeIf { it.equals("bytes", true) }?.let {
                    exchange.responseHeaders.set("Accept-Ranges", "bytes")
                }
                exchange.sendResponseHeaders(reply.code, body.contentLength().coerceAtLeast(0))
                val input = body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (running.get()) {
                    checkRoute(finalUrl)
                    val count = input.read(buffer)
                    if (count == -1) break
                    exchange.responseBody.write(buffer, 0, count)
                }
            }
        } finally {
            call.cancel()
            inFlight -= call
        }
    }

    private fun rewritePlaylist(text: String, base: HttpUrl, secure: Boolean): String {
        val lines = text.removePrefix("\uFEFF").lineSequence().map(String::trim).toList()
        require(lines.firstOrNull() == "#EXTM3U" && lines.any { it.startsWith("#EXT-X-") })
        var nextPlaylist = false
        var nextByteRange = false
        var encrypted = false
        var references = 0
        fun rewrite(value: String, hint: Kind, byteRange: Boolean = false): String {
            require(++references <= MAX_PLAYLIST_REFERENCES && !value.contains("{$"))
            val target = base.resolve(value)?.takeIf {
                it.username.isEmpty() && it.password.isEmpty() && (!secure || it.isHttps || allowHttpsDowngrade)
            } ?: throw IOException("Invalid playlist resource.")
            checkRoute(target)
            val actual = if (hint != Kind.MEDIA) hint else kind(target, null)
            val id = register(target, actual, secure || target.isHttps)
            if (byteRange) synchronized(lock) { resources[id]?.rangeAllowed = true }
            return address(id)
        }
        return lines.joinToString("\n", postfix = "\n") { line ->
            when {
                line.isEmpty() -> line
                !line.startsWith("#") -> {
                    val path = rewrite(line, if (nextPlaylist) Kind.PLAYLIST else if (encrypted) Kind.ENCRYPTED else Kind.MEDIA, nextByteRange)
                    nextPlaylist = false
                    nextByteRange = false
                    path
                }
                line.startsWith("#EXT-X-STREAM-INF:") -> line.also { nextPlaylist = true }
                line.startsWith("#EXT-X-BYTERANGE:") -> line.also { nextByteRange = true }
                line.startsWith("#EXT-X-CONTENT-STEERING:") || line.startsWith("#EXT-X-DEFINE:") ->
                    throw IOException("Unsupported playlist directive.")
                line.startsWith("#EXT-X-") && ':' in line -> {
                    val tag = line.substringBefore(':')
                    val attrs = line.substringAfter(':')
                    if (tag == "#EXT-X-KEY") encrypted = attrs.startsWith("METHOD=AES-128,") || attrs.endsWith(",METHOD=AES-128") || attrs.contains(",METHOD=AES-128,")
                    tag + ":" + rewriteAttributes(attrs) { name, value ->
                        if (name == "URI" || name.endsWith("-URI")) {
                            val hint = when (tag) {
                                "#EXT-X-KEY", "#EXT-X-SESSION-KEY" -> Kind.KEY
                                "#EXT-X-MEDIA", "#EXT-X-I-FRAME-STREAM-INF", "#EXT-X-RENDITION-REPORT",
                                "#EXT-X-IMAGE-STREAM-INF" -> Kind.PLAYLIST
                                else -> Kind.MEDIA
                            }
                            rewrite(value, hint, tag == "#EXT-X-MAP" && attrs.contains("BYTERANGE="))
                        } else value
                    }
                }
                else -> line
            }
        }
    }

    private fun rewriteAttributes(text: String, transform: (String, String) -> String): String {
        // A URI inside a quoted non-URI value (e.g. a group name) is not an attribute.
        return ATTRIBUTE.replace(text) { match ->
            val (separator, key, quoted, bare) = match.destructured
            val value = if (quoted.isNotEmpty()) quoted.removeSurrounding("\"") else bare
            val replacement = transform(key, value)
            if (replacement == value) match.value else "$separator$key=\"$replacement\""
        }
    }

    override fun close() {
        if (running.compareAndSet(true, false)) {
            inFlight.forEach(Call::cancel)
            server.stop(0)
            executor.shutdownNow()
            synchronized(lock) { urls.clear(); resources.clear() }
        }
    }

    companion object {
        private const val MAX_PLAYLIST_BYTES = 2 * 1024 * 1024
        private const val MAX_PLAYLIST_REFERENCES = 4096
        private const val MAX_RESOURCES = 8192
        private val ATTRIBUTE = Regex("""(^|,)([A-Z0-9-]+)=("[^"]*"|)([^,"]*)""")
        private val BYTE_RANGE = Regex("""bytes=(\d{0,18})-(\d{0,18})""")
        private val CONTENT_RANGE = Regex("""bytes \d{1,18}-\d{1,18}/(?:\d{1,18}|\*)""")
        private val playlistTypes = setOf("application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl")

        fun open(
            origin: String,
            transport: Call.Factory,
            checkRoute: (HttpUrl) -> Unit,
            streamType: String? = null,
            allowHttpsDowngrade: Boolean = false,
        ): DesktopMediaRelay {
            val source = origin.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
                ?: throw IOException("Invalid media source address.")
            if (streamType.equals("dash", true) || source.encodedPath.endsWith(".mpd", true)) {
                throw IOException("Protected DASH playback is unavailable on Windows.")
            }
            checkRoute(source)
            return DesktopMediaRelay(source, transport, checkRoute, allowHttpsDowngrade, streamType)
        }

        private fun kind(url: HttpUrl, type: String?) =
            if (type.equals("hls", true) || url.encodedPath.endsWith(".m3u8", true)) Kind.PLAYLIST else Kind.MEDIA

        private fun isPlaylist(resource: Resource, finalUrl: HttpUrl, mime: String) =
            resource.kind == Kind.PLAYLIST || finalUrl.encodedPath.endsWith(".m3u8", true) || mime in playlistTypes

        private fun validRange(value: String): Boolean {
            val parts = BYTE_RANGE.matchEntire(value)?.groupValues ?: return false
            val first = parts[1].toLongOrNull()
            val last = parts[2].toLongOrNull()
            return if (first == null) last != null && last > 0 else last == null || last >= first
        }

        private fun looksLikeAudio(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            val magic = bytes.decodeToString(0, 4)
            // WebM/Matroska: YouTube's best audio is Opus in this container.
            val webm = bytes[0] == 0x1a.toByte() && bytes[1] == 0x45.toByte() &&
                bytes[2] == 0xdf.toByte() && bytes[3] == 0xa3.toByte()
            return webm || magic in setOf("OggS", "fLaC") || magic.startsWith("ID3") ||
                magic == "RIFF" && bytes.decodeToString(8, 12) == "WAVE" ||
                magic == "FORM" && bytes.decodeToString(8, 12) in setOf("AIFF", "AIFC") ||
                bytes.decodeToString(4, 8) in setOf("ftyp", "moov") ||
                bytes[0] == 0xff.toByte() && (bytes[1].toInt() and 0xe0) == 0xe0 ||
                bytes[0] == 0x30.toByte() && bytes[1] == 0x26.toByte() &&
                    bytes[2] == 0xb2.toByte() && bytes[3] == 0x75.toByte()
        }

        private fun looksLikeMedia(bytes: ByteArray): Boolean {
            fun at(index: Int) = bytes.getOrNull(index)?.toInt()?.and(255)
            if (at(0) == 0x47 && (at(188) == 0x47 || at(204) == 0x47) || at(4) == 0x47 && at(196) == 0x47) return true
            if (at(0) == 0x1a && at(1) == 0x45 && at(2) == 0xdf && at(3) == 0xa3) return true
            if (at(0) == 0xff && (at(1) ?: 0) and 0xe0 == 0xe0) return true
            if (bytes.size < 12) return false
            return bytes.copyOfRange(4, 8).decodeToString() in setOf("ftyp", "styp", "moof", "sidx", "moov") ||
                bytes.decodeToString(0, 4) in setOf("OggS", "RIFF", "fLaC") ||
                bytes.decodeToString(0, 3) == "ID3" || bytes.decodeToString(0, 6) == "WEBVTT"
        }

        private fun reject(exchange: HttpExchange, status: Int) {
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.sendResponseHeaders(status, -1)
        }

        private fun sendBytes(exchange: HttpExchange, type: String, bytes: ByteArray) {
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.responseHeaders.set("Content-Type", type)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.write(bytes)
        }
    }
}
