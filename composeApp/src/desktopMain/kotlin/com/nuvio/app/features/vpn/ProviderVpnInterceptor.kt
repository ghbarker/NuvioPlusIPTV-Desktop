/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.vpn

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okio.Buffer
import okio.ForwardingSource
import okio.buffer

/** Last application interceptor, after host selection. Never retry a protected request directly. */
internal class ProviderVpnInterceptor(
    private val redirects: Boolean = false,
    private val route: () -> ProviderRoute? = ::openProviderRoute,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val active = route() ?: return chain.proceed(chain.request())
        try {
            val client = active.client.newBuilder()
                .connectTimeout(chain.connectTimeoutMillis().toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(chain.readTimeoutMillis().toLong(), TimeUnit.MILLISECONDS)
                .writeTimeout(chain.writeTimeoutMillis().toLong(), TimeUnit.MILLISECONDS)
                .followRedirects(false).followSslRedirects(false)
                .build()
            var request = chain.request().newBuilder().removeHeader("Proxy-Authorization").build()
            fun checkRoute() {
                if (chain.call().isCanceled()) throw IOException("Provider request cancelled.")
                active.checkCurrent()
            }
            repeat(21) {
                checkRoute()
                val call = client.newCall(request)
                val response = call.execute()
                try {
                    checkRoute()
                    val target = if (redirects && request.method in setOf("GET", "HEAD") && response.isRedirect)
                        response.header("Location")?.let(request.url::resolve) else null
                    if (target != null) {
                        response.close()
                        if (request.url.isHttps && !target.isHttps && WindowsPlaybackVpn.current().includeAppWeb)
                            throw IOException("Unsafe redirect from HTTPS.")
                        if (target.username.isNotEmpty() || target.password.isNotEmpty())
                            throw IOException("Invalid provider redirect.")
                        request = request.newBuilder().url(target).apply {
                            if (target.host != request.url.host || target.port != request.url.port ||
                                target.scheme != request.url.scheme) {
                                removeHeader("Authorization")
                                removeHeader("Cookie")
                                removeHeader("Host")
                            }
                        }.build()
                    } else {
                        // Keep the tunnel alive while the parser streams the body and keep proxy
                        // credentials out of the request object seen by callers.
                        val body = response.body ?: throw IOException("Missing provider response.")
                        val held = object : ResponseBody() {
                            private val stream = object : ForwardingSource(body.source()) {
                                override fun read(sink: Buffer, byteCount: Long): Long {
                                    checkRoute()
                                    return super.read(sink, byteCount)
                                }
                                override fun close() {
                                    try { super.close() } finally { active.close() }
                                }
                            }.buffer()
                            override fun contentLength() = body.contentLength()
                            override fun contentType() = body.contentType()
                            override fun source() = stream
                        }
                        return response.newBuilder().request(request).networkResponse(null)
                            .priorResponse(null).body(held).build()
                    }
                } catch (failure: Throwable) {
                    response.close()
                    throw failure
                }
            }
            throw IOException("Too many provider redirects.")
        } catch (failure: Throwable) {
            active.close()
            if (failure is Exception && failure !is IOException) throw IOException("VPN request failed.", failure)
            throw failure
        }
    }
}

internal class ProviderRoute(
    val client: OkHttpClient,
    val checkCurrent: () -> Unit,
    private val release: () -> Unit,
) : Closeable {
    override fun close() = release()
}

private val providerBase by lazy { OkHttpClient.Builder().retryOnConnectionFailure(false).build() }

internal fun appWebVpn(redirects: Boolean = true) = ProviderVpnInterceptor(redirects) {
    openRoute(onlyAppWeb = true)
}

internal fun playbackSourceVpn() = ProviderVpnInterceptor(redirects = true) { openRoute(onlyAppWeb = false, playbackSource = true) }

private fun openProviderRoute() = openRoute(onlyAppWeb = false)

private fun openRoute(onlyAppWeb: Boolean, playbackSource: Boolean = false): ProviderRoute? {
    val ticket = WindowsPlaybackVpn.current()
    if (if (playbackSource) !ticket.enabled else !ticket.includeProviderData || (onlyAppWeb && !ticket.includeAppWeb)) return null
    try {
        val lease = runBlocking { WindowsPlaybackVpn.acquire(ticket) }
        try {
            return ProviderRoute(lease.session.protect(providerBase),
                { WindowsPlaybackVpn.requireCurrent(ticket) }, lease::close)
        } catch (failure: Throwable) {
            lease.close()
            throw failure
        }
    } catch (failure: Exception) {
        throw IOException("Could not start the VPN for this provider.", failure)
    }
}
