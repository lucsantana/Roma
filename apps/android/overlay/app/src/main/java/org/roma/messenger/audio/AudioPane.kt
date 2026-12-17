// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bitchat.android.R
import com.bitchat.android.ui.QRCodeImage
import com.bitchat.android.ui.ScannerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.roma.messenger.LocalRomaColors
import org.roma.messenger.RomaCard
import org.roma.messenger.RomaChip
import org.roma.messenger.RomaGlyph
import org.roma.messenger.RomaIconTile
import org.roma.messenger.RomaLargeTitle
import org.roma.messenger.RomaPrimaryButton
import org.roma.messenger.RomaRow
import org.roma.messenger.RomaRowDivider
import org.roma.messenger.RomaSecondaryButton
import org.roma.messenger.RomaSectionHeader
import org.roma.messenger.RomaToggleRow
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date

/**
 * Audio workspace: one conversation with an encryption lock in the composer, one big listen button,
 * and SSTV images with their gallery. Key, VOX and storage live in Settings › Audio.
 */
@Composable
fun AudioPane(model: AudioViewModel = viewModel()) {
    val c = LocalRomaColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    var permissionPending by remember { mutableStateOf(false) }
    var selectedImage by remember { mutableStateOf<AudioEntry?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (permissionPending) {
            permissionPending = false
            if (allowed && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) model.listen()
            else if (!allowed) model.error = "Autorize o microfone para receber por áudio."
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val epoch = model.contentEpoch
        if (uri != null) scope.launch {
            try {
                val image = withContext(Dispatchers.IO) {
                    val bitmap = if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val scale = minOf(640f/info.size.width, 480f/info.size.height, 1f)
                        decoder.setTargetSize(maxOf(1, (info.size.width*scale).toInt()), maxOf(1, (info.size.height*scale).toInt()))
                    } else {
                        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
                        require(options.outWidth > 0 && options.outHeight > 0)
                        options.inSampleSize = maxOf(1, maxOf(options.outWidth/640, options.outHeight/480)); options.inJustDecodeBounds = false
                        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) } ?: error("Imagem inválida.")
                    }
                    try { AudioViewModel.fit(bitmap) } finally { bitmap.recycle() }
                }
                if (model.contentEpoch == epoch && model.ready && !model.busy) model.photo = image
            } catch (_: Exception) { model.error = "Não foi possível abrir essa imagem." }
        }
    }
    DisposableEffect(view, model.busy) {
        val previous = view.keepScreenOn
        if (model.busy) view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    DisposableEffect(model, owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { permissionPending = false; model.stop() }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { permissionPending = false; owner.lifecycle.removeObserver(observer); model.stop(); model.markRead(null) }
    }
    LaunchedEffect(model.ready) { if (!model.ready) selectedImage = null }
    LaunchedEffect(model.sstv) { selectedImage = null; model.markRead(if (model.sstv) null else "text") }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val unread = model.messages.count { it.text != null && it.unread }
            RomaChip("Mensagens", !model.sstv, badge = if (model.sstv) unread else 0, enabled = !model.busy) { model.sstv = false }
            RomaChip("Imagens SSTV", model.sstv, enabled = !model.busy) { model.sstv = true }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { showSettings = true }, enabled = !model.busy) {
                RomaGlyph(R.drawable.roma_ic_sliders, tint = c.muted, description = "Ajustes de áudio")
            }
        }
        ListenCard(model) {
            if (model.busy) model.stop() else { permissionPending = true; microphone.launch(Manifest.permission.RECORD_AUDIO) }
        }
        model.error?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = c.accent) }
        if (!model.ready) Text("Carregando histórico de áudio…", Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
        if (model.sstv) ImagesPane(model, onPick = { picker.launch("image/*") }, onOpen = { selectedImage = it })
        else MessagesPane(model)
    }
    if (showSettings) Dialog(onDismissRequest = { showSettings = false }) {
        Surface(shape = RoundedCornerShape(24.dp), color = c.background) {
            Column(Modifier.heightIn(max = 640.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showSettings = false }) { Text("Concluir", color = c.accent, fontWeight = FontWeight.SemiBold) }
                }
                AudioSettings(model)
            }
        }
    }
    selectedImage?.let { entry -> AudioGalleryDetail(model, entry) { selectedImage = null } }
}

@Composable
private fun ListenCard(model: AudioViewModel, onPrimary: () -> Unit) {
    val c = LocalRomaColors.current
    val label = if (model.busy) "Parar" else if (model.sstv) "Ouvir imagem SSTV" else "Ouvir mensagens"
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(if (model.busy) c.outgoing else c.surface).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier.size(60.dp).clip(CircleShape).background(if (model.busy) c.text else c.accent)
                .clickable(enabled = model.ready, role = Role.Button, onClick = onPrimary).semantics { contentDescription = label },
            contentAlignment = Alignment.Center
        ) {
            RomaGlyph(if (model.busy) R.drawable.roma_ic_stop else R.drawable.roma_ic_microphone, size = 26.dp, tint = if (model.busy) c.background else c.onAccent)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (model.listening) "Ouvindo…" else if (model.busy) "Transmitindo…" else "Toque para ouvir",
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text)
            Text(if (model.busy) model.status else if (model.sstv) "Recebe imagens pelo microfone ou cabo USB" else "Recebe mensagens pelo microfone ou cabo USB",
                style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 2)
            if (model.busy) LinearProgressIndicator(progress = { model.progress }, modifier = Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surfaceVariant)
        }
    }
}

@Composable
private fun ColumnScope.MessagesPane(model: AudioViewModel) {
    val c = LocalRomaColors.current
    val list = rememberLazyListState()
    LaunchedEffect(model.messages.lastOrNull()?.id) { if (model.messages.isNotEmpty()) list.animateScrollToItem(model.messages.size) }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "more") {
            if ("secure" in model.more || "open" in model.more) TextButton(
                onClick = { model.loadMore("secure"); model.loadMore("open") },
                enabled = "secure" !in model.loadingPages && "open" !in model.loadingPages,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Carregar mensagens anteriores", color = c.accent) }
            if (model.messages.isEmpty() && model.ready) Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RomaGlyph(R.drawable.roma_ic_audio, size = 36.dp, tint = c.accent)
                Text("Nenhuma mensagem por áudio ainda", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text)
                Text("Conecte o rádio, toque em ouvir para receber ou escreva abaixo para transmitir.", style = MaterialTheme.typography.bodyMedium, color = c.muted)
            }
        }
        items(model.messages, key = { it.id }) { entry -> AudioBubble(model, entry) }
    }
    Composer(model)
}

@Composable
private fun AudioBubble(model: AudioViewModel, entry: AudioEntry) {
    val c = LocalRomaColors.current
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (entry.outgoing) Arrangement.End else Arrangement.Start) {
        Box {
            Column(
                Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(16.dp)).background(if (entry.outgoing) c.outgoing else c.surface)
                    .clickable { menu = true }.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val tint = if (entry.encrypted) c.status else c.accent
                    RomaGlyph(if (entry.encrypted) R.drawable.roma_ic_lock else R.drawable.roma_ic_lock_open, size = 13.dp, tint = tint)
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
private fun Composer(model: AudioViewModel) {
    val c = LocalRomaColors.current
    val limit = if (model.encrypted) 95 else 170
    val bytes = model.draft.toByteArray(Charsets.UTF_8).size
    val canSend = model.ready && !model.busy && model.draft.isNotEmpty() && bytes <= limit
    Column(Modifier.fillMaxWidth().imePadding().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val lockLabel = if (model.encrypted) "Criptografia ligada" else "Criptografia desligada"
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (model.encrypted) c.statusContainer else c.outgoing)
                    .clickable(enabled = !model.busy, role = Role.Switch) { model.encrypted = !model.encrypted }
                    .semantics { contentDescription = lockLabel; stateDescription = lockLabel },
                contentAlignment = Alignment.Center
            ) { RomaGlyph(if (model.encrypted) R.drawable.roma_ic_lock else R.drawable.roma_ic_lock_open, tint = if (model.encrypted) c.status else c.accent) }
            Row(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(c.surface).padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.weight(1f)) {
                    if (model.draft.isEmpty()) Text(if (model.encrypted) "Mensagem criptografada" else "Mensagem aberta", color = c.muted)
                    BasicTextField(model.draft, { model.draft = it }, maxLines = 4, textStyle = TextStyle(color = c.text, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
                        cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth())
                }
                Text("$bytes/$limit", style = MaterialTheme.typography.labelMedium, color = if (bytes > limit) c.accent else c.muted,
                    modifier = Modifier.semantics { contentDescription = "$bytes de $limit bytes" })
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (canSend) c.accent else c.accent.copy(alpha = .45f))
                    .clickable(enabled = canSend, role = Role.Button) { model.send() }.semantics { contentDescription = "Transmitir" },
                contentAlignment = Alignment.Center
            ) { RomaGlyph(R.drawable.roma_ic_send, tint = c.onAccent) }
        }
        Text(if (model.encrypted) "Só quem tem a mesma chave consegue ler. Segure o PTT do rádio ao transmitir." else "Aberta: qualquer receptor compatível pode ler.",
            Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.labelMedium, color = if (model.encrypted) c.muted else c.accent)
    }
}

@Composable
private fun ColumnScope.ImagesPane(model: AudioViewModel, onPick: () -> Unit, onOpen: (AudioEntry) -> Unit) {
    val c = LocalRomaColors.current
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3).clip(RoundedCornerShape(16.dp))) {
            Image(model.photo.asImageBitmap(), "Imagem a transmitir", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Text("Robot 36 · 320 × 240 · ~37 s", Modifier.align(Alignment.BottomStart).padding(10.dp).background(Color.Black.copy(alpha = .65f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RomaSecondaryButton("Escolher foto", onPick, Modifier.weight(1f), enabled = !model.busy, icon = R.drawable.roma_ic_image)
            RomaPrimaryButton("Transmitir", { model.send() }, Modifier.weight(1f), enabled = model.ready && !model.busy, icon = R.drawable.roma_ic_send)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RomaGlyph(R.drawable.roma_ic_lock_open, size = 14.dp, tint = c.accent)
            Text(" Imagens SSTV não têm criptografia.", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = c.accent)
            TextButton(onClick = { model.photo = AudioViewModel.testImage() }, enabled = !model.busy) { Text("Imagem de teste", color = c.accent) }
        }
        model.receivedImage?.let {
            Text(if (model.receivedComplete) "Imagem recebida" else "Recebendo imagem… pode estar incompleta", fontWeight = FontWeight.SemiBold, color = c.text)
            Image(it.asImageBitmap(), "Imagem SSTV recebida", Modifier.fillMaxWidth().aspectRatio(4f / 3).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop)
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Galeria", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.text)
            Text("${model.gallery.size} imagens", style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
        if (model.gallery.isEmpty()) Text("Imagens recebidas completas e envios concluídos aparecem aqui.", style = MaterialTheme.typography.bodySmall, color = c.muted)
        model.gallery.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { entry ->
                    Box(Modifier.weight(1f).aspectRatio(4f / 3).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { onOpen(entry) }
                        .semantics { contentDescription = if (entry.outgoing) "Imagem enviada" else "Imagem recebida" }) {
                        AudioGalleryThumbnail(model, entry, Modifier.fillMaxSize())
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

/** Settings › Audio: shared key pairing, VOX, transmission tips and storage. */
@Composable
fun AudioSettings(model: AudioViewModel) {
    val c = LocalRomaColors.current
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var showQR by remember { mutableStateOf(false) }
    var scanner by remember { mutableStateOf(false) }
    var cameraPending by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var proposedKey by remember { mutableStateOf<String?>(null) }
    var keyInput by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val locked = model.busy || !model.ready
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (cameraPending) {
            cameraPending = false
            if (allowed && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) scanner = true
            else if (!allowed) model.error = "Autorize a câmera nas configurações ou cole a chave."
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) { showQR = false; scanner = false; pasting = false; proposedKey = null; keyInput = "" }
            if (event == Lifecycle.Event.ON_STOP) cameraPending = false
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); showQR = false; scanner = false; keyInput = "" }
    }
    LaunchedEffect(model.ready) { if (!model.ready) { showQR = false; scanner = false; proposedKey = null; keyInput = "" } }
    val fingerprint = remember(model.sharedKey) {
        MessageDigest.getInstance("SHA-256").digest(model.sharedKey.toByteArray()).take(4).joinToString("") { "%02X".format(it) }.let { "${it.take(4)} · ${it.takeLast(4)}" }
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
        RomaLargeTitle("Áudio")
        RomaSectionHeader("Chave das mensagens criptografadas")
        RomaCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RomaIconTile(R.drawable.roma_ic_key)
                    Column {
                        Text("Chave ativa · AES-256-GCM", fontWeight = FontWeight.SemiBold, color = c.text)
                        Text("Impressão: $fingerprint", style = MaterialTheme.typography.bodySmall, color = c.muted)
                    }
                }
                if (showQR) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { QRCodeImage(AudioPairing.PREFIX + model.sharedKey, 220.dp) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RomaSecondaryButton(if (showQR) "Ocultar QR" else "Mostrar QR", { showQR = !showQR }, Modifier.weight(1f), enabled = !locked)
                    RomaSecondaryButton("Ler QR", { cameraPending = true; camera.launch(Manifest.permission.CAMERA) }, Modifier.weight(1f), enabled = !locked && !cameraPending)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RomaSecondaryButton("Colar chave", { keyInput = ""; pasting = true }, Modifier.weight(1f), enabled = !locked)
                    RomaSecondaryButton("Gerar nova", { proposedKey = AudioEnvelope.newKey() }, Modifier.weight(1f), enabled = !locked)
                }
                TextButton(onClick = {
                    val clip = ClipData.newPlainText("ROMA Audio key", model.sharedKey)
                    if (Build.VERSION.SDK_INT >= 33) clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
                }, enabled = !locked) { Text("Copiar chave", color = c.accent, fontWeight = FontWeight.SemiBold) }
                Text("O QR e a chave dão acesso às mensagens. Mostre só para quem vai conversar com você.", style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
        }
        RomaSectionHeader("Transmissão")
        RomaCard {
            RomaToggleRow("Preparar VOX", model.vox, { model.vox = it; model.saveSettings() },
                subtitle = "Adiciona 1 s de tom antes de cada envio para acionar o rádio.", enabled = !locked)
            RomaRowDivider(16.dp)
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RomaGlyph(R.drawable.roma_ic_info, size = 20.dp, tint = c.muted)
                Text("O áudio sai pelo alto-falante ou cabo USB. Segure o PTT antes de transmitir e solte ao terminar, ou use VOX no rádio. Use volume moderado para não distorcer. A escuta para sozinha após 60 s sem sinal, e a tela fica acesa durante envio e recepção.",
                    style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
        }
        RomaSectionHeader("Armazenamento", danger = true)
        RomaCard {
            RomaRow("Apagar histórico, galeria e chave de áudio", icon = R.drawable.roma_ic_trash, destructive = true, enabled = !model.busy) { confirmClear = true }
        }
        Text("Fotos já exportadas para a galeria do aparelho não são apagadas.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.muted)
    }

    if (scanner) Dialog(onDismissRequest = { scanner = false }) {
        Surface(shape = RoundedCornerShape(16.dp), color = c.surface) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Ler chave ROMA", style = MaterialTheme.typography.titleMedium, color = c.text)
                Box(Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(12.dp))) {
                    ScannerView(onScan = { value ->
                        if (scanner && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && model.ready && !model.busy) {
                            try { proposedKey = AudioPairing.key(value, qr = true) } catch (e: Exception) { model.error = e.message }
                            scanner = false
                        }
                    }, onUnavailable = { model.error = "Câmera indisponível. Cole a chave ou tente novamente."; scanner = false })
                }
                TextButton(onClick = { scanner = false }) { Text("Cancelar", color = c.accent) }
            }
        }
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
        if (!pasting && !scanner) AlertDialog(onDismissRequest = { proposedKey = null }, title = { Text("Substituir a chave compartilhada?") },
            text = { Text("Use a mesma chave no outro celular. O histórico será mantido.") },
            confirmButton = { TextButton({ model.saveSettings(key); proposedKey = null; showQR = false }) { Text("Substituir", color = c.accent) } },
            dismissButton = { TextButton({ proposedKey = null }) { Text("Cancelar") } })
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Apagar tudo de Áudio?") },
        text = { Text("Histórico, galeria e chave serão removidos. Fotos exportadas não serão apagadas.") },
        confirmButton = { TextButton({ confirmClear = false; showQR = false; keyInput = ""; model.clear() }) { Text("Apagar", color = c.accent) } },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Cancelar") } })
}

@Composable
private fun AudioGalleryThumbnail(model: AudioViewModel, entry: AudioEntry, modifier: Modifier) {
    var bitmap by remember(entry.id) {mutableStateOf<Bitmap?>(null)}
    LaunchedEffect(entry.id) {
        try {val pixels=model.pixels(entry); bitmap=withContext(Dispatchers.Default) {Bitmap.createBitmap(pixels,320,240,Bitmap.Config.ARGB_8888)}}
        catch(_:kotlinx.coroutines.CancellationException) { }
        catch(_:Exception) {model.error="Não foi possível abrir a imagem arquivada. Os dados foram preservados."}
    }
    bitmap?.let {Image(it.asImageBitmap(), "Imagem SSTV", modifier)} ?: Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
}

@Composable
private fun AudioGalleryDetail(model: AudioViewModel, entry: AudioEntry, close: () -> Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var pixels by remember(entry.id) {mutableStateOf<IntArray?>(null)}
    var bitmap by remember(entry.id) {mutableStateOf<Bitmap?>(null)}
    var notice by remember {mutableStateOf<String?>(null)}
    var saving by remember {mutableStateOf(false)}
    fun export() {
        val image=pixels ?: return
        saving=true
        scope.launch {
            try {AudioPhotoExport.save(context,image); notice="Imagem salva em Fotos."}
            catch(e:Exception) {notice="Não foi possível salvar em Fotos: ${e.message}"}
            finally {saving=false}
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {allowed -> if(allowed) export() else notice="Autorize o armazenamento nas configurações para salvar em Fotos."}
    LaunchedEffect(entry.id) {
        try {val value=model.pixels(entry); pixels=value; bitmap=withContext(Dispatchers.Default) {Bitmap.createBitmap(value,320,240,Bitmap.Config.ARGB_8888)}}
        catch(_:kotlinx.coroutines.CancellationException) { }
        catch(_:Exception) {notice="Não foi possível abrir a imagem. Os dados foram preservados."}
    }
    Dialog(onDismissRequest=close) {
        Surface(shape=RoundedCornerShape(16.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(if(entry.outgoing) "Imagem enviada" else "Imagem recebida",style=MaterialTheme.typography.titleMedium)
                bitmap?.let {Image(it.asImageBitmap(),"Imagem SSTV",Modifier.fillMaxWidth().aspectRatio(4f/3))}
                Text(DateFormat.getDateTimeInstance().format(Date(entry.time)))
                TextButton({bitmap?.let {model.photo=it}; close()},enabled=bitmap!=null && !model.busy) {Text("Usar para transmitir")}
                TextButton({if(Build.VERSION.SDK_INT>=29) export() else permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)},enabled=pixels!=null && !saving) {Text("Salvar em Fotos")}
                TextButton({model.delete(entry); close()},enabled=!saving) {Text("Excluir do ROMA",color=MaterialTheme.colorScheme.error)}
                Text("Cópias exportadas ficam fora da limpeza do ROMA.",style=MaterialTheme.typography.bodySmall)
                notice?.let {Text(it,style=MaterialTheme.typography.bodySmall)}
                TextButton(close) {Text("Fechar")}
            }
        }
    }
}
