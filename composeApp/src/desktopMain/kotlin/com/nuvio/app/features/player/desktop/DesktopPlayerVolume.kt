package com.nuvio.app.features.player.desktop

internal const val DESKTOP_PLAYER_MAX_VOLUME_LEVEL = 2f

internal fun Float.coerceDesktopPlayerVolumeLevel(): Float =
    coerceIn(0f, DESKTOP_PLAYER_MAX_VOLUME_LEVEL)

internal fun desktopOutputVolume(level: Float, gainDb: Int): Float =
    // mpv's loudness is its volume cubed, so a change of [gainDb] is a third as large a step of the volume.
    (level * Math.pow(10.0, gainDb.coerceIn(-12, 6) / 60.0).toFloat()).coerceDesktopPlayerVolumeLevel()

internal fun resolveDesktopPlayerVolumeLevel(
    requestedLevel: Float?,
    currentLevel: Float?,
    rememberedLevel: Float,
): Float =
    (requestedLevel ?: currentLevel ?: rememberedLevel).coerceDesktopPlayerVolumeLevel()
