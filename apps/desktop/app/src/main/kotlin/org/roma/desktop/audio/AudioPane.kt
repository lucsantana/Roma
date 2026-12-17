// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.audio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.roma.desktop.LocalRoma
import org.roma.desktop.RomaChip
import org.roma.desktop.RomaGlyph
import org.roma.desktop.RomaLargeTitle
import org.roma.desktop.RomaPrimaryButton
import org.roma.desktop.RomaSecondaryButton
import org.roma.desktop.generated.RomaIcons
import org.roma.desktop.platform.FileDialogs
import org.roma.desktop.platform.LocalAppWindow
import org.roma.messenger.audio.AudioEntry
import java.text.DateFormat
import java.util.Date

/**
 * Áudio on desktop: the phone's single conversation with an encryption lock in the composer, one big
 * listen button, and SSTV images with their gallery. Key, VOX and devices live in Ajustes › Áudio.
 * Enter transmits, Shift+Enter adds a line.
 */
@Composable
fun AudioPane(model: AudioModel, onOpenSettings: () -> Unit) {
    val c = LocalRoma.current
    var selectedImage by remember { mutableStateOf<AudioEntry?>(null) }
    LaunchedEffect(model.ready) { if (!model.ready) selectedImage = null }
    LaunchedEffect(model.sstv) { selectedImage = null; model.markRead(if (model.sstv) null else "text") }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            RomaLargeTitle("Áudio", Modifier.weight(1f))
            IconButton(onClick = onOpenSettings) { RomaGlyph(RomaIcons.sliders, tint = c.muted, description = "Ajustes de áudio") }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RomaChip("Mensagens", !model.sstv, badge = if (model.sstv) model.unread else 0, enabled = !model.busy) { model.sstv = false }
            RomaChip("Imagens SSTV", model.sstv, enabled = !model.busy) { model.sstv = true }
        }
        ListenCard(model) { if (model.busy) model.stop() else model.listen() }
        model.error?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = c.accent) }
        if (!model.ready) Text("Carregando histórico de áudio…", Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
        if (model.sstv) ImagesPane(model, onOpen = { selectedImage = it }) else MessagesPane(model)
    }
    selectedImage?.let { entry -> GalleryDetail(model, entry) { selectedImage = null } }
}

@Composable
private fun ListenCard(model: AudioModel, onPrimary: () -> Unit) {
    val c = LocalRoma.current
    val label = if (model.busy) "Parar" else if (model.sstv) "Ouvir imagem SSTV" else "Ouvir mensagens"
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(if (model.busy) c.outgoing else c.surface).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier.size(60.dp).clip(CircleShape).background(if (model.busy) c.text else c.accent)
                .clickable(enabled = model.ready, role = Role.Button, onClick = onPrimary).semantics { contentDescription = label },
            contentAlignment = Alignment.Center
        ) { RomaGlyph(if (model.busy) RomaIcons.stop else RomaIcons.microphone, size = 26.dp, tint = if (model.busy) c.background else c.onAccent) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (model.listening) "Ouvindo…" else if (model.busy) "Transmitindo…" else "Clique para ouvir",
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text)
            Text(if (model.busy) model.status else "Entrada: ${model.input ?: "padrão do sistema"} · Saída: ${model.output ?: "padrão do sistema"}",
                style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 2)
            if (model.busy) LinearProgressIndicator(progress = { model.progress }, modifier = Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surfaceVariant)
        }
    }
}

@Composable
private fun ColumnScope.MessagesPane(model: AudioModel) {
    val c = LocalRoma.current
    val list = rememberLazyListState()
    LaunchedEffect(model.messages.lastOrNull()?.id) { if (model.messages.isNotEmpty()) list.animateScrollToItem(model.messages.size) }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "more") {
            if ("secure" in model.more || "open" in model.more) TextButton(
                onClick = { model.loadMore("secure"); model.loadMore("open") },
                enabled = "secure" !in model.loadingPages && "open" !in model.loadingPages,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Carregar mensagens anteriores", color = c.accent) }
            if (model.messages.isEmpty() && model.ready) Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RomaGlyph(RomaIcons.audio, size = 36.dp, tint = c.accent)
                Text("Nenhuma mensagem por áudio ainda", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text)
                Text("Conecte o rádio, clique em ouvir para receber ou escreva abaixo para transmitir.", style = MaterialTheme.typography.bodyMedium, color = c.muted)
            }
        }
        items(model.messages, key = { it.id }) { entry -> Bubble(model, entry) }
    }
    Composer(model)
}

@Composable
private fun Bubble(model: AudioModel, entry: AudioEntry) {
    val c = LocalRoma.current
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (entry.outgoing) Arrangement.End else Arrangement.Start) {
        Box {
            Column(
                Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(16.dp)).background(if (entry.outgoing) c.outgoing else c.surface)
                    .clickable { menu = true }.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val tint = if (entry.encrypted) c.status else c.accent
                    RomaGlyph(if (entry.encrypted) RomaIcons.lock else RomaIcons.lockOpen, size = 13.dp, tint = tint)
                    Text(if (entry.encrypted) "Criptografada" else "Aberta", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = tint)
                }
                Text(entry.text.orEmpty(), color = c.text)
                Text("${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(entry.time))} · ${entry.state}", style = MaterialTheme.typography.labelSmall, color = c.muted)
            }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Excluir", color = c.accent) }, enabled = entry.state != "Transmitindo", onClick = { menu = false; model.delete(entry) })
            }
        }
    }
}

@Composable
private fun Composer(model: AudioModel) {
    val c = LocalRoma.current
    val limit = if (model.encrypted) 95 else 170
    val bytes = model.draft.toByteArray(Charsets.UTF_8).size
    val canSend = model.ready && !model.busy && model.draft.isNotEmpty() && bytes <= limit
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val lockLabel = if (model.encrypted) "Criptografia ligada" else "Criptografia desligada"
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (model.encrypted) c.statusContainer else c.outgoing)
                    .clickable(enabled = !model.busy, role = Role.Switch) { model.encrypted = !model.encrypted }
                    .semantics { contentDescription = lockLabel; stateDescription = lockLabel },
                contentAlignment = Alignment.Center
            ) { RomaGlyph(if (model.encrypted) RomaIcons.lock else RomaIcons.lockOpen, tint = if (model.encrypted) c.status else c.accent) }
            Row(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(c.surface).padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.weight(1f)) {
                    if (model.draft.isEmpty()) Text(if (model.encrypted) "Mensagem criptografada" else "Mensagem aberta", color = c.muted)
                    BasicTextField(model.draft, { model.draft = it }, maxLines = 4,
                        textStyle = TextStyle(color = c.text, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                            val send = event.type == KeyEventType.KeyDown && event.key == Key.Enter && !event.isShiftPressed
                            if (send && canSend) model.send()
                            send
                        })
                }
                Text("$bytes/$limit", style = MaterialTheme.typography.labelMedium, color = if (bytes > limit) c.accent else c.muted,
                    modifier = Modifier.semantics { contentDescription = "$bytes de $limit bytes" })
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (canSend) c.accent else c.accent.copy(alpha = .45f))
                    .clickable(enabled = canSend, role = Role.Button) { model.send() }.semantics { contentDescription = "Transmitir" },
                contentAlignment = Alignment.Center
            ) { RomaGlyph(RomaIcons.send, tint = c.onAccent) }
        }
        Text(if (model.encrypted) "Só quem tem a mesma chave consegue ler. Segure o PTT do rádio ao transmitir." else "Aberta: qualquer receptor compatível pode ler.",
            Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.labelMedium, color = if (model.encrypted) c.muted else c.accent)
    }
}

@Composable
private fun ColumnScope.ImagesPane(model: AudioModel, onOpen: (AudioEntry) -> Unit) {
    val c = LocalRoma.current
    val window = LocalAppWindow.current
    val scope = rememberCoroutineScope()
    fun pick() {
        val epoch = model.contentEpoch
        val file = FileDialogs.openImage(window, "Escolher imagem para transmitir") ?: return
        scope.launch {
            try {
                val pixels = withContext(Dispatchers.IO) { Pixels.read(file) }
                if (model.contentEpoch == epoch && model.ready && !model.busy) model.photo = pixels
            } catch (_: Exception) { model.error = "Não foi possível abrir essa imagem." }
        }
    }
    val photo = remember(model.photo) { Pixels.bitmap(model.photo) }
    val received = remember(model.receivedImage) { model.receivedImage?.let(Pixels::bitmap) }
    Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(4f / 3).clip(RoundedCornerShape(16.dp))) {
                Image(photo, "Imagem a transmitir", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Text("Robot 36 · 320 × 240 · ~37 s", Modifier.align(Alignment.BottomStart).padding(10.dp).background(Color.Black.copy(alpha = .65f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RomaSecondaryButton("Escolher imagem", ::pick, Modifier.weight(1f), enabled = !model.busy, icon = RomaIcons.image)
                RomaPrimaryButton("Transmitir", { model.send() }, Modifier.weight(1f), enabled = model.ready && !model.busy, icon = RomaIcons.send)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RomaGlyph(RomaIcons.lockOpen, size = 14.dp, tint = c.accent)
                Text(" Imagens SSTV não têm criptografia.", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = c.accent)
                TextButton(onClick = { model.photo = Pixels.testImage() }, enabled = !model.busy) { Text("Imagem de teste", color = c.accent) }
            }
            received?.let {
                Text(if (model.receivedComplete) "Imagem recebida" else "Recebendo imagem… pode estar incompleta", fontWeight = FontWeight.SemiBold, color = c.text)
                Image(it, "Imagem SSTV recebida", Modifier.fillMaxWidth().aspectRatio(4f / 3).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop)
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Galeria", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text)
                Text("${model.gallery.size} imagens", style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            if (model.gallery.isEmpty()) Text("Imagens recebidas completas e envios concluídos aparecem aqui.", style = MaterialTheme.typography.bodySmall, color = c.muted)
            model.gallery.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { entry ->
                        Box(Modifier.weight(1f).aspectRatio(4f / 3).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { onOpen(entry) }
                            .semantics { contentDescription = if (entry.outgoing) "Imagem enviada" else "Imagem recebida" }) {
                            Thumbnail(model, entry, Modifier.fillMaxSize())
                            Text(if (entry.outgoing) "Enviada" else "Recebida", Modifier.align(Alignment.BottomStart).padding(4.dp)
                                .background(Color.Black.copy(alpha = .65f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                                color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if ("photo" in model.more) TextButton(onClick = { model.loadMore("photo") }, enabled = "photo" !in model.loadingPages) { Text("Carregar mais imagens", color = c.accent) }
        }
    }
}

@Composable
private fun Thumbnail(model: AudioModel, entry: AudioEntry, modifier: Modifier) {
    var bitmap by remember(entry.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(entry.id) {
        try { val pixels = model.pixels(entry); bitmap = withContext(Dispatchers.Default) { Pixels.bitmap(pixels) } }
        catch (_: kotlinx.coroutines.CancellationException) { }
        catch (_: Exception) { model.error = "Não foi possível abrir a imagem arquivada. Os dados foram preservados." }
    }
    bitmap?.let { Image(it, "Imagem SSTV", modifier) } ?: Box(modifier.background(LocalRoma.current.surfaceVariant))
}

@Composable
private fun GalleryDetail(model: AudioModel, entry: AudioEntry, close: () -> Unit) {
    val c = LocalRoma.current
    val window = LocalAppWindow.current
    val scope = rememberCoroutineScope()
    var pixels by remember(entry.id) { mutableStateOf<IntArray?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(entry.id) {
        try { pixels = model.pixels(entry) }
        catch (_: kotlinx.coroutines.CancellationException) { }
        catch (_: Exception) { notice = "Não foi possível abrir a imagem. Os dados foram preservados." }
    }
    fun export() {
        val image = pixels ?: return
        val file = FileDialogs.savePng(window, "Salvar imagem", "roma-sstv-${entry.id.take(13)}.png") ?: return
        scope.launch {
            notice = try { withContext(Dispatchers.IO) { Pixels.savePng(image, file) }; "Imagem salva em ${file.name}." }
            catch (e: Exception) { "Não foi possível salvar: ${e.message}" }
        }
    }
    Dialog(onDismissRequest = close) {
        Column(Modifier.width(560.dp).clip(RoundedCornerShape(16.dp)).background(c.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (entry.outgoing) "Imagem enviada" else "Imagem recebida", style = MaterialTheme.typography.titleMedium, color = c.text)
            pixels?.let { Image(remember(it) { Pixels.bitmap(it) }, "Imagem SSTV", Modifier.fillMaxWidth().aspectRatio(4f / 3).clip(RoundedCornerShape(12.dp))) }
            Text(DateFormat.getDateTimeInstance().format(Date(entry.time)), color = c.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ pixels?.let { model.photo = it }; close() }, enabled = pixels != null && !model.busy) { Text("Usar para transmitir", color = c.accent) }
                TextButton(::export, enabled = pixels != null) { Text("Salvar como PNG…", color = c.accent) }
                Spacer(Modifier.weight(1f))
                TextButton({ model.delete(entry); close() }) { Text("Excluir do ROMA", color = c.accent) }
            }
            Text("Cópias salvas ficam fora da limpeza do ROMA.", style = MaterialTheme.typography.bodySmall, color = c.muted)
            notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.text) }
            Row { Spacer(Modifier.weight(1f)); TextButton(close) { Text("Fechar", color = c.accent) } }
        }
    }
}
