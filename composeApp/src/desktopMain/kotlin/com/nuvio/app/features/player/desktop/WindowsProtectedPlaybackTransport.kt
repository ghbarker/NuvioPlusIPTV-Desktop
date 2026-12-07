package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.addons.desktopHttpClient
import com.nuvio.app.features.livetv.model.DrmInfo
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** An ephemeral same-origin page and read-only media network, plus one exact license destination. */
internal class WindowsProtectedPlaybackTransport private constructor(
    private val media: HttpUrl,
    private val license: HttpUrl,
    private val mediaHeaders: Map<String, String>,
    private val licenseHeaders: Map<String, String>,
    private val keySystem: String,
    private val calls: Call.Factory,
    private val mayOpen: () -> Boolean,
) : Closeable {
    private val token = UUID.randomUUID().toString()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 12)
    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    private val origin = "http://127.0.0.1:${server.address.port}"
    private val closed = AtomicBoolean(false)
    private val active = ConcurrentHashMap.newKeySet<Call>()
    private val slots = Semaphore(8)

    val pageUrl = "$origin/$token/index.html"

    init {
        try {
            server.executor = executor
            server.createContext("/$token/", ::handle)
            server.start()
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    private fun handle(exchange: HttpExchange) {
        try {
            val header = exchange.requestHeaders
            if (!allowed() ||
                header.getFirst("Host") != origin.removePrefix("http://") ||
                header.getFirst("Origin")?.let { it != origin } == true ||
                header.getFirst("Sec-Fetch-Site")?.equals("cross-site", true) == true ||
                exchange.requestURI.rawQuery != null
            ) return reject(exchange, 404)
            val route = exchange.requestURI.rawPath.removePrefix("/$token/")
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.responseHeaders.set("Referrer-Policy", "no-referrer")
            exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
            exchange.responseHeaders.set("Cross-Origin-Resource-Policy", "same-origin")
            exchange.responseHeaders.set("Content-Security-Policy",
                "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; media-src 'self' blob:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
            when (route) {
                "index.html", "controls.js", "style.css", "shaka-player.compiled.js", "shaka-player.LICENSE.txt" ->
                    serveAsset(exchange, route)
                "bootstrap" -> bootstrap(exchange)
                "media", "license" -> {
                    if (exchange.requestMethod != "POST") return reject(exchange, 405)
                    if (!slots.tryAcquire()) return reject(exchange, 503)
                    try {
                        if (route == "media") media(exchange) else license(exchange)
                    } finally {
                        slots.release()
                    }
                }
                else -> reject(exchange, 404)
            }
        } catch (_: Exception) {
            if (exchange.responseCode == -1) runCatching { reject(exchange, 502) }
        } finally {
            exchange.close()
        }
    }

    private fun serveAsset(exchange: HttpExchange, name: String) {
        if (exchange.requestMethod != "GET") return reject(exchange, 405)
        val type = when (name.substringAfterLast('.')) {
            "html" -> "text/html; charset=utf-8"
            "js" -> "text/javascript; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            else -> "text/plain; charset=utf-8"
        }
        javaClass.getResourceAsStream("/protected-player/$name")?.use {
            sendBytes(exchange, type, it.readNBytes(1024 * 1024 + 1).also { bytes ->
                if (bytes.size > 1024 * 1024) throw IOException()
            })
        } ?: reject(exchange, 404)
    }

    private fun bootstrap(exchange: HttpExchange) {
        if (exchange.requestMethod != "GET") return reject(exchange, 405)
        // No upstream auth headers or license URL are exposed to browser code. The manifest URI
        // stays in the page's memory so relative DASH/HLS references resolve like the provider expects.
        val options = buildJsonObject {
            put("manifest", media.toString())
            put("keySystem", keySystem)
        }
        sendBytes(exchange, "application/json; charset=utf-8", options.toString().encodeToByteArray())
    }

    private fun media(exchange: HttpExchange) {
        val body = Json.parseToJsonElement(exchange.readBounded(12 * 1024).decodeToString()) as JsonObject
        val target = body["url"]?.jsonPrimitive?.content?.httpTarget()
            ?: return reject(exchange, 400)
        val verb = body["method"]?.jsonPrimitive?.content
        val range = body["range"]?.jsonPrimitive?.content
        if (!target.sameOrigin(media) || verb !in setOf("GET", "HEAD") || (range != null && !RANGE.matches(range))) {
            return reject(exchange, 403)
        }
        val request = Request.Builder().url(target).withStoredHeaders(mediaHeaders).apply {
            header("Accept-Encoding", "identity")
            if (verb == "HEAD") head()
            if (range == null) removeHeader("Range") else header("Range", range)
        }.build()
        exchangeUpstream(exchange, request, allowMediaRedirect = true)
    }

    private fun license(exchange: HttpExchange) {
        val data = exchange.readBounded(MaxLicenseBytes)
        if (data.isEmpty()) return reject(exchange, 400)
        val content = exchange.requestHeaders.getFirst("Content-Type")
        val type = content?.toMediaTypeOrNull() ?: "application/octet-stream".toMediaTypeOrNull()
        val request = Request.Builder().url(license).post(data.toRequestBody(type)).apply {
            // Only protocol headers supplied by EME are forwarded. Login headers are stored in the
            // owner and admitted solely for this exact configured license request.
            exchange.requestHeaders.getFirst("SOAPAction")?.let { header("SOAPAction", it) }
            withStoredHeaders(licenseHeaders)
            header("Accept-Encoding", "identity")
        }.build()
        exchangeUpstream(exchange, request, allowMediaRedirect = false)
    }

    private fun exchangeUpstream(exchange: HttpExchange, start: Request, allowMediaRedirect: Boolean) {
        var request = start
        repeat(4) {
            if (!allowed()) return reject(exchange, 404)
            val call = calls.newCall(request)
            active += call
            try {
                if (!allowed()) return reject(exchange, 404)
                call.execute().use { response ->
                    if (!allowed()) return reject(exchange, 404)
                    if (response.request.url != request.url || response.priorResponse != null) return reject(exchange, 403)
                    if (response.isRedirect) {
                        val next = response.header("Location")?.let(request.url::resolve)
                        if (!allowMediaRedirect || next == null || !next.sameOrigin(media) || !next.isSafeHttpTarget()) {
                            return reject(exchange, 403)
                        }
                        request = request.newBuilder().url(next).build()
                    } else {
                        if (response.code !in setOf(200, 206)) return reject(exchange, 502)
                        return sendUpstream(exchange, response, allowMediaRedirect, request.method == "HEAD")
                    }
                }
            } finally {
                active.remove(call)
                call.cancel()
            }
        }
        reject(exchange, 502)
    }

    private fun sendUpstream(exchange: HttpExchange, reply: Response, isMedia: Boolean, headerOnly: Boolean) {
        val body = reply.body ?: return reject(exchange, 502)
        val type = reply.header("Content-Type")?.take(160) ?: "application/octet-stream"
        val encoded = reply.header("Content-Encoding")?.lowercase()
        val limit = if (isMedia) MaxMediaBytes else MaxLicenseBytes.toLong()
        if (body.contentLength() > limit || (encoded != null && encoded !in setOf("identity", "gzip"))) return reject(exchange, 502)
        exchange.responseHeaders.set("Content-Type", type)
        if (isMedia) {
            // The local URL never carries provider credentials. Shaka uses this header only for
            // in-memory relative URL resolution and routes its next request back to the relay.
            exchange.responseHeaders.set("X-Nuvio-Effective-Source", reply.request.url.toString())
            reply.header("Content-Range")?.takeIf { CONTENT_RANGE.matches(it) }?.let {
                exchange.responseHeaders.set("Content-Range", it)
            }
        }
        if (headerOnly) {
            if (body.contentLength() >= 0) exchange.responseHeaders.set("Content-Length", body.contentLength().toString())
            exchange.sendResponseHeaders(reply.code, -1)
            return
        }
        val raw = body.byteStream()
        val input = if (encoded == "gzip") GZIPInputStream(raw) else raw
        input.use {
            if (!isMedia) {
                val license = it.readNBytes(MaxLicenseBytes + 1)
                if (!allowed() || license.size > MaxLicenseBytes) return reject(exchange, 502)
                return sendBytes(exchange, type, license)
            }
            exchange.sendResponseHeaders(reply.code, if (encoded == "gzip") 0 else body.contentLength().coerceAtLeast(0))
            val buffer = ByteArray(32 * 1024)
            var sent = 0L
            while (allowed()) {
                val count = it.read(buffer)
                if (count < 0) break
                sent += count
                if (sent > limit) throw IOException()
                exchange.responseBody.write(buffer, 0, count)
            }
        }
    }

    private fun allowed(): Boolean = !closed.get() && mayOpen()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        active.forEach(Call::cancel)
        server.stop(0)
        executor.shutdownNow()
    }

    companion object {
        private const val MaxLicenseBytes = 512 * 1024
        private const val MaxMediaBytes = 64L * 1024 * 1024
        private val RANGE = Regex("bytes=(?:[0-9]{1,18}-[0-9]{0,18}|-[0-9]{1,18})")
        private val CONTENT_RANGE = Regex("bytes [0-9]{1,18}-[0-9]{1,18}/(?:[0-9]{1,18}|\\*)")
        private val skipHeaders = setOf(
            "host", "origin", "content-length", "connection", "range", "accept-encoding",
            "proxy-authorization", "proxy-connection", "te", "transfer-encoding", "trailer", "upgrade",
        )
        private val directCalls by lazy {
            desktopHttpClient.newBuilder().followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).cookieJar(CookieJar.NO_COOKIES).cache(null).build()
        }

        fun open(
            sourceUrl: String,
            sourceHeaders: Map<String, String>,
            drm: DrmInfo,
            calls: Call.Factory = directCalls,
            mayOpen: () -> Boolean,
        ): WindowsProtectedPlaybackTransport {
            check(mayOpen())
            val media = requireNotNull(sourceUrl.httpTarget())
            val license = requireNotNull(drm.license.trim().httpTarget())
            require(!media.isHttps || license.isHttps)
            val system = when (drm.scheme.trim().lowercase()) {
                "widevine" -> "com.widevine.alpha"
                "playready" -> "com.microsoft.playready.recommendation"
                else -> throw IOException()
            }
            return WindowsProtectedPlaybackTransport(media, license, sourceHeaders, drm.licenseHeaders, system, calls, mayOpen)
        }

        private fun HttpUrl.sameOrigin(other: HttpUrl): Boolean =
            scheme == other.scheme && host == other.host && port == other.port

        private fun HttpUrl.isSafeHttpTarget(): Boolean = username.isEmpty() && password.isEmpty() && fragment == null

        private fun String.httpTarget(): HttpUrl? =
            takeIf { length in 1..8192 }?.toHttpUrlOrNull()?.takeIf { it.isSafeHttpTarget() }

        private fun Request.Builder.withStoredHeaders(headers: Map<String, String>): Request.Builder = apply {
            headers.forEach { (name, value) ->
                if (name.lowercase() !in skipHeaders) header(name, value)
            }
        }

        private fun HttpExchange.readBounded(limit: Int): ByteArray =
            requestBody.readNBytes(limit + 1).also { if (it.size > limit) throw IOException() }

        private fun reject(exchange: HttpExchange, status: Int) {
            exchange.sendResponseHeaders(status, -1)
        }

        private fun sendBytes(exchange: HttpExchange, type: String, bytes: ByteArray) {
            exchange.responseHeaders.set("Content-Type", type)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.write(bytes)
        }
    }
}
