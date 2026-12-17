// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bitchat.android.protocol.MessageType
import org.roma.desktop.audio.AudioModel
import org.roma.desktop.audio.AudioSettings
import org.roma.desktop.generated.RomaIcons
import org.roma.desktop.radio.RadioSession
import org.roma.desktop.radio.RadioSettings

/** Every setting in one place, WhatsApp Desktop style: categories on the left, the chosen one on the right. */
enum class SettingsPage(val title: String, val subtitle: String, val icon: () -> ImageVector) {
    RADIO("Rádio", "Conexão LoRa e histórico", { RomaIcons.lora }),
    AUDIO("Áudio", "Dispositivos, chave, VOX e histórico", { RomaIcons.audio }),
    PRIVACY("Privacidade", "Tor e dados neste computador", { RomaIcons.lock }),
    ABOUT("Sobre", "Versão e atalhos", { RomaIcons.info }),
}

@Composable
fun SettingsPane(page: SettingsPage, onPage: (SettingsPage) -> Unit, audio: AudioModel, radio: RadioSession, onOpenRadio: () -> Unit) {
    val c = LocalRoma.current
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(300.dp).fillMaxHeight().background(c.background)) {
            RomaLargeTitle(RomaStrings["roma_tab_settings"])
            SettingsPage.entries.forEach { entry ->
                val on = entry == page
                Row(
                    Modifier.padding(horizontal = 8.dp, vertical = 2.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (on) c.surfaceVariant else c.background)
                        .clickable(role = Role.Tab) { onPage(entry) }.semantics { selected = on }
                        .heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    RomaIconTile(entry.icon(), emphasized = on)
                    Column {
                        Text(entry.title, color = c.text, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                        Text(entry.subtitle, style = MaterialTheme.typography.bodySmall, color = c.muted)
                    }
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.divider))
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
            Column(Modifier.widthIn(max = 720.dp)) {
                RomaLargeTitle(page.title)
                when (page) {
                    SettingsPage.RADIO -> RadioSettings(radio, onOpenRadio)
                    SettingsPage.AUDIO -> AudioSettings(audio)
                    SettingsPage.PRIVACY -> PrivacySettings()
                    SettingsPage.ABOUT -> AboutSettings()
                }
            }
        }
    }
}

@Composable
private fun PrivacySettings() {
    RomaSectionHeader("Tor")
    RomaCard { RomaRow(RomaStrings["desktop_tor_title"], icon = RomaIcons.warning, subtitle = RomaStrings["desktop_tor_body"]) }
    RomaSectionHeader("Dados neste computador")
    RomaCard {
        RomaRow("Histórico de áudio cifrado", icon = RomaIcons.lock,
            subtitle = "AES-256-GCM. No Windows, a chave é protegida pela sua conta do Windows (DPAPI).")
    }
}

@Composable
private fun AboutSettings() {
    val version = System.getProperty("jpackage.app-version") ?: "dev"
    RomaSectionHeader(RomaStrings["desktop_about"])
    RomaCard {
        RomaRow(RomaStrings["desktop_version"], icon = RomaIcons.info, value = "ROMA $version")
        RomaRowDivider()
        RomaRow(RomaStrings["desktop_core"], icon = RomaIcons.verified, value = "${RomaStrings["desktop_core_ready"]} · ${MessageType.entries.size}")
    }
    RomaSectionHeader("Atalhos")
    RomaCard {
        RomaRow(RomaStrings["desktop_shortcut_hint"], icon = RomaIcons.sliders)
        RomaRowDivider()
        RomaRow("Enter transmite no Áudio; Shift+Enter quebra a linha.", icon = RomaIcons.send)
    }
}
