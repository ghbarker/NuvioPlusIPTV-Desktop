/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.library

import com.nuvio.app.core.i18n.tx
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import com.nuvio.app.*
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun TvLibraryHeader(title: String, query: String?, change: (String) -> Unit, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvSectionTitle(title, Modifier.weight(1f))
        if (query != null) OutlinedTextField(query, change, Modifier.fillMaxWidth(.32f),
            singleLine = true, shape = RoundedCornerShape(24.dp),
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            placeholder = { Text(tx(Res.string.wct_find_in_library), maxLines = 1) },
            trailingIcon = if (query.isEmpty()) null else ({
                IconButton({ change("") }) { Icon(Icons.Outlined.Close, stringResource(Res.string.compose_search_clear)) }
            }))
        actions()
    }
}

@Composable
internal fun TvLibrarySources(selected: LibraryViewMode, servers: Boolean, choose: (LibraryViewMode) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TvChoice(stringResource(Res.string.library_source_saved), selected == LibraryViewMode.Saved,
            Icons.Outlined.Bookmark, first = true) { choose(LibraryViewMode.Saved) }
        TvChoice(stringResource(Res.string.library_source_cloud), selected == LibraryViewMode.Cloud,
            Icons.Outlined.Cloud, last = !servers) { choose(LibraryViewMode.Cloud) }
        if (servers) TvChoice(stringResource(Res.string.library_source_servers), selected == LibraryViewMode.Servers,
            Icons.Outlined.Storage, last = true) { choose(LibraryViewMode.Servers) }
    }
}
