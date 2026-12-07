package com.nuvio.app.features.livetv.stalker

import okhttp3.Call
import okhttp3.Headers
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Native playback, recordings and checks use one client with request-by-request portal scoping. */
internal object StalkerMediaHttp {
    private val redirectCodes = setOf(301, 302, 303, 307, 308)
    private val transportHeaders = listOf("Range", "If-Range", "Accept", "Accept-Encoding")
    private const val AGENT = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG250 stbapp ver: 2 rev: 250 Safari/533.3"

    fun calls(policy: StalkerMediaPolicy): Call.Factory {
        (policy.platformTransport.value as? Call.Factory)?.let { return it }
        val created = desktopStalkerClient.newBuilder()
            .readTimeout(45, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val original = chain.request()
                var target = original.url
                var secure = target.isHttps
                repeat(6) { redirects ->
                    if (chain.call().isCanceled()) throw IOException("The Stalker request was cancelled.")
                    if (secure && !target.isHttps) throw IOException("A Stalker media redirect cannot downgrade HTTPS.")
                    secure = secure || target.isHttps
                    val scoped = try { policy.headersFor(target.toString()) }
                    catch (_: Exception) { throw IOException("The Stalker source or route changed. Reopen the stream.") }
                    val headers = Headers.Builder().add("User-Agent", AGENT)
                    transportHeaders.forEach { name -> original.header(name)?.let { headers.set(name, it) } }
                    scoped.forEach { (name, value) -> headers.set(name, value) }
                    val request = original.newBuilder().url(target).headers(headers.build()).build()
                    val reply = chain.proceed(request)
                    if (reply.code !in redirectCodes) return@addInterceptor reply
                    val next = reply.use { response ->
                        response.header("Location")?.let(target::resolve)
                            ?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
                    }
                    if (redirects == 5 || next == null) throw IOException("The Stalker media redirect is invalid.")
                    target = next
                }
                throw IOException("The Stalker media redirect is invalid.")
            }
            .build()
        return if (policy.platformTransport.compareAndSet(null, created)) created
        else policy.platformTransport.value as Call.Factory
    }
}
