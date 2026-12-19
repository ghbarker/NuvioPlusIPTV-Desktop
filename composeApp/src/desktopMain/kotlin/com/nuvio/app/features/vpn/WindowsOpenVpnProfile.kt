package com.nuvio.app.features.vpn

import com.nuvio.vpn.core.OpenVpnEnginePolicy
import com.nuvio.vpn.core.ProfileImport
import java.io.IOException

/** OpenVPN profiles keep Android's portable inline service credentials on disk. The helper receives
 * the validated configuration and credentials separately, only through its private standard input. */
internal class WindowsOpenVpnProfile private constructor(
    val configuration: String,
    val engine: OpenVpnEnginePolicy.Engine,
    private val serviceLogin: Boolean,
    val username: String?,
    val password: String?,
) {
    val needsCredentials: Boolean get() = serviceLogin && username == null
    val supportsCredentials: Boolean get() = serviceLogin
    val clientCertOptional: Boolean get() = !certificate.containsMatchIn(configuration)
    val allowLegacyCbc: Boolean get() = legacyCbc.containsMatchIn(configuration)

    fun withCredentials(newUser: String, newPassword: String): String {
        if (!serviceLogin || !validCredential(newUser) || !validCredential(newPassword)) {
            throw IOException("Enter valid OpenVPN service credentials.")
        }
        val changed = configuration.removeSuffix(authDirective) +
            "<auth-user-pass>\n$newUser\n$newPassword\n</auth-user-pass>\n"
        validate(changed)
        return changed
    }

    fun requireSupported() {
        if (engine != OpenVpnEnginePolicy.Engine.OPENVPN3 &&
            WindowsVpnRuntime.bundledExecutable(ProfileImport.Protocol.OPENVPN)?.resolveSibling("nuvio-openvpn2.exe")
                ?.let { java.nio.file.Files.isRegularFile(it, java.nio.file.LinkOption.NOFOLLOW_LINKS) && it.toRealPath() == it } != true
        ) {
            throw IOException("This OpenVPN profile requires the OpenVPN 2 compatibility engine.")
        }
    }

    override fun toString() = "Windows OpenVPN profile (configuration redacted)"

    companion object {
        private const val authTag = "auth-user-pass"
        private const val authDirective = "$authTag\n"
        private val openingTag = Regex("<([a-z0-9-]+)>", RegexOption.IGNORE_CASE)
        private val passwordDirective = Regex("(?:--)?auth-user-pass(?:\\s.*)?", RegexOption.IGNORE_CASE)
        private val certificate = Regex("(?im)^\\s*<(?:cert|pkcs12)>\\s*$")
        private val legacyCbc = Regex("(?im)^\\s*(?:--)?cipher\\s+AES-(?:128|192|256)-CBC(?:\\s*(?:[;#].*)?)$")

        fun parse(raw: String): WindowsOpenVpnProfile {
            val engine = validate(raw)
            val stripped = StringBuilder(raw.length)
            var block: String? = null
            var loginRequested = false
            var sawInlineLogin = false
            val fields = mutableListOf<String>()
            for (line in raw.removePrefix("\uFEFF").lineSequence()) {
                val option = line.trim()
                val inBlock = block
                if (inBlock != null) {
                    if (inBlock != authTag) stripped.appendLine(line)
                    if (option.equals("</$inBlock>", ignoreCase = true)) block = null
                    else if (inBlock == authTag && line.isNotBlank()) {
                        if (fields.size == 2) throw IOException("OpenVPN service credentials are ambiguous.")
                        fields.add(line)
                    }
                    continue
                }
                val tag = openingTag.matchEntire(option)?.groupValues?.get(1)?.lowercase()
                when {
                    tag == authTag -> {
                        if (sawInlineLogin) throw IOException("OpenVPN service credentials are ambiguous.")
                        sawInlineLogin = true
                        loginRequested = true
                        block = tag
                    }
                    tag != null && tag != "connection" -> {
                        block = tag
                        stripped.appendLine(line)
                    }
                    passwordDirective.matches(option) -> loginRequested = true
                    else -> stripped.appendLine(line)
                }
            }
            if (loginRequested) stripped.append(authDirective)
            val valid = fields.size == 2 && fields.all(::validCredential)
            return WindowsOpenVpnProfile(
                stripped.toString(), engine, loginRequested,
                fields.getOrNull(0).takeIf { valid }, fields.getOrNull(1).takeIf { valid },
            )
        }

        private fun validate(raw: String): OpenVpnEnginePolicy.Engine {
            val bytes = raw.encodeToByteArray()
            return try {
                bytes.inputStream().use { input ->
                    ProfileImport.read(input, ProfileImport.Protocol.OPENVPN).use {
                        it.openVpnEngine ?: throw IOException("Invalid OpenVPN profile.")
                    }
                }
            } finally { bytes.fill(0) }
        }

        private fun validCredential(value: String): Boolean =
            value.isNotBlank() && value.encodeToByteArray().size <= 1024 && !value.trim().startsWith("</") &&
                value.none { it == '\r' || it == '\n' || it == '\u0000' }
    }
}