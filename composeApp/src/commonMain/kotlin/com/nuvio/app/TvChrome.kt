/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

/** Also supplied on the player route where the browsing rail must be absent. */
internal val LocalWindowsTvLayout = staticCompositionLocalOf { false }

@Composable
internal fun TvSectionTitle(label: String, modifier: Modifier = Modifier) {
    Text(label, modifier, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun TvChoice(
    label: String, selected: Boolean, icon: ImageVector? = null, first: Boolean = false,
    last: Boolean = false, modifier: Modifier = Modifier, click: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (selected) colors.background else colors.onBackground
    Row(modifier.heightIn(min = 44.dp).tvTarget(label, first, last)
        .background(if (selected) colors.onBackground else colors.onBackground.copy(alpha = .09f), RoundedCornerShape(12.dp))
        .clickable(onClick = click).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (icon != null) Icon(icon, null, Modifier.size(21.dp), tint = tint)
        Text(label, color = tint, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
