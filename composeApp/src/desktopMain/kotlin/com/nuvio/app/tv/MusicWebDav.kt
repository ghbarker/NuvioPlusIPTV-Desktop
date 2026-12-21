/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.vpn.ProviderVpnInterceptor
import com.sun.jna.platform.win32.Crypt32Util
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.json.Json
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.helpers.DefaultHandler

// The browse-and-play flow follows MusicWebDav in Nuvio One by zoga2o3-ops and
// contributors, via Brian's TV fork. All requests stay inside the selected WebDAV root.
internal class MusicWebDav(address: String, private val user: String, private val password: String) : MusicSource {
    class Folder(val name: String, internal val url: HttpUrl)
    class Listing(val folders: List<Folder>, val tracks: List<ServerTrack>)
    private val base = (address.trim().trimEnd('/') + "/").toHttpUrl().also {
        require(it.isHttps || it.host in setOf("localhost", "127.0.0.1", "::1"))
        require(it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null)
        require(it.pathSegments.all(::safeSegment) && ':' !in user && (password.isEmpty() || user.isNotBlank()))
    }
    val root = Folder("WebDAV", base)
    private val client = OkHttpClient.Builder().addInterceptor(ProviderVpnInterceptor())
        .followRedirects(false).followSslRedirects(false).readTimeout(30, TimeUnit.SECONDS).build()

    private fun safeSegment(value: String) = value != ".." && value != "." &&
        value.none { it == '\\' || it == '/' || it == '%' || it.isISOControl() }

    private fun allowed(url: HttpUrl) = base.scheme == url.scheme && base.host == url.host &&
        base.port == url.port && url.username.isEmpty() && url.password.isEmpty() &&
        url.query == null && url.fragment == null && url.encodedPath.startsWith(base.encodedPath) &&
        url.pathSegments.all(::safeSegment)

    private fun request(url: HttpUrl): Request.Builder {
        require(allowed(url))
        return Request.Builder().url(url).apply {
            if (user.isNotEmpty()) header("Authorization", Credentials.basic(user, password, Charsets.UTF_8))
        }
    }

    fun list(folder: Folder): Listing {
        val body = """<?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        val req = request(folder.url).header("Depth", "1")
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType())).build()
        return client.newCall(req).execute().use { response ->
            check(response.code == 207)
            val bytes = response.body.byteStream().readNBytes(MAX_RESPONSE + 1)
            parse(folder, bytes)
        }
    }

    internal fun parse(folder: Folder, bytes: ByteArray): Listing {
        require(allowed(folder.url) && bytes.size <= MAX_RESPONSE)
        val parser = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            isXIncludeAware = false
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            setAttribute("http://www.oracle.com/xml/jaxp/properties/maxElementDepth", "48")
        }.newDocumentBuilder().apply { setErrorHandler(DefaultHandler()) }
        val doc = parser.parse(ByteArrayInputStream(bytes))
        check(doc.documentElement.localName == "multistatus")
        val rows = doc.getElementsByTagNameNS("DAV:", "response")
        val folders = linkedMapOf<HttpUrl, Folder>()
        val tracks = linkedMapOf<HttpUrl, ServerTrack>()
        for (i in 0 until rows.length) {
            val row = rows.item(i) as Element
            val href = row.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent?.trim() ?: continue
            if (href.isEmpty() || href.length > 4096 || '\\' in href) continue
            val url = folder.url.resolve(href) ?: continue
            if (!allowed(url) || !url.encodedPath.startsWith(folder.url.encodedPath)) continue
            val child = url.encodedPath.removePrefix(folder.url.encodedPath).removeSuffix("/")
            if (child.isEmpty() || '/' in child) continue
            val name = url.pathSegments.lastOrNull { it.isNotEmpty() } ?: continue
            val statuses = row.getElementsByTagNameNS("DAV:", "status")
            if (statuses.length > 0 && (0 until statuses.length).none { " 200" in statuses.item(it).textContent }) continue
            if (row.getElementsByTagNameNS("DAV:", "collection").length > 0) {
                val directory = if (url.encodedPath.endsWith('/')) url else url.newBuilder().addPathSegment("").build()
                folders[directory] = Folder(name, directory)
            } else {
                val suffix = name.substringAfterLast('.', "").lowercase()
                if (suffix !in setOf("mp3","wav","flac","m4a","aac","opus","ogg","aiff","wma")) continue
                val parts = name.substringBeforeLast('.').split(" - ", limit = 2)
                val song = LibraryTrack(
                    mediaProfile("dav/$user/$url", 0), parts.last(), if (parts.size == 2) parts.first() else "",
                    if (folder.url == base) "" else folder.name
                )
                tracks[url] = ServerTrack(song, url.toString(), suffix)
            }
        }
        return Listing(folders.values.sortedBy { it.name.lowercase() }, tracks.values.sortedBy { it.song.title.lowercase() })
    }

    override fun playback(track: ServerTrack): Request = request(track.remoteId.toHttpUrl()).build()
    override fun audio(track: ServerTrack, quality: MusicQuality) = client.newCall(playback(track))
    override fun protectedLogin(): String {
        val bytes = Json.encodeToString(listOf(base.toString(), user, password)).encodeToByteArray()
        return Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes))
    }

    companion object {
        private const val MAX_RESPONSE = 4 * 1024 * 1024
        fun restore(saved: String): MusicWebDav {
            val bytes = Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(saved))
            val (address, user, password) = Json.decodeFromString<List<String>>(bytes.decodeToString())
            return MusicWebDav(address, user, password)
        }
    }
}
