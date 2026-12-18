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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import org.roma.desktop.internet.EraseInternetDialog
import org.roma.desktop.internet.relaySummary
import org.roma.desktop.nostr.GeohashChat
import org.roma.desktop.radio.RadioSession
import org.roma.desktop.radio.RadioSettings

/** Every setting in one place, WhatsApp Desktop style: categories on the left, the chosen one on the right. */
enum class SettingsPage(val title: String, val subtitle: String, val icon: () -> ImageVector) {
    PROFILE("Perfil", "Apelido nos canais de localização", { RomaIcons.user }),
    RADIO("Rádio", "Conexão LoRa e histórico", { RomaIcons.lora }),
    AUDIO("Áudio", "Dispositivos, chave, VOX e histórico", { RomaIcons.audio }),
    PRIVACY("Privacidade", "Internet, Tor e dados neste computador", { RomaIcons.lock }),
    ABOUT("Sobre", "Versão e atalhos", { RomaIcons.info }),
}

@Composable
fun SettingsPane(page: SettingsPage, onPage: (SettingsPage) -> Unit, audio: AudioModel, radio: RadioSession, chat: GeohashChat, onOpenRadio: () -> Unit) {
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
                    SettingsPage.PROFILE -> ProfileSettings(chat)
                    SettingsPage.RADIO -> RadioSettings(radio, onOpenRadio)
                    SettingsPage.AUDIO -> AudioSettings(audio)
                    SettingsPage.PRIVACY -> PrivacySettings(chat)
                    SettingsPage.ABOUT -> AboutSettings()
                }
            }
        }
    }
}

@Composable
private fun ProfileSettings(chat: GeohashChat) {
    val c = LocalRoma.current
    val nickname by chat.nickname.collectAsState()
    val locked by chat.locked.collectAsState()
    var draft by remember(nickname) { mutableStateOf(nickname) }
    RomaSectionHeader(RomaStrings["roma_settings_nickname"])
    OutlinedTextField(draft, { draft = it.take(32) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, enabled = !locked,
        label = { Text(RomaStrings["roma_settings_nickname"]) })
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RomaPrimaryButton("Salvar apelido", { chat.setNickname(draft) }, enabled = !locked && draft.isNotBlank() && draft.trim() != nickname)
    }
    Text("Nos canais de localização, os outros veem este apelido seguido de quatro caracteres da sua chave, como no Bitchat " +
        "(por exemplo $nickname#a1b2). Cada canal tem uma chave diferente, então não dá para ligar você de um canal a outro.",
        Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
}

@Composable
private fun PrivacySettings(chat: GeohashChat) {
    val c = LocalRoma.current
    val locked by chat.locked.collectAsState()
    var confirmErase by remember { mutableStateOf(false) }
    RomaSectionHeader("Conversas pela internet")
    RomaCard {
        RomaRow(RomaStrings["desktop_tor_title"], icon = RomaIcons.warning, subtitle = RomaStrings["desktop_tor_body"])
        RomaRowDivider()
        RomaRow("Servidores Nostr", icon = RomaIcons.globe, subtitle = relaySummary(chat))
        RomaRowDivider()
        RomaRow("Mensagens diretas cifradas de ponta a ponta", icon = RomaIcons.lock,
            subtitle = "NIP-17, como no Bitchat. Canais de localização são públicos para quem estiver neles.")
    }
    RomaSectionHeader("Dados neste computador")
    RomaCard {
        RomaRow("Histórico de áudio e conversas cifrados", icon = RomaIcons.lock,
            subtitle = "AES-256-GCM. No Windows, a chave é protegida pela sua conta do Windows (DPAPI).")
    }
    RomaSectionHeader("Apagar", danger = true)
    RomaCard {
        RomaRow("Apagar conversas e identidades pela internet", icon = RomaIcons.trash, destructive = true,
            subtitle = if (locked) "O arquivo salvo não pôde ser aberto; apagar permite começar de novo." else null) { confirmErase = true }
    }
    Text("Mensagens dos canais não ficam salvas, como nos celulares.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall, color = c.muted)
    if (confirmErase) EraseInternetDialog(chat) { confirmErase = false }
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
