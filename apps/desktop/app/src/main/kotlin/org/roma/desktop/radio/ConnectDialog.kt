// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.radio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.fazecast.jSerialComm.SerialPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.roma.desktop.LocalRoma
import org.roma.desktop.RomaCard
import org.roma.desktop.RomaPrimaryButton
import org.roma.desktop.RomaRow
import org.roma.desktop.RomaRowDivider
import org.roma.desktop.RomaSegmented
import org.roma.desktop.generated.RomaIcons
import java.util.prefs.Preferences

private enum class Transport(val label: String) { USB("Cabo USB"), BLUETOOTH("Bluetooth"), WIFI("Wi‑Fi") }

/** Choose how to reach the radio: USB serial port, Bluetooth LE (with PIN pairing) or TCP on the local network. */
@Composable
fun ConnectDialog(radio: RadioSession, close: () -> Unit) {
    val c = LocalRoma.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Preferences.userRoot().node("org/roma/desktop/radio") }
    var transport by remember { mutableStateOf(Transport.valueOf(prefs.get("transport", Transport.USB.name))) }
    var ports by remember { mutableStateOf(emptyList<SerialPort>()) }
    var radios by remember { mutableStateOf(emptyList<BleRadio>()) }
    var scanning by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var host by remember { mutableStateOf(prefs.get("host", "meshtastic.local")) }
    var pinFor by remember { mutableStateOf<BleRadio?>(null) }
    var pin by remember { mutableStateOf("") }

    fun connect(link: RadioLink) { prefs.put("transport", transport.name); radio.connect(link); close() }
    fun connectBle(target: BleRadio) {
        scope.launch {
            notice = null
            val needsPin = withContext(Dispatchers.IO) { runCatching { BleBackend.current.needsPairing(target) }.getOrDefault(false) }
            if (needsPin) { pin = ""; pinFor = target } else connect(BleRadioLink(target))
        }
    }
    fun scan() {
        scanning = true; notice = null
        scope.launch {
            try {
                radios = withContext(Dispatchers.IO) { BleBackend.current.scan(6) }
                if (radios.isEmpty()) notice = "Nenhum rádio encontrado. Ligue o Bluetooth do rádio e do computador e tente de novo."
            } catch (e: Throwable) { notice = e.message ?: "Bluetooth indisponível neste computador." }
            finally { scanning = false }
        }
    }
    // USB ports come and go as cables are plugged; refresh while the dialog is open.
    LaunchedEffect(transport) {
        while (transport == Transport.USB) { ports = withContext(Dispatchers.IO) { SerialLink.ports() }; delay(2000) }
    }

    Dialog(onDismissRequest = close) {
        Column(Modifier.width(520.dp).clip(RoundedCornerShape(20.dp)).background(c.background).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Conectar rádio Meshtastic", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = c.text)
            RomaSegmented(Transport.entries.map { it to it.label }, transport, { transport = it; notice = null })
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (transport) {
                    Transport.USB -> {
                        RomaCard {
                            if (ports.isEmpty()) RomaRow("Nenhuma porta encontrada", icon = RomaIcons.plugs, subtitle = "Ligue o rádio com um cabo USB de dados.")
                            ports.forEachIndexed { index, port ->
                                RomaRow(port.descriptivePortName.ifBlank { port.systemPortName }, icon = RomaIcons.plugs, subtitle = port.systemPortName, chevron = true) { connect(SerialLink(port)) }
                                if (index < ports.lastIndex) RomaRowDivider()
                            }
                        }
                        Hint("No Windows o rádio aparece como porta COM. Se não aparecer, instale o driver CP210x ou CH340 da placa. Feche outros programas que usam o rádio.")
                    }
                    Transport.BLUETOOTH -> {
                        RomaCard {
                            radios.forEachIndexed { index, item ->
                                RomaRow(item.label, icon = RomaIcons.bluetooth, subtitle = "Clique para conectar", chevron = true) { connectBle(item) }
                                if (index < radios.lastIndex) RomaRowDivider()
                            }
                            if (radios.isEmpty()) RomaRow(if (scanning) "Buscando rádios…" else "Nenhum rádio na lista", icon = RomaIcons.bluetooth)
                        }
                        Row(Modifier.padding(horizontal = 16.dp)) { RomaPrimaryButton(if (scanning) "Buscando…" else "Buscar rádios", ::scan, Modifier.fillMaxWidth(), enabled = !scanning, icon = RomaIcons.refresh) }
                        Hint("O computador se conecta ao rádio como um celular faria. Na primeira vez, digite o PIN mostrado na tela do rádio (ou o PIN fixo configurado nele).")
                    }
                    Transport.WIFI -> {
                        OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
                            label = { Text("Endereço do rádio (IP ou nome)") })
                        Row(Modifier.padding(horizontal = 16.dp)) {
                            RomaPrimaryButton("Conectar", {
                                val value = host.trim()
                                val port = value.substringAfterLast(':', "").toIntOrNull()
                                val name = if (port != null) value.substringBeforeLast(':') else value
                                if (name.isBlank()) notice = "Digite o endereço do rádio." else { prefs.put("host", value); connect(TcpLink(name, port ?: 4403)) }
                            }, Modifier.fillMaxWidth(), icon = RomaIcons.globe)
                        }
                        Hint("O rádio e o computador precisam estar na mesma rede. Ative o Wi‑Fi no rádio pelo app Meshtastic; a porta padrão é 4403.")
                    }
                }
                notice?.let { Text(it, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = c.accent) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { Spacer(Modifier.weight(1f)); TextButton(close) { Text("Cancelar", color = c.accent) } }
        }
    }

    pinFor?.let { target ->
        AlertDialog(
            onDismissRequest = { pinFor = null },
            title = { Text("Parear ${target.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Digite o PIN que aparece na tela do rádio. Rádios sem tela usam o PIN fixo configurado (o padrão do Meshtastic é 123456).")
                    OutlinedTextField(pin, { value -> pin = value.filter(Char::isDigit).take(6) }, singleLine = true, label = { Text("PIN") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val code = pin; pinFor = null
                    scope.launch {
                        val failure = withContext(Dispatchers.IO) { runCatching { BleBackend.current.pair(target, code) }.getOrElse { it.message } }
                        if (failure == null) connect(BleRadioLink(target)) else notice = failure
                    }
                }, enabled = pin.length == 6) { Text("Parear e conectar", color = c.accent) }
            },
            dismissButton = { TextButton(onClick = { pinFor = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = LocalRoma.current.muted)
}
