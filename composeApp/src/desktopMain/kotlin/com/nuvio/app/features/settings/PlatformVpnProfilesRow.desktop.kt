package com.nuvio.app.features.settings

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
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
        title = tx(Res.string.wct_vpn_profiles),
        description = tx(Res.string.wct_import_and_back_up_wireguard_and_openvpn),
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
            choosingScope -> tx(Res.string.wct_playback_protection)
            editingLogin -> tx(Res.string.wct_openvpn_service_credentials)
            else -> editing?.name ?: tx(Res.string.wct_vpn_profiles)
        },
        message = when {
            choosingScope -> tx(Res.string.wct_the_selected_vpn_profile_starts_automati)
            editing == null -> tx(Res.string.wct_openvpn_2_is_selected_automatically_for)
            else -> null
        },
    ) {
        if (list.failed) Text(tx(Res.string.wct_windows_could_not_read_the_saved_vpn_pro))
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        diagnostic?.let { Text(it) }
        if (choosingScope) {
            val selected = list.profiles.firstOrNull { it.id == list.selected }
            val canEnable = selected?.protocol in supportedProtocols && !list.failed
            if (!canEnable) {
                Text(tx(Res.string.wct_select_a_vpn_profile_with_an_available_w))
            }
            val choices = listOf(ProtectionMode.OFF, ProtectionMode.HTTP_ONLY, ProtectionMode.HTTP_HTTPS)
            choices.forEach { target ->
                SettingsNavigationRow(
                    title = scopeLabel(target),
                    description = if (target == routing.mode && !routing.includeProviderData) tx(Res.string.wct_selected) else when (target) {
                        ProtectionMode.HTTP_ONLY -> tx(Res.string.wct_protect_http_media_requests_https_uses_y)
                        ProtectionMode.HTTP_HTTPS -> tx(Res.string.wct_protect_http_and_https_media_requests)
                        else -> tx(Res.string.wct_use_your_regular_connection)
                    },
                    isTablet = isTablet,
                    enabled = !busy && (target == ProtectionMode.OFF || canEnable),
                    onClick = {
                        run(tx(Res.string.wct_could_not_save_playback_protection)) {
                            withContext(Dispatchers.IO) { WindowsPlaybackVpn.setMode(target) }
                            choosingScope = false
                        }
                    },
                )
            }
            SettingsNavigationRow(
                title = tx(Res.string.wct_playback_playlists_and_guides),
                description = (if (routing.includeProviderData && !routing.includeAppWeb) tx(Res.string.wct_selected_2) + " " else "") +
                    tx(Res.string.wct_protect_both_http_and_https_for_playback) + " " +
                    tx(Res.string.wct_background_updates_can_start_the_vpn_oth),
                isTablet = isTablet,
                enabled = !busy && canEnable,
                onClick = {
                    run(tx(Res.string.wct_could_not_save_vpn_protection)) {
                        withContext(Dispatchers.IO) { WindowsPlaybackVpn.setMode(ProtectionMode.HTTP_HTTPS, providerData = true) }
                        choosingScope = false
                    }
                },
            )
            SettingsNavigationRow(
                title = tx(Res.string.wct_playback_and_app_web_requests),
                description = (if (routing.includeAppWeb) tx(Res.string.wct_selected_2) + " " else "") +
                    tx(Res.string.wct_adds_catalog_artwork_add_ons_account_syn) + " " +
                    tx(Res.string.wct_external_apps_network_shares_local_autom),
                isTablet = isTablet,
                enabled = !busy && canEnable,
                onClick = {
                    run(tx(Res.string.wct_could_not_save_vpn_protection)) {
                        withContext(Dispatchers.IO) {
                            WindowsPlaybackVpn.setMode(ProtectionMode.HTTP_HTTPS, providerData = true, appWeb = true)
                        }
                        choosingScope = false
                    }
                },
            )
            DialogButtons { DialogButton(tx(Res.string.wct_back), { choosingScope = false }, enabled = !busy) }
        } else if (editingLogin && editing != null) {
            var username by remember(editing.id) { mutableStateOf("") }
            var password by remember(editing.id) { mutableStateOf("") }
            OutlinedTextField(
                username, { username = it.take(1024) }, label = { Text(tx(Res.string.wct_service_username)) },
                singleLine = true, enabled = !busy,
            )
            OutlinedTextField(
                password, { password = it.take(1024) }, label = { Text(tx(Res.string.wct_service_password)) },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !busy,
            )
            DialogButtons {
                DialogButton(tx(Res.string.wct_back), { username = ""; password = ""; editingLogin = false }, enabled = !busy)
                DialogButton(tx(Res.string.wct_save_credentials), onClick = {
                    run(tx(Res.string.wct_could_not_save_the_openvpn_service_crede)) {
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
                title = tx(Res.string.wct_playback_protection),
                description = if (routing.includeAppWeb) tx(Res.string.wct_playback_and_app_web_requests) else if (routing.includeProviderData) tx(Res.string.wct_playback_playlists_and_guides) else scopeLabel(routing.mode),
                isTablet = isTablet,
                enabled = !busy,
                onClick = { choosingScope = true; message = null; diagnostic = null },
            )
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                list.profiles.forEach { item ->
                    val protocol = if (item.protocol == ProfileImport.Protocol.WIREGUARD) "WireGuard" else "OpenVPN"
                    SettingsNavigationRow(
                        title = item.name,
                        description = if (item.id == list.selected) tx(Res.string.wct_x_selected_for_this_profile, protocol) else protocol,
                        isTablet = isTablet,
                        enabled = !busy,
                        onClick = { chosen = item; message = null; diagnostic = null },
                    )
                }
            }
            DialogButtons {
                DialogButton(tx(Res.string.wct_close), dismiss, enabled = !busy)
                DialogButton(tx(Res.string.wct_import_profile), onClick = {
                    run(tx(Res.string.wct_could_not_import_this_vpn_configuration)) {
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
                Text(tx(Res.string.wct_remove_this_vpn_profile_from_your_saved))
                DialogButtons {
                    DialogButton(tx(Res.string.wct_keep_profile), { deleting = false }, enabled = !busy)
                    DialogButton(tx(Res.string.wct_remove), onClick = {
                        run(tx(Res.string.wct_could_not_remove_the_vpn_profile)) {
                            withContext(Dispatchers.IO) { WindowsVpnProfiles.remove(editing.id) }
                            chosen = null
                        }
                    }, style = DialogButtonStyle.Destructive, enabled = !busy)
                }
            } else {
                OutlinedTextField(name, { name = it.take(256) }, label = { Text(tx(Res.string.wct_profile_name)) }, singleLine = true, enabled = !busy)
                SettingsSwitchRow(tx(Res.string.wct_use_for_every_profile), checked = all, enabled = !busy, isTablet = isTablet) { all = it }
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
                            title = tx(Res.string.wct_openvpn_service_credentials),
                            description = tx(Res.string.wct_use_the_manual_connection_credentials_fr),
                            isTablet = isTablet,
                            enabled = !busy,
                            onClick = { editingLogin = true; message = null; diagnostic = null },
                        )
                    }
                }
                if (editing.protocol in supportedProtocols) {
                    SettingsNavigationRow(
                        title = tx(Res.string.wct_verify_vpn_profile),
                        description = tx(Res.string.wct_run_a_brief_connection_check_without_rou),
                        isTablet = isTablet,
                        enabled = !busy,
                        onClick = {
                            run(tx(Res.string.wct_vpn_verification_could_not_start_check_t)) {
                                val verified = withContext(Dispatchers.IO) {
                                    val config = WindowsVpnProfiles.configuration(editing.id)
                                    WindowsVpnRuntime.start(config, ProtectionMode.HTTP_HTTPS).use { it.probe() }
                                }
                                diagnostic = if (verified) tx(Res.string.wct_vpn_handshake_and_tunneled_connection_ve)
                                    else tx(Res.string.wct_the_profile_could_not_verify_a_tunneled)
                            }
                        },
                    )
                }
                DialogButtons {
                    DialogButton(tx(Res.string.wct_back), { chosen = null }, enabled = !busy)
                    DialogButton(tx(Res.string.wct_remove), { deleting = true }, style = DialogButtonStyle.Destructive, enabled = !busy)
                    DialogButton(tx(Res.string.wct_save_selection), onClick = {
                        run(tx(Res.string.wct_could_not_save_the_vpn_selection)) {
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
    ProtectionMode.OFF -> tx(Res.string.wct_off)
    ProtectionMode.HTTP_ONLY -> tx(Res.string.wct_http_only)
    ProtectionMode.HTTP_HTTPS -> tx(Res.string.wct_http_and_https)
    ProtectionMode.APP_WIDE -> tx(Res.string.wct_full_app)
}

private suspend fun chooseWindowsVpnFile(): Path? = suspendCancellableCoroutine { result ->
    SwingUtilities.invokeLater {
        if (!result.isActive) return@invokeLater
        val choice = runCatching {
            val picker = JFileChooser().apply {
                isAcceptAllFileFilterUsed = false
                fileFilter = FileNameExtensionFilter(tx(Res.string.wct_vpn_profiles_conf_ovpn), "conf", "ovpn")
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