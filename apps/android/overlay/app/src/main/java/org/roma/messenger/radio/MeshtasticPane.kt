// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bitchat.android.R
import org.roma.messenger.LocalRomaColors
import org.roma.messenger.RomaAvatar
import org.roma.messenger.RomaCard
import org.roma.messenger.RomaChip
import org.roma.messenger.RomaChipRow
import org.roma.messenger.RomaGlyph
import org.roma.messenger.RomaRow
import org.roma.messenger.RomaRowDivider
import org.roma.messenger.RomaSectionHeader
import java.text.DateFormat
import java.util.Date

@SuppressLint("MissingPermission")
@Composable
fun MeshtasticPane(radio: MeshtasticViewModel) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    var channel by rememberSaveable { mutableIntStateOf(0) }
    val c = LocalRomaColors.current
    fun openThread(id: String) { selected = id; draft = ""; radio.markRead(id) }
    LaunchedEffect(radio.requestedThread) {
        radio.requestedThread?.let { openThread(it); radio.requestedThread = null }
    }
    LaunchedEffect(radio.channels) { if (channel !in radio.channels) channel = radio.channels.keys.minOrNull() ?: 0 }
    LaunchedEffect(radio.messages.lastOrNull()?.id, selected) { selected?.let(radio::markRead) }
    val connecting = radio.ready || radio.state == "Conectando" || radio.state == "Carregando configuração"
    Column(Modifier.fillMaxSize().imePadding().padding(bottom = 8.dp)) {
        val thread = selected
        if (thread != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { selected = null }.heightIn(min = 44.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RomaGlyph(R.drawable.roma_ic_back, size = 20.dp, tint = c.accent)
                    Text("Rádio", color = c.accent)
                }
                Text(radio.title(thread), Modifier.weight(1f).padding(end = 60.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            radio.error?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = c.accent, style = MaterialTheme.typography.bodySmall) }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(radio.messages.filter { it.thread == thread }.reversed(), key = { it.id }) { message ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.outgoing) Arrangement.End else Arrangement.Start) {
                        Column(Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(16.dp)).background(if (message.outgoing) c.outgoing else c.surface)
                            .padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(message.text, color = c.text)
                            Text("${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(message.time))} · ${message.status}", style = MaterialTheme.typography.labelSmall, color = c.muted)
                        }
                    }
                }
            }
            val bytes = draft.encodeToByteArray().size
            val canSend = radio.ready && draft.isNotBlank() && bytes <= 200
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(c.surface).padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        if (draft.isEmpty()) Text("Mensagem por LoRa", color = c.muted)
                        BasicTextField(draft, { draft = it }, maxLines = 4, textStyle = TextStyle(color = c.text, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
                            cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth())
                    }
                    Text("$bytes/200", style = MaterialTheme.typography.labelMedium, color = if (bytes > 200) c.accent else c.muted)
                }
                Box(Modifier.size(44.dp).clip(CircleShape).background(if (canSend) c.accent else c.accent.copy(alpha = .45f))
                    .clickable(enabled = canSend, role = Role.Button) {
                        radio.send(draft, thread, if (thread.startsWith("c:")) thread.substringAfter(':').toIntOrNull() ?: channel else channel)
                        if (radio.error == null) draft = ""
                    }.semantics { contentDescription = "Enviar por Meshtastic" }, contentAlignment = Alignment.Center) {
                    RomaGlyph(R.drawable.roma_ic_send, tint = c.onAccent)
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
                item(key = "status") {
                    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface).padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(48.dp).background(c.outgoing, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                            RomaGlyph(R.drawable.roma_ic_lora, size = 24.dp, tint = c.accent)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(radio.radioName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(Modifier.size(8.dp).background(if (radio.ready) c.status else c.muted, CircleShape))
                                Text(radio.state, style = MaterialTheme.typography.bodySmall, color = if (radio.ready) c.status else c.muted)
                            }
                        }
                        if (connecting) TextButton(onClick = { radio.disconnect(); selected = null }) { Text("Desconectar", color = c.accent, fontWeight = FontWeight.SemiBold) }
                        else TextButton(onClick = { selected = null; draft = ""; radio.scan() }, enabled = !radio.scanning) {
                            Text(if (radio.scanning) "Buscando…" else "Buscar rádio", color = c.accent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    radio.error?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = c.accent, style = MaterialTheme.typography.bodySmall) }
                }
                if (radio.radios.isNotEmpty()) item(key = "radios") {
                    RomaSectionHeader("Rádios encontrados")
                    RomaCard {
                        radio.radios.forEachIndexed { index, device ->
                            RomaRow(runCatching { device.name }.getOrNull() ?: "Meshtastic", icon = R.drawable.roma_ic_lora, subtitle = "Toque para conectar", chevron = true) { radio.connect(device) }
                            if (index < radio.radios.lastIndex) RomaRowDivider()
                        }
                    }
                }
                if (radio.threads.isNotEmpty()) item(key = "threads") {
                    RomaSectionHeader("Conversas no rádio")
                    RomaCard {
                        radio.threads.forEach { item ->
                            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { openThread(item.id) }.padding(horizontal = 16.dp, vertical = 10.dp),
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
                            RomaRow(radio.channels[id] ?: "Canal $id", icon = R.drawable.roma_ic_channels, chevron = true) { openThread("c:$id") }
                            if (index < ids.lastIndex) RomaRowDivider()
                        }
                    }
                    RomaSectionHeader("Nós da rede")
                    RomaCard {
                        radio.nodes.forEachIndexed { index, node ->
                            RomaRow(node.name, icon = R.drawable.roma_ic_user, chevron = true) { openThread("n:${node.number}") }
                            if (index < radio.nodes.lastIndex) RomaRowDivider()
                        }
                    }
                    RomaSectionHeader("Canal para mensagens individuais")
                    RomaChipRow { ids.forEach { index -> RomaChip(radio.channels[index] ?: "Canal $index", channel == index) { channel = index } } }
                    Text(radio.radioSettings, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
                }
                item(key = "help") {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Conecte um rádio com firmware Meshtastic e aceite o pareamento Bluetooth se solicitado. Para conversar por LoRa, os rádios precisam de configurações compatíveis e antenas adequadas.", style = MaterialTheme.typography.bodySmall, color = c.muted)
                        Text("Mensagens individuais exigem PKI Meshtastic; se faltarem chaves, o envio falha. Canais usam a proteção configurada no rádio. Envio ao rádio, ACK da rede e leitura são estados diferentes. Esta integração não faz ponte automática com as conversas Bluetooth.", style = MaterialTheme.typography.bodySmall, color = c.muted)
                    }
                }
            }
        }
    }
}
