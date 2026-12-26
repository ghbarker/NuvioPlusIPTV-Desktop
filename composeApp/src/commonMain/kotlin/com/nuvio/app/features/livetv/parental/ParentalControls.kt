package com.nuvio.app.features.livetv.parental

import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.model.ChannelGroup
import com.nuvio.app.features.livetv.model.ChannelPlacement
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvSettings
import com.nuvio.app.features.livetv.model.LiveUserState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

/**
 * Parental controls: groups (and On Demand categories, under "vod:<uid>") that need the PIN.
 * Adult groups can be locked automatically by name. Once unlocked with the PIN, a group stays
 * open until the app is closed, the profile or the PIN changes, or the group is locked again. The PIN and the locked groups live in Live TV's preferences
 * under the TV app's keys ("parental_pin", "lock_adult_content", "locked_groups").
 */
internal object ParentalControls {
    /** Bump when classification rules change: cached genre/adult derivations are replayed. */
    const val ADULT_RULE_VERSION = 1
    /** Unlocked by the PIN on Tidy View's Adult folder; also opens adult-named On Demand groups. */
    const val ADULT_ON_DEMAND = "vod:__adult"
    private val ADULT = Regex(
        """(?i)(\bxxx\b|\badults?\b|\bporn|\b18\s*\+|\+\s*18\b|\berotic|\bplayboy\b|\bhustler\b|\bbrazzers\b|\bredlight\b|\bsexy?\b|\bnsfw\b)"""
    )

    private val _unlocked = MutableStateFlow<Set<String>>(emptySet())
    /** Group ids unlocked with the PIN since the app started. */
    val unlocked: StateFlow<Set<String>> = _unlocked.asStateFlow()

    // These describe ordinary programmes/genres, rather than explicit adult content.
    private val NOT_ADULT = Regex(
        """(?i)\b(adults?\s*[-:|/]?\s*(animations?|animated|anime|cartoons?|toons?|swim|comed(y|ies)|dramas?|education|contemporary|fiction)""" +
            """|(animations?|animated|anime|cartoons?|toons?)\s*[-:|/(\[]*\s*(for\s+)?adults?|(young|new)\s+adults?)\b"""
    )
    fun isAdult(name: String): Boolean = ADULT.containsMatchIn(NOT_ADULT.replace(name, " "))

    private val ADULT_TITLE = Regex(
        """(?i)(\bxxx\b|\bporn|\[\s*18\s*\+\s*]|\(\s*18\s*\+\s*\)|\berotic|\bnsfw\b|\bbrazzers\b|\bhustler\b|\bplayboy\b)"""
    )
    /** A trusted regular-title identity suppresses a name hint, never an explicit adult genre. */
    fun isAdultTitle(name: String, genre: String?, known: Boolean = false): Boolean =
        (!known && ADULT_TITLE.containsMatchIn(name)) || (!genre.isNullOrBlank() && isAdult(genre))

    /** Adult channels (by their name or their group's name) never show in Recently watched or search. */
    fun isAdultChannel(ch: LiveChannel): Boolean = isAdult(ch.group) || isAdult(ch.name)

    fun enabled(s: LiveTvSettings = LiveTvPreferences.currentSettings()): Boolean = s.parentalPin.length >= 4

    /** Whether [id] (named [name]) needs the PIN right now. */
    fun isLocked(id: String, name: String, s: LiveTvSettings, lockedIds: Set<String>): Boolean {
        if (!enabled(s) || id in _unlocked.value) return false
        return id in lockedIds || (s.lockAdultContent && isAdultGroup(id, name) && !(id.startsWith("vod:") && ADULT_ON_DEMAND in _unlocked.value))
    }

    /**
     * Adult by the name shown, or by the provider's own name: a playlist group's id holds it
     * ("playlist::name" with several playlists), and it stays when the group is renamed.
     */
    fun isAdultGroup(id: String, name: String): Boolean = isAdult(name) ||
        (!id.startsWith("vod:") && !id.startsWith(ChannelGroup.CUSTOM_PREFIX) && isAdult(id.substringAfter("::")))

    /**
     * Whether renaming a group of yours from [oldName] to [newName] would drop a lock it has only
     * for its name, so it needs one of its own. A group opened with the PIN still needs it.
     * (A playlist group stays adult by the provider's name, see [isAdultGroup].)
     */
    fun renameNeedsOwnLock(oldName: String, newName: String?, s: LiveTvSettings, lockedByChoice: Boolean): Boolean =
        enabled(s) && s.lockAdultContent && !lockedByChoice &&
            !newName.isNullOrBlank() && isAdult(oldName) && !isAdult(newName)

    /** Whether [channel]'s playlist group, or the group of yours this copy of it sits in, needs the PIN. */
    fun channelNeedsPin(channel: LiveChannel, s: LiveTvSettings, user: LiveUserState): Boolean {
        if (isLocked(channel.groupId, channel.group, s, user.lockedGroups)) return true
        val spot = ChannelPlacement.groupOf(channel.key) ?: return false
        return isLocked(spot, user.customGroups.firstOrNull { it.id == spot }?.name.orEmpty(), s, user.lockedGroups)
    }

    /** Whether the channel's group needs the PIN right now (the current settings). */
    fun isLocked(ch: LiveChannel): Boolean =
        isLocked(ch.groupId, ch.group, LiveTvPreferences.currentSettings(), LiveTvPreferences.currentUserState().lockedGroups)

    /** Whether the group is locked by choice (not by the adult-name rule), for the settings list. */
    fun isLockedByChoice(id: String): Boolean = id in LiveTvPreferences.currentUserState().lockedGroups

    /** True (and the group stays open) if [pin] is right. */
    fun unlock(id: String, pin: String, s: LiveTvSettings = LiveTvPreferences.currentSettings()): Boolean {
        if (pin.trim() != s.parentalPin) return false
        _unlocked.value = _unlocked.value + id
        return true
    }

    /** Locks [id] again, if it was opened with the PIN. */
    fun relock(id: String) { _unlocked.value = _unlocked.value - id }

    /** Locks everything opened with the PIN again (the profile or the PIN changed). */
    fun relock() {
        _unlocked.value = emptySet()
        _loginsUnlocked.value = false
        _recordingsUnlocked.value = false
    }

    /** [relock] each time [keys] changes, but not for its first value. */
    suspend fun relockOnChange(keys: Flow<Any>) {
        keys.distinctUntilChanged().drop(1).collect { relock() }
    }

    // Recordings held back by the lock, all shown once the PIN is entered on the Recordings page.
    private val _recordingsUnlocked = MutableStateFlow(false)
    val recordingsUnlocked: StateFlow<Boolean> = _recordingsUnlocked.asStateFlow()

    /** True (and recordings stay open) if [pin] is right. */
    fun unlockRecordings(pin: String, s: LiveTvSettings = LiveTvPreferences.currentSettings()): Boolean {
        if (!checkPin(pin, s)) return false
        _recordingsUnlocked.value = true
        return true
    }

    // Playlist logins (server, username, password, playlist and guide links, backup files) behind
    // the PIN. Off unless the user turns it on ("lock_logins", the TV app's key); once the PIN is
    // entered they stay open until the app is closed, like locked groups.
    private val _loginsUnlocked = MutableStateFlow(false)

    /** Whether showing or handing out playlist logins needs the PIN right now. */
    fun loginsLocked(s: LiveTvSettings = LiveTvPreferences.currentSettings()): Boolean =
        enabled(s) && s.lockLogins && !_loginsUnlocked.value

    /** Whether passwords should show as dots (the lock is on, even once opened). */
    fun hideLogins(s: LiveTvSettings = LiveTvPreferences.currentSettings()): Boolean = enabled(s) && s.lockLogins

    /** True (and logins stay open) if [pin] is right. */
    fun unlockLogins(pin: String, s: LiveTvSettings = LiveTvPreferences.currentSettings()): Boolean {
        if (!checkPin(pin, s)) return false
        _loginsUnlocked.value = true
        return true
    }

    fun checkPin(pin: String, s: LiveTvSettings = LiveTvPreferences.currentSettings()): Boolean = pin.trim() == s.parentalPin

    /** Sets (or, with "", removes) the PIN. Everything unlocked locks again. */
    fun setPin(pin: String) {
        LiveTvPreferences.updateSettings { it.copy(parentalPin = pin.trim()) }
        relock()
    }
}
