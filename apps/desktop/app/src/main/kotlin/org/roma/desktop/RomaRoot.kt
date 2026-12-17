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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.roma.desktop.audio.AudioModel
import org.roma.desktop.audio.AudioPane
import org.roma.desktop.radio.RadioPane
import org.roma.desktop.radio.RadioSession

/** WhatsApp Desktop-style layout, as on the Mac: a left rail with Ajustes apart at the bottom. */
@Composable
fun RomaRoot(
    section: RomaSection, onSelect: (RomaSection) -> Unit,
    settingsPage: SettingsPage, onSettingsPage: (SettingsPage) -> Unit,
    audio: AudioModel,
    radio: RadioSession,
) {
    fun openRadio(thread: String?) { radio.requestedThread = thread; onSelect(RomaSection.RADIO) }
    val c = LocalRoma.current
    Row(Modifier.fillMaxSize().background(c.background)) {
        SideRail(section, onSelect)
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.divider))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (section) {
                RomaSection.CHATS -> ComingSoon(section, "desktop_chats_soon")
                RomaSection.CHANNELS -> ChannelsPane(radio, ::openRadio)
                RomaSection.RADIO -> RadioPane(radio)
                RomaSection.AUDIO -> AudioPane(audio) { onSettingsPage(SettingsPage.AUDIO); onSelect(RomaSection.SETTINGS) }
                RomaSection.SETTINGS -> SettingsPane(settingsPage, onSettingsPage, audio, radio) { openRadio(null) }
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
