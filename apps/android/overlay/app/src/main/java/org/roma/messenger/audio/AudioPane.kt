// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AudioPane(model: AudioViewModel = viewModel()) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val owner=LocalLifecycleOwner.current
    var permissionPending by remember { mutableStateOf(false) }
    val microphone=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if(permissionPending) {
            permissionPending=false
            if(allowed && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) model.listen()
            else if(!allowed) model.error="Autorize o microfone para receber por áudio."
        }
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if(uri!=null) scope.launch {
            try {
                val image=withContext(Dispatchers.IO) {
                    val bitmap=if(Build.VERSION.SDK_INT>=28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver,uri)) { decoder,info,_ ->
                        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                        val scale=minOf(640f/info.size.width,480f/info.size.height,1f)
                        decoder.setTargetSize(maxOf(1,(info.size.width*scale).toInt()),maxOf(1,(info.size.height*scale).toInt()))
                    } else {
                        val options=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it,null,options) }
                        require(options.outWidth>0 && options.outHeight>0) { "Imagem inválida." }
                        options.inSampleSize=maxOf(1,maxOf(options.outWidth/640,options.outHeight/480)); options.inJustDecodeBounds=false
                        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it,null,options) } ?: error("Imagem inválida.")
                    }
                    AudioViewModel.fit(bitmap)
                }
                model.photo=image
            } catch (_:Exception) { model.error="Não foi possível abrir essa imagem." }
        }
    }
    DisposableEffect(model,owner) {
        val observer=LifecycleEventObserver { _,event -> if(event==Lifecycle.Event.ON_STOP) model.stop() }
        owner.lifecycle.addObserver(observer)
        onDispose { permissionPending=false; owner.lifecycle.removeObserver(observer); model.stop() }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("Demonstração offline",style=MaterialTheme.typography.titleMedium)
        Text("Use dois celulares próximos ou uma interface de áudio para walkie-talkie. Esta aba não transmite por LoRa.",style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            FilterChip(!model.sstv,{model.sstv=false},label={Text("Texto · Rattlegram")},enabled=!model.busy)
            FilterChip(model.sstv,{model.sstv=true},label={Text("Foto · SSTV")},enabled=!model.busy)
        }
        if(model.sstv) {
            Text("Robot 36 · 320 × 240 · cerca de 37 s · SEM CRIPTOGRAFIA",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelLarge)
            Image(model.photo.asImageBitmap(),"Imagem a transmitir",Modifier.fillMaxWidth().height(180.dp))
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedButton({picker.launch("image/*")},enabled=!model.busy) { Text("Escolher foto") }
                TextButton({model.photo=AudioViewModel.testImage()},enabled=!model.busy) { Text("Imagem de teste") }
            }
        } else {
            OutlinedTextField(model.draft,{model.draft=it},label={Text("Mensagem")},supportingText={Text("${model.draft.toByteArray(Charsets.UTF_8).size}/${if(model.encrypted)95 else 170} bytes")},modifier=Modifier.fillMaxWidth(),enabled=!model.busy)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text("Criptografia")
                Switch(model.encrypted,{model.encrypted=it},enabled=!model.busy)
            }
            Text(if(model.encrypted) "AES-256-GCM · compartilhe a mesma chave com o outro celular por um meio confiável." else "ENVIO ABERTO: qualquer receptor compatível pode ler a mensagem.",style=MaterialTheme.typography.bodySmall,color=if(model.encrypted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            OutlinedTextField(model.sharedKey,{model.sharedKey=it},label={Text("Chave compartilhada · Base64")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth(),enabled=!model.busy)
            TextButton({
                val clip=ClipData.newPlainText("ROMA Audio key",model.sharedKey)
                if(Build.VERSION.SDK_INT>=33) clip.description.extras=android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE",true) }
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
            },enabled=!model.busy) { Text("Copiar chave para pareamento") }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Text("Preparar VOX (+1 s)")
            Switch(model.vox,{model.vox=it},enabled=!model.busy)
        }
        Text("Áudio pela saída do sistema/USB. Segure o PTT do rádio antes de enviar e solte ao terminar, ou configure VOX. Sem controle automático de PTT USB. Use volume moderado, evitando distorção.",style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Button({model.send()},enabled=!model.busy && (model.sstv || model.draft.isNotEmpty())) { Text("Transmitir") }
            OutlinedButton({permissionPending=true; microphone.launch(Manifest.permission.RECORD_AUDIO)},enabled=!model.busy && !permissionPending) { Text("Receber") }
            TextButton({model.stop()},enabled=model.busy) { Text("Parar") }
        }
        Text(model.status,style=MaterialTheme.typography.labelLarge)
        if(model.busy) LinearProgressIndicator(progress={model.progress},modifier=Modifier.fillMaxWidth())
        model.error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
        model.receivedImage?.let { Image(it.asImageBitmap(),"Imagem SSTV recebida sem criptografia",Modifier.fillMaxWidth().height(220.dp)) }
        model.messages.forEach { Text(it,modifier=Modifier.fillMaxWidth()) }
        TextButton({model.clear()},enabled=!model.busy) { Text("Limpar demonstração e gerar nova chave") }
        Spacer(Modifier.height(16.dp))
    }
}
