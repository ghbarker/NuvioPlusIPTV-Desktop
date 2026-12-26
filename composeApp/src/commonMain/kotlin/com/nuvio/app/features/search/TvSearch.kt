/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.search

import com.nuvio.app.core.i18n.tx
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.*
import com.nuvio.app.features.livetv.ui.LiveTvSearchSource
import org.jetbrains.compose.resources.stringResource
import nuvio.composeapp.generated.resources.*

@Composable
internal fun TvSearchInput(
    text: String, change: (String) -> Unit, focus: FocusRequester, focusChanged: (Boolean) -> Unit,
    sources: List<LiveTvSearchSource>, selected: LiveTvSearchSource?, choose: (LiveTvSearchSource?) -> Unit
) {
    val manager = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            TvSectionTitle(stringResource(Res.string.compose_nav_search))
            OutlinedTextField(value = text, onValueChange = change,
                modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged { focusChanged(it.isFocused) },
                singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content), shape = RoundedCornerShape(24.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                placeholder = { Text(stringResource(Res.string.compose_search_placeholder), maxLines = 1) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    SearchHistoryRepository.recordSearch(text)
                    manager.moveFocus(FocusDirection.Down)
                }))
            if (text.isNotEmpty()) IconButton(onClick = { change(""); focus.requestFocus() }) {
                Icon(Icons.Outlined.Close, stringResource(Res.string.compose_search_clear), tint = MaterialTheme.colorScheme.onBackground)
            }
        }
        if (text.isNotBlank() && sources.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvChoice(tx(Res.string.wct_all), selected == null, first = true) { choose(null) }
                sources.forEach { source ->
                    val label = when (source) {
                        LiveTvSearchSource.LIVE -> tx(Res.string.wct_live_tv)
                        LiveTvSearchSource.CATALOG -> tx(Res.string.wct_catalogs)
                        LiveTvSearchSource.ON_DEMAND -> stringResource(Res.string.livetv_section_on_demand)
                    }
                    TvChoice(label, selected == source, last = source == sources.last()) { choose(source) }
                }
            }
        }
    }
}

@Composable
internal fun TvRecentSearches(
    recent: List<String>, select: (String) -> Unit, remove: (String) -> Unit, clear: () -> Unit
) {
    Row(Modifier.padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.compose_search_recent_searches), Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
        TextButton(onClick = clear) { Text(tx(Res.string.wct_clear_all)) }
    }
    LazyRow(contentPadding = PaddingValues(horizontal = 28.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(recent, key = { _, value -> value }) { index, value ->
            // Selecting and deleting are siblings. A delete must never open the old search.
            Row(Modifier.background(MaterialTheme.colorScheme.onBackground.copy(alpha = .09f), RoundedCornerShape(14.dp)),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.tvTarget(value, first = index == 0).clickable { select(value) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.History, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onBackground)
                    Text(value, Modifier.widthIn(max = 256.dp), color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { remove(value) }, modifier = Modifier.tvTarget(value, last = index == recent.lastIndex)) {
                    Icon(Icons.Outlined.Close, stringResource(Res.string.compose_search_remove_recent_search), Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onBackground)
                }
            }
        }
    }
}
