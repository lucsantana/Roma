// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bitchat.android.protocol.MessageType
import org.roma.desktop.generated.RomaIcons

/** WhatsApp Desktop-style layout, as on the Mac: a left rail with Ajustes apart at the bottom. */
@Composable
fun RomaRoot(section: RomaSection, onSelect: (RomaSection) -> Unit) {
    val c = LocalRoma.current
    Row(Modifier.fillMaxSize().background(c.background)) {
        SideRail(section, onSelect)
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.divider))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (section) {
                RomaSection.CHATS -> ComingSoon(section, "desktop_chats_soon")
                RomaSection.CHANNELS -> ComingSoon(section, "desktop_channels_soon")
                RomaSection.RADIO -> ComingSoon(section, "desktop_radio_soon")
                RomaSection.AUDIO -> ComingSoon(section, "desktop_audio_soon")
                RomaSection.SETTINGS -> SettingsPane()
            }
        }
    }
}

@Composable
private fun SideRail(section: RomaSection, onSelect: (RomaSection) -> Unit) {
    val c = LocalRoma.current
    Column(
        Modifier.width(84.dp).fillMaxHeight().background(c.surface).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RomaSection.entries.filter { it != RomaSection.SETTINGS }.forEach { RailButton(it, it == section, onSelect) }
        Spacer(Modifier.weight(1f))
        RailButton(RomaSection.SETTINGS, section == RomaSection.SETTINGS, onSelect)
    }
}

@Composable
private fun RailButton(destination: RomaSection, on: Boolean, onSelect: (RomaSection) -> Unit) {
    val c = LocalRoma.current
    val title = RomaStrings[destination.titleKey]
    val tint = if (on) c.accent else c.muted
    Column(
        Modifier.width(76.dp).clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Tab) { onSelect(destination) }
            .semantics { contentDescription = title; selected = on }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(56.dp, 32.dp).clip(CircleShape).background(if (on) c.outgoing else c.surface),
            contentAlignment = Alignment.Center,
        ) { Icon(if (on) destination.selectedIcon() else destination.icon(), null, Modifier.size(24.dp), tint = tint) }
        Text(title, color = tint, style = MaterialTheme.typography.labelSmall,
             fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun PaneTitle(text: String) {
    Text(text, Modifier.padding(start = 28.dp, top = 24.dp, bottom = 12.dp),
         style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = LocalRoma.current.text)
}

@Composable
private fun ComingSoon(section: RomaSection, bodyKey: String) {
    val c = LocalRoma.current
    Column(Modifier.fillMaxSize()) {
        PaneTitle(RomaStrings[section.titleKey])
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(section.icon(), null, Modifier.size(56.dp), tint = c.accent)
            Spacer(Modifier.height(16.dp))
            Text(RomaStrings["desktop_coming_title"], style = MaterialTheme.typography.titleMedium,
                 fontWeight = FontWeight.SemiBold, color = c.text)
            Spacer(Modifier.height(6.dp))
            Text(RomaStrings[bodyKey], Modifier.widthIn(max = 420.dp), color = c.muted, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SettingsPane() {
    val c = LocalRoma.current
    val version = System.getProperty("jpackage.app-version") ?: "dev"
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PaneTitle(RomaStrings["roma_tab_settings"])
        Column(Modifier.widthIn(max = 640.dp).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(RomaStrings["desktop_privacy"])
            Card {
                SettingsRow(RomaIcons.warning, RomaStrings["desktop_tor_title"], RomaStrings["desktop_tor_body"])
            }
            SectionHeader(RomaStrings["desktop_about"])
            Card {
                SettingsRow(RomaIcons.info, RomaStrings["desktop_version"], "ROMA $version")
                Box(Modifier.fillMaxWidth().padding(start = 56.dp).height(1.dp).background(c.divider))
                SettingsRow(RomaIcons.verified, RomaStrings["desktop_core"],
                            "${RomaStrings["desktop_core_ready"]} · ${MessageType.entries.size}")
                Box(Modifier.fillMaxWidth().padding(start = 56.dp).height(1.dp).background(c.divider))
                SettingsRow(RomaIcons.sliders, RomaStrings["desktop_shortcut_hint"], null)
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(text.uppercase(), Modifier.padding(start = 12.dp, top = 12.dp), style = MaterialTheme.typography.labelMedium,
         fontWeight = FontWeight.SemiBold, color = LocalRoma.current.muted)
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LocalRoma.current.surface)) { content() }
}

@Composable
private fun SettingsRow(icon: ImageVector, title: String, subtitle: String?) {
    val c = LocalRoma.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp), tint = c.accent)
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, color = c.text, fontWeight = FontWeight.Medium)
            if (subtitle != null) Text(subtitle, color = c.muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
