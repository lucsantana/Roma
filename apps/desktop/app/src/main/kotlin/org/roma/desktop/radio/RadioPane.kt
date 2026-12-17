// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.radio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.roma.desktop.LocalRoma
import org.roma.desktop.RomaAvatar
import org.roma.desktop.RomaCard
import org.roma.desktop.RomaChip
import org.roma.desktop.RomaChipRow
import org.roma.desktop.RomaGlyph
import org.roma.desktop.RomaLargeTitle
import org.roma.desktop.RomaRow
import org.roma.desktop.RomaRowDivider
import org.roma.desktop.RomaSectionHeader
import org.roma.desktop.generated.RomaIcons
import java.text.DateFormat
import java.util.Date

/**
 * Rádio on desktop, WhatsApp Desktop style: connection, conversations, channels and nodes on the left,
 * the open conversation on the right. Radios connect by USB, Bluetooth or Wi-Fi.
 */
@Composable
fun RadioPane(radio: RadioSession) {
    val c = LocalRoma.current
    var selected by remember { mutableStateOf<String?>(null) }
    var channel by remember { mutableIntStateOf(0) }
    var connecting by remember { mutableStateOf(false) }
    fun open(id: String) { selected = id; radio.markRead(id) }
    LaunchedEffect(radio.requestedThread) { radio.requestedThread?.let { open(it); radio.requestedThread = null } }
    LaunchedEffect(radio.channels) { if (channel !in radio.channels) channel = radio.channels.keys.minOrNull() ?: 0 }
    LaunchedEffect(radio.messages.lastOrNull()?.id, selected) { selected?.let(radio::markRead) }

    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.width(380.dp).fillMaxHeight(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item(key = "title") { RomaLargeTitle("Rádio") }
            item(key = "status") { StatusCard(radio) { connecting = true } }
            if (radio.threads.isNotEmpty()) item(key = "threads") {
                RomaSectionHeader("Conversas no rádio")
                RomaCard {
                    radio.threads.forEach { item ->
                        Row(Modifier.fillMaxWidth().background(if (item.id == selected) c.surfaceVariant else c.surface)
                            .clickable(role = Role.Button) { open(item.id) }.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            RomaAvatar(item.name, size = 44.dp, muted = true)
                            Column(Modifier.weight(1f)) {
                                Text(item.name, fontWeight = if (item.unread) FontWeight.Bold else FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.last.text, style = MaterialTheme.typography.bodyMedium, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(item.last.time)), style = MaterialTheme.typography.labelMedium, color = if (item.unread) c.accent else c.muted)
                                if (item.unread) Box(Modifier.size(10.dp).background(c.accent, CircleShape))
                            }
                        }
                    }
                }
            }
            if (radio.ready) item(key = "network") {
                val ids = radio.channels.keys.sorted()
                RomaSectionHeader("Canais")
                RomaCard {
                    ids.forEachIndexed { index, id ->
                        RomaRow(radio.channels[id] ?: "Canal $id", icon = RomaIcons.channels, chevron = true) { open("c:$id") }
                        if (index < ids.lastIndex) RomaRowDivider()
                    }
                }
                RomaSectionHeader("Nós da rede")
                RomaCard {
                    if (radio.nodes.isEmpty()) RomaRow("Nenhum nó ouvido ainda", icon = RomaIcons.people)
                    radio.nodes.forEachIndexed { index, node ->
                        RomaRow(node.name, icon = RomaIcons.user, chevron = true) { open("n:${node.number}") }
                        if (index < radio.nodes.lastIndex) RomaRowDivider()
                    }
                }
                RomaSectionHeader("Canal para mensagens individuais")
                RomaChipRow { ids.forEach { index -> RomaChip(radio.channels[index] ?: "Canal $index", channel == index) { channel = index } } }
                Text(radio.radioSettings, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            item(key = "help") {
                Text("Conecte um rádio com firmware Meshtastic por cabo USB de dados, Bluetooth ou Wi‑Fi. Mensagens individuais exigem PKI Meshtastic; canais usam a proteção configurada no rádio. " +
                    "Envio ao rádio, ACK da rede e leitura são estados diferentes. Não há ponte automática entre Bitchat e LoRa.",
                    Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.divider))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            val thread = selected
            if (thread == null) EmptyConversation()
            else Conversation(radio, thread, if (thread.startsWith("c:")) thread.substringAfter(':').toIntOrNull() ?: channel else channel)
        }
    }
    if (connecting) ConnectDialog(radio) { connecting = false }
}

@Composable
private fun StatusCard(radio: RadioSession, onConnect: () -> Unit) {
    val c = LocalRoma.current
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(48.dp).background(c.outgoing, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            RomaGlyph(RomaIcons.lora, size = 24.dp, tint = c.accent)
        }
        Column(Modifier.weight(1f)) {
            Text(radio.radioName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(8.dp).background(if (radio.ready) c.status else c.muted, CircleShape))
                Text(radio.state, style = MaterialTheme.typography.bodySmall, color = if (radio.ready) c.status else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (radio.ready || radio.busy) TextButton(onClick = radio::disconnect) { Text("Desconectar", color = c.accent, fontWeight = FontWeight.SemiBold) }
        else TextButton(onClick = onConnect) { Text("Conectar", color = c.accent, fontWeight = FontWeight.SemiBold) }
    }
    radio.error?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = c.accent, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun EmptyConversation() {
    val c = LocalRoma.current
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        RomaGlyph(RomaIcons.lora, size = 56.dp, tint = c.accent)
        Spacer(Modifier.size(16.dp))
        Text("Mais longe, por rádio", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text)
        Spacer(Modifier.size(6.dp))
        Text("Escolha uma conversa, um canal ou um nó à esquerda.", Modifier.widthIn(max = 420.dp), color = c.muted, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Conversation(radio: RadioSession, thread: String, channel: Int) {
    val c = LocalRoma.current
    var draft by remember(thread) { mutableStateOf("") }
    val bytes = draft.encodeToByteArray().size
    val canSend = radio.ready && draft.isNotBlank() && bytes <= 200
    fun send() { if (canSend) { radio.send(draft, thread, channel); if (radio.error == null) draft = "" } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RomaAvatar(radio.title(thread), size = 40.dp, muted = true)
            Column(Modifier.weight(1f)) {
                Text(radio.title(thread), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (thread.startsWith("c:")) "Canal LoRa · todos no canal podem ler" else "Mensagem individual · ${radio.channels[channel] ?: "Canal $channel"}",
                    style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(radio.messages.filter { it.thread == thread }.reversed(), key = { it.id }) { message ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.outgoing) Arrangement.End else Arrangement.Start) {
                    Column(Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(16.dp)).background(if (message.outgoing) c.outgoing else c.surface)
                        .padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!message.outgoing && thread.startsWith("c:")) Text(radio.title("n:${message.from}"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = c.accent)
                        Text(message.text, color = c.text)
                        Text("${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(message.time))} · ${message.status}", style = MaterialTheme.typography.labelSmall, color = c.muted)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(c.surface).padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    if (draft.isEmpty()) Text(if (radio.ready) "Mensagem por LoRa" else "Conecte um rádio para enviar", color = c.muted)
                    BasicTextField(draft, { draft = it }, maxLines = 4, textStyle = TextStyle(color = c.text, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                            val enter = event.type == KeyEventType.KeyDown && event.key == Key.Enter && !event.isShiftPressed
                            if (enter) send()
                            enter
                        })
                }
                Text("$bytes/200", style = MaterialTheme.typography.labelMedium, color = if (bytes > 200) c.accent else c.muted)
            }
            Box(Modifier.size(44.dp).clip(CircleShape).background(if (canSend) c.accent else c.accent.copy(alpha = .45f))
                .clickable(enabled = canSend, role = Role.Button, onClick = ::send).semantics { contentDescription = "Enviar por Meshtastic" },
                contentAlignment = Alignment.Center) { RomaGlyph(RomaIcons.send, tint = c.onAccent) }
        }
    }
}
