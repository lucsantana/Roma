// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bitchat.android.ui.QRCodeImage
import com.bitchat.android.ui.ScannerView
import java.util.Base64
import java.util.Locale
import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.User
import org.roma.messenger.RomaSettingsSwitch
import org.roma.messenger.audio.AudioEnvelope

private enum class Editor(val label: String) {
    IDENTITY("Identidade"), LORA("Região, perfil LoRa e saltos"), CHANNELS("Gerenciar canais"), IMPORT("Importar QR ou link")
}

@Composable
@SuppressLint("MissingPermission")
fun MeshtasticSettings(radio: MeshtasticViewModel) {
    var editor by remember { mutableStateOf<Editor?>(null) }
    var sharedLink by remember { mutableStateOf<String?>(null) }
    var confirmShare by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { editor = null; sharedLink = null; confirmShare = false }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(radio.ready) {
        if (!radio.ready) { editor = null; sharedLink = null; confirmShare = false }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RomaSettingsSwitch("Enviar textos em partes", radio.multiple, onChange = radio::updateMultiple)
        HorizontalDivider()
        Text(radio.state, style = MaterialTheme.typography.titleMedium)
        when {
            radio.ready || radio.state in listOf("Conectando", "Carregando configuração", "Conferindo configuração") -> {
                Row {
                    TextButton(radio::disconnect) { Text("Desconectar") }
                    TextButton({ radio.disconnect(); radio.scan() }, enabled = !radio.adminBusy) { Text("Trocar rádio") }
                }
            }
            else -> {
                if (radio.needsReview) TextButton(radio::reconnectForReview) { Text("Reconectar para conferir") }
                TextButton(radio::scan, enabled = !radio.scanning) { Text(if (radio.scanning) "Buscando…" else "Buscar rádio") }
            }
        }
        radio.radios.forEach { device ->
            TextButton({ radio.connect(device) }) { Text(runCatching { device.name }.getOrNull() ?: "Meshtastic") }
        }
        radio.adminStatus?.let { Text(it) }
        radio.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (radio.ready) {
            HorizontalDivider()
            for (item in Editor.entries) {
                val available = if (item == Editor.IDENTITY) radio.owner != null else radio.lora != null
                TextButton({ editor = item }, enabled = radio.canEdit && available) { Text(item.label) }
            }
            TextButton({ confirmShare = true }, enabled = !radio.adminBusy && radio.lora != null) { Text("Compartilhar canais") }
        }
    }
    editor?.let { RadioSettingsEditor(radio, it) { editor = null } }
    if (confirmShare) AlertDialog(
        onDismissRequest = { confirmShare = false }, title = { Text("Compartilhar canais e chaves?") },
        text = { Text("O QR e o link podem conter as chaves de todos os canais ativos.") },
        confirmButton = { TextButton({
            confirmShare = false
            val lora = radio.lora
            if (lora != null) runCatching { RadioChannelLink.encode(radio.editableChannels.values, lora) }
                .onSuccess { sharedLink = it }.onFailure { notice = it.message }
        }) { Text("Mostrar QR e link") } },
        dismissButton = { TextButton({ confirmShare = false }) { Text("Cancelar") } }
    )
    sharedLink?.let { link ->
        AlertDialog(onDismissRequest = { sharedLink = null }, title = { Text("Canais e chaves Meshtastic") },
            text = { Column(horizontalAlignment = Alignment.CenterHorizontally) { QRCodeImage(link, 230.dp) } },
            confirmButton = { TextButton({
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, link)
                }, "Compartilhar canais"))
                sharedLink = null
            }) { Text("Compartilhar link") } },
            dismissButton = { TextButton({ sharedLink = null }) { Text("Concluir") } })
    }
}

@Composable
private fun <T> RadioChoices(label: String, value: T, choices: List<T>, display: (T) -> String, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton({ expanded = true }) { Text("$label: ${display(value)}") }
        DropdownMenu(expanded, { expanded = false }) {
            for (choice in choices) {
                DropdownMenuItem(text = { Text(display(choice)) }, onClick = { select(choice); expanded = false })
            }
        }
    }
}

@Composable
private fun RadioSettingsEditor(radio: MeshtasticViewModel, editor: Editor, close: () -> Unit) {
    val revision = remember { radio.configRevision }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var longName by remember { mutableStateOf(radio.owner?.long_name.orEmpty()) }
    var shortName by remember { mutableStateOf(radio.owner?.short_name.orEmpty()) }
    var region by remember { mutableStateOf(radio.lora?.region ?: Config.LoRaConfig.RegionCode.UNSET) }
    var preset by remember { mutableStateOf(radio.lora?.let { if (it.use_preset) it.modem_preset else null }) }
    val presets = Config.LoRaConfig.ModemPreset.entries.toList()
    var hops by remember { mutableIntStateOf(radio.lora?.hop_limit?.coerceIn(0, 7) ?: 3) }
    var index by remember { mutableIntStateOf(0) }
    var channelName by remember { mutableStateOf(radio.editableChannels[0]?.settings?.name.orEmpty()) }
    var enabled by remember { mutableStateOf(true) }
    var changeKey by remember { mutableStateOf(false) }
    var psk by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var imported by remember { mutableStateOf<ChannelSet?>(null) }
    var replacing by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmation by remember { mutableStateOf<Pair<RadioEdit, String>?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) scanning = true
        else if (!allowed) error = "Câmera indisponível. Cole o link."
    }

    fun prepare() {
        try {
            val edit = when (editor) {
                Editor.IDENTITY -> {
                    val long = longName.trim()
                    val short = shortName.trim()
                    require(long.isNotEmpty() && short.isNotEmpty() && '\u0000' !in long && '\u0000' !in short &&
                        long.encodeToByteArray().size <= 39 && short.encodeToByteArray().size <= 4) {
                        "Use até 39 bytes para o nome longo e até 4 para o nome curto."
                    }
                    val owner = requireNotNull(radio.owner)
                    if (owner.long_name == long && owner.short_name == short) RadioEdit()
                    else RadioEdit(owner = User.build { long_name = long; short_name = short; is_licensed = owner.is_licensed })
                }
                Editor.LORA -> {
                    require(region != Config.LoRaConfig.RegionCode.UNSET) { "Escolha a região de operação." }
                    val current = requireNotNull(radio.lora)
                    val selected = preset
                    val proposed = current.newBuilder().apply {
                        this.region = region; hop_limit = hops
                        if (selected != null) { use_preset = true; modem_preset = selected }
                    }.build()
                    RadioChannelLink.validateLoRa(proposed)
                    RadioEdit(lora = proposed.takeUnless { it == current })
                }
                Editor.CHANNELS -> {
                    val current = radio.editableChannels[index]
                    val config = if (enabled) {
                        val name = channelName.trim()
                        val value = (current?.settings?.newBuilder() ?: ChannelSettings.Builder()).apply {
                            this.name = name
                            if (changeKey) this.psk = Base64.getDecoder().decode(psk).toByteString()
                        }.build()
                        require(RadioChannelLink.valid(value) && (index == 0 || name.isNotEmpty()) &&
                            radio.editableChannels.values.none {
                                it.index != index && it.role != Channel.Role.DISABLED &&
                                    it.settings?.name.orEmpty().lowercase(Locale.ROOT) == name.lowercase(Locale.ROOT)
                            }) { "Use um nome único de até 11 bytes e uma chave Meshtastic válida." }
                        value
                    } else current?.settings
                    val proposed = Channel.build {
                        this.index = index
                        role = if (index == 0) Channel.Role.PRIMARY else if (enabled) Channel.Role.SECONDARY else Channel.Role.DISABLED
                        settings = config
                    }
                    RadioEdit(channels = listOf(proposed).filterNot { it == current })
                }
                Editor.IMPORT -> RadioChannelLink.edit(requireNotNull(imported), replacing, radio.editableChannels, requireNotNull(radio.lora))
            }
            require(edit.commands().isNotEmpty()) { "Nenhuma alteração." }
            val lines = buildList {
                edit.owner?.let { add("Identidade: ${it.long_name} · ${it.short_name}") }
                edit.channels.forEach { value ->
                    val label = if (value.role == Channel.Role.DISABLED) "Desativar" else value.settings?.name.orEmpty().ifEmpty { "Canal padrão" }
                    add("Slot ${value.index}: $label")
                }
                edit.lora?.let { value ->
                    val current = radio.lora?.let(RadioChannelLink::parameters).orEmpty()
                    val next = RadioChannelLink.parameters(value)
                    for (field in (current.keys + next.keys).sorted()) {
                        if (current[field] != next[field]) add("$field: ${current[field] ?: "—"} → ${next[field] ?: "—"}")
                    }
                }
                add("O rádio pode reiniciar. Reconecte o mesmo rádio para conferir as alterações.")
            }
            confirmation = edit to lines.joinToString("\n")
            error = null
        } catch (e: Exception) { error = e.message ?: "Configuração inválida." }
    }

    Dialog(onDismissRequest = close) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(editor.label, style = MaterialTheme.typography.titleLarge)
                when (editor) {
                    Editor.IDENTITY -> {
                        OutlinedTextField(longName, { longName = it }, label = { Text("Nome longo") }, singleLine = true)
                        OutlinedTextField(shortName, { shortName = it }, label = { Text("Nome curto") }, singleLine = true)
                    }
                    Editor.LORA -> {
                        RadioChoices("Região", region, Config.LoRaConfig.RegionCode.entries, { it.name }, { region = it })
                        val profiles = if (radio.lora?.use_preset == false) listOf(null) + presets else presets
                        RadioChoices("Perfil", preset, profiles, { it?.name ?: "Personalizado atual" }, { preset = it })
                        RadioChoices("Saltos", hops, (0..7).toList(), Int::toString, { hops = it })
                    }
                    Editor.CHANNELS -> {
                        RadioChoices("Slot", index, (0..7).toList(), { "$it · ${radio.channels[it] ?: "Desativado"}" }) { slot ->
                            val channel = radio.editableChannels[slot]
                            index = slot; channelName = channel?.settings?.name.orEmpty()
                            enabled = slot == 0 || channel != null && channel.role != Channel.Role.DISABLED
                            changeKey = false; psk = ""
                        }
                        if (index != 0) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Canal ativo", Modifier.weight(1f)); Switch(enabled, { enabled = it })
                        }
                        if (enabled) {
                            OutlinedTextField(channelName, { channelName = it }, label = { Text("Nome do canal") }, singleLine = true)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Alterar chave", Modifier.weight(1f)); Switch(changeKey, { changeKey = it })
                            }
                            if (changeKey) {
                                OutlinedTextField(psk, { psk = it }, label = { Text("Chave Base64 (vazio desativa)") },
                                    singleLine = true, visualTransformation = PasswordVisualTransformation())
                                TextButton({ psk = AudioEnvelope.newKey() }) { Text("Gerar chave de 256 bits") }
                            }
                        }
                    }
                    Editor.IMPORT -> {
                        OutlinedTextField(link, { link = it; imported = null }, label = { Text("Link oficial do Meshtastic") },
                            singleLine = true, visualTransformation = PasswordVisualTransformation())
                        Row {
                            TextButton({ camera.launch(Manifest.permission.CAMERA) }) { Text("Ler QR") }
                            TextButton({
                                runCatching { RadioChannelLink.decode(link) }.onSuccess {
                                    imported = it; replacing = false; error = null
                                }.onFailure { error = "O link não pôde ser importado. Verifique o formato e os canais." }
                            }, enabled = link.isNotEmpty()) { Text("Prévia do link") }
                        }
                        imported?.let { set ->
                            RadioChoices("Importação", replacing, listOf(false, true), { if (it) "Substituir" else "Adicionar" }, { replacing = it })
                            set.settings.forEach { Text(it.name.ifEmpty { "Canal padrão" }) }
                            set.lora_config?.let { RadioChannelLink.parameters(it).forEach { (field, value) -> Text("$field: $value") } }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row {
                    TextButton(close) { Text("Voltar") }
                    Button(::prepare, enabled = editor != Editor.IMPORT || imported != null) {
                        Text(if (editor == Editor.IMPORT) "Revisar importação" else "Revisar alterações")
                    }
                }
            }
        }
    }
    if (scanning) Dialog(onDismissRequest = { scanning = false }) {
        Surface {
            Column(Modifier.padding(16.dp)) {
                Box(Modifier.fillMaxWidth().height(300.dp)) {
                    ScannerView(onScan = { if (scanning) { link = it; imported = null; scanning = false } },
                        onUnavailable = { error = "Câmera indisponível. Cole o link."; scanning = false })
                }
                TextButton({ scanning = false }) { Text("Cancelar") }
            }
        }
    }
    confirmation?.let { (edit, summary) ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text("Aplicar no rádio?") },
            text = { Text(summary, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) },
            confirmButton = { Button({ radio.applyEdit(edit, revision); close() }) { Text("Aplicar") } },
            dismissButton = { TextButton({ confirmation = null }) { Text("Voltar") } })
    }
}
