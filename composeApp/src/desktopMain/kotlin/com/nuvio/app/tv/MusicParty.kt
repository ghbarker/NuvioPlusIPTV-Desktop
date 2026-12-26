/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.i18n.tx
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.io.File
import java.net.*
import java.util.UUID
import java.util.concurrent.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*

// Party requests, approval and voting follow Nuvio One by zoga2o3-ops and contributors,
// adapted for Brian's TV fork. The Windows host shares metadata only, never audio files.
internal data class PartyRequest(val id: String, val title: String, val guest: String, val approved: Boolean)
internal data class PartyRoom(
    val requests: List<PartyRequest> = emptyList(), val locked: Boolean = false,
    val approval: Boolean = true, val playing: PartyRequest? = null, val votes: Set<String> = emptySet()
)

internal fun musicAddresses(): List<Inet4Address> = NetworkInterface.getNetworkInterfaces().toList()
    .filter { it.isUp && !it.isVirtual && !it.isLoopback &&
        !Regex("(?i)vpn|wireguard|wintun|tailscale|tun[0-9]|tap-windows").containsMatchIn(it.displayName.orEmpty()) }
    .flatMap { it.inetAddresses.toList().filterIsInstance<Inet4Address>() }.filter { it.isSiteLocalAddress }.distinct()

internal class MusicParty(
    address: Inet4Address,
    private val library: () -> Map<String, LibraryTrack>,
    private val dispatch: (() -> Unit) -> Unit = { java.awt.EventQueue.invokeLater(it) },
    private val play: (MusicEntry, () -> Unit) -> Unit
) : Closeable {
    val state = MutableStateFlow(PartyRoom())
    private var active: MusicEntry? = null
    private var closed = false
    private val prefix = "/party/" + UUID.randomUUID() + "/"
    private val pool = ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, ArrayBlockingQueue(12),
        ThreadFactory { Thread(it, "music-guests").apply { isDaemon = true } })
    private val http = HttpServer.create(InetSocketAddress(address.also {
        require(it.isLoopbackAddress || it.isSiteLocalAddress)
    }, 0), 12)
    private val host = address.hostAddress + ":" + http.address.port
    val url = "http://$host$prefix"

    init {
        http.executor = pool
        http.createContext(prefix) { exchange ->
            exchange.use { runCatching { handle(exchange) } }
        }
        http.start()
    }

    @Synchronized fun lock(value: Boolean) { state.value = state.value.copy(locked = value) }
    @Synchronized fun approval(value: Boolean) { state.value = state.value.copy(approval = value) }
    @Synchronized fun review(request: PartyRequest, approve: Boolean) {
        val room = state.value
        state.value = room.copy(requests = room.requests.mapNotNull {
            if (it !== request) it else if (approve) it.copy(approved = true) else null
        })
    }

    // Only an explicit host action starts playback. Guests cannot interrupt a different queue.
    @Synchronized fun next() {
        if (closed) return
        val room = state.value
        val songs = library()
        val first = room.requests.firstOrNull { it.approved && songs[it.id]?.path != null }
        val entry = first?.let { MusicEntry(File(checkNotNull(songs[it.id]?.path))) }
        if (entry == null && active != null && MediaDesk.current.value === active) MediaDesk.stop()
        active = entry
        state.value = room.copy(playing = first, votes = emptySet(),
            requests = room.requests.filter { it !== first && songs[it.id]?.path != null })
        if (entry != null) play(entry) { synchronized(this) { if (active === entry) next() } }
    }

    @Synchronized fun observe(current: MusicEntry?) {
        if (active != null && current !== active && MediaDesk.current.value !== active) {
            active = null
            state.value = state.value.copy(playing = null, votes = emptySet())
        }
    }

    @Synchronized private fun change(action: String, id: String, guest: String): Boolean {
        val room = state.value
        if (closed || room.locked) return false
        when (action) {
            "request" -> {
                val song = library()[id]?.takeIf { it.path != null } ?: return false
                if (room.playing?.id == id || room.requests.size >= 50 || room.requests.any { it.id == id } ||
                    room.requests.count { it.guest == guest } >= 10) return false
                state.value = room.copy(requests = room.requests + PartyRequest(id, song.title, guest, !room.approval))
            }
            "withdraw" -> {
                val row = room.requests.find { it.id == id && it.guest == guest } ?: return false
                state.value = room.copy(requests = room.requests - row)
            }
            "vote" -> {
                val item = active ?: return false
                if (room.playing?.id != id || guest in room.votes || room.votes.size >= 2) return false
                state.value = room.copy(votes = room.votes + guest)
                if (state.value.votes.size == 2) dispatch {
                    synchronized(this) {
                        if (active === item && MediaDesk.current.value === item) next()
                    }
                }
            }
            else -> return false
        }
        return true
    }

    private fun handle(x: HttpExchange) {
        val headers = x.responseHeaders
        headers.set("Cache-Control", "no-store")
        headers.set("Referrer-Policy", "no-referrer")
        headers.set("Content-Security-Policy", "default-src 'none'; connect-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'")
        fun send(status: Int, message: String, html: Boolean = false) {
            val body = message.toByteArray()
            headers.set("Content-Type", (if (html) "text/html" else "application/json") + "; charset=utf-8")
            x.sendResponseHeaders(status, body.size.toLong())
            x.responseBody.use { it.write(body) }
        }
        val ip = x.remoteAddress.address
        val uri = x.requestURI
        val origin = x.requestHeaders.getFirst("Origin")
        if ((!ip.isSiteLocalAddress && !ip.isLoopbackAddress) || x.requestHeaders.getFirst("Host") != host ||
            (origin != null && origin != "http://$host") || !uri.rawPath.startsWith(prefix) ||
            uri.rawQuery.orEmpty().length > 600) return send(403, "{}")
        val action = uri.rawPath.removePrefix(prefix)
        if (x.requestMethod == "GET" && action.isEmpty()) return send(200, guestPage(), true)
        val param = URLDecoder.decode(uri.rawQuery.orEmpty().substringAfter("=", ""), Charsets.UTF_8)
        val guest = mediaProfile(prefix + ip.hostAddress, 0)
        if (x.requestMethod == "POST" && x.requestHeaders.getFirst("X-Party") == "1") {
            return send(if (change(action, param, guest)) 200 else 409, "{}")
        }
        if (x.requestMethod != "GET" || action != "state") return send(404, "{}")
        val room = state.value
        val data = buildJsonObject {
            put("locked", room.locked)
            put("playing", room.playing?.title.orEmpty())
            put("active", room.playing?.id.orEmpty())
            put("votes", room.votes.size)
            put("voted", guest in room.votes)
            putJsonArray("requests") {
                for (r in room.requests) addJsonObject {
                    put("title", r.title)
                    put("approved", r.approved)
                    if (r.guest == guest) put("id", r.id)
                }
            }
            putJsonArray("songs") {
                if (!room.locked) library().values.asSequence().filter {
                    it.path != null && (it.title.contains(param, true) || it.artist.contains(param, true))
                }.take(30).forEach {
                    addJsonObject { put("id", it.id); put("title", it.title); put("artist", it.artist) }
                }
            }
        }
        send(200, data.toString())
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        if (active != null && MediaDesk.current.value === active) MediaDesk.stop()
        active = null
        state.value = PartyRoom()
        http.stop(0)
        pool.shutdownNow()
    }
}

private const val guestPageTemplate = """
<!doctype html><html><meta name=viewport content="width=device-width, initial-scale=1">
<title>@@wct_music_party:h@@</title>
<style>body{color:white;background:#12151d;max-width:34rem;margin:auto;padding:1rem;font:17px system-ui}
button,input{font:inherit;padding:.7rem;border:0;border-radius:1rem}
button{background:#9ddaff;color:#10202c}input{width:90%}
section{display:flex;gap:.5rem;justify-content:space-between;align-items:center;padding:.7rem 0;border-bottom:1px solid #303540}</style>
<h1>@@wct_music_party:h@@</h1><div id=now></div><p role=status id=msg></p>
<h2>@@wct_requests:h@@</h2><div id=queue></div><h2>@@wct_find_a_song:h@@</h2>
<input type=search id=search placeholder="@@wct_title_or_artist:h@@" maxlength=80 aria-label="@@wct_title_or_artist:h@@"><div id=list></div>
<script>
const el=id=>document.getElementById(id)
let timer,serial=0
async function change(action,id){
 try{const r=await fetch(action+'?id='+encodeURIComponent(id),{method:'POST',headers:{'X-Party':'1'}})
 el('msg').textContent=r.ok?'@@wct_updated:j@@':'@@wct_unable_to_update_check_the_queue_or_try:j@@'; refresh()}
 catch{el('msg').textContent='@@wct_unable_to_reach_the_host:j@@'}
}
function row(where,text,action,label,id){
 const item=document.createElement('section');item.textContent=text
 if(action){const b=document.createElement('button');b.textContent=label;b.onclick=()=>change(action,id);item.append(b)}
 el(where).append(item)
}
async function refresh(){
 const n=++serial
 try{
 const r=await fetch('state?q='+encodeURIComponent(el('search').value))
 if(!r.ok)throw Error()
 const s=await r.json();if(n!==serial)return
 for(const k of ['now','list','queue'])el(k).replaceChildren()
 if(s.locked)row('now','@@wct_requests_are_paused:j@@')
 if(s.playing)row('now',s.playing,!s.locked&&!s.voted&&'vote','@@wct_skip:j@@ '+s.votes+'/2',s.active)
 for(const x of s.requests)row('queue',x.title+(x.approved?'':' · @@wct_pending:j@@'),x.id&&!s.locked&&'withdraw','@@wct_withdraw:j@@',x.id)
 for(const x of s.songs)row('list',x.title+(x.artist?' · '+x.artist:''),'request','@@wct_request:j@@',x.id)
 }catch{el('msg').textContent='@@wct_party_ended_or_host_unreachable:j@@'}
}
el('search').oninput=()=>{clearTimeout(timer);timer=setTimeout(refresh,250)}
refresh();setInterval(refresh,5000)
</script></html>
"""

/** The guest page in the host's language. Each @@key:h@@ is HTML text, each @@key:j@@ sits inside a JavaScript string. */
private fun guestPage(): String = Regex("@@(\\w+):([hj])@@").replace(guestPageTemplate) { match ->
    val text = guestTexts.getValue(match.groupValues[1])
    val value = tx(text)
    if (match.groupValues[2] == "h") value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    else value.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("<", "\\x3c")
}

private val guestTexts = mapOf(
    "wct_music_party" to Res.string.wct_music_party,
    "wct_requests" to Res.string.wct_requests,
    "wct_find_a_song" to Res.string.wct_find_a_song,
    "wct_title_or_artist" to Res.string.wct_title_or_artist,
    "wct_updated" to Res.string.wct_updated,
    "wct_unable_to_update_check_the_queue_or_try" to Res.string.wct_unable_to_update_check_the_queue_or_try,
    "wct_unable_to_reach_the_host" to Res.string.wct_unable_to_reach_the_host,
    "wct_requests_are_paused" to Res.string.wct_requests_are_paused,
    "wct_skip" to Res.string.wct_skip,
    "wct_pending" to Res.string.wct_pending,
    "wct_withdraw" to Res.string.wct_withdraw,
    "wct_request" to Res.string.wct_request,
    "wct_party_ended_or_host_unreachable" to Res.string.wct_party_ended_or_host_unreachable,
)
