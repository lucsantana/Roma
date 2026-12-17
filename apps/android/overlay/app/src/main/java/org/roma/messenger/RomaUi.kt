// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger

import androidx.annotation.DrawableRes
import com.bitchat.android.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Palette tokens from design/palette.json, identical to SwiftUI's RomaPalette. */
val LocalRomaColors = staticCompositionLocalOf { RomaPalette.light }

/** Shared Phosphor glyph; iOS ships the same names as `roma_<name>` image sets. */
@Composable
fun RomaGlyph(@DrawableRes icon: Int, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = LocalContentColor.current, description: String? = null) {
    Icon(painterResource(icon), description, modifier.size(size), tint = tint)
}

@Composable
fun RomaLargeTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
        fontSize = 32.sp, fontWeight = FontWeight.Bold, color = LocalRomaColors.current.text)
}

@Composable
fun RomaSectionHeader(title: String, danger: Boolean = false) {
    val c = LocalRomaColors.current
    Text(title.uppercase(), Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = if (danger) c.accent else c.muted)
}

@Composable
fun RomaCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(LocalRomaColors.current.surface), content = content)
}

@Composable
fun RomaIconTile(@DrawableRes icon: Int, emphasized: Boolean = true) {
    val c = LocalRomaColors.current
    Box(Modifier.size(36.dp).background(if (emphasized) c.outgoing else c.surfaceVariant, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        RomaGlyph(icon, size = 20.dp, tint = if (emphasized) c.accent else c.muted)
    }
}

@Composable
fun RomaRow(
    title: String,
    @DrawableRes icon: Int? = null,
    subtitle: String? = null,
    value: String? = null,
    destructive: Boolean = false,
    chevron: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val c = LocalRomaColors.current
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (icon != null) RomaIconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(title, color = if (destructive) c.accent else c.text, fontWeight = if (destructive) FontWeight.SemiBold else FontWeight.Normal)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
        if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (chevron) RomaGlyph(R.drawable.roma_ic_forward, size = 14.dp, tint = c.muted)
    }
}

@Composable
fun RomaToggleRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, @DrawableRes icon: Int? = null, subtitle: String? = null, enabled: Boolean = true) {
    val c = LocalRomaColors.current
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Switch) { onCheckedChange(!checked) }
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (icon != null) RomaIconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
        Switch(checked, null, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent))
    }
}

@Composable
fun RomaRowDivider(inset: Dp = 66.dp) {
    HorizontalDivider(Modifier.padding(start = inset), color = LocalRomaColors.current.divider)
}

@Composable
fun RomaChip(title: String, selected: Boolean, badge: Int = 0, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalRomaColors.current
    Row(
        Modifier.heightIn(min = 36.dp).clip(CircleShape).background(if (selected) c.outgoing else c.surfaceVariant)
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick).semantics { this.selected = selected }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) c.accent else c.text)
        if (badge > 0) Text("$badge", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = if (selected) c.accent else c.text)
    }
}

@Composable
fun RomaChipRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/** Equal segments, drawn the same way on iOS. */
@Composable
fun <T> RomaSegmented(options: List<Pair<T, String>>, selection: T, onSelect: (T) -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val c = LocalRomaColors.current
    Row(modifier.padding(horizontal = 16.dp).fillMaxWidth().background(c.surfaceVariant, RoundedCornerShape(12.dp)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (value, label) ->
            val on = value == selection
            Box(
                Modifier.weight(1f).heightIn(min = 36.dp)
                    .then(if (on) Modifier.shadow(1.dp, RoundedCornerShape(10.dp)) else Modifier)
                    .clip(RoundedCornerShape(10.dp)).background(if (on) c.surface else Color.Transparent)
                    .clickable(enabled = enabled, role = Role.Tab) { onSelect(value) }.semantics { selected = on },
                contentAlignment = Alignment.Center
            ) {
                Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) c.text else c.muted)
            }
        }
    }
}

@Composable
fun RomaAvatar(name: String, size: Dp = 50.dp, online: Boolean = false, muted: Boolean = false) {
    val c = LocalRomaColors.current
    Box(Modifier.size(size)) {
        Box(Modifier.fillMaxSize().background(if (muted) c.surfaceVariant else c.outgoing, CircleShape), contentAlignment = Alignment.Center) {
            Text(name.trim().take(1).uppercase(), fontWeight = FontWeight.Bold, fontSize = (size.value * .38f).sp, color = if (muted) c.text else c.accent)
        }
        if (online) Box(Modifier.align(Alignment.BottomEnd).size(size * .26f).background(c.background, CircleShape).padding(2.dp).background(c.status, CircleShape))
    }
}

@Composable
fun RomaNetworkTag(title: String) {
    val c = LocalRomaColors.current
    Text(title, Modifier.background(c.outgoing, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = c.accent)
}

@Composable
fun RomaPrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, @DrawableRes icon: Int? = null) {
    val c = LocalRomaColors.current
    Button(onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent)) {
        if (icon != null) { RomaGlyph(icon, size = 20.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun RomaSecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, @DrawableRes icon: Int? = null) {
    val c = LocalRomaColors.current
    Button(onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = c.outgoing, contentColor = c.accent), elevation = null) {
        if (icon != null) { RomaGlyph(icon, size = 20.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

/** Top bar used by settings sub-pages. */
@Composable
fun RomaBackBar(backLabel: String, onBack: () -> Unit) {
    val c = LocalRomaColors.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onBack).heightIn(min = 44.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RomaGlyph(R.drawable.roma_ic_back, size = 20.dp, tint = c.accent)
            Text(backLabel, color = c.accent)
        }
    }
}
