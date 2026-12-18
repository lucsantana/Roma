// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bitchat.android.geohash.GeohashChannelLevel
import kotlinx.coroutines.delay
import org.roma.desktop.generated.RomaIcons
import org.roma.desktop.internet.Bubble
import org.roma.desktop.internet.Composer
import org.roma.desktop.internet.EmptyState
import org.roma.desktop.internet.levelName
import org.roma.desktop.internet.relaySummary
import org.roma.desktop.internet.shortTime
import org.roma.desktop.nostr.GeohashChat
import org.roma.desktop.radio.RadioSession

/**
 * Canais, as on the phones: location channels over the internet (Nostr, interoperable with Bitchat),
 * #mesh (Bluetooth, phase 4) and the radio's LoRa channels. The open channel is on the right.
 */
@Composable
fun ChannelsPane(radio: RadioSession, chat: GeohashChat, openRadio: (String?) -> Unit, openConversation: (String) -> Unit) {
    val c = LocalRoma.current
    val channels by chat.channels.collectAsState()
    val selected by chat.selected.collectAsState()
    val locked by chat.locked.collectAsState()
    var joining by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(380.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
            RomaLargeTitle(RomaStrings["roma_tab_channels"])
            Text(RomaStrings["roma_channels_hint"], Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium, color = c.muted)
            RomaSectionHeader(RomaStrings["roma_channel_location"])
            RomaCard {
                if (locked) {
                    RomaRow("Conversas salvas indisponíveis", icon = RomaIcons.warning, subtitle = "Veja Ajustes › Privacidade.")
                } else {
                    channels.forEach { channel ->
                        val on = channel.geohash == selected && !joining
                        Row(Modifier.fillMaxWidth().background(if (on) c.surfaceVariant else c.surface)
                            .clickable(role = Role.Tab) { joining = false; chat.select(channel.geohash) }.semantics { this.selected = on }
                            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            RomaIconTile(RomaIcons.location, emphasized = on)
                            Column(Modifier.weight(1f)) {
                                Text("#${channel.geohash}", color = c.text, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                                Text(listOfNotNull(levelName(channel.level), channel.place).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        RomaRowDivider()
                    }
                    RomaRow("Entrar em um canal", icon = RomaIcons.search, subtitle = "Pelo geohash ou por coordenadas", chevron = true) { joining = true }
                }
            }
            RomaSectionHeader(RomaStrings["roma_channels_bluetooth"])
            RomaCard {
                RomaRow("#mesh", icon = RomaIcons.channels, subtitle = RomaStrings["desktop_channels_soon"], enabled = false)
            }
            RomaSectionHeader(RomaStrings["roma_channels_lora"])
            RomaCard {
                val ids = radio.channels.keys.sorted()
                if (ids.isEmpty()) RomaRow(RomaStrings["roma_settings_radio_open"], icon = RomaIcons.lora, subtitle = RomaStrings["roma_channels_lora_empty"], chevron = true) { openRadio(null) }
                ids.forEachIndexed { index, id ->
                    RomaRow(radio.channels[id] ?: "Canal $id", icon = RomaIcons.lora, subtitle = RomaStrings["roma_channel_lora_index"].format(id), chevron = true) { openRadio("c:$id") }
                    if (index < ids.lastIndex) RomaRowDivider()
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.divider))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            val open = selected
            when {
                locked -> EmptyState(RomaIcons.lock, "Conversas salvas indisponíveis",
                    "O arquivo das conversas pela internet não pôde ser aberto neste computador. Em Ajustes › Privacidade você pode apagá-lo e começar de novo.")
                joining || (open == null && channels.isEmpty()) ->
                    JoinChannel(chat, onCancel = if (channels.isEmpty()) null else ({ joining = false }), onJoined = { joining = false })
                open == null -> EmptyState(RomaIcons.location, RomaStrings["roma_channel_location"], "Escolha um canal à esquerda.")
                else -> key(open) { LocationChannel(chat, open, openConversation) }
            }
        }
    }
}

/** Desktop has no GPS: a channel is chosen by its geohash or by coordinates, and the user joins as a visitor. */
@Composable
private fun JoinChannel(chat: GeohashChat, onCancel: (() -> Unit)?, onJoined: () -> Unit) {
    val c = LocalRoma.current
    var input by remember { mutableStateOf("") }
    var place by remember { mutableStateOf("") }
    var level by remember { mutableStateOf(GeohashChannelLevel.NEIGHBORHOOD) }
    val geohash = GeohashChat.channelFor(input, level)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.widthIn(max = 640.dp)) {
            RomaLargeTitle("Entrar em um canal")
            Text("O computador não usa sua localização. Digite o geohash que aparece no Bitchat ou no ROMA do celular (por exemplo #6gyf4b) " +
                "ou as coordenadas do lugar. Você entra como visitante, como quem se teletransporta no Bitchat.",
                Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium, color = c.muted)
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), singleLine = true,
                label = { Text("Geohash ou coordenadas") }, placeholder = { Text("#6gyf4b ou -23.5617, -46.6886") })
            RomaSectionHeader("Tamanho da área, para coordenadas")
            RomaChipRow {
                listOf(GeohashChannelLevel.BLOCK, GeohashChannelLevel.NEIGHBORHOOD, GeohashChannelLevel.CITY, GeohashChannelLevel.PROVINCE, GeohashChannelLevel.REGION)
                    .forEach { option -> RomaChip(levelName(option), option == level) { level = option } }
            }
            OutlinedTextField(place, { place = it.take(40) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), singleLine = true,
                label = { Text("Nome para lembrar (opcional, só neste computador)") })
            Text(
                when {
                    input.isBlank() -> " "
                    geohash == null -> "Não é um geohash nem coordenadas válidas."
                    else -> "Canal #$geohash · ${levelName(GeohashChat.levelFor(geohash))}"
                },
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
                color = if (geohash == null) c.accent else c.text, fontWeight = FontWeight.SemiBold,
            )
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RomaPrimaryButton("Entrar no canal", { if (geohash != null && chat.join(geohash, place.trim().ifEmpty { null })) onJoined() },
                    enabled = geohash != null, icon = RomaIcons.location)
                if (onCancel != null) RomaSecondaryButton("Cancelar", onCancel)
            }
            Text("O que você escreve num canal é público para quem estiver nele. Sem Tor, os servidores Nostr veem o IP deste computador.",
                Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
    }
}

@Composable
private fun LocationChannel(chat: GeohashChat, geohash: String, openConversation: (String) -> Unit) {
    val c = LocalRoma.current
    val all by chat.channelMessages.collectAsState()
    val nickname by chat.nickname.collectAsState()
    val people by chat.people.collectAsState()
    val messages = all[geohash].orEmpty()
    // Active people are counted over the last 5 minutes, so the count is refreshed every 30 s.
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(geohash) { while (true) { delay(30_000); tick++ } }
    val active = remember(people, tick, geohash) { chat.activePeople(geohash) }
    val relays = relaySummary(chat)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RomaIconTile(RomaIcons.location)
            Column(Modifier.weight(1f)) {
                Text("#$geohash", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text)
                Text("${levelName(GeohashChat.levelFor(geohash))} · ${if (active == 1) "1 pessoa ativa" else "$active pessoas ativas"} · $relays",
                    style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton({ chat.leave(geohash) }) { Text("Sair do canal", color = c.accent, fontWeight = FontWeight.SemiBold) }
        }
        if (messages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                EmptyState(RomaIcons.channels, "Nenhuma mensagem na última hora",
                    "Você aparece como $nickname, visitando. Clique no nome de alguém para conversar em particular.")
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(messages.reversed(), key = { it.id }) { message ->
                    val footer = shortTime(message.timestamp) + if (message.teleported) " · visitante" else ""
                    if (message.mine) {
                        Bubble(true, message.content, footer)
                    } else {
                        Bubble(false, message.content, footer, author = chat.displayName(message.pubkey),
                            onAuthor = { chat.openConversation(message.pubkey, geohash)?.let(openConversation) })
                    }
                }
            }
        }
        Composer("Mensagem para #$geohash", enabled = true, sendDescription = "Enviar ao canal") { chat.sendToChannel(it) }
    }
}
