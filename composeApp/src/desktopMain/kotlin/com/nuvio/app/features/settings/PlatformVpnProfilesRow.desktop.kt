package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.vpn.WindowsOpenVpnProfile
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.app.features.vpn.WindowsVpnProfile
import com.nuvio.app.features.vpn.WindowsVpnProfiles
import com.nuvio.app.features.vpn.WindowsVpnRuntime
import com.nuvio.vpn.core.ProtectionMode
import com.nuvio.vpn.core.ProfileImport
import java.awt.Frame
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@Composable
internal actual fun PlatformVpnProfilesRow(isTablet: Boolean) {
    var open by remember { mutableStateOf(false) }
    SettingsGroupDivider(isTablet = isTablet)
    SettingsNavigationRow(
        title = "VPN profiles",
        description = "Import and back up WireGuard and OpenVPN profiles",
        icon = Icons.Default.VpnKey,
        isTablet = isTablet,
        onClick = { open = true },
    )
    if (open) WindowsVpnProfilesDialog(isTablet) { open = false }
}

private data class WindowsVpnList(
    val profiles: List<WindowsVpnProfile> = emptyList(),
    val selected: String? = null,
    val failed: Boolean = false,
)

@Composable
private fun WindowsVpnProfilesDialog(isTablet: Boolean, dismiss: () -> Unit) {
    val revision by WindowsVpnProfiles.revision.collectAsState()
    val routing by WindowsPlaybackVpn.changes.collectAsState()
    val supportedProtocols = remember {
        ProfileImport.Protocol.entries.filter { WindowsVpnRuntime.bundledExecutable(it) != null }.toSet()
    }
    val profileState by ProfileRepository.state.collectAsState()
    val profile = profileState.activeProfile?.profileIndex ?: ProfileRepository.activeProfileId
    val list by produceState(WindowsVpnList(), revision, profile) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                WindowsVpnList(WindowsVpnProfiles.list(), WindowsVpnProfiles.preferences(profile).selectedProfileId)
            }.getOrElse { WindowsVpnList(failed = true) }
        }
    }
    var chosen by remember { mutableStateOf<WindowsVpnProfile?>(null) }
    var choosingScope by remember { mutableStateOf(false) }
    var editingLogin by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var diagnostic by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun run(failure: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        diagnostic = null
        scope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message = failure }
            finally { busy = false }
        }
    }

    val editing = chosen
    DialogSurface(
        onDismissRequest = {
            if (!busy) when {
                choosingScope -> choosingScope = false
                editingLogin -> editingLogin = false
                editing != null -> chosen = null
                else -> dismiss()
            }
        },
        title = when {
            choosingScope -> "Playback protection"
            editingLogin -> "OpenVPN service credentials"
            else -> editing?.name ?: "VPN profiles"
        },
        message = when {
            choosingScope -> "The selected VPN profile starts automatically for supported streams in the built-in player."
            editing == null -> "OpenVPN 2 is selected automatically for supported UDP fragment profiles. Protection is set on this device."
            else -> null
        },
    ) {
        if (list.failed) Text("Windows could not read the saved VPN profiles. Restore a valid setup backup to recover them.")
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        diagnostic?.let { Text(it) }
        if (choosingScope) {
            val selected = list.profiles.firstOrNull { it.id == list.selected }
            val canEnable = selected?.protocol in supportedProtocols && !list.failed
            if (!canEnable) {
                Text("Select a VPN profile with an available Windows engine.")
            }
            val choices = listOf(ProtectionMode.OFF, ProtectionMode.HTTP_ONLY, ProtectionMode.HTTP_HTTPS)
            choices.forEach { target ->
                SettingsNavigationRow(
                    title = scopeLabel(target),
                    description = if (target == routing.mode && !routing.includeProviderData) "Selected" else when (target) {
                        ProtectionMode.HTTP_ONLY -> "Protect HTTP media requests. HTTPS uses your regular connection."
                        ProtectionMode.HTTP_HTTPS -> "Protect HTTP and HTTPS media requests."
                        else -> "Use your regular connection."
                    },
                    isTablet = isTablet,
                    enabled = !busy && (target == ProtectionMode.OFF || canEnable),
                    onClick = {
                        run("Could not save playback protection.") {
                            withContext(Dispatchers.IO) { WindowsPlaybackVpn.setMode(target) }
                            choosingScope = false
                        }
                    },
                )
            }
            SettingsNavigationRow(
                title = "Playback, playlists and guides",
                description = (if (routing.includeProviderData && !routing.includeAppWeb) "Selected. " else "") +
                    "Protect both HTTP and HTTPS for playback, playlist and guide updates, Xtream and Stalker. " +
                    "Background updates can start the VPN. Other apps and account traffic are unaffected.",
                isTablet = isTablet,
                enabled = !busy && canEnable,
                onClick = {
                    run("Could not save VPN protection.") {
                        withContext(Dispatchers.IO) { WindowsPlaybackVpn.setMode(ProtectionMode.HTTP_HTTPS, providerData = true) }
                        choosingScope = false
                    }
                },
            )
            SettingsNavigationRow(
                title = "Playback and app web requests",
                description = (if (routing.includeAppWeb) "Selected. " else "") +
                    "Adds catalog, artwork, add-ons, account, sync and downloads to playlist and playback protection. " +
                    "External apps, network shares, local automations and embedded browsers are outside this scope.",
                isTablet = isTablet,
                enabled = !busy && canEnable,
                onClick = {
                    run("Could not save VPN protection.") {
                        withContext(Dispatchers.IO) {
                            WindowsPlaybackVpn.setMode(ProtectionMode.HTTP_HTTPS, providerData = true, appWeb = true)
                        }
                        choosingScope = false
                    }
                },
            )
            DialogButtons { DialogButton("Back", { choosingScope = false }, enabled = !busy) }
        } else if (editingLogin && editing != null) {
            var username by remember(editing.id) { mutableStateOf("") }
            var password by remember(editing.id) { mutableStateOf("") }
            OutlinedTextField(
                username, { username = it.take(1024) }, label = { Text("Service username") },
                singleLine = true, enabled = !busy,
            )
            OutlinedTextField(
                password, { password = it.take(1024) }, label = { Text("Service password") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !busy,
            )
            DialogButtons {
                DialogButton("Back", { username = ""; password = ""; editingLogin = false }, enabled = !busy)
                DialogButton("Save credentials", onClick = {
                    run("Could not save the OpenVPN service credentials.") {
                        withContext(Dispatchers.IO) {
                            check(profile == ProfileRepository.activeProfileId)
                            WindowsVpnProfiles.saveOpenVpnCredentials(editing.id, username, password)
                        }
                        username = ""
                        password = ""
                        editingLogin = false
                    }
                }, style = DialogButtonStyle.Primary, enabled = !busy && username.isNotBlank() && password.isNotBlank())
            }
        } else if (editing == null) {
            SettingsNavigationRow(
                title = "Playback protection",
                description = if (routing.includeAppWeb) "Playback and app web requests" else if (routing.includeProviderData) "Playback, playlists and guides" else scopeLabel(routing.mode),
                isTablet = isTablet,
                enabled = !busy,
                onClick = { choosingScope = true; message = null; diagnostic = null },
            )
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                list.profiles.forEach { item ->
                    val protocol = if (item.protocol == ProfileImport.Protocol.WIREGUARD) "WireGuard" else "OpenVPN"
                    SettingsNavigationRow(
                        title = item.name,
                        description = if (item.id == list.selected) "$protocol · Selected for this profile" else protocol,
                        isTablet = isTablet,
                        enabled = !busy,
                        onClick = { chosen = item; message = null; diagnostic = null },
                    )
                }
            }
            DialogButtons {
                DialogButton("Close", dismiss, enabled = !busy)
                DialogButton("Import profile", onClick = {
                    run("Could not import this VPN configuration. Choose a valid .conf or .ovpn file.") {
                        val path = chooseWindowsVpnFile() ?: return@run
                        val type = if (path.fileName.toString().endsWith(".ovpn", ignoreCase = true))
                            ProfileImport.Protocol.OPENVPN else ProfileImport.Protocol.WIREGUARD
                        withContext(Dispatchers.IO) {
                            Files.newInputStream(path).use {
                                WindowsVpnProfiles.importProfile(path.fileName.toString().substringBeforeLast('.'), type, it)
                            }
                        }
                    }
                }, style = DialogButtonStyle.Primary, enabled = !busy && !list.failed)
            }
        } else {
            var name by remember(editing.id) { mutableStateOf(editing.name) }
            var all by remember(editing.id) { mutableStateOf(true) }
            var deleting by remember(editing.id) { mutableStateOf(false) }
            if (deleting) {
                Text("Remove this VPN profile from your saved setup? Profiles that use it will have no VPN selected.")
                DialogButtons {
                    DialogButton("Keep profile", { deleting = false }, enabled = !busy)
                    DialogButton("Remove", onClick = {
                        run("Could not remove the VPN profile.") {
                            withContext(Dispatchers.IO) { WindowsVpnProfiles.remove(editing.id) }
                            chosen = null
                        }
                    }, style = DialogButtonStyle.Destructive, enabled = !busy)
                }
            } else {
                OutlinedTextField(name, { name = it.take(256) }, label = { Text("Profile name") }, singleLine = true, enabled = !busy)
                SettingsSwitchRow("Use for every profile", checked = all, enabled = !busy, isTablet = isTablet) { all = it }
                if (editing.protocol == ProfileImport.Protocol.OPENVPN) {
                    val serviceLogin by produceState(false, editing.id, revision) {
                        value = withContext(Dispatchers.IO) {
                            runCatching {
                                WindowsOpenVpnProfile.parse(WindowsVpnProfiles.configuration(editing.id).contents).supportsCredentials
                            }.getOrDefault(false)
                        }
                    }
                    if (serviceLogin) {
                        SettingsNavigationRow(
                            title = "OpenVPN service credentials",
                            description = "Use the manual connection credentials from your VPN provider.",
                            isTablet = isTablet,
                            enabled = !busy,
                            onClick = { editingLogin = true; message = null; diagnostic = null },
                        )
                    }
                }
                if (editing.protocol in supportedProtocols) {
                    SettingsNavigationRow(
                        title = "Verify VPN profile",
                        description = "Run a brief connection check without routing playback.",
                        isTablet = isTablet,
                        enabled = !busy,
                        onClick = {
                            run("VPN verification could not start. Check the profile and service credentials.") {
                                val verified = withContext(Dispatchers.IO) {
                                    val config = WindowsVpnProfiles.configuration(editing.id)
                                    WindowsVpnRuntime.start(config, ProtectionMode.HTTP_HTTPS).use { it.probe() }
                                }
                                diagnostic = if (verified) "VPN handshake and tunneled connection verified."
                                    else "The profile could not verify a tunneled connection."
                            }
                        },
                    )
                }
                DialogButtons {
                    DialogButton("Back", { chosen = null }, enabled = !busy)
                    DialogButton("Remove", { deleting = true }, style = DialogButtonStyle.Destructive, enabled = !busy)
                    DialogButton("Save selection", onClick = {
                        run("Could not save the VPN selection.") {
                            withContext(Dispatchers.IO) {
                                check(profile == ProfileRepository.activeProfileId)
                                WindowsVpnProfiles.saveSelection(editing.id, name, profile, all)
                            }
                            chosen = null
                        }
                    }, style = DialogButtonStyle.Primary, enabled = !busy && name.isNotBlank())
                }
            }
        }
    }
}

private fun scopeLabel(mode: ProtectionMode): String = when (mode) {
    ProtectionMode.OFF -> "Off"
    ProtectionMode.HTTP_ONLY -> "HTTP only"
    ProtectionMode.HTTP_HTTPS -> "HTTP and HTTPS"
    ProtectionMode.APP_WIDE -> "Full app"
}

private suspend fun chooseWindowsVpnFile(): Path? = suspendCancellableCoroutine { result ->
    SwingUtilities.invokeLater {
        if (!result.isActive) return@invokeLater
        val choice = runCatching {
            val picker = JFileChooser().apply {
                isAcceptAllFileFilterUsed = false
                fileFilter = FileNameExtensionFilter("VPN profiles (*.conf, *.ovpn)", "conf", "ovpn")
            }
            val owner = Frame.getFrames().firstOrNull { it.isActive }
            if (picker.showOpenDialog(owner) != JFileChooser.APPROVE_OPTION) return@runCatching null
            picker.selectedFile.toPath().takeIf {
                val name = it.fileName.toString()
                name.endsWith(".conf", true) || name.endsWith(".ovpn", true)
            }
        }
        if (result.isActive) result.resumeWith(choice)
    }
}