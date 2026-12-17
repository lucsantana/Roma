// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.audio

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.roma.desktop.LocalRoma
import org.roma.desktop.RomaCard
import org.roma.desktop.RomaGlyph
import org.roma.desktop.RomaIconTile
import org.roma.desktop.RomaRow
import org.roma.desktop.RomaRowDivider
import org.roma.desktop.RomaSecondaryButton
import org.roma.desktop.RomaSectionHeader
import org.roma.desktop.RomaToggleRow
import org.roma.desktop.generated.RomaIcons
import org.roma.desktop.platform.FileDialogs
import org.roma.desktop.platform.LocalAppWindow
import org.roma.desktop.ui.QrCodes
import org.roma.messenger.audio.AudioEnvelope
import org.roma.messenger.audio.AudioPairing
import java.security.MessageDigest

/** Ajustes › Áudio: devices, shared key pairing, VOX, transmission tips and storage. */
@Composable
fun AudioSettings(model: AudioModel) {
    val c = LocalRoma.current
    val window = LocalAppWindow.current
    val clipboard = LocalClipboardManager.current
    var showQR by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var proposedKey by remember { mutableStateOf<String?>(null) }
    var keyInput by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val locked = model.busy || !model.ready
    LaunchedEffect(model.ready) { if (!model.ready) { showQR = false; proposedKey = null; keyInput = "" } }
    val fingerprint = remember(model.sharedKey) {
        MessageDigest.getInstance("SHA-256").digest(model.sharedKey.toByteArray()).take(4).joinToString("") { "%02X".format(it) }
            .let { "${it.take(4)} · ${it.takeLast(4)}" }
    }

    Column(Modifier.fillMaxWidth().padding(bottom = 32.dp)) {
        RomaSectionHeader("Dispositivos")
        RomaCard {
            DevicePicker("Entrada (microfone ou rádio)", RomaIcons.microphone, model.input, SoundDevices::inputs, !model.busy, model::chooseInput)
            RomaRowDivider()
            DevicePicker("Saída (alto-falante ou rádio)", RomaIcons.audio, model.output, SoundDevices::outputs, !model.busy, model::chooseOutput)
        }
        Text("Interfaces de áudio USB aparecem aqui quando conectadas. Se o dispositivo não aceitar 16 kHz, o ROMA converte a taxa.",
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)

        RomaSectionHeader("Chave das mensagens criptografadas")
        RomaCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RomaIconTile(RomaIcons.key)
                    Column {
                        Text("Chave ativa · AES-256-GCM", fontWeight = FontWeight.SemiBold, color = c.text)
                        Text("Impressão: $fingerprint", style = MaterialTheme.typography.bodySmall, color = c.muted)
                    }
                }
                if (showQR) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(remember(model.sharedKey) { QrCodes.image(AudioPairing.PREFIX + model.sharedKey) }, "QR da chave", Modifier.size(220.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RomaSecondaryButton(if (showQR) "Ocultar QR" else "Mostrar QR", { showQR = !showQR }, Modifier.weight(1f), enabled = !locked)
                    RomaSecondaryButton("Ler QR de imagem…", {
                        val file = FileDialogs.openImage(window, "Escolher foto ou captura do QR")
                        if (file != null) try { proposedKey = AudioPairing.key(QrCodes.read(file), qr = true) }
                        catch (e: Exception) { model.error = e.message ?: "QR não encontrado na imagem." }
                    }, Modifier.weight(1f), enabled = !locked)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RomaSecondaryButton("Colar chave", { keyInput = ""; pasting = true }, Modifier.weight(1f), enabled = !locked)
                    RomaSecondaryButton("Gerar nova", { proposedKey = AudioEnvelope.newKey() }, Modifier.weight(1f), enabled = !locked)
                }
                TextButton(onClick = { clipboard.setText(AnnotatedString(model.sharedKey)) }, enabled = !locked) {
                    Text("Copiar chave", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
                Text("O QR e a chave dão acesso às mensagens. Mostre só para quem vai conversar com você.", style = MaterialTheme.typography.bodySmall, color = c.muted)
                model.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.accent) }
            }
        }
        RomaSectionHeader("Transmissão")
        RomaCard {
            RomaToggleRow("Preparar VOX", model.vox, { model.vox = it; model.saveSettings() },
                subtitle = "Adiciona 1 s de tom antes de cada envio para acionar o rádio.", enabled = !locked)
            RomaRowDivider(16.dp)
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RomaGlyph(RomaIcons.info, size = 20.dp, tint = c.muted)
                Text("O áudio sai pelo dispositivo de saída escolhido. Segure o PTT antes de transmitir e solte ao terminar, ou use VOX no rádio. " +
                    "Use volume moderado para não distorcer. A escuta para sozinha após 60 s sem sinal reconhecido. O computador não entra em repouso enquanto transmite ou ouve.",
                    style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
        }
        RomaSectionHeader("Armazenamento", danger = true)
        RomaCard {
            RomaRow("Apagar histórico, galeria e chave de áudio", icon = RomaIcons.trash, destructive = true, enabled = !model.busy) { confirmClear = true }
        }
        Text("Imagens já salvas como PNG não são apagadas.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
    }

    if (pasting) AlertDialog(
        onDismissRequest = { pasting = false; keyInput = "" },
        title = { Text("Colar chave") },
        text = { OutlinedTextField(keyInput, { keyInput = it }, label = { Text("Chave em Base64") }, visualTransformation = PasswordVisualTransformation(), singleLine = true) },
        confirmButton = {
            TextButton(onClick = {
                try { proposedKey = AudioPairing.key(keyInput) } catch (e: Exception) { model.error = e.message }
                pasting = false; keyInput = ""
            }, enabled = keyInput.isNotBlank()) { Text("Usar chave", color = c.accent) }
        },
        dismissButton = { TextButton(onClick = { pasting = false; keyInput = "" }) { Text("Cancelar") } },
    )
    proposedKey?.let { key ->
        if (!pasting) AlertDialog(onDismissRequest = { proposedKey = null }, title = { Text("Substituir a chave compartilhada?") },
            text = { Text("Use a mesma chave no outro aparelho. O histórico será mantido.") },
            confirmButton = { TextButton({ model.saveSettings(key); proposedKey = null; showQR = false }) { Text("Substituir", color = c.accent) } },
            dismissButton = { TextButton({ proposedKey = null }) { Text("Cancelar") } })
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Apagar tudo de Áudio?") },
        text = { Text("Histórico, galeria e chave serão removidos. Imagens salvas como PNG não serão apagadas.") },
        confirmButton = { TextButton({ confirmClear = false; showQR = false; keyInput = ""; model.clear() }) { Text("Apagar", color = c.accent) } },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Cancelar") } })
}

@Composable
private fun DevicePicker(
    title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: String?,
    devices: () -> List<String>, enabled: Boolean, onChoose: (String?) -> Unit,
) {
    val c = LocalRoma.current
    var open by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(emptyList<String>()) }
    Box {
        RomaRow(title, icon = icon, value = selected ?: "Padrão do sistema", chevron = true, enabled = enabled) {
            options = runCatching(devices).getOrDefault(emptyList()); open = true
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("Padrão do sistema", color = c.text) }, onClick = { open = false; onChoose(null) })
            options.forEach { name -> DropdownMenuItem(text = { Text(name, color = c.text) }, onClick = { open = false; onChoose(name) }) }
        }
    }
}
