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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import org.roma.desktop.generated.RomaIcons
import org.roma.desktop.internet.Bubble
import org.roma.desktop.internet.Composer
import org.roma.desktop.internet.EmptyState
import org.roma.desktop.internet.relaySummary
import org.roma.desktop.internet.shortTime
import org.roma.desktop.nostr.Conversation
import org.roma.desktop.nostr.DeliveryState
import org.roma.desktop.nostr.GeohashChat

/**
 * Conversas, WhatsApp Desktop style: private conversations with people met in location channels, over the
 * internet and end to end encrypted (NIP-17, as Bitchat). Conversations over Bluetooth arrive with phase 4.
 */
@Composable
fun ChatsPane(chat: GeohashChat, open: String?, onOpen: (String?) -> Unit, openChannels: () -> Unit) {
    val c = LocalRoma.current
    val conversations by chat.conversations.collectAsState()
    val locked by chat.locked.collectAsState()
    val current = conversations.firstOrNull { it.key == open }
    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.width(380.dp).fillMaxHeight(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item(key = "title") { RomaLargeTitle(RomaStrings["roma_tab_chats"]) }
            if (conversations.isNotEmpty()) item(key = "list") {
                RomaSectionHeader("Pela internet")
                RomaCard {
                    conversations.forEachIndexed { index, conversation ->
                        ConversationRow(chat, conversation, conversation.key == open) { onOpen(conversation.key) }
                        if (index < conversations.lastIndex) RomaRowDivider(inset = 74.dp)
                    }
                }
            }
            item(key = "new") {
                RomaSectionHeader(RomaStrings["roma_new_conversation"])
                RomaCard {
                    RomaRow(RomaStrings["roma_channel_location"], icon = RomaIcons.location,
                        subtitle = "Abra um canal e clique no nome de alguém", chevron = true, onClick = openChannels)
                    RomaRowDivider()
                    RomaRow(RomaStrings["roma_nearby"], icon = RomaIcons.bluetooth, subtitle = "Pelo Bluetooth, na fase 4", enabled = false)
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.divider))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when {
                locked -> EmptyState(RomaIcons.lock, "Conversas salvas indisponíveis",
                    "O arquivo das conversas pela internet não pôde ser aberto neste computador. Em Ajustes › Privacidade você pode apagá-lo e começar de novo.")
                current != null -> key(current.key) { OpenConversation(chat, current) { onOpen(null) } }
                conversations.isEmpty() -> EmptyState(RomaIcons.chats, RomaStrings["roma_no_chats"],
                    "Entre em um canal de localização em Canais e clique no nome de alguém para começar uma conversa particular pela internet.")
                else -> EmptyState(RomaIcons.chats, RomaStrings["roma_tab_chats"], "Escolha uma conversa à esquerda.")
            }
        }
    }
}

@Composable
private fun ConversationRow(chat: GeohashChat, conversation: Conversation, on: Boolean, onClick: () -> Unit) {
    val c = LocalRoma.current
    val last = conversation.messages.lastOrNull()
    val unread = conversation.unread > 0
    Row(Modifier.fillMaxWidth().background(if (on) c.surfaceVariant else c.surface)
        .clickable(role = Role.Tab, onClick = onClick).semantics { selected = on }
        .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        RomaAvatar(conversation.nickname, size = 44.dp)
        Column(Modifier.weight(1f)) {
            Text(chat.displayName(conversation.pubkey), fontWeight = if (unread) FontWeight.Bold else FontWeight.SemiBold, color = c.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(last?.let { (if (it.mine) "Você: " else "") + it.content } ?: "#${conversation.geohash}",
                style = MaterialTheme.typography.bodyMedium, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (last != null) Text(shortTime(last.timestamp), style = MaterialTheme.typography.labelMedium, color = if (unread) c.accent else c.muted)
            if (unread) Box(Modifier.size(20.dp).background(c.accent, CircleShape), contentAlignment = Alignment.Center) {
                Text(if (conversation.unread > 99) "99+" else "${conversation.unread}", style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold, color = c.onAccent)
            }
        }
    }
}

@Composable
private fun OpenConversation(chat: GeohashChat, conversation: Conversation, onClosed: () -> Unit) {
    val c = LocalRoma.current
    var confirmDelete by remember { mutableStateOf(false) }
    // While it is on screen, incoming messages are acknowledged as read, as on the phones.
    DisposableEffect(conversation.key) {
        chat.view(conversation.key)
        onDispose { chat.view(null) }
    }
    val relays = relaySummary(chat)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RomaAvatar(conversation.nickname, size = 40.dp)
            Column(Modifier.weight(1f)) {
                Text(chat.displayName(conversation.pubkey), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Pela internet · conheceu em #${conversation.geohash} · $relays", style = MaterialTheme.typography.bodySmall, color = c.muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton({ confirmDelete = true }) { Text("Apagar", color = c.accent, fontWeight = FontWeight.SemiBold) }
        }
        if (conversation.messages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                EmptyState(RomaIcons.lock, "Conversa particular", "Só vocês dois leem estas mensagens. Os servidores Nostr veem que houve uma mensagem, mas não o conteúdo.")
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(conversation.messages.reversed(), key = { it.id }) { message ->
                    Bubble(message.mine, message.content,
                        if (message.mine) "${shortTime(message.timestamp)} · ${stateLabel(message.state)}" else shortTime(message.timestamp))
                }
            }
        }
        Composer("Mensagem", enabled = true, sendDescription = "Enviar pela internet") { chat.sendDirect(conversation.key, it) }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Apagar esta conversa?") },
        text = { Text("As mensagens somem deste computador. Quem recebeu continua com elas.") },
        confirmButton = { TextButton({ confirmDelete = false; chat.deleteConversation(conversation.key); onClosed() }) { Text("Apagar", color = c.accent) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancelar") } })
}

private fun stateLabel(state: DeliveryState): String = when (state) {
    DeliveryState.SENDING -> "enviando"
    DeliveryState.SENT -> "enviada"
    DeliveryState.DELIVERED -> "entregue"
    DeliveryState.READ -> "lida"
}
