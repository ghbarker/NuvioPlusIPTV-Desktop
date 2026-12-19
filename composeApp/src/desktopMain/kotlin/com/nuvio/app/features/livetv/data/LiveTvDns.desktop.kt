package com.nuvio.app.features.livetv.data

import com.nuvio.app.core.network.DesktopIPv4FirstDns
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvLoadReport
import com.nuvio.app.features.sharing.SharingPlatform
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpRedirect
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal actual object LiveTvDns {
    actual val supported: Boolean = true
    private val store = DesktopStorage.store("livetv_dns")
    @Volatile private var selected = storedChoice()
    private val cache = ConcurrentHashMap<Pair<DnsChoice, String>, CachedAnswer>()
    private val reported = ConcurrentHashMap.newKeySet<String>()
    internal val providerConnections = ConnectionPool()

    private data class CachedAnswer(val addresses: List<InetAddress>, val expiresAt: Long)

    private val fallback by lazy {
        val transport = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
        DnsFallbackResolver(transport, DnsFallbackResolver.Companion::publicEndpoints)
    }

    /** Only JVM requests to IPTV providers use this resolver. Native mpv manages its own DNS. */
    internal val provider: Dns = ForkDnsLookup(
        retryFor = { true },
        choice = ::current,
        vpnOn = { false },
        cached = { host ->
            val key = current() to host
            cache[key]?.let { answer ->
                if (answer.expiresAt >= System.nanoTime()) answer.addresses
                else { cache.remove(key, answer); null }
            }
        },
        resolve = { services, hostname ->
            fallback.resolve(services, hostname)?.also { answer ->
                if (cache.size >= MAX_CACHE) cache.clear()
                val choice = services.singleOrNull() ?: DnsChoice.SYSTEM
                val host = hostname.lowercase().trimEnd('.')
                cache[choice to host] = CachedAnswer(
                    answer.addresses, System.nanoTime() + TimeUnit.SECONDS.toNanos(answer.ttlSeconds),
                )
            }
        },
        report = { host, service ->
            if (reported.size >= MAX_CACHE) reported.clear()
            if (reported.add(host)) {
                LiveTvLoadReport.add(if (service == null) "DNS: Provider lookup failed using Windows DNS, Cloudflare and Google."
                    else "DNS: Provider lookup succeeded using ${service.name.lowercase().replaceFirstChar(Char::titlecase)} after Windows DNS failed.")
            }
        },
        system = DesktopIPv4FirstDns(),
    )

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            SharingPlatform.changes.collect { refreshChoice() }
        }
    }

    actual fun current(): DnsChoice = selected

    actual fun set(value: DnsChoice) {
        store.putString("choice", value.name)
        refreshChoice()
    }

    actual fun noteChannels(channels: List<LiveChannel>) = Unit

    private fun storedChoice(): DnsChoice =
        DnsChoice.entries.firstOrNull { it.name == store.getString("choice") } ?: DnsChoice.SYSTEM

    @Synchronized
    private fun refreshChoice() {
        val choice = storedChoice()
        if (selected == choice) return
        selected = choice
        cache.clear()
        reported.clear()
        providerConnections.evictAll()
    }

    private const val MAX_CACHE = 256
}

private val xtreamHttpClient by lazy {
    val transport = OkHttpClient.Builder()
        .addInterceptor(desktopXtreamInterceptor)
        .addInterceptor(com.nuvio.app.features.vpn.ProviderVpnInterceptor())
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .dns(LiveTvDns.provider)
        .connectionPool(LiveTvDns.providerConnections)
        .build()
    HttpClient(OkHttp) {
        followRedirects = true
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 30_000
        }
        install(HttpRedirect) { allowHttpsDowngrade = true }
        engine { preconfigured = transport }
    }
}

internal actual suspend fun <T> withXtreamHttpClient(request: suspend (HttpClient) -> T): T =
    request(xtreamHttpClient)
