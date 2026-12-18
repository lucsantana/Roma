// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.internet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.unit.dp
import com.bitchat.android.geohash.GeohashChannelLevel
import org.roma.desktop.LocalRoma
import org.roma.desktop.RomaGlyph
import org.roma.desktop.generated.RomaIcons
import org.roma.desktop.nostr.GeohashChat
import org.roma.desktop.nostr.RelayPool
import java.text.DateFormat
import java.util.Date

/** Longest message the composer takes, as on the phones' location channels. */
internal const val MAX_MESSAGE = 2000

internal fun levelName(level: GeohashChannelLevel?): String = when (level) {
    GeohashChannelLevel.BUILDING -> "Prédio"
    GeohashChannelLevel.BLOCK -> "Quarteirão"
    GeohashChannelLevel.NEIGHBORHOOD -> "Bairro"
    GeohashChannelLevel.CITY -> "Cidade"
    GeohashChannelLevel.PROVINCE -> "Estado"
    GeohashChannelLevel.REGION -> "Região"
    null -> "Local"
}

internal fun shortTime(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

/** One line on how many Nostr relays are reachable now. */
@Composable
internal fun relaySummary(chat: GeohashChat): String {
    val status by chat.relayStatus.collectAsState()
    val connected = status.values.count { it.state == RelayPool.State.CONNECTED }
    return when {
        status.isEmpty() -> "Sem conexão com a internet aberta"
        connected == 0 -> "Conectando aos servidores Nostr…"
        else -> "Conectado a $connected de ${status.size} servidores Nostr"
    }
}

@Composable
internal fun EmptyState(icon: ImageVector, title: String, body: String) {
    val c = LocalRoma.current
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        RomaGlyph(icon, size = 56.dp, tint = c.accent)
        Spacer(Modifier.size(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = TextAlign.Center)
        Spacer(Modifier.size(6.dp))
        Text(body, Modifier.widthIn(max = 440.dp), color = c.muted, textAlign = TextAlign.Center)
    }
}

/** A chat bubble; [author] is shown on others' messages in channels and opens a DM when clicked. */
@Composable
internal fun Bubble(mine: Boolean, text: String, footer: String, author: String? = null, onAuthor: (() -> Unit)? = null) {
    val c = LocalRoma.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(16.dp)).background(if (mine) c.outgoing else c.surface)
            .padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (author != null) Text(author,
                Modifier.then(if (onAuthor != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onAuthor) else Modifier),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = c.accent)
            Text(text, color = c.text)
            Text(footer, style = MaterialTheme.typography.labelSmall, color = c.muted)
        }
    }
}

/** Text box and send button; Enter sends, Shift+Enter breaks the line. */
@Composable
internal fun Composer(placeholder: String, enabled: Boolean, sendDescription: String, onSend: (String) -> Unit) {
    val c = LocalRoma.current
    var draft by remember { mutableStateOf("") }
    val canSend = enabled && draft.isNotBlank() && draft.length <= MAX_MESSAGE
    fun send() { if (canSend) { onSend(draft); draft = "" } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(c.surface).padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                if (draft.isEmpty()) Text(placeholder, color = c.muted)
                BasicTextField(draft, { draft = it }, maxLines = 4, enabled = enabled,
                    textStyle = TextStyle(color = c.text, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                        val enter = event.type == KeyEventType.KeyDown && event.key == Key.Enter && !event.isShiftPressed
                        if (enter) send()
                        enter
                    })
            }
            if (draft.length > MAX_MESSAGE - 200) Text("${draft.length}/$MAX_MESSAGE", style = MaterialTheme.typography.labelMedium,
                color = if (draft.length > MAX_MESSAGE) c.accent else c.muted)
        }
        Box(Modifier.size(44.dp).clip(CircleShape).background(if (canSend) c.accent else c.accent.copy(alpha = .45f))
            .clickable(enabled = canSend, role = Role.Button, onClick = ::send).semantics { contentDescription = sendDescription },
            contentAlignment = Alignment.Center) { RomaGlyph(RomaIcons.send, tint = c.onAccent) }
    }
}

/** Confirms erasing every internet conversation, channel and identity on this computer. */
@Composable
internal fun EraseInternetDialog(chat: GeohashChat, onClose: () -> Unit) {
    val c = LocalRoma.current
    AlertDialog(onDismissRequest = onClose, title = { Text("Apagar conversas pela internet?") },
        text = { Text("Mensagens diretas, canais salvos e apelido serão removidos deste computador, e você terá identidades novas nos canais. Mensagens já enviadas continuam com quem as recebeu.") },
        confirmButton = { TextButton({ onClose(); chat.eraseAll() }) { Text("Apagar", color = c.accent) } },
        dismissButton = { TextButton(onClose) { Text("Cancelar") } })
}
