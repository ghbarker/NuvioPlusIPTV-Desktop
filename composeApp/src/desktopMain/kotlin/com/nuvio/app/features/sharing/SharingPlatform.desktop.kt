package com.nuvio.app.features.sharing

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.auth.userId
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.livetv.data.LiveTvBackup
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.PrefValue
import com.nuvio.app.features.livetv.model.LiveTvLoadReport
import com.nuvio.app.features.livetv.sync.SyncParts
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal actual object SharingPlatform {
    @Volatile private var initialized = false
    actual val available: Boolean get() = initialized
    private val revision = MutableStateFlow(0L)
    actual val changes: StateFlow<Long> = revision

    fun initialize() {
        if (initialized) return
        val policy = DesktopStorage.store("settings_sharing")
        SharingPolicy.install(policy.rawGet(SharingPolicy.KEY)) { value ->
            policy.updateRaw { it[SharingPolicy.KEY] = value }
            true
        }
        SharingPolicy.bindAccount(
            { AuthRepository.state.value.userId.orEmpty() },
            { account -> policy.rawGet("${SharingPolicy.KEY}_$account") },
            { account, value ->
                policy.updateRaw { it["${SharingPolicy.KEY}_$account"] = value }
                true
            },
        )
        SharingPolicy.supportsField = ::supported
        SharingPolicy.legacyChoice = { field -> SharingTransfer.legacyWire(field)?.let(SyncParts::explicitChoice) }
        SharingTransfer.profileSlot = { identity ->
            ProfileRepository.state.value.profiles.firstOrNull { it.id == identity }?.profileIndex
        }
        initialized = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            AuthRepository.state.collect { SharingPolicy.ensureAccount() }
        }
        scope.launch {
            var lastAttempt: Triple<String, Map<Int, String>, Int>? = null
            val profiles = ProfileRepository.state.map { profileRoster(it.profiles) }.distinctUntilChanged()
            combine(profiles, SharingTransactions.changes, AuthRepository.state) { roster, epoch, auth ->
                Triple(roster, epoch, (auth as? AuthState.Authenticated)?.takeUnless { it.isAnonymous }?.userId)
            }.collect { (roster, epoch, account) ->
                if (epoch % 2L != 0L || account.isNullOrBlank() || roster.isEmpty() || !ProfileRepository.profilesBelongTo(account)) return@collect
                val pending = LiveTvPreferences.rawData.value.filterKeys { wire ->
                    (SharingTransfer.bridge(wire) != null && !SharingTransfer.isShared(wire)) || WindowsLegacySetupSharing.isProfileBound(wire)
                }
                val attempt = Triple(account, roster, pending.hashCode())
                if (pending.isEmpty() || attempt == lastAttempt) return@collect
                val transaction = runCatching { SharingTransactions.begin() }.getOrNull() ?: return@collect
                lastAttempt = attempt
                try {
                    restorePreferences(LiveTvBackup.exportForSync(pending), backup = false, expectedAccount = account)
                } catch (_: Exception) {
                    LiveTvLoadReport.add("Settings sharing couldn't apply a pending profile setup. Retry setup sync.")
                } finally {
                    SharingTransactions.finish(transaction)
                }
            }
        }
    }

    private fun profileRoster(profiles: List<NuvioProfile> = ProfileRepository.state.value.profiles): Map<Int, String> =
        profiles.filter { it.id.isNotBlank() }.associate { it.profileIndex to it.id }

    private fun restoreRoster(): Map<Int, String> {
        val remoteAccount = (AuthRepository.state.value as? AuthState.Authenticated)?.takeUnless { it.isAnonymous }
        return if (remoteAccount == null || ProfileRepository.profilesBelongTo(remoteAccount.userId)) profileRoster() else emptyMap()
    }

    private fun supported(field: SharingField): Boolean =
        field.owner == "live" || (!field.ownerManaged && WindowsSharingKeys.key(field) != null)

    private fun slot(field: SharingField, key: WindowsSharingKey, profile: Int, shared: Boolean): String =
        if (!field.profiled) key.key else if (shared) "${key.key}_all" else "${key.key}_$profile"

    private fun decode(raw: String?, type: String): JsonElement? {
        if (raw == null) return null
        val value = when (type) {
            "str" -> JsonPrimitive(raw)
            "b" -> raw.toBooleanStrictOrNull()?.let(::JsonPrimitive)
            "i" -> raw.toIntOrNull()?.let(::JsonPrimitive)
            "l" -> raw.toLongOrNull()?.let(::JsonPrimitive)
            "f", "d" -> raw.toDoubleOrNull()?.takeIf(Double::isFinite)?.let(::JsonPrimitive)
            "s" -> runCatching { Json.parseToJsonElement(raw).jsonArray }.getOrNull()
            else -> null
        } ?: return null
        return buildJsonObject { put("t", type); put("v", value) }.takeIf(SharingSnapshot::valid)
    }

    private fun encode(value: JsonElement?, type: String): String? {
        if (value == null) return null
        require(SharingSnapshot.valid(value) && value.jsonObject.getValue("t").jsonPrimitive.content == type) {
            "Invalid value for this setting"
        }
        val data = value.jsonObject.getValue("v")
        return if (type == "s") data.toString() else data.jsonPrimitive.content
    }

    actual fun read(profile: Int, fields: List<SharingField>): Map<String, JsonElement> = buildMap {
        val rules = SharingPolicy.current
        val owners = fields.filter(::supported).filter { it.owner != "live" }.groupBy { WindowsSharingKeys.key(it)!! }
        for ((key, group) in owners) {
            val store = DesktopStorage.store(key.store)
            for ((path, leaves) in group.groupBy { slot(it, key, profile, it.profiled && rules.scope(it, profile) == SharingScope.ALL_PROFILES) }) {
                putAll(SharingSnapshot.readMany(decode(store.rawGet(path), key.type), leaves))
            }
        }
    }

    actual fun write(profile: Int, fields: List<SharingField>, values: Map<String, JsonElement>, guard: () -> Unit, shared: Boolean) {
        val owners = fields.filter(::supported).filter { it.owner != "live" }.groupBy { WindowsSharingKeys.key(it)!! }
        for ((owner, groups) in owners.entries.groupBy { it.key.store }) {
            guard()
            val store = DesktopStorage.store(owner)
            val changed = store.updateRaw(guard) { raw ->
                for ((key, group) in groups) {
                    val path = slot(group.first(), key, profile, shared)
                    val old = decode(raw[path], key.type)
                    val patched = SharingSnapshot.patch(old, group, values)
                    val encoded = encode(patched, key.type)
                    if (encoded == null) raw.remove(path) else raw[path] = encoded
                }
            }
            if (changed) changed()
        }
    }

    private fun changed() {
        revision.update { it + 1 }
        LiveTvPreferences.platformSettingsChanged()
    }

    // Ordinary setting writes use the effective shared slot. The explicit copy and sync APIs above
    // use raw changes so they can update an inactive profile without changing the active one.
    private fun activeFields(store: String, key: String): List<SharingField> {
        if (!initialized) return emptyList()
        val profile = key.substringAfterLast('_').toIntOrNull() ?: return emptyList()
        val base = key.substringBeforeLast('_')
        val fields = WindowsSharingKeys.profileFields(store, base)
        if (fields.isEmpty()) return emptyList()
        val rules = SharingPolicy.current
        return fields.filter { rules.isExplicit(it, profile) && rules.scope(it, profile) == SharingScope.ALL_PROFILES }
    }

    fun visibleValue(store: String, key: String, raw: (String) -> String?): String? {
        val fields = activeFields(store, key)
        if (fields.isEmpty()) return raw(key)
        val shared = raw(key.substringBeforeLast('_') + "_all")
        if (fields.first().path.isEmpty()) return shared
        return encode(SharingSnapshot.patch(decode(raw(key), "str"), fields, SharingSnapshot.readMany(decode(shared, "str"), fields)), "str")
    }

    fun writeSetting(store: String, key: String, value: String?, backing: DesktopStorage.Store) {
        val fields = activeFields(store, key)
        val didChange = backing.updateRaw { raw ->
            fun put(path: String, next: String?) {
                if (next == null) raw.remove(path) else raw[path] = next
            }
            if (fields.isEmpty()) put(key, value) else {
                val sharedKey = key.substringBeforeLast('_') + "_all"
                if (fields.first().path.isEmpty()) put(sharedKey, value) else {
                    val own = decode(raw[key], "str")
                    val shared = decode(raw[sharedKey], "str")
                    val incoming = decode(value, "str")
                    val prior = SharingSnapshot.patch(own, fields, SharingSnapshot.readMany(shared, fields))
                    val changed = fields.filter { SharingSnapshot.read(prior, it) != SharingSnapshot.read(incoming, it) }
                    if (changed.isNotEmpty()) {
                        put(sharedKey, encode(SharingSnapshot.patch(shared, changed, SharingSnapshot.readMany(incoming, changed)), "str"))
                    }
                    put(key, encode(SharingSnapshot.patch(incoming, fields, SharingSnapshot.readMany(own, fields)), "str"))
                }
            }
        }
        if (didChange && initialized && WindowsSharingKeys.hasStore(store)) changed()
    }

    fun forgetProfile(profile: Int) {
        SharingCatalog.fields.filter { it.profiled && supported(it) && it.owner != "live" }
            .mapNotNull(WindowsSharingKeys::key).distinct().groupBy { it.store }
            .forEach { (owner, keys) ->
                DesktopStorage.store(owner).updateRaw { raw -> keys.forEach { raw.remove("${it.key}_$profile") } }
            }
    }

    actual fun export(backup: Boolean): JsonObject = buildJsonObject {
        if (!available) return@buildJsonObject
        val roster = restoreRoster()
        val rules = SharingPolicy.current
        val fields = SharingCatalog.fields.filter(::supported)
        for (profile in roster.keys.ifEmpty { setOf(1) }) {
            val allowed = fields.filter { field ->
                (field.profiled || profile == 1) &&
                    if (backup) !field.ownerManaged && (field.owner != "live" || field.profiled)
                    else field.canBridge && rules.canSync(field, profile) && rules.isManaged(field, profile)
            }
            val values = read(profile, allowed.filter { it.owner != "live" }) +
                LiveTvPreferences.sharingRead(profile, allowed.filter { it.owner == "live" })
            for (field in allowed) {
                val identity = roster[profile].takeIf { field.profiled && rules.scope(field, profile) == SharingScope.THIS_PROFILE }
                put(SharingTransfer.wire(field, profile), SharingTransfer.entry(field, profile, values[field.id], identity))
            }
        }
        if (!backup) WindowsLegacySetupSharing.export(roster, rules).forEach { (wire, entry) -> put(wire, entry) }
    }

    actual fun restore(data: JsonObject, backup: Boolean) {
        restorePreferences(data, backup)
    }

    private fun restorePreferences(data: JsonObject, backup: Boolean, expectedAccount: String? = null) {
        if (!available) return
        val account = AuthRepository.state.value.userId
        if (expectedAccount != null && account != expectedAccount) return
        val roster = restoreRoster()
        val guard = {
            check(AuthRepository.state.value.userId == account && restoreRoster() == roster) {
                "The account or profiles changed during setup sync."
            }
        }
        val profiles = roster.keys.ifEmpty { setOf(1) }
        val canonical = data.mapNotNull { (key, value) ->
            SharingTransfer.incoming(key, value, backup)?.takeIf { supported(it.field) }?.let { key to it }
        }.toMap()
        val entriesByWire = canonical.filterValues { entry ->
            entry.profile in profiles &&
                (!entry.field.profiled || entry.shared || (entry.identity != null && roster[entry.profile] == entry.identity))
        }
        val entries = entriesByWire.values
        val mediaSeeds = if (backup) SharingTransfer.legacyWindowsMediaBackup(data, roster, canonical.values) else emptyList()
        val prior = SharingPolicy.current
        val legacy = data.mapNotNull { (wire, entry) ->
            WindowsLegacySetupSharing.restore(wire, entry, roster, prior) { profile, field ->
                entries.any { it.field == field && (it.profile == profile || it.shared) }
            }?.let { wire to it }
        }.toMap()
        if (entries.isEmpty() && legacy.isEmpty() && mediaSeeds.isEmpty()) return
        var rules = prior
        val protected = if (backup) emptyList() else entries.filter { it.field.profiled && it.scope == SharingScope.ALL_PROFILES }
            .flatMap { entry -> prior.privateSyncOverrides(entry.field, profiles).map { entry.field to it } }.distinct()
        fun apply(profile: Int, fields: List<SharingField>, values: Map<String, JsonElement>, shared: Boolean = false) {
            guard()
            LiveTvPreferences.sharingWrite(profile, fields.filter { it.owner == "live" }, values, guard = guard, shared = shared)
            write(profile, fields.filter { it.owner != "live" }, values, guard, shared)
        }
        for ((field, profile) in protected) {
            val fields = listOf(field)
            val values = if (field.owner == "live") LiveTvPreferences.sharingRead(profile, fields) else read(profile, fields)
            apply(profile, fields, values)
            rules = rules.withScope(field, profile, SharingScope.THIS_PROFILE).manage(field, profile)
        }
        for (entry in entries) {
            if (!entry.field.profiled) continue
            rules = when {
                entry.shared -> rules.copy(allProfiles = rules.allProfiles + entry.field.id)
                entry.scope == SharingScope.ALL_PROFILES -> rules.join(entry.field, entry.profile)
                else -> rules.withScope(entry.field, entry.profile, SharingScope.THIS_PROFILE).manage(entry.field, entry.profile)
            }
        }
        for ((slot, group) in entries.groupBy { it.profile to (it.scope == SharingScope.ALL_PROFILES) }) {
            apply(slot.first, group.map { it.field }, group.mapNotNull { entry -> entry.value?.let { entry.field.id to it } }.toMap(), slot.second)
        }
        for (entry in legacy.values) apply(entry.profile, entry.fields, entry.values)
        for ((profile, group) in mediaSeeds.groupBy { it.profile }) {
            LiveTvPreferences.seedMediaMenuFromBackup(profile, group.associate { it.field.key to it.enabled }, guard)
        }
        guard()
        if (rules.encode() != prior.encode()) SharingPolicy.saveNow(rules, prior.revision)
        LiveTvPreferences.edit { raw ->
            guard()
            for (wire in entriesByWire.keys) {
                val expected = data[wire]?.jsonObject?.get("v")?.jsonPrimitive?.content
                if (expected != null && (raw[wire] as? PrefValue.Str)?.value == expected) raw.remove(wire)
            }
            for ((wire, entry) in legacy) {
                if (!entry.consumed) continue
                if (LiveTvBackup.exportForSync(mapOf(wire to (raw[wire] ?: continue)))[wire] == data[wire]) raw.remove(wire)
            }
        }
        if (entries.any { it.profile == ProfileRepository.activeProfileId || it.shared || !it.field.profiled } ||
            legacy.values.any { it.profile == ProfileRepository.activeProfileId || !it.fields.first().profiled } ||
            mediaSeeds.any { it.profile == ProfileRepository.activeProfileId }
        ) SharingController.reloadActive()
    }
}
