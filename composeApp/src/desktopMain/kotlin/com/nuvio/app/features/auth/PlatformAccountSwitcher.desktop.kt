// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopMain/kotlin/com/nuvio/app/features/auth/PlatformAccountSwitcher.desktop.kt
package com.nuvio.app.features.auth

import com.nuvio.app.core.i18n.tx
import com.nuvio.app.features.livetv.record.LiveTvRecorder
import com.nuvio.app.features.livetv.record.RecordingMoves
import com.nuvio.app.core.ui.NuvioToastController
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.controller.ControllerFocusZone
import com.nuvio.app.controller.controllerFocusable
import com.nuvio.app.core.auth.DesktopAccountRelaunch
import com.nuvio.app.core.storage.DesktopAccounts
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.SavedDesktopAccount
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun PlatformAccountSwitcher(modifier: Modifier, signingIn: Boolean) {
    DesktopAccountSwitcher(modifier, signingIn = signingIn)
}

@Composable
internal actual fun PlatformProfilePickerAccountSwitcher(modifier: Modifier, enabled: Boolean) {
    DesktopAccountSwitcher(modifier, profilePicker = true, enabled = enabled)
}

@Composable
private fun DesktopAccountSwitcher(
    modifier: Modifier,
    signingIn: Boolean = false,
    profilePicker: Boolean = false,
    enabled: Boolean = true,
) {
    val accounts = DesktopStorage.accounts
    val index by accounts.state.collectAsState()
    val restarting by DesktopAccountRelaunch.requested.collectAsState()
    var showMenu by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val currentAccount = index.accounts.firstOrNull { it.id == accounts.currentId }
    val showList = index.accounts.any { it.id != accounts.currentId } || (profilePicker && currentAccount != null)
    if (signingIn && !showList) return
    val canChange = enabled && !restarting
    val action = stringResource(if (showList) Res.string.desktop_account_switch else Res.string.desktop_account_add_another)
    val label = if (profilePicker && currentAccount != null) {
        stringResource(Res.string.desktop_account_signed_in_action, savedAccountLabel(currentAccount), action)
    } else {
        action
    }

    fun changeAccount(change: () -> Unit) {
        showMenu = false
        if (LiveTvRecorder.writerCount.value > 0 || LiveTvRecorder.recordings.value.any { it.isRecording } ||
            RecordingMoves.state.value.active) {
            NuvioToastController.show(tx(Res.string.wct_finish_recording_or_moving_files_before))
            return
        }
        failed = runCatching(change).isFailure
    }

    Box(modifier) {
        TextButton(
            enabled = canChange,
            onClick = {
                if (showList) showMenu = true else changeAccount { accounts.addAndRelaunch() }
            },
        ) {
            if (profilePicker) {
                Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text(label)
            }
        }
        DropdownMenu(expanded = showMenu && canChange, onDismissRequest = { showMenu = false }) {
            for (account in index.accounts) {
                val current = account.id == accounts.currentId
                val accountLabel = savedAccountLabel(account)
                DropdownMenuItem(
                    text = { Text(if (current) stringResource(Res.string.desktop_account_current, accountLabel) else accountLabel) },
                    enabled = !current && canChange,
                    onClick = { changeAccount { accounts.switchAndRelaunch(account.id) } },
                )
            }
            if (!signingIn) {
                DropdownMenuItem(
                    text = {
                        Text(stringResource(if (profilePicker) Res.string.desktop_account_add_another else Res.string.desktop_account_add))
                    },
                    enabled = canChange,
                    onClick = { changeAccount { accounts.addAndRelaunch() } },
                )
            }
        }
    }
    if (failed) AccountSwitchError(modifier)
}

@Composable
internal actual fun PlatformSidebarAccountSwitcher() {
    val accounts = DesktopStorage.accounts
    val index by accounts.state.collectAsState()
    val restarting by DesktopAccountRelaunch.requested.collectAsState()
    var failed by remember { mutableStateOf(false) }
    val tokens = MaterialTheme.nuvio

    fun changeAccount(change: () -> Unit) {
        if (LiveTvRecorder.writerCount.value > 0 || LiveTvRecorder.recordings.value.any { it.isRecording } ||
            RecordingMoves.state.value.active) {
            NuvioToastController.show(tx(Res.string.wct_finish_recording_or_moving_files_before))
            return
        }
        failed = runCatching(change).isFailure
    }

    val current = index.accounts.firstOrNull { it.id == accounts.currentId }
    val others = index.accounts.filter { it.id != accounts.currentId }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            color = tokens.colors.borderDefault,
        )
        Text(
            text = stringResource(Res.string.desktop_account_section),
            modifier = Modifier.padding(horizontal = 8.dp),
            style = MaterialTheme.typography.labelSmall,
            color = tokens.colors.textMuted,
        )
        if (current != null) {
            SidebarAccountRow(
                id = "sidebar_account_current",
                fullLabel = savedAccountLabel(current),
                shortLabel = shortAccountLabel(current),
                isCurrent = true,
                enabled = false,
                onClick = {},
            )
        }
        for (account in others) {
            SidebarAccountRow(
                id = "sidebar_account_${account.id}",
                fullLabel = savedAccountLabel(account),
                shortLabel = shortAccountLabel(account),
                isCurrent = false,
                enabled = !restarting,
                onClick = { changeAccount { accounts.switchAndRelaunch(account.id) } },
            )
        }
        SidebarAccountRow(
            id = "sidebar_account_add",
            fullLabel = null,
            shortLabel = stringResource(Res.string.desktop_account_add),
            isCurrent = false,
            isAdd = true,
            enabled = !restarting,
            onClick = { changeAccount { accounts.addAndRelaunch() } },
        )
        if (failed) AccountSwitchError(Modifier.padding(horizontal = 8.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SidebarAccountRow(
    id: String,
    fullLabel: String?,
    shortLabel: String,
    isCurrent: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    isAdd: Boolean = false,
) {
    val tokens = MaterialTheme.nuvio
    val row: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(tokens.shapes.compactCard)
                .background(if (isCurrent) tokens.colors.overlaySelected else Color.Transparent)
                .then(
                    if (isCurrent) {
                        Modifier
                    } else {
                        Modifier
                            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                            .controllerFocusable(
                                id = id,
                                zone = ControllerFocusZone.Overlay,
                                groupKey = "profile_switcher",
                                enabled = enabled,
                                selectLabel = fullLabel ?: shortLabel,
                                onSelect = onClick,
                            )
                    },
                )
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(tokens.colors.surfaceCard)
                    .then(
                        if (isCurrent) Modifier.border(1.5.dp, tokens.colors.borderSelected, CircleShape) else Modifier,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (isAdd) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = tokens.colors.textMuted,
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Text(
                        text = shortLabel.take(1).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isCurrent) tokens.colors.textPrimary else tokens.colors.textMuted,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = shortLabel,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    isCurrent -> tokens.colors.textPrimary
                    enabled -> tokens.colors.textMuted
                    else -> tokens.colors.textMuted.copy(alpha = 0.5f)
                },
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (fullLabel == null) {
        row()
    } else {
        TooltipArea(
            tooltip = {
                Surface(shape = tokens.shapes.compactCard, color = tokens.colors.surfaceCard, shadowElevation = 4.dp) {
                    Text(
                        text = if (isCurrent) stringResource(Res.string.desktop_account_current, fullLabel) else fullLabel,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.colors.textPrimary,
                    )
                }
            },
            delayMillis = 400,
        ) { row() }
    }
}

private fun shortAccountLabel(account: SavedDesktopAccount): String =
    account.email?.substringBefore('@')?.ifBlank { null } ?: account.userId.take(8)

@Composable
private fun savedAccountLabel(account: SavedDesktopAccount): String =
    account.email ?: stringResource(Res.string.desktop_account_no_email, account.userId)

@Composable
private fun AccountSwitchError(modifier: Modifier) {
    Text(
        text = stringResource(Res.string.desktop_account_switch_failed),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = modifier,
    )
}

private fun DesktopAccounts.switchAndRelaunch(id: String) = switchTo(id) { DesktopAccountRelaunch.request() }

private fun DesktopAccounts.addAndRelaunch() = add { DesktopAccountRelaunch.request() }
