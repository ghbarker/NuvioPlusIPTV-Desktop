package com.nuvio.app.features.player.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.livetv.model.DrmInfo
import com.nuvio.app.features.player.PlayerControlsAction
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

/** Opt-in protected media only. The caller must deny any playback VPN ticket first. */
@Composable
internal fun WindowsProtectedPlayerSurface(
    sourceUrl: String,
    sourceHeaders: Map<String, String>,
    drm: DrmInfo,
    sourceAvailable: Boolean,
    modifier: Modifier,
    playWhenReady: Boolean,
    initialPositionMs: Long?,
    initialPositionRequestKey: String?,
    onPlayerControlsAction: (PlayerControlsAction) -> Boolean,
    onInitialPositionHandled: (String, Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
    mayOpen: () -> Boolean,
) {
    val activeRoute by rememberUpdatedState(mayOpen)
    val action by rememberUpdatedState(onPlayerControlsAction)
    val positionHandled by rememberUpdatedState(onInitialPositionHandled)
    val readyCallback by rememberUpdatedState(onControllerReady)
    val snapshot by rememberUpdatedState(onSnapshot)
    val error by rememberUpdatedState(onError)
    val host = remember(sourceUrl, sourceHeaders, drm, sourceAvailable) { NativePlayerHost() }
    var hwnd by remember(host) { mutableStateOf(0L) }
    val profileDirectory = remember(host) { AtomicReference<Path?>() }
    val controller = remember(host) {
        WindowsProtectedPlayerController(
            initialPositionMs = initialPositionMs ?: 0L,
            playAtStart = playWhenReady,
            onAction = { action(it) },
            onSnapshot = { if (activeRoute()) snapshot(it) },
            onPositionHandled = { handled -> initialPositionRequestKey?.let { if (activeRoute()) positionHandled(it, handled) } },
            onError = { if (activeRoute()) error(it) },
            onClosed = { profileDirectory.getAndSet(null)?.let(::deleteProtectedProfile) },
        )
    }

    DisposableEffect(host) {
        host.onFirstFullSizePaint = {
            hwnd = runCatching { AwtNativeViewResolver.resolveNativeViewPointer(host) }.getOrDefault(0L)
        }
        host.onDisplayableChanged = { displayable -> if (!displayable) hwnd = 0L }
        onDispose {
            host.onFirstFullSizePaint = null
            host.onDisplayableChanged = null
            SwingUtilities.invokeLater { controller.close() }
        }
    }

    LaunchedEffect(host, sourceAvailable, hwnd) {
        if (!sourceAvailable || hwnd == 0L || !activeRoute()) return@LaunchedEffect
        var local: WindowsProtectedPlaybackTransport? = null
        var connected = false
        try {
            withContext(Dispatchers.IO) {
                val root = Files.createDirectories(DesktopStorage.cacheDir.resolve("protected-player"))
                profileDirectory.set(Files.createTempDirectory(root, "session-"))
                local = WindowsProtectedPlaybackTransport.open(sourceUrl, sourceHeaders, drm, mayOpen = { activeRoute() })
            }
            withContext(Dispatchers.Swing) {
                val profile = checkNotNull(profileDirectory.get())
                val relay = checkNotNull(local)
                if (!activeRoute() || !host.isDisplayable) return@withContext
                connected = controller.connect(hwnd, relay.pageUrl, profile.toString())
                if (connected) readyCallback(controller) else error("The Windows protected player could not be initialized.")
            }
            if (connected) awaitCancellation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (activeRoute()) error("The Windows protected player could not open this source.")
        } finally {
            // Revoke network access first. The native control then closes without using any
            // browser profile or retaining a provider license beyond this playback session.
            withContext(NonCancellable + Dispatchers.IO) { local?.close() }
            withContext(NonCancellable + Dispatchers.Swing) { controller.close() }
            if (!connected) profileDirectory.getAndSet(null)?.let(::deleteProtectedProfile)
        }
    }

    LaunchedEffect(controller, playWhenReady) {
        withContext(Dispatchers.Swing) { if (playWhenReady) controller.play() else controller.pause() }
    }
    key(host) { SwingPanel(factory = { host }, modifier = modifier) }
}

private val protectedProfileCleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private fun deleteProtectedProfile(directory: Path) {
    val root = DesktopStorage.cacheDir.resolve("protected-player").toAbsolutePath().normalize()
    val target = directory.toAbsolutePath().normalize()
    if (target.parent != root || !target.fileName.toString().startsWith("session-")) return
    protectedProfileCleanup.launch {
        repeat(5) {
            if (runCatching {
                    if (!Files.exists(target)) return@runCatching
                    Files.walk(target).use { paths ->
                        paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
                    }
                }.isSuccess
            ) return@launch
            delay(700)
        }
    }
}
