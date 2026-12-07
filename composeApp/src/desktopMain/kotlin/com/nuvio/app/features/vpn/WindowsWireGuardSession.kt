package com.nuvio.app.features.vpn

import com.nuvio.vpn.core.ProtectionMode
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Authenticator
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.OkHttpClient

internal object WindowsWireGuardRuntime {
    fun validate(configuration: String) {
        val binary = bundledExecutable() ?: return
        WindowsWireGuardSession.validate(binary, configuration)
    }

    fun bundledExecutable(): Path? {
        val resources = System.getProperty("compose.application.resources.dir") ?: return null
        return runCatching {
            val executable = Path.of(resources).toRealPath().resolve("vpn-tools/nuvio-wireguard.exe")
            executable.takeIf {
                Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) && it.toRealPath() == it
            }
        }.getOrNull()
    }
}

/** Private, authenticated user-mode tunnel. The helper never changes the host routing table. */
internal class WindowsWireGuardSession private constructor(
    private val process: Process,
    private val input: BufferedReader,
    private val output: BufferedWriter,
    port: Int,
    secret: String,
) : Closeable {
    private val closed = AtomicBoolean()
    private val commands = Any()
    private val authorization = Credentials.basic("nuvio", secret)
    private val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
    private val pool = ConnectionPool()

    /**
     * A client created here has a single required proxy. A lost session raises an I/O error.
     * Validate target and scope before each redirect in the caller that owns the URL.
     */
    fun protect(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .proxy(proxy)
        .connectionPool(pool)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .proxyAuthenticator(Authenticator { _, response ->
            if (!alive() || response.request.header("Proxy-Authorization") != null) return@Authenticator null
            response.request.newBuilder().header("Proxy-Authorization", authorization).build()
        })
        .addInterceptor { chain ->
            if (!alive()) throw IOException("The VPN tunnel is unavailable.")
            val request = chain.request()
            val builder = request.newBuilder().removeHeader("Proxy-Authorization")
            if (!request.url.isHttps) builder.header("Proxy-Authorization", authorization)
            chain.proceed(builder.build())
        }
        .build()

    fun probe(): Boolean = synchronized(commands) {
        if (!alive()) return@synchronized false
        try {
            output.write("probe")
            output.newLine()
            output.flush()
            response(input, 10_000).status() == "ok"
        } catch (_: IOException) {
            close()
            false
        }
    }

    fun alive(): Boolean = !closed.get() && process.isAlive

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        pool.evictAll()
        // Destroy first so blocked readers or writers can finish, even with an unhealthy helper.
        process.destroy()
        try {
            if (!process.waitFor(250, TimeUnit.MILLISECONDS)) process.destroyForcibly()
        } catch (_: InterruptedException) {
            process.destroyForcibly()
            Thread.currentThread().interrupt()
        }
        runCatching { input.close() }
        runCatching { output.close() }
    }

    companion object {
        private const val MAX_RESPONSE_CHARS = 8192
        private val random = SecureRandom()

        fun validate(executable: Path, config: String) {
            require(config.length <= 1024 * 1024)
            val child = ProcessBuilder(executable.toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            try {
                val request = buildJsonObject { put("config", config); put("validate", true) }
                val task = FutureTask {
                    child.outputWriter(Charsets.UTF_8).use {
                        it.write(request.toString())
                        it.newLine()
                        it.flush()
                    }
                    child.inputReader(Charsets.UTF_8).use(::readResponse)
                }
                Thread.startVirtualThread(task)
                if (await(task, 5_000).status() != "valid") throw IOException("The Windows WireGuard configuration is unsupported.")
            } finally {
                if (child.isAlive) child.destroyForcibly()
            }
        }

        fun start(executable: Path, config: String, mode: ProtectionMode): WindowsWireGuardSession {
            require(mode.isPlaybackScoped) { "This tunnel supports playback-scoped protection." }
            require(config.length <= 1024 * 1024)
            val token = ByteArray(32).let { bytes ->
                random.nextBytes(bytes)
                try { Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) } finally { bytes.fill(0) }
            }
            val child = ProcessBuilder(executable.toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            try {
                val request = buildJsonObject {
                    put("config", config)
                    put("token", token)
                    put("tunnelHttps", mode == ProtectionMode.HTTP_HTTPS)
                }
                val input = child.inputReader(Charsets.UTF_8)
                val output = child.outputWriter(Charsets.UTF_8)
                val task = FutureTask {
                    output.apply {
                        write(request.toString())
                        newLine()
                        flush()
                    }
                    readResponse(input)
                }
                Thread.startVirtualThread(task)
                val ready = await(task, 10_000)
                val port = ready["port"]?.jsonPrimitive?.intOrNull
                if (ready.status() != "ready" || port == null || port !in 1..65535) {
                    throw IOException("The Windows WireGuard tunnel could not start.")
                }
                return WindowsWireGuardSession(child, input, output, port, token)
            } catch (failure: Exception) {
                child.destroyForcibly()
                if (failure is InterruptedException) Thread.currentThread().interrupt()
                throw IOException("The Windows WireGuard tunnel could not start.")
            }
        }

        private fun response(input: BufferedReader, timeoutMs: Long): JsonObject {
            val task = FutureTask { readResponse(input) }
            Thread.startVirtualThread(task)
            return await(task, timeoutMs)
        }

        private fun await(task: FutureTask<JsonObject>, timeoutMs: Long): JsonObject = try {
            task.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            task.cancel(true)
            throw IOException("The VPN helper timed out.")
        } catch (_: ExecutionException) {
            throw IOException("The VPN helper returned an invalid response.")
        } catch (_: InterruptedException) {
            task.cancel(true)
            Thread.currentThread().interrupt()
            throw IOException("The VPN helper was interrupted.")
        }

        private fun readResponse(input: BufferedReader): JsonObject {
            val line = StringBuilder()
            while (line.length <= MAX_RESPONSE_CHARS) {
                val character = input.read()
                if (character == -1) throw IOException("The VPN helper exited.")
                if (character == '\n'.code) return Json.parseToJsonElement(line.toString()) as JsonObject
                line.append(character.toChar())
            }
            throw IOException("The VPN helper returned an oversized response.")
        }

        private fun JsonObject.status() = get("status")?.jsonPrimitive?.content
    }
}