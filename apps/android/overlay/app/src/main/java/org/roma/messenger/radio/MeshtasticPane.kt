// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@SuppressLint("MissingPermission")
@Composable
fun MeshtasticPane(radio: MeshtasticViewModel) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    var channel by rememberSaveable { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    fun openThread(id: String) { selected = id; draft = ""; radio.markRead(id) }
    LaunchedEffect(radio.requestedThread) {
        radio.requestedThread?.let { openThread(it); radio.requestedThread = null }
    }
    LaunchedEffect(radio.channels) { if (channel !in radio.channels) channel = radio.channels.keys.minOrNull() ?: 0 }
    LaunchedEffect(radio.messages.lastOrNull()?.id, selected) { selected?.let(radio::markRead) }
    Column(Modifier.fillMaxSize().then(if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) Modifier.imePadding() else Modifier).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(radio.radioName, style = MaterialTheme.typography.titleMedium); Text(radio.state, style = MaterialTheme.typography.bodySmall) }
            if (radio.ready || radio.state == "Conectando" || radio.state == "Carregando configuração") TextButton(onClick = { radio.disconnect(); selected = null }) { Text("Desconectar") }
            else TextButton(onClick = { selected = null; draft = ""; radio.scan() }, enabled = !radio.scanning) { Text(if (radio.scanning) "Buscando…" else "Buscar rádio") }
        }
        radio.error?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = colors.error, style = MaterialTheme.typography.bodySmall) }
        val thread = selected
        if (thread != null) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selected = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Conversas") }
                Text(radio.title(thread), style = MaterialTheme.typography.titleMedium)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), reverseLayout = true, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(radio.messages.filter { it.thread == thread }.reversed(), key = { it.id }) { message ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.outgoing) Arrangement.End else Arrangement.Start) {
                        Column(Modifier.widthIn(max = 300.dp).background(if (message.outgoing) colors.primary.copy(alpha = .12f) else colors.surface, RoundedCornerShape(16.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(message.text)
                            Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(message.time)), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            Text(message.status, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(draft, { draft = it }, placeholder = { Text("Mensagem (até 200 bytes)") }, modifier = Modifier.weight(1f), maxLines = 4, shape = RoundedCornerShape(20.dp))
                IconButton(onClick = {
                    radio.send(draft, thread, if (thread.startsWith("c:")) thread.substringAfter(':').toIntOrNull() ?: channel else channel)
                    if (radio.error == null) draft = ""
                }, enabled = radio.ready && draft.isNotBlank() && draft.encodeToByteArray().size <= 200) { Icon(Icons.AutoMirrored.Outlined.Send, "Enviar por Meshtastic") }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (radio.radios.isNotEmpty()) item { Text("Rádios Bluetooth", style = MaterialTheme.typography.titleMedium) }
                items(radio.radios, key = { it.address }) { device -> TextButton(onClick = { radio.connect(device) }) { Text(runCatching { device.name }.getOrNull() ?: "Meshtastic") } }
                if (radio.ready) {
                    item { Text(radio.radioSettings, style = MaterialTheme.typography.bodySmall) }
                    item { Text("Canal para mensagens individuais", style = MaterialTheme.typography.labelLarge) }
                    items(radio.channels.keys.sorted(), key = { "selector:$it" }) { index ->
                        FilterChip(channel == index, { channel = index }, label = { Text(radio.channels[index] ?: "Canal $index") })
                    }
                    item { Text("Canais", style = MaterialTheme.typography.titleMedium) }
                    items(radio.channels.keys.sorted(), key = { "channel:$it" }) { index ->
                        TextButton(onClick = { openThread("c:$index") }) { Text("# ${radio.channels[index]}") }
                    }
                    item { Text("Nós da rede", style = MaterialTheme.typography.titleMedium) }
                    items(radio.nodes, key = { "node:${it.number}" }) { node ->
                        TextButton(onClick = { openThread("n:${node.number}") }) { Text(node.name) }
                    }
                }
                if (radio.threads.isNotEmpty()) item { Text("Conversas Meshtastic", style = MaterialTheme.typography.titleMedium) }
                items(radio.threads, key = { "thread:${it.id}" }) { item ->
                    TextButton(onClick = { openThread(item.id) }) {
                        Column(Modifier.fillMaxWidth()) { Text(item.name); Text(item.last.text, maxLines = 1, color = colors.onSurfaceVariant); Text("Meshtastic", style = MaterialTheme.typography.labelSmall) }
                    }
                }
                item { Text("Conecte um rádio com firmware Meshtastic e aceite o pareamento Bluetooth se solicitado. Para conversar por LoRa, os rádios precisam de configurações compatíveis e antenas adequadas.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
                item { Text("Mensagens individuais exigem PKI Meshtastic; se faltarem chaves, o envio falha. Canais usam a proteção configurada no rádio. Envio ao rádio, ACK da rede e leitura são estados diferentes. Esta integração não faz ponte automática com o Bitchat.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
            }
        }
    }
}
