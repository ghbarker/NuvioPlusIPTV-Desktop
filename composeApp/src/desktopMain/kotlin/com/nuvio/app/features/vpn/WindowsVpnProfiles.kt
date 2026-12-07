package com.nuvio.app.features.vpn

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.vpn.core.ProfileEnvelope
import com.nuvio.vpn.core.ProfileImport
import com.nuvio.vpn.core.ProtectionMode
import com.nuvio.vpn.core.VpnPreferences
import com.sun.jna.platform.win32.Crypt32Util
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

internal data class WindowsVpnProfile(
    val id: String,
    val name: String,
    val protocol: ProfileImport.Protocol,
)

internal class WindowsVpnConfiguration(val protocol: ProfileImport.Protocol, val contents: String) {
    override fun toString() = "Windows VPN configuration ($protocol, contents redacted)"
}

internal object WindowsVpnProfiles {
    private val file = WindowsVpnProfileFile { DesktopStorage.rootDir.resolve("vpn-profiles.dat") }
    val revision = file.revision
    fun list() = file.list()
    fun preferences(profile: Int) = file.preferences(profile)
    fun importProfile(name: String, protocol: ProfileImport.Protocol, from: InputStream) = file.importProfile(name, protocol, from)
    fun saveSelection(id: String, name: String, profile: Int, allProfiles: Boolean) =
        file.saveSelection(id, name, profile, allProfiles)
    fun remove(id: String) = file.remove(id)
    fun configuration(id: String): WindowsVpnConfiguration = file.configuration(id)
    fun saveOpenVpnCredentials(id: String, username: String, password: String) =
        file.saveOpenVpnCredentials(id, username, password)
    fun export(legacy: String?): String? = file.export(legacy)
    fun restore(value: String) = file.restore(value)
    fun observe(onChange: () -> Unit) = file.observe(onChange)
}

/** Android's portable backup schema, encrypted at rest for the current Windows user. */
internal class WindowsVpnProfileFile(private val path: () -> Path) {
    private companion object {
        const val MAX_BACKUP_BYTES = 8 * 1024 * 1024
        const val MAX_PROFILES = 32
    }

    private class Entry(val metadata: WindowsVpnProfile, val configuration: String)
    private data class Setup(
        val profiles: List<Entry> = emptyList(),
        val shared: VpnPreferences = VpnPreferences.defaults(),
        val overrides: Map<Int, VpnPreferences> = emptyMap(),
    )

    private val lock = Any()
    private val changed = MutableStateFlow(0L)
    val revision = changed.asStateFlow()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun observe(onChange: () -> Unit) { listeners.add(onChange) }

    fun list(): List<WindowsVpnProfile> = synchronized(lock) {
        read()?.profiles.orEmpty().map { it.metadata }
    }

    fun preferences(profile: Int): VpnPreferences = synchronized(lock) {
        require(profile > 0)
        val current = read() ?: Setup()
        current.overrides[profile] ?: current.shared
    }

    fun importProfile(name: String, protocol: ProfileImport.Protocol, from: InputStream): WindowsVpnProfile {
        val profile = WindowsVpnProfile(UUID.randomUUID().toString(), checkedName(name), protocol)
        val entry = ProfileImport.read(from, protocol).use { Entry(profile, readContents(it)) }
        WindowsVpnRuntime.validate(protocol, entry.configuration)
        update { current ->
            require(current.profiles.size < MAX_PROFILES) { "A setup can contain up to 32 VPN profiles." }
            current.copy(profiles = current.profiles + entry)
        }
        return profile
    }

    fun remove(id: String) {
        fun withoutSelection(value: VpnPreferences) =
            if (value.selectedProfileId == id) value.withSelectedProfile(null) else value
        update { current ->
            current.copy(
                profiles = current.profiles.filterNot { it.metadata.id == id },
                shared = withoutSelection(current.shared),
                overrides = current.overrides.mapValues { withoutSelection(it.value) },
            )
        }
    }

    fun saveSelection(id: String, name: String, profile: Int, allProfiles: Boolean) {
        require(profile > 0)
        val label = checkedName(name)
        update { current ->
            require(current.profiles.any { it.metadata.id == id }) { "VPN profile is missing." }
            val entries = current.profiles.map {
                if (it.metadata.id == id) Entry(it.metadata.copy(name = label), it.configuration) else it
            }
            val choice = (current.overrides[profile] ?: current.shared).withSelectedProfile(id)
            if (allProfiles) current.copy(profiles = entries, shared = choice, overrides = emptyMap())
            else {
                require(profile in current.overrides || current.overrides.size < MAX_PROFILES)
                current.copy(profiles = entries, overrides = current.overrides + (profile to choice))
            }
        }
    }

    fun configuration(id: String): WindowsVpnConfiguration = synchronized(lock) {
        val entry = read()?.profiles?.firstOrNull { it.metadata.id == id }
            ?: throw IOException("Select a VPN profile.")
        WindowsVpnConfiguration(entry.metadata.protocol, entry.configuration)
    }

    fun saveOpenVpnCredentials(id: String, username: String, password: String) {
        update { current ->
            val profile = current.profiles.firstOrNull { it.metadata.id == id }
                ?: throw IOException("The OpenVPN profile is missing.")
            require(profile.metadata.protocol == ProfileImport.Protocol.OPENVPN)
            val changed = WindowsOpenVpnProfile.parse(profile.configuration).withCredentials(username, password)
            current.copy(profiles = current.profiles.map {
                if (it === profile) Entry(it.metadata, changed) else it
            })
        }
    }

    fun export(legacy: String?): String? = synchronized(lock) {
        read()?.let(::encode) ?: legacy?.let { value ->
            val adopted = decode(value, validateProfiles = true)
            persist(adopted)
            changed.value++
            encode(adopted)
        }
    }

    fun restore(value: String) {
        val incoming = decode(value, validateProfiles = true)
        // Recovery from a stale encryption key/corrupt file is allowed only with a validated backup.
        val replaced = synchronized(lock) {
            val current = runCatching { read() }.getOrNull()
            if (current != null && encode(current) == encode(incoming)) return@synchronized false
            persist(incoming)
            changed.value++
            true
        }
        if (replaced) listeners.forEach { runCatching(it) }
    }

    private fun update(edit: (Setup) -> Setup) {
        val replaced = synchronized(lock) {
            val previous = read()
            val incoming = edit(previous ?: Setup())
            if (previous != null && encode(previous) == encode(incoming)) return@synchronized false
            persist(incoming)
            changed.value++
            true
        }
        if (replaced) listeners.forEach { runCatching(it) }
    }

    private fun read(): Setup? {
        val target = path()
        if (Files.notExists(target)) return null
        val limit = MAX_BACKUP_BYTES + 4096
        val sealed = Files.newInputStream(target).use { it.readNBytes(limit + 1) }
        if (sealed.size !in 1..limit) throw IOException("Stored VPN setup is invalid.")
        val clear = try { Crypt32Util.cryptUnprotectData(sealed) }
            catch (_: Exception) { throw IOException("Windows could not unlock the VPN profiles.") }
        return try {
            decode(clear.decodeToString(throwOnInvalidSequence = true), validateProfiles = false)
        } finally { clear.fill(0) }
    }

    private fun persist(data: Setup) {
        val target = path()
        val text = encode(data)
        val clear = text.encodeToByteArray()
        val sealed = try {
            require(clear.size <= MAX_BACKUP_BYTES) { "VPN setup exceeds the backup limit." }
            Crypt32Util.cryptProtectData(clear)
        } finally { clear.fill(0) }
        val temp = Files.createTempFile(target.parent, "vpn-profiles-", ".tmp")
        try {
            FileOutputStream(temp.toFile()).use { it.write(sealed); it.fd.sync() }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
    }

    private fun decode(value: String, validateProfiles: Boolean): Setup = try {
        require(value.length <= MAX_BACKUP_BYTES)
        val root = Json.parseToJsonElement(value) as JsonObject
        require((root["version"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull == 1)
        val profiles = root.getValue("profiles") as JsonArray
        require(profiles.size <= MAX_PROFILES)
        val ids = mutableSetOf<String>()
        val entries = profiles.map { element ->
            val data = element as JsonObject
            val id = text(data, "id")
            ProfileEnvelope.validateId(id)
            require(ids.add(id))
            val meta = WindowsVpnProfile(id, checkedName(text(data, "name")), ProfileImport.Protocol.valueOf(text(data, "protocol")))
            val configuration = text(data, "configuration")
            val checked = if (validateProfiles) {
                val bytes = configuration.encodeToByteArray()
                try {
                    bytes.inputStream().use { input -> ProfileImport.read(input, meta.protocol).use(::readContents) }
                } finally { bytes.fill(0) }
            } else configuration
            Entry(meta, checked)
        }
        fun preference(data: JsonObject): VpnPreferences {
            val id = if (data.getValue("selected") === JsonNull) null else text(data, "selected")
            require(id == null || id in ids)
            val mode = ProtectionMode.valueOf(text(data, "scope"))
            return VpnPreferences(if (id == null) ProtectionMode.OFF else mode, id)
        }
        val users = root["profileOverrides"]?.let { it as JsonObject }.orEmpty()
        require(users.size <= MAX_PROFILES)
        val overrides = users.map { (key, setting) ->
            val user = key.toInt()
            require(user > 0 && user.toString() == key)
            user to preference(setting as JsonObject)
        }.toMap()
        Setup(entries, preference(root), overrides)
    } catch (_: Exception) {
        throw IOException("VPN backup could not be read. Check its profiles, version and selected scope.")
    }

    private fun encode(data: Setup): String = buildJsonObject {
        fun preference(target: kotlinx.serialization.json.JsonObjectBuilder, value: VpnPreferences) {
            target.put("scope", value.mode.name)
            target.put("selected", value.selectedProfileId?.let(::JsonPrimitive) ?: JsonNull)
        }
        put("version", 1)
        put("profiles", JsonArray(data.profiles.sortedBy { it.metadata.id }.map { entry ->
            buildJsonObject {
                put("id", entry.metadata.id)
                put("name", entry.metadata.name)
                put("protocol", entry.metadata.protocol.name)
                put("configuration", entry.configuration)
            }
        }))
        preference(this, data.shared)
        if (data.overrides.isNotEmpty()) {
            put("profileOverrides", buildJsonObject {
                data.overrides.toSortedMap().forEach { (profile, value) ->
                    put(profile.toString(), buildJsonObject { preference(this, value) })
                }
            })
        }
    }.toString()

    private fun text(data: JsonObject, key: String): String =
        (data[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: throw IOException("VPN backup field is missing.")

    private fun checkedName(name: String): String = name.trim().also {
        require(it.isNotBlank() && it.encodeToByteArray().size <= 256 && it.none(Char::isISOControl)) {
            "Enter a VPN profile name up to 256 bytes."
        }
    }

    private fun readContents(candidate: ProfileImport.Candidate): String {
        val contents = candidate.copyContents()
        return try { contents.concatToString() } finally { contents.fill('\u0000') }
    }
}