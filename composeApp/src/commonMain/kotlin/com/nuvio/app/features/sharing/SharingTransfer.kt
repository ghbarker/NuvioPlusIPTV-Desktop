package com.nuvio.app.features.sharing

import kotlinx.serialization.json.*

/** Granular masks run before a transport can replace any local settings. */
internal object SharingTransfer {
    const val PREFIX="settings_share_v1_"
    private val suffix=Regex("_p(\\d+)$")
    private const val PLATFORM="mobile"
    private const val LEGACY_WINDOWS_MENU = "native:windows_tv_menu/"
    private val legacyMediaKeys = mapOf("music" to "music_enabled", "videos" to "videos_enabled")
    fun isShared(key:String)=key.startsWith(PREFIX+PLATFORM+"_shared/")
    fun bridge(key:String):Pair<SharingField,Int>? {
        if(!key.startsWith(PREFIX+PLATFORM+"_")) return null
        val profile=if(isShared(key)) 1 else key.substringAfter(PREFIX+PLATFORM+"_p","").substringBefore('/').toIntOrNull() ?: return null
        return SharingCatalog.byId[key.substringAfter('/')]?.let {it to profile}
    }
    /** A group has one value; a detached main profile must not overwrite that value on sync. */
    fun wire(field:SharingField,profile:Int,scope:SharingScope=SharingPolicy.current.scope(field,profile)) =
        PREFIX+PLATFORM+(if(field.profiled && scope==SharingScope.ALL_PROFILES) "_shared/" else "_p$profile/")+field.id
    fun legacyWire(field:SharingField):String? {
        if (field.requiresDeviceSyncOptIn) return null
        // These never used the old transport; an old category switch cannot opt them in.
        if(field.key in setOf("remote_buttons_v1","playback_brightness","include_4k") || field.owner in setOf("shared:image_performance","shared:livetv_network_folder_info")) return null
        if(field.owner=="live") return field.key
        if(field.owner.endsWith(":seek_thumbnails")) return "seek_thumbs_${field.key}"
        if(field.coreFeature!=null) return null
        if(field.owner.startsWith("shared:")) return "tv_setting_v1_${field.owner.removePrefix("shared:")}_${field.key}"
        if(field.owner.startsWith("native:")) return "mobile_setting_v1_${when(field.owner) {"native:livetv_dns"->"dns_choice";"native:nuvio_sentry_settings"->"crash_reports_enabled";else->field.key}}"
        return null
    }
    var profileSlot: (String) -> Int? = { null }
    internal data class Alias(val fields:List<SharingField>,val profile:Int?)
    internal fun alias(key:String):Alias? {
        var owner:String?=null; var name:String?=null; var profile:Int?=1
        when {
            key.startsWith("tv_setting_v1_datastore_") -> {
                val tail=key.removePrefix("tv_setting_v1_datastore_")
                val slot=tail.substringBefore('_'); val feature=tail.substringAfter('_').substringBefore('.')
                owner=if(slot=="global") "global:$feature" else "profile:$feature"
                name=tail.substringAfter('.');profile=slot.removePrefix("p").toIntOrNull() ?: 1
            }
            key.startsWith("seek_thumbs_") -> {
                owner="native:seek_thumbnails";name=key.removePrefix("seek_thumbs_")
            }
            key.startsWith("mobile_setting_v1_layout_") -> {
                name=key.removePrefix("mobile_setting_v1_layout_").replace(suffix,"")
                owner="live";profile=suffix.find(key)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            }
            key.startsWith("mobile_setting_v1_") -> {
                val tail=key.removePrefix("mobile_setting_v1_")
                name=tail.substringBefore("_profile_")
                if("_profile_" in tail) profile=profileSlot(tail.substringAfter("_profile_"))
                if(name=="crash_reports_enabled") {owner="native:nuvio_sentry_settings";name="enabled"}
                else if(name=="dns_choice") {owner="native:livetv_dns";name="choice"}
            }
            else -> {
                val subtitle=mapOf("subtitle_sync_enabled" to ("nuvio_tv_autosync" to "automatic_subtitle_sync_enabled"),
                    "subtitle_sync_aggressive_mode" to ("nuvio_tv_autosync" to "automatic_subtitle_sync_aggressive_mode"),
                    "subtitle_sync_tolerance_ms" to ("nuvio_tv_autosync" to "automatic_subtitle_sync_tolerance_ms"),
                    "subtitle_sync_audio_fallback_enabled" to ("nuvio_audio_sync_settings" to "audio_sync_fallback_enabled"),
                    "subtitle_sync_audio_sampling_mode" to ("nuvio_audio_sync_settings" to "audio_sync_sampling_mode"))
                subtitle[key]?.let {owner="shared:${it.first}";name=it.second}
                if(owner==null) for(field in SharingCatalog.fields.filter {it.owner.startsWith("shared:")}) {
                    if(key=="tv_setting_v1_${field.owner.removePrefix("shared:")}_${field.key}") {owner=field.owner;name=field.key;break}
                }
            }
        }
        val fields=SharingCatalog.fields.filter {it.key==name && (if(owner!=null) it.owner==owner else it.owner.startsWith("native:"))}
        return fields.takeIf {it.isNotEmpty()}?.let {Alias(it,profile)}
    }
    /** Also used when a UUID-bound legacy entry is adopted after profiles finish loading. */
    fun nativeAlias(key:String,incoming:JsonElement?,previous:JsonElement?,strip:Boolean=false):JsonElement? {
        val entry=alias(key) ?: return incoming
        val profile=entry.profile ?: return incoming // Kept opaque until its original profile is known.
        val values=entry.fields.mapNotNull { field ->
            val allowed = field.ownerManaged || ((AccountSwitches.sharedSeek(field) ||
                !SharingPolicy.current.isManaged(field, profile)) && SharingPolicy.current.canSync(field, profile))
            SharingSnapshot.read(if(allowed) incoming else if(strip) null else previous,field)?.let {field.id to it}
        }.toMap()
        return SharingSnapshot.patch(incoming ?: previous,entry.fields,values)
    }
    fun live(view: JsonObject, from: JsonObject=JsonObject(emptyMap()), legacy: (String)->Boolean={true}, strip: Boolean=false): JsonObject {
        if(!SharingPolicy.initialized) return JsonObject((view.keys+from.keys).mapNotNull {key -> (if(acceptsMediaSync(key) && legacy(key)) view[key] else if(strip) null else from[key])?.let {key to it}}.toMap())
        val out=linkedMapOf<String,JsonElement>()
        for(key in view.keys+from.keys) {
            if (legacyMediaKey(key) != null) {
                if (!strip) from[key]?.let { out[key] = it }
                continue
            }
            val bridge=bridge(key)
            if(bridge!=null) {
                val (field,profile)=bridge
                if (AccountSwitches.sharedSeek(field)) continue
                val allowed=if(isShared(key)) SharingPolicy.current.canSyncShared(field) else SharingPolicy.current.canSync(field,profile)
                (if(allowed) view[key] else if(strip) null else from[key])?.let { out[key]=it }
                continue
            }
            if(alias(key)!=null) {
                nativeAlias(key,view[key],from[key],strip)?.let {out[key]=it}
                continue
            }
            val match=suffix.find(key); val id=match?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val sharedSlot=key.endsWith("_all")
            val base=if(sharedSlot) key.removeSuffix("_all") else key.replace(suffix,"")
            val fields=SharingCatalog.byOwner["live"].orEmpty().filter { it.key==base }
            if(fields.isEmpty()) { (if(legacy(key)) view[key] else if(strip) null else from[key])?.let { out[key]=it }; continue }
            val values=fields.mapNotNull { field ->
                val legacyChoice=SharingPolicy.legacyChoice(field)
                val allowed=if(field.ownerManaged) legacy(key) else if(sharedSlot || (match==null && field.defaultAllProfiles)) SharingPolicy.current.canSyncShared(field,legacyChoice) else SharingPolicy.current.canSync(field,id,legacyChoice)
                val root=if(allowed) view[key] else if(strip) null else from[key]
                SharingSnapshot.read(root,field)?.let { field.id to it }
            }.toMap()
            SharingSnapshot.patch(view[key] ?: from[key],fields,values)?.let { out[key]=it }
        }
        return JsonObject(out)
    }
    private fun allowed(field:SharingField,profile:Int,sourceProfile:Int?,respectDeviceSync:Boolean):Boolean {
        if(!SharingPolicy.initialized) return true
        val rules=SharingPolicy.current
        if(sourceProfile!=null && (!field.canCopy || rules.isExplicit(field,profile) || rules.isExplicit(field,sourceProfile))) return false
        if(field.ownerManaged) return sourceProfile==null
        if(!respectDeviceSync) return true
        return !rules.isManaged(field,profile) && rules.canSync(field,profile)
    }
    fun coreAllowed(feature:String,key:String,profile:Int,sourceProfile:Int?=null,respectDeviceSync:Boolean=true):Boolean =
        SharingCatalog.fields.filter {it.coreFeature==feature && it.key==key}.all {allowed(it,profile,sourceProfile,respectDeviceSync)}
    /** Keep blocked fields and unknown future fields in the server blob during replacement pushes. */
    fun core(view: JsonObject,from: JsonObject,profile: Int,preserveUnknown: Boolean=false,sourceProfile:Int?=null,respectDeviceSync:Boolean=true): JsonObject {
        val out=if(preserveUnknown) from.toMutableMap() else view.toMutableMap()
        for(feature in view.keys+from.keys) {
            val group=SharingCatalog.fields.filter { it.coreFeature==feature }
            if(group.isEmpty()) { view[feature]?.let { out[feature]=it }; continue }
            val v=view[feature]; val f=from[feature]
            if(group.any { it.path.isNotEmpty() } && (v is JsonPrimitive || f is JsonPrimitive)) {
                val vr=(v as? JsonPrimitive)?.content?.let(SharingValue::encode)
                val fr=(f as? JsonPrimitive)?.content?.let(SharingValue::encode)
                val values=group.mapNotNull { field ->
                    val allowed=allowed(field,profile,sourceProfile,respectDeviceSync)
                    SharingSnapshot.read(if(allowed) vr else fr,field)?.let { field.id to it }
                }.toMap()
                val encoded=SharingSnapshot.patch(vr ?: fr,group,values)
                out[feature]=JsonPrimitive(encoded?.jsonObject?.get("v")?.jsonPrimitive?.content.orEmpty())
            } else if(feature=="notifications_settings") {
                val allowed=group.all { allowed(it,profile,sourceProfile,respectDeviceSync) }
                (if(allowed) v else f)?.let { out[feature]=it }
            } else if(v is JsonObject || f is JsonObject) {
                val incoming=(v as? JsonObject).orEmpty(); val previous=(f as? JsonObject).orEmpty()
                val merged=if(preserveUnknown) previous.toMutableMap() else incoming.toMutableMap()
                for(key in incoming.keys+previous.keys) {
                    if(coreAllowed(feature,key,profile,sourceProfile,respectDeviceSync)) { if(key in incoming) merged[key]=incoming.getValue(key) else if(!preserveUnknown || group.any { it.key==key }) merged.remove(key) }
                    else { if(key in previous) merged[key]=previous.getValue(key) else merged.remove(key) }
                }
                out[feature]=JsonObject(merged)
            } else {
                val allowed=group.all { allowed(it,profile,sourceProfile,respectDeviceSync) }
                val value=if(allowed) v else f
                if(value==null) out.remove(feature) else out[feature]=value
            }
        }
        return JsonObject(out)
    }
    fun entry(field: SharingField,profile: Int,value: JsonElement?,identity:String?=null): JsonElement = buildJsonObject {
        put("t","str")
        put("v",buildJsonObject { put("version",1); identity?.let { put("profileIdentity",it) }; put("scope",SharingPolicy.current.scope(field,profile).name); put("value",value ?: JsonNull) }.toString())
    }
    data class Incoming(val field: SharingField,val profile: Int,val scope: SharingScope,val value: JsonElement?,val identity:String?=null,val shared:Boolean=false)

    /** Canonical backup fields are restored through the profile identity checks. */
    fun withoutRawMediaBackupDuplicates(data: JsonObject, canonical: Collection<Incoming>): JsonObject {
        val media = canonical.filter { it.field.requiresDeviceSyncOptIn }
        if (media.isEmpty()) return data
        return JsonObject(data.filterKeys { key ->
            val base = key.removeSuffix("_all").replace(suffix, "")
            val profile = if (key.endsWith("_all")) null
                else suffix.find(key)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            media.none { it.field.key == base && (it.scope == SharingScope.ALL_PROFILES || it.profile == profile) }
        })
    }

    private fun legacyMediaKey(wire: String): String? {
        if (!wire.startsWith(PREFIX + PLATFORM + "_")) return null
        val field = wire.substringAfter('/', "").takeIf { it.startsWith(LEGACY_WINDOWS_MENU) } ?: return null
        return legacyMediaKeys[field.removePrefix(LEGACY_WINDOWS_MENU)]
    }

    /** Legacy Windows menu entries can seed a verified personal slot in a deliberate backup. */
    data class LegacyMediaSeed(val profile: Int, val field: SharingField, val enabled: Boolean)

    fun legacyWindowsMediaBackup(
        data: JsonObject,
        roster: Map<Int, String>,
        canonical: Collection<Incoming>,
    ): List<LegacyMediaSeed> = data.mapNotNull { (wire, raw) ->
        val key = legacyMediaKey(wire) ?: return@mapNotNull null
        val profile = wire.substringAfter(PREFIX + PLATFORM + "_p", "").substringBefore('/').toIntOrNull()
            ?.takeIf { it in 1..20 } ?: return@mapNotNull null
        val identity = roster[profile]?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        val field = SharingCatalog.byId.getValue("live/$key")
        if (canonical.any { it.field == field && (it.profile == profile || it.scope == SharingScope.ALL_PROFILES) }) return@mapNotNull null
        val entry = runCatching { parseIncoming(field, profile, false, raw) }.getOrNull() ?: return@mapNotNull null
        if (entry.identity != identity || entry.scope != SharingScope.THIS_PROFILE) return@mapNotNull null
        val enabled = ((entry.value as? JsonObject)?.get("v") as? JsonPrimitive)?.booleanOrNull ?: return@mapNotNull null
        LegacyMediaSeed(profile, field, enabled)
    }

    /** Backups may set these choices deliberately. Automatic setup requires a scoped choice. */
    fun acceptsMediaSync(key: String): Boolean {
        if (legacyMediaKey(key) != null) return false
        val shared = isShared(key) || key.endsWith("_all")
        val bridged = bridge(key)
        val match = suffix.find(key)
        val field = mediaField(key) ?: return true
        if (!SharingPolicy.initialized) return false
        val profile = bridged?.second ?: match?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val rules = SharingPolicy.current
        return if (shared) rules.canSyncShared(field) else rules.canSync(field, profile)
    }

    private fun mediaField(key: String): SharingField? {
        val base = key.removeSuffix("_all").replace(suffix, "")
        return (bridge(key)?.first ?: SharingCatalog.byId["live/$base"])?.takeIf { it.requiresDeviceSyncOptIn }
    }

    fun preserveAbsentMediaChoice(key: String): Boolean = mediaField(key) != null

    fun incoming(key: String,entry: JsonElement,force:Boolean=false): Incoming? {
        val (field,profile)=bridge(key) ?: return null
        if(profile !in 1..20 || (if(force) field.ownerManaged || (field.owner=="live" && !field.profiled) else !field.canBridge) || (!force && !(if(isShared(key)) SharingPolicy.current.canSyncShared(field) else SharingPolicy.current.canSync(field,profile)))) return null
        return parseIncoming(field, profile, isShared(key), entry)
    }

    private fun parseIncoming(field: SharingField, profile: Int, shared: Boolean, entry: JsonElement): Incoming? {
        val outer=entry as? JsonObject ?: return null
        if(outer["t"]?.jsonPrimitive?.content!="str") return null
        val text=outer["v"]?.jsonPrimitive?.content ?: return null
        require(text.length<=4*1024*1024) { "Settings entry is too large." }
        val obj=Json.parseToJsonElement(text).jsonObject
        require(obj["version"]?.jsonPrimitive?.intOrNull==1)
        val scope=SharingScope.valueOf(obj.getValue("scope").jsonPrimitive.content)
        val value=obj["value"].takeUnless { it==JsonNull }
        require(value==null || SharingSnapshot.valid(value))
        if(value!=null && field.valueType!=null && field.path.isEmpty()) require(value.jsonObject["t"]?.jsonPrimitive?.content==field.valueType) { "Invalid settings value type." }
        require(!shared || field.profiled && scope==SharingScope.ALL_PROFILES)
        return Incoming(field,profile,scope,value,obj["profileIdentity"]?.jsonPrimitive?.content,shared)
    }
}
