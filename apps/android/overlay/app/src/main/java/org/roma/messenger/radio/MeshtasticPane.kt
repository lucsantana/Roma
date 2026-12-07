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
import org.roma.messenger.MessageParts
import org.roma.messenger.LimitedMessageField

@SuppressLint("MissingPermission")
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun MeshtasticPane(radio: MeshtasticViewModel, choosingDestination: Boolean, onDestination: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var channelMenu by remember { mutableStateOf(false) }
    var channel by rememberSaveable { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    fun openThread(id: String) { selected = id; onDestination(); radio.markRead(id) }
    LaunchedEffect(choosingDestination) { if (choosingDestination) selected = null }
    LaunchedEffect(radio.requestedThread) {
        radio.requestedThread?.let { openThread(it); radio.requestedThread = null }
    }
    LaunchedEffect(radio.channels) { if (channel !in radio.channels) channel = radio.channels.keys.minOrNull() ?: 0 }
    LaunchedEffect(radio.messages.lastOrNull()?.id, selected) { selected?.let(radio::markRead) }
    Column(Modifier.fillMaxSize().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (selected == null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(radio.radioName, style = MaterialTheme.typography.titleMedium); Text(radio.state, style = MaterialTheme.typography.bodySmall) }
            if (radio.ready || radio.state == "Conectando" || radio.state == "Carregando configuração") TextButton(onClick = { radio.disconnect(); selected = null }) { Text("Desconectar") }
            else TextButton(onClick = { radio.scan() }, enabled = !radio.scanning) { Text(if (radio.scanning) "Buscando…" else "Conectar rádio") }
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
            val target = if (thread.startsWith("c:")) thread.substringAfter(':').toIntOrNull() ?: channel else channel
            val limit = radio.textLimit(thread, target)
            val draft = radio.draft(thread)
            val pending = radio.pendingBatch(thread)
            if (radio.activeBatch != null) TextButton({ radio.stopSequence() }) { Text("Parar sequência") }
            else if (pending != null) Row {
                TextButton({ radio.resume(pending) }, enabled = radio.canResumeBatch) { Text("Retomar envio") }
                TextButton({ radio.discardBatch(pending) }) { Text("Descartar restantes") }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                key(thread) {
                    LimitedMessageField(draft, { radio.setDraft(thread, it) }, limit, radio.multiple, Modifier.weight(1f))
                }
                IconButton(onClick = {
                    if (radio.send(draft, thread, target)) radio.setDraft(thread, "")
                }, enabled = radio.ready && radio.activeBatch == null && draft.isNotBlank() &&
                    MessageParts.split(draft, limit, radio.multiple) != null) { Icon(Icons.AutoMirrored.Outlined.Send, "Enviar por Meshtastic") }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (radio.radios.isNotEmpty()) item { Text("Rádios Bluetooth", style = MaterialTheme.typography.titleMedium) }
                items(radio.radios, key = { it.address }) { device -> TextButton(onClick = { radio.connect(device) }) { Text(runCatching { device.name }.getOrNull() ?: "Meshtastic") } }
                if (radio.ready) {
                    item { Text(radio.radioSettings, style = MaterialTheme.typography.bodySmall) }
                    item {
                        Box {
                            TextButton({ channelMenu = true }) { Text("Canal de mensagens diretas: ${radio.channels[channel].orEmpty()}") }
                            DropdownMenu(channelMenu, { channelMenu = false }) {
                                for ((id, label) in radio.channels.toSortedMap()) {
                                    DropdownMenuItem(text = { Text(label) }, onClick = { channel = id; channelMenu = false })
                                }
                            }
                        }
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
                if (!choosingDestination && radio.threads.isNotEmpty()) item { Text("Conversas Meshtastic", style = MaterialTheme.typography.titleMedium) }
                items(if (choosingDestination) emptyList() else radio.threads, key = { "thread:${it.id}" }) { item ->
                    TextButton(onClick = { openThread(item.id) }) {
                        Column(Modifier.fillMaxWidth()) { Text(item.name); Text(item.last.text, maxLines = 1, color = colors.onSurfaceVariant); Text("Meshtastic", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }
    }
}
