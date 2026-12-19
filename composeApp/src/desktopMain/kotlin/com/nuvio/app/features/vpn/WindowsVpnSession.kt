package com.nuvio.app.features.vpn

import com.nuvio.vpn.core.ProfileImport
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
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Authenticator
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.OkHttpClient

internal object WindowsVpnRuntime {
    fun validate(protocol: ProfileImport.Protocol, configuration: String) {
        val binary = bundledExecutable(protocol) ?: return
        if (protocol == ProfileImport.Protocol.WIREGUARD) {
            WindowsVpnSession.validate(binary, configuration)
        } else {
            val profile = WindowsOpenVpnProfile.parse(configuration)
            profile.requireSupported()
            WindowsVpnSession.validate(binary, profile.configuration, profile)
        }
    }

    fun start(profile: WindowsVpnConfiguration, mode: ProtectionMode): WindowsVpnSession {
        val binary = bundledExecutable(profile.protocol) ?: throw IOException(
            if (profile.protocol == ProfileImport.Protocol.OPENVPN) "The Windows OpenVPN engine is missing."
            else "The Windows WireGuard helper is missing.",
        )
        if (profile.protocol == ProfileImport.Protocol.WIREGUARD) {
            return WindowsVpnSession.start(binary, profile.contents, mode)
        }
        val openVpn = WindowsOpenVpnProfile.parse(profile.contents)
        openVpn.requireSupported()
        if (openVpn.needsCredentials) throw IOException("Save the OpenVPN service credentials in VPN profiles.")
        return WindowsVpnSession.start(binary, openVpn.configuration, mode, openVpn)
    }

    fun bundledExecutable(protocol: ProfileImport.Protocol = ProfileImport.Protocol.WIREGUARD): Path? {
        val resources = System.getProperty("compose.application.resources.dir") ?: return null
        return runCatching {
            val folder = Path.of(resources).toRealPath().resolve("vpn-tools")
            val executable = folder.resolve("nuvio-wireguard.exe")
            val files = if (protocol == ProfileImport.Protocol.OPENVPN) {
                listOf(executable, folder.resolve("nuvio-openvpn3-win.dll"))
            } else listOf(executable)
            executable.takeIf {
                files.all { file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && file.toRealPath() == file }
            }
        }.getOrNull()
    }
}

/** Private, authenticated user-mode tunnel. The helper never changes the host routing table. */
internal class WindowsVpnSession private constructor(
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

        fun validate(executable: Path, config: String, openVpn: WindowsOpenVpnProfile? = null) {
            require(config.length <= 1024 * 1024)
            val child = ProcessBuilder(executable.toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            try {
                val request = buildJsonObject {
                    put("config", config)
                    put("validate", true)
                    openVpn?.let { putOpenVpnOptions(it, includeCredentials = false) }
                }
                val task = FutureTask {
                    child.outputWriter(Charsets.UTF_8).use {
                        it.write(request.toString())
                        it.newLine()
                        it.flush()
                    }
                    child.inputReader(Charsets.UTF_8).use(::readResponse)
                }
                Thread.startVirtualThread(task)
                if (await(task, 5_000).status() != "valid") throw IOException("The Windows VPN configuration is unsupported.")
            } finally {
                if (child.isAlive) child.destroyForcibly()
            }
        }

        fun start(
            executable: Path,
            config: String,
            mode: ProtectionMode,
            openVpn: WindowsOpenVpnProfile? = null,
        ): WindowsVpnSession {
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
                    openVpn?.let { putOpenVpnOptions(it, includeCredentials = true) }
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
                val ready = await(task, if (openVpn == null) 10_000 else 34_000)
                val port = ready["port"]?.jsonPrimitive?.intOrNull
                if (ready.status() != "ready" || port == null || port !in 1..65535 ||
                    (openVpn != null && ready["connected"]?.jsonPrimitive?.content != "true")
                ) {
                    throw IOException(when (ready.status()) {
                        "credentials_required" -> "Save the OpenVPN service credentials in VPN profiles."
                        "authentication_rejected" -> "The OpenVPN provider rejected the service credentials."
                        "engine_unavailable" -> "The Windows OpenVPN engine is unavailable."
                        "invalid_profile" -> "The Windows VPN configuration is unsupported."
                        else -> "The Windows VPN tunnel could not start."
                    })
                }
                return WindowsVpnSession(child, input, output, port, token)
            } catch (failure: Exception) {
                child.destroyForcibly()
                if (failure is InterruptedException) Thread.currentThread().interrupt()
                throw if (failure is IOException) failure else IOException("The Windows VPN tunnel could not start.")
            }
        }

        private fun JsonObjectBuilder.putOpenVpnOptions(profile: WindowsOpenVpnProfile, includeCredentials: Boolean) {
            put("protocol", if (profile.engine == com.nuvio.vpn.core.OpenVpnEnginePolicy.Engine.OPENVPN3) "openvpn" else "openvpn2")
            put("clientCertOptional", profile.clientCertOptional)
            put("allowLegacyCbc", profile.allowLegacyCbc)
            if (includeCredentials) {
                profile.username?.let { put("username", it) }
                profile.password?.let { put("password", it) }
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