// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.radio

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.roma.desktop.LocalRoma
import org.roma.desktop.RomaCard
import org.roma.desktop.RomaRow
import org.roma.desktop.RomaRowDivider
import org.roma.desktop.RomaSectionHeader
import org.roma.desktop.generated.RomaIcons

/** Ajustes › Rádio: connection, radio settings read from the device, and history erase. */
@Composable
fun RadioSettings(radio: RadioSession, onOpenRadio: () -> Unit) {
    val c = LocalRoma.current
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = 32.dp)) {
        RomaSectionHeader("Conexão")
        RomaCard {
            RomaRow(radio.radioName, icon = RomaIcons.lora, subtitle = radio.state, value = if (radio.ready) "Conectado" else null, chevron = true, onClick = onOpenRadio)
            if (radio.radioSettings.isNotEmpty()) { RomaRowDivider(); RomaRow("Configuração do rádio", icon = RomaIcons.sliders, subtitle = radio.radioSettings) }
        }
        Text("Conecte por cabo USB, Bluetooth ou Wi‑Fi na aba Rádio. Região, canais e saltos são configurados no próprio rádio.",
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
        RomaSectionHeader("Armazenamento", danger = true)
        RomaCard { RomaRow("Apagar histórico de todos os rádios", icon = RomaIcons.trash, destructive = true) { confirm = true } }
        Text("O histórico de cada rádio fica cifrado neste computador. As mensagens que já estão no rádio não são apagadas.",
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Apagar histórico do rádio?") },
        text = { Text("O rádio será desconectado e as conversas por LoRa salvas neste computador serão removidas.") },
        confirmButton = { TextButton({ confirm = false; radio.erase() }) { Text("Apagar", color = c.accent) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancelar") } })
}
