// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/core/deeplink/DesktopLaunchLinks.kt
package com.nuvio.app.core.deeplink

import com.nuvio.app.core.storage.writeDesktopAccountFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.concurrent.thread

private const val loopback = "127.0.0.1"
internal const val desktopLaunchLinksFile = ".desktop-launch-links"
private const val maxUrls = 16
private const val maxUrlLength = 8_192

internal fun isDesktopAppUrl(value: String): Boolean = value.length <= maxUrlLength &&
    (value.startsWith("nuvio://", ignoreCase = true) || value.startsWith("stremio://", ignoreCase = true))

// A launch URL can contain an OAuth code. Send it directly over loopback; never put it on disk.
internal class DesktopLaunchLinks(root: Path, private val onLinks: (Array<String>) -> Boolean) : AutoCloseable {
    private val endpoint = root.resolve(desktopLaunchLinksFile)
    private val nonce = UUID.randomUUID().toString()
    private val server = ServerSocket().apply { bind(InetSocketAddress(loopback, 0)) }

    init {
        try {
            writeDesktopAccountFile(endpoint, "${server.localPort} $nonce")
        } catch (e: Exception) {
            server.close()
            throw e
        }
        thread(name = "nuvio-desktop-launch-links", isDaemon = true) {
            while (!server.isClosed) {
                try {
                    server.accept().use { client ->
                        client.soTimeout = 1_000
                        val input = DataInputStream(client.getInputStream())
                        if (input.readUTF() != nonce) return@use
                        val count = input.readUnsignedByte()
                        if (count !in 1..maxUrls) return@use
                        val urls = List(count) { input.readUTF() }.filter(::isDesktopAppUrl)
                        if (urls.isNotEmpty() && onLinks(urls.toTypedArray())) {
                            client.getOutputStream().write(1)
                        }
                    }
                } catch (_: IOException) {
                    // A stale or incomplete launch must not stop the listener.
                }
            }
        }
    }

    override fun close() {
        server.close()
        Files.deleteIfExists(endpoint)
    }

    companion object {
        fun forward(root: Path, args: Array<String>): Boolean {
            val urls = args.asSequence().map(String::trim).filter(::isDesktopAppUrl).take(maxUrls).toList()
            if (urls.isEmpty()) return false
            // The primary may hold the app-data lock but not yet have published its port.
            repeat(20) { attempt ->
                val sent = try {
                    val parts = Files.readString(root.resolve(desktopLaunchLinksFile)).split(' ', limit = 2)
                    val port = parts.firstOrNull()?.toIntOrNull()
                    val nonce = parts.getOrNull(1)
                    if (port == null || port !in 1..65535 || nonce == null) false else Socket().use { client ->
                        client.connect(InetSocketAddress(loopback, port), 150)
                        client.soTimeout = 1_000
                        val output = DataOutputStream(client.getOutputStream())
                        output.writeUTF(nonce)
                        output.writeByte(urls.size)
                        urls.forEach(output::writeUTF)
                        output.flush()
                        client.getInputStream().read() == 1
                    }
                } catch (_: IOException) {
                    false
                }
                if (sent) return true
                if (attempt < 19) Thread.sleep(50)
            }
            return false
        }
    }
}
