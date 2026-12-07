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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bitchat.android.ui.ScannerView
import com.bitchat.android.ui.QRCodeImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import org.roma.messenger.MessageParts
import org.roma.messenger.LimitedMessageField
import org.roma.messenger.RomaSettingsSwitch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AudioPane(model: AudioViewModel = viewModel(), settingsOnly: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    var tab by remember { mutableIntStateOf(if (settingsOnly) 2 else 0) }
    var sstvMenu by remember { mutableStateOf(false) }
    var permissionPending by remember { mutableStateOf(false) }
    var showQR by remember { mutableStateOf(false) }
    var scanner by remember { mutableStateOf(false) }
    var cameraPending by remember { mutableStateOf(false) }
    var proposedKey by remember { mutableStateOf<String?>(null) }
    var keyInput by remember { mutableStateOf("") }
    var revealKey by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var selectedImage by remember { mutableStateOf<AudioEntry?>(null) }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (permissionPending) {
            permissionPending = false
            if (allowed && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) model.listen()
            else if (!allowed) model.error = "Autorize o microfone para receber por áudio."
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (cameraPending) {
            cameraPending = false
            if (allowed && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) scanner = true
            else if (!allowed) model.error = "Autorize a câmera nas configurações ou cole a chave."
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
            if (event == Lifecycle.Event.ON_PAUSE) { showQR = false; scanner = false; revealKey = false; proposedKey = null; keyInput = "" }
            if (event == Lifecycle.Event.ON_STOP) { permissionPending = false; cameraPending = false; model.stop() }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { permissionPending = false; cameraPending = false; owner.lifecycle.removeObserver(observer); model.stop() }
    }
    LaunchedEffect(model.ready) {
        if (!model.ready) { selectedImage=null; showQR=false; scanner=false; proposedKey=null; revealKey=false; keyInput="" }
    }
    LaunchedEffect(model.sstv, tab) {
        showQR = false; revealKey = false; keyInput = ""; scanner = false
        if (!model.sstv && !settingsOnly) model.encrypted = tab == 0
        model.markRead(if (!model.sstv && tab < 2) if (tab == 0) "secure" else "open" else null)
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!settingsOnly) {
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!model.sstv, { model.sstv=false; tab=0 }, label={Text("Rattlegram")}, enabled=!model.busy)
            FilterChip(model.sstv, { model.sstv=true; tab=0 }, label={Text("SSTV")}, enabled=!model.busy)
        }
        val labels = if (model.sstv) listOf("Enviar / Receber", "Galeria") else listOf("Criptografadas", "Abertas")
        PrimaryTabRow(selectedTabIndex=tab) {
            labels.forEachIndexed { index, label ->
                val count = if (!model.sstv && index < 2) model.messages.count { it.unread && it.encrypted == (index == 0) } else 0
                Tab(selected=tab==index, onClick={tab=index}, enabled=!model.busy && !model.preparingSequence, text={Text(if(count>0) "$label ($count)" else label)})
            }
        }
        }
        if (!model.ready) Text("Arquivo indisponível ou carregando…", Modifier.padding(horizontal=20.dp), style=MaterialTheme.typography.bodySmall)
        when {
            tab == 2 -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=20.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if (settingsOnly || !model.sstv) {
                    RomaSettingsSwitch("Enviar textos em partes", model.multiple, model.ready && !model.busy) {
                        model.multiple = it; model.saveSettings()
                    }
                    Text("Chave compartilhada · AES-256-GCM", style=MaterialTheme.typography.titleMedium)
                    Text("O QR contém a chave secreta. Compartilhe somente com pessoas de confiança.", style=MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Mostrar chave", Modifier.weight(1f))
                        Switch(revealKey, {revealKey=it}, enabled=model.ready && !model.busy)
                    }
                    if (revealKey) Text(model.sharedKey, style=MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        TextButton({
                            val clip=ClipData.newPlainText("ROMA Audio key", model.sharedKey)
                            if(Build.VERSION.SDK_INT>=33) clip.description.extras=android.os.PersistableBundle().apply {putBoolean("android.content.extra.IS_SENSITIVE",true)}
                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
                        }, enabled=model.ready && !model.busy) {Text("Copiar chave")}
                        TextButton({showQR=!showQR}, enabled=model.ready && !model.busy) {Text(if(showQR) "Ocultar QR" else "Exibir QR")}
                    }
                    if (showQR) QRCodeImage(AudioPairing.PREFIX+model.sharedKey, 240.dp)
                    OutlinedTextField(keyInput, {keyInput=it}, label={Text("Cole a chave Base64")}, visualTransformation=PasswordVisualTransformation(), enabled=model.ready && !model.busy, modifier=Modifier.fillMaxWidth())
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        TextButton({try {proposedKey=AudioPairing.key(keyInput)} catch(e:Exception){model.error=e.message}}, enabled=model.ready && !model.busy && keyInput.isNotBlank()) {Text("Usar chave")}
                        TextButton({cameraPending=true; camera.launch(Manifest.permission.CAMERA)}, enabled=model.ready && !model.busy && !cameraPending) {Text("Ler QR")}
                        TextButton({proposedKey=AudioEnvelope.newKey()}, enabled=model.ready && !model.busy) {Text("Gerar outra")}
                    }
                } else {
                    Text("Robot 36 · 320 × 240 · aproximadamente 37 segundos", style=MaterialTheme.typography.titleMedium)
                    Text("SSTV é transmitido sem criptografia.", color=MaterialTheme.colorScheme.error)
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Preparar VOX (+1 s)", Modifier.weight(1f))
                    Switch(model.vox, {model.vox=it; model.saveSettings()}, enabled=model.ready && !model.busy)
                }
                Text("Áudio pela saída do sistema/USB. Segure o PTT antes de transmitir e solte ao terminar, ou configure VOX no rádio. Sem PTT USB automático. Use volume moderado, evitando distorção.", style=MaterialTheme.typography.bodySmall)
                Text("Recepção: encerra após 60 segundos sem dados reconhecidos. A tela permanece acesa durante envio e recepção.", style=MaterialTheme.typography.bodySmall)
                TextButton({confirmClear=true}, enabled=!model.busy) {Text("Apagar tudo de Áudio", color=MaterialTheme.colorScheme.error)}
            }
            model.sstv && tab == 1 -> LazyColumn(Modifier.weight(1f), contentPadding=PaddingValues(horizontal=20.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if(model.gallery.isEmpty()) item {Text("As imagens recebidas completas e os envios concluídos aparecem aqui.")}
                items(model.gallery, key={it.id}) { entry ->
                    Card(onClick={selectedImage=entry}, modifier=Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment=Alignment.CenterVertically) {
                            AudioGalleryThumbnail(model, entry, Modifier.size(130.dp,98.dp))
                            Column(Modifier.padding(start=12.dp)) {
                                Text(if(entry.outgoing) "Enviada" else "Recebida")
                                Text(DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(entry.time)), style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if("photo" in model.more) item {TextButton({model.loadMore("photo")}, enabled="photo" !in model.loadingPages) {Text("Carregar mais imagens")}}
            }
            model.sstv -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=20.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text("Robot 36 · 320 × 240 · SEM CRIPTOGRAFIA", color=MaterialTheme.colorScheme.error, style=MaterialTheme.typography.labelLarge)
                model.photo?.let { Image(it.asImageBitmap(), "Imagem a transmitir", Modifier.fillMaxWidth().height(200.dp)) }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({picker.launch("image/*")}, enabled=!model.busy) {Text("Escolher foto")}
                    Box {
                        IconButton({ sstvMenu = true }, enabled = !model.busy) { Icon(Icons.Outlined.MoreVert, "Opções SSTV") }
                        DropdownMenu(sstvMenu, { sstvMenu = false }) {
                            DropdownMenuItem(text = { Text("Imagem de teste") }, onClick = { model.photo=AudioViewModel.testImage(); sstvMenu = false })
                            if (model.photo != null) DropdownMenuItem(text = { Text("Remover seleção") }, onClick = { model.photo = null; sstvMenu = false })
                        }
                    }
                }
                model.receivedImage?.let {
                    Text(if(model.receivedComplete) "Imagem recebida" else "Prévia da recepção — pode estar incompleta", style=MaterialTheme.typography.bodySmall)
                    Image(it.asImageBitmap(), "Prévia SSTV recebida", Modifier.fillMaxWidth().height(200.dp))
                }
            }
            else -> {
                val kind=if(tab==0) "secure" else "open"
                LazyColumn(Modifier.weight(1f), contentPadding=PaddingValues(horizontal=20.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(tab==1) item {Text("Conversa aberta — qualquer receptor compatível pode ler.", color=MaterialTheme.colorScheme.error, style=MaterialTheme.typography.bodySmall)}
                    if(kind in model.more) item {TextButton({model.loadMore(kind)}, enabled=kind !in model.loadingPages) {Text("Carregar mensagens anteriores")}}
                    items(model.messages.filter {it.kind==kind}, key={it.id}) {entry ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement=if(entry.outgoing) Arrangement.End else Arrangement.Start) {
                            var options by remember { mutableStateOf(false) }
                            Box {
                            Column(Modifier.widthIn(max=300.dp)
                                .background(if(entry.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                                .combinedClickable(onClick = {}, onLongClickLabel = "Opções da mensagem", onLongClick = { options = true })
                                .padding(12.dp)) {
                                Text(entry.text.orEmpty())
                                Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(entry.time)), style=MaterialTheme.typography.labelSmall)
                                Text(entry.state, style=MaterialTheme.typography.labelSmall)
                            }
                            DropdownMenu(options, { options = false }) {
                                DropdownMenuItem(text = { Text("Excluir") }, enabled = entry.state != "Transmitindo",
                                    onClick = { options = false; model.delete(entry) })
                            }
                            }
                        }
                    }
                }
                if (!model.busy) {
                    model.sequences[kind]?.let { sequence ->
                        Row(Modifier.padding(horizontal=20.dp)) {
                            TextButton({ model.resumeSequence(tab==0) }, enabled=!model.preparingSequence) { Text("Retomar envio (${sequence.parts.size - sequence.next})") }
                            TextButton({ model.discardSequence(kind) }, enabled=!model.preparingSequence) { Text("Descartar restantes") }
                        }
                    }
                    key(tab) {
                        LimitedMessageField(model.draft, { model.draft=it }, if(tab==0) 95 else 170, model.multiple,
                            Modifier.fillMaxWidth().padding(horizontal=20.dp), enabled = !model.preparingSequence)
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal=20.dp).padding(bottom=8.dp), verticalArrangement=Arrangement.spacedBy(4.dp)) {
            if(tab!=2 && !model.busy && !(model.sstv && tab==1)) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if (!model.sstv || model.photo != null) {
                    val canSend = model.sstv || (model.draft.isNotEmpty() && model.sequences[if(tab==0) "secure" else "open"] == null &&
                        MessageParts.split(model.draft, if(tab==0)95 else 170, model.multiple) != null)
                    Button({model.encrypted=tab==0; model.send()}, enabled=model.ready && !model.preparingSequence && canSend) {Text("Transmitir")}
                }
                OutlinedButton({permissionPending=true; microphone.launch(Manifest.permission.RECORD_AUDIO)}, enabled=model.ready && !model.busy && !permissionPending) {Text("Receber")}
            }
            if(model.busy) {
                TextButton({model.stop()}) {Text("Parar")}
                LinearProgressIndicator(progress={model.progress}, modifier=Modifier.fillMaxWidth())
            }
            if (model.busy || model.status != "Pronto") Text(model.status,style=MaterialTheme.typography.labelLarge)
            model.error?.let {Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
        }
    }
    if(scanner) Dialog(onDismissRequest={scanner=false}) {
        Surface(shape=RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("Ler chave ROMA")
                Box(Modifier.fillMaxWidth().height(320.dp)) {
                    ScannerView(onScan={value ->
                        if (scanner && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && model.ready && !model.busy) {
                        try {proposedKey=AudioPairing.key(value,qr=true)} catch(e:Exception){model.error=e.message}
                        scanner=false
                        }
                    }, onUnavailable={model.error="Câmera indisponível. Cole a chave ou tente novamente."; scanner=false})
                }
                TextButton({scanner=false}) {Text("Cancelar")}
            }
        }
    }
    proposedKey?.let { key ->
        AlertDialog(onDismissRequest={proposedKey=null}, title={Text("Substituir a chave compartilhada?")}, text={Text("Use a mesma chave no outro celular. O histórico será mantido.")},
            confirmButton={TextButton({model.saveSettings(key); proposedKey=null; keyInput=""; showQR=false}) {Text("Substituir")}},
            dismissButton={TextButton({proposedKey=null}) {Text("Cancelar")}})
    }
    if(confirmClear) AlertDialog(onDismissRequest={confirmClear=false},title={Text("Apagar tudo de Áudio?")},text={Text("Histórico, galeria e chave serão removidos. Fotos exportadas não serão apagadas.")},
        confirmButton={TextButton({confirmClear=false; showQR=false; revealKey=false; keyInput=""; model.clear()}) {Text("Apagar")}}, dismissButton={TextButton({confirmClear=false}) {Text("Cancelar")}})
    selectedImage?.let { entry -> AudioGalleryDetail(model, entry, onUse = { tab = 0 }) { selectedImage = null } }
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
private fun AudioGalleryDetail(model: AudioViewModel, entry: AudioEntry, onUse: () -> Unit, close: () -> Unit) {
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
                TextButton({bitmap?.let { model.photo=it; onUse() }; close()},enabled=bitmap!=null && !model.busy) {Text("Usar para transmitir")}
                TextButton({if(Build.VERSION.SDK_INT>=29) export() else permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)},enabled=pixels!=null && !saving) {Text("Salvar em Fotos")}
                TextButton({model.delete(entry); close()},enabled=!saving) {Text("Excluir do ROMA",color=MaterialTheme.colorScheme.error)}
                Text("Cópias exportadas ficam fora da limpeza do ROMA.",style=MaterialTheme.typography.bodySmall)
                notice?.let {Text(it,style=MaterialTheme.typography.bodySmall)}
                TextButton(close) {Text("Fechar")}
            }
        }
    }
}
