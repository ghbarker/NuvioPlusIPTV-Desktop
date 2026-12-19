package com.nuvio.app.features.livetv.stalker

import com.nuvio.stalker.*

import com.nuvio.app.features.livetv.data.LiveTvDns
import com.nuvio.app.features.livetv.data.LiveTvPreferences

import kotlinx.coroutines.suspendCancellableCoroutine

import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit


internal val desktopStalkerClient = OkHttpClient.Builder()
    .proxy(java.net.Proxy.NO_PROXY)
    .dns(LiveTvDns.provider)
    .connectionPool(LiveTvDns.providerConnections)
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .build()

// The media relay handles its own tunnel. Only portal API and guide requests use this client.
private val portalGuideHttp = desktopStalkerClient.newBuilder()
    .addInterceptor(com.nuvio.app.features.vpn.ProviderVpnInterceptor()).build()
private val portalHttp = portalGuideHttp.newBuilder().callTimeout(65, TimeUnit.SECONDS).build()

private fun desktopStalkerRoute(): String {
    val ticket = com.nuvio.app.features.vpn.WindowsPlaybackVpn.current()
    val scope = if (ticket.includeProviderData) "VPN:${ticket.revision}:${ticket.settingsRevision}" else "DISABLED"
    return "$scope:windows:${LiveTvPreferences.activeProfileGeneration}"
}

internal actual suspend fun stalkerRouteIdentity(): String = desktopStalkerRoute()

internal fun checkedDesktopStalkerUrl(url: String): HttpUrl? =
    url.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }

internal actual suspend fun stalkerCheckMediaRoute(url: String, route: String, portalUrl: String) =
    stalkerCheckRouteNow(route, portalUrl, url)

internal actual fun stalkerCheckRouteNow(route: String, portalUrl: String?, actualUrl: String) {
    if (route != desktopStalkerRoute()) throw StalkerException(StalkerError.STALE_SESSION)
    val media = checkedDesktopStalkerUrl(actualUrl) ?: throw StalkerException(StalkerError.LINK_UNAVAILABLE)
    val portal = portalUrl?.let { checkedDesktopStalkerUrl(it) ?: throw StalkerException(StalkerError.INVALID_CONFIG) }
    if (portal?.isHttps == true && !media.isHttps) throw StalkerRouteMismatchException()
}

internal actual suspend fun stalkerHttpGet(url: String, headers: Map<String, String>, route: String): StalkerHttpResponse {
    val reply = portalGet(url, headers, route) { response ->
        val content = response.body ?: return@portalGet ""
        content.byteStream().use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > 32 * 1024 * 1024) throw StalkerException(StalkerError.TOO_LARGE)
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name())
        }
    }
    return StalkerHttpResponse(reply.status, reply.value.orEmpty(), finalUrl = reply.url)
}

internal actual suspend fun stalkerHttpGuide(
    url: String, headers: Map<String, String>, route: String,
    onRow: (String?, StalkerGuideRow) -> Unit,
): StalkerGuideHttpResponse {
    val reply = portalGet(url, headers, route, streaming = true) { response ->
        if (response.code !in 200..299) return@portalGet null
        response.body?.charStream()?.use { reader -> StalkerGuideReader.read(reader, onRow) }
            ?: StalkerError.INVALID_RESPONSE
    }
    return StalkerGuideHttpResponse(reply.status, reply.value, reply.url)
}

private data class PortalReply<T>(val status: Int, val url: String, val location: String?, val value: T?)

/** Parsing remains on OkHttp's worker. Cancellation closes the active call during body reads too. */
private suspend fun <T> portalGet(url: String, headers: Map<String, String>, route: String, streaming: Boolean = false, read: (Response) -> T): PortalReply<T> {
    val origin = checkedDesktopStalkerUrl(url) ?: throw StalkerException(StalkerError.INVALID_CONFIG)
    var target = origin
    repeat(6) { redirects ->
        if (stalkerRouteIdentity() != route) throw StalkerException(StalkerError.STALE_SESSION)
        val request = try {
            Request.Builder().url(target).get().apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        } catch (_: IllegalArgumentException) { throw StalkerException(StalkerError.INVALID_CONFIG) }
        val reply = (if (streaming) portalGuideHttp else portalHttp).newCall(request).readPortalResponse { response ->
            val redirect = response.code in listOf(301, 302, 303, 307, 308)
            PortalReply(response.code, response.request.url.toString(), response.header("Location"), if (redirect) null else read(response))
        }
        if (stalkerRouteIdentity() != route) throw StalkerException(StalkerError.STALE_SESSION)
        if (reply.status in listOf(301, 302, 303, 307, 308)) {
            val next = reply.location?.let { target.resolve(it) } ?: throw StalkerException(StalkerError.INVALID_RESPONSE)
            if (redirects == 5 || !sameOrigin(origin, next)) throw StalkerException(StalkerError.INVALID_RESPONSE)
            target = next
        } else return reply
    }
    throw StalkerException(StalkerError.INVALID_RESPONSE)
}

private fun sameOrigin(first: HttpUrl, next: HttpUrl): Boolean =
    first.scheme == next.scheme && first.host == next.host && first.port == next.port &&
        next.username.isEmpty() && next.password.isEmpty()

private suspend fun <T> Call.readPortalResponse(read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(StalkerException(StalkerError.NETWORK)))
        }
        override fun onResponse(call: Call, response: Response) {
            val result = try { response.use { Result.success(read(it)) } }
            catch (failure: StalkerException) { Result.failure(failure) }
            catch (_: Exception) { Result.failure(StalkerException(StalkerError.NETWORK)) }
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}
