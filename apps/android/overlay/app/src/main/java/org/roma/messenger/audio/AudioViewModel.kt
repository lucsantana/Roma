// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.*
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

class AudioViewModel(app: Application) : AndroidViewModel(app) {
    var sstv by mutableStateOf(false)
    var encrypted by mutableStateOf(true)
    var sharedKey by mutableStateOf(AudioEnvelope.newKey())
    var draft by mutableStateOf("")
    var vox by mutableStateOf(false)
    var busy by mutableStateOf(false); private set
    var status by mutableStateOf("Pronto"); private set
    var error by mutableStateOf<String?>(null)
    var progress by mutableFloatStateOf(0f); private set
    var receivedImage by mutableStateOf<Bitmap?>(null); private set
    var photo by mutableStateOf(testImage())
    var messages by mutableStateOf(listOf<String>()); private set
    private val generation = AtomicLong()
    private val mutex = Mutex()
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var player: AudioTrack? = null
    private val seen = LinkedHashSet<String>()
    private var focus: AudioFocusRequest? = null
    private val audioManager=app.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
    init { instances.add(java.lang.ref.WeakReference(this)) }

    private fun update(token: Long, action: () -> Unit) {
        viewModelScope.launch(Dispatchers.Main) { if (generation.get() == token) action() }
    }
    private fun runAudio(label: String, action: suspend (Long) -> Unit) {
        stop()
        val token = generation.get()
        val request=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener({ change ->
                if(change<0 && generation.get()==token) stop()
            },android.os.Handler(android.os.Looper.getMainLooper())).build()
        if(audioManager.requestAudioFocus(request)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            error="Áudio ocupado por outro aplicativo."; return
        }
        focus=request
        busy = true; status = label; error = null; progress = 0f
        viewModelScope.launch(Dispatchers.IO) {
            mutex.withLock {
                if (generation.get() != token) return@withLock
                try { action(token) }
                catch (e: Exception) { update(token) { error = e.message ?: "Falha no áudio" } }
                finally { update(token) { stop() } }
            }
        }
    }
    fun send() {
        val image = if (sstv) IntArray(320*240).also { photo.getPixels(it,0,320,0,0,320,240) } else null
        val text = try { if (sstv) null else AudioEnvelope.encode(draft,encrypted,sharedKey) }
            catch (e: Exception) { error=e.message; return }
        val leading = if (vox) 1080 else 0
        runAudio("Transmitindo áudio — não confirma entrega") { token ->
            val pcm = AudioNative.encode(text,image,leading) ?: error("Não foi possível gerar o áudio.")
            if (generation.get()!=token) return@runAudio
            val track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(16000).build()
            player=track
            try {
                check(track.state==AudioTrack.STATE_INITIALIZED) { "Saída de áudio indisponível." }
                track.play()
                var offset=0
                while(offset<pcm.size && generation.get()==token) {
                    val n=track.write(pcm,offset,minOf(1600,pcm.size-offset),AudioTrack.WRITE_BLOCKING)
                    check(n>0) { "Falha na reprodução ($n)." }; offset+=n
                    update(token) { progress=offset.toFloat()/pcm.size }
                }
                while(generation.get()==token && track.playbackHeadPosition<offset) delay(25)
            } finally { if(player===track) player=null; runCatching { track.stop() }; track.release() }
        }
    }
    @Suppress("MissingPermission")
    fun listen() {
        val imageMode=sstv; val key=sharedKey
        runAudio("Ouvindo — ${if(imageMode) "SSTV Robot 36" else "Rattlegram"}") { token ->
            val rx=AudioNative.create(imageMode); check(rx!=0L) { "Decoder indisponível." }
            var audio: AudioRecord?=null
            try {
                val size=maxOf(AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT),8192)
                val manager=getApplication<Application>().getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
                val source=if(manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)=="true")
                    MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
                val input=AudioRecord(source,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,size)
                audio=input; recorder=input
                check(input.state==AudioRecord.STATE_INITIALIZED) { "Microfone indisponível." }
                input.startRecording(); val buffer=ShortArray(1600); var lastLines=0
                while(generation.get()==token) {
                    val n=input.read(buffer,0,buffer.size)
                    if(generation.get()!=token) break
                    check(n>0) { "Falha ao capturar áudio ($n)." }
                    val got=AudioNative.feed(rx,buffer,n)>0
                    if(imageMode) {
                        val lines=AudioNative.lines(rx)
                        if(lines<lastLines) lastLines=0
                        if(got || lines-lastLines>=8) {
                            lastLines=lines
                            val pixels=AudioNative.image(rx)
                            if(pixels.size==320*240) {
                                val bitmap=Bitmap.createBitmap(pixels,320,240,Bitmap.Config.ARGB_8888)
                                update(token) { receivedImage=bitmap; progress=if(got) 1f else lines/240f }
                            }
                            if(got) update(token) { status="Imagem recebida — sem criptografia" }
                        }
                    } else if(got) {
                        try {
                            val frame=AudioEnvelope.decode(AudioNative.text(rx),key)
                            if(frame.token!=null && !seen.add(frame.token)) continue
                            if(seen.size>256) seen.remove(seen.first())
                            update(token) { messages=(listOf("${if(frame.encrypted) "🔒 Criptografada" else "Aberta"}: ${frame.text}")+messages).take(20); error=null }
                        } catch (_: Exception) { update(token) { error="Pacote criptografado rejeitado. Verifique a chave compartilhada." } }
                    }
                }
            } finally { if(recorder===audio) recorder=null; runCatching { audio?.stop() }; audio?.release(); AudioNative.destroy(rx) }
        }
    }
    fun stop() {
        generation.incrementAndGet()
        runCatching { recorder?.stop() }; runCatching { player?.pause(); player?.flush() }
        focus?.let { audioManager.abandonAudioFocusRequest(it) }; focus=null
        busy=false; status="Pronto"; progress=0f
    }
    fun clear() { stop(); messages=emptyList(); receivedImage=null; photo=testImage(); draft=""; sharedKey=AudioEnvelope.newKey() }
    override fun onCleared() { stop(); super.onCleared() }

    companion object {
        private val instances=mutableListOf<java.lang.ref.WeakReference<AudioViewModel>>()
        fun clearForPanic() { instances.removeAll { it.get()==null }; instances.mapNotNull { it.get() }.forEach { it.clear() } }
        fun fit(source: Bitmap): Bitmap = Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888).also {
            val canvas=Canvas(it); canvas.drawColor(Color.BLACK)
            val scale=minOf(320f/source.width,240f/source.height)
            val w=source.width*scale; val h=source.height*scale
            canvas.drawBitmap(source,null,android.graphics.RectF((320-w)/2,(240-h)/2,(320+w)/2,(240+h)/2),Paint(Paint.FILTER_BITMAP_FLAG))
        }
        fun testImage(): Bitmap = Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888).also {
            val canvas=Canvas(it); val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            listOf(Color.RED,Color.GREEN,Color.BLUE,Color.YELLOW,Color.CYAN,Color.MAGENTA,Color.WHITE,Color.DKGRAY).forEachIndexed { index,color ->
                paint.color=color; canvas.drawRect(index*40f,0f,index*40f+40,240f,paint)
            }
            paint.color=Color.BLACK; canvas.drawRect(36f,80f,284f,160f,paint)
            paint.color=Color.WHITE; paint.textSize=54f; paint.typeface=android.graphics.Typeface.DEFAULT_BOLD
            canvas.drawText("ROMA",72f,140f,paint)
        }
    }
}
