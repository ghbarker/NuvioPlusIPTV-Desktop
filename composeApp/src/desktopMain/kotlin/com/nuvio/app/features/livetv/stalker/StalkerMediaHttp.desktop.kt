package com.nuvio.app.features.livetv.stalker

import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.app.features.vpn.WindowsWireGuardMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Headers
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Native playback, recordings and checks use one client with request-by-request portal scoping. */
internal object StalkerMediaHttp {
    private val redirectCodes = setOf(301, 302, 303, 307, 308)
    private val transportHeaders = listOf("Range", "If-Range", "Accept", "Accept-Encoding")
    const val USER_AGENT = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG250 stbapp ver: 2 rev: 250 Safari/533.3"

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
                    val headers = Headers.Builder().add("User-Agent", USER_AGENT)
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

internal suspend fun <T> withStalkerProbeCalls(
    url: String,
    policy: StalkerMediaPolicy,
    block: suspend (Call.Factory) -> T,
): T = withWindowsPlaybackCalls(url, emptyMap(), policy, { StalkerMediaHttp.calls(policy) }) { calls, _ ->
    block(calls)
}

/** Keep a route lease until its sequential media requests and response bodies have closed. */
@OptIn(InternalCoroutinesApi::class)
internal suspend fun <T> withWindowsPlaybackCalls(
    url: String,
    headers: Map<String, String>,
    policy: StalkerMediaPolicy?,
    direct: () -> Call.Factory,
    block: suspend (Call.Factory, () -> Unit) -> T,
): T {
    val ticket = WindowsPlaybackVpn.current()
    val lease = if (ticket.enabled) WindowsPlaybackVpn.acquire(ticket) else null
    try {
        return coroutineScope {
            val owner = coroutineContext
            fun requireCurrent() {
                owner.ensureActive()
                WindowsPlaybackVpn.requireCurrent(ticket)
            }

            requireCurrent()
            val factory = if (lease != null) {
                val scopedHeaders = if (policy != null && headers.keys.none { it.equals("User-Agent", true) }) {
                    headers + ("User-Agent" to StalkerMediaHttp.USER_AGENT)
                } else headers
                WindowsWireGuardMedia.calls(lease.session, url, scopedHeaders, ::requireCurrent, policy)
            } else direct()
            val activeCall = AtomicReference<Call?>()
            val changed = launch(start = CoroutineStart.UNDISPATCHED) {
                WindowsPlaybackVpn.awaitChange(ticket)
                activeCall.get()?.cancel()
            }
            val cancelled = owner[Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
                if (it != null) activeCall.get()?.cancel()
            }
            val calls = Call.Factory { request ->
                requireCurrent()
                val call = factory.newCall(request)
                activeCall.set(call)
                try {
                    requireCurrent()
                    call
                } catch (failure: Exception) {
                    call.cancel()
                    throw failure
                }
            }
            try {
                block(calls, ::requireCurrent).also { requireCurrent() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                requireCurrent()
                throw failure
            } finally {
                activeCall.getAndSet(null)?.cancel()
                cancelled?.dispose()
                changed.cancel()
            }
        }
    } finally {
        lease?.close()
    }
}
