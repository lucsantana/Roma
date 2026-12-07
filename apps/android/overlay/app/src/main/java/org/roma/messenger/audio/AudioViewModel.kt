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
import org.roma.messenger.MessageParts
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

class AudioViewModel(app: Application) : AndroidViewModel(app) {
    var sstv by mutableStateOf(false)
    var encrypted by mutableStateOf(true)
    var sharedKey by mutableStateOf(AudioEnvelope.newKey())
    private var drafts by mutableStateOf(mapOf<Boolean, String>())
    var draft: String
        get() = drafts[encrypted].orEmpty()
        set(value) { drafts = drafts + (encrypted to value) }
    var multiple by mutableStateOf(false)
    var sequences by mutableStateOf(mapOf<String, AudioSequence>()); private set
    var vox by mutableStateOf(false)
    var busy by mutableStateOf(false); private set
    var status by mutableStateOf("Pronto"); private set
    var error by mutableStateOf<String?>(null)
    var progress by mutableFloatStateOf(0f); private set
    var receivedImage by mutableStateOf<Bitmap?>(null); private set
    var receivedComplete by mutableStateOf(false); private set
    var photo by mutableStateOf<Bitmap?>(null)
    var messages by mutableStateOf(listOf<AudioEntry>()); private set
    var gallery by mutableStateOf(listOf<AudioEntry>()); private set
    var ready by mutableStateOf(false); private set
    var more by mutableStateOf(setOf("secure", "open", "photo")); private set
    var loadingPages by mutableStateOf(setOf<String>()); private set
    var visibleKind: String? = "secure"
    private val archive = AudioArchive.open(app)
    val contentEpoch: Long get() = archive.epoch
    private var archiveEpoch = archive.epoch
    private var healthy = true
    private var pendingEntry: AudioEntry? = null
    private var pendingImage: IntArray? = null
    private var activeSequence: Pair<String, AudioSequence>? = null
    var preparingSequence by mutableStateOf(false); private set
    private var receiveDeadline: AudioIdleDeadline? = null
    private var idleJob: Job? = null
    private val storageScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val generation = AtomicLong()
    private val mutex = Mutex()
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var player: AudioTrack? = null
    private val seen = LinkedHashSet<String>()
    private var focus: AudioFocusRequest? = null
    private val audioManager=app.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
    init { instances.add(java.lang.ref.WeakReference(this)); restoreArchive() }
    private fun store(work: (AudioArchive, Long) -> Unit) {
        val epoch = archiveEpoch
        storageScope.launch {
            try { withContext(files) { work(archive, epoch) } }
            catch (_: java.util.concurrent.CancellationException) { }
            catch (e: Exception) {
                if (archive.epoch == epoch) {
                    healthy = false; ready = false; stop("Falha no envio")
                    error = "Falha no arquivo de áudio. Os dados existentes foram preservados: ${e.message}"
                }
            }
        }
    }
    private fun restoreArchive() {
        ready = false; healthy = true; error = null; archiveEpoch = archive.epoch
        val epoch = archiveEpoch
        viewModelScope.launch {
            try {
                val result = withContext(files) {
                    val kinds = listOf("secure", "open")
                    val settings = archive.settings(epoch)
                    val pending = kinds.mapNotNull { kind -> archive.sequence(kind, epoch)?.let { kind to it } }.toMap()
                    Triple(settings, (kinds + "photo").associateWith { archive.page(it, null, epoch) }, pending)
                }
                if (archive.epoch != epoch) return@launch
                sharedKey = result.first.sharedKey; vox = result.first.vox; multiple = result.first.multiple; sequences = result.third
                messages = (result.second.getValue("secure") + result.second.getValue("open")).sortedBy { it.id }
                gallery = result.second.getValue("photo")
                more = result.second.filterValues { it.size == 50 }.keys
                ready = true; markRead(visibleKind)
            } catch (_: java.util.concurrent.CancellationException) { }
            catch (e: Exception) { if (archive.epoch == epoch) { healthy = false; error = "Não foi possível abrir o arquivo de áudio. Os dados foram preservados: ${e.message}" } }
        }
    }
    fun loadMore(kind: String) {
        if (!ready || !healthy || kind !in more || kind in loadingPages) return
        loadingPages = loadingPages + kind
        val before = (if (kind == "photo") gallery else messages.filter { it.kind == kind }).minOfOrNull { it.filename }
        val epoch = archiveEpoch
        viewModelScope.launch {
            try {
                val page = withContext(files) { archive.page(kind, before, epoch) }
                if (archive.epoch != epoch) return@launch
                if (page.size < 50) more = more - kind
                if (kind == "photo") gallery = (gallery + page).distinctBy { it.id }
                else { messages = (messages + page).distinctBy { it.id }.sortedBy { it.id }; markRead(visibleKind) }
            } catch (_: java.util.concurrent.CancellationException) { }
            catch (_: Exception) { if (archive.epoch == epoch) error = "Não foi possível carregar mais itens. Os dados foram preservados." }
            finally { if (archive.epoch == epoch) loadingPages = loadingPages - kind }
        }
    }
    fun markRead(kind: String?) {
        visibleKind = kind
        messages = messages.map { entry ->
            if (entry.kind == kind && entry.unread) entry.copy(unread = false).also { saved -> store { a, e -> a.save(saved, epoch = e) } } else entry
        }
    }
    private fun append(entry: AudioEntry, pixels: IntArray? = null) {
        if (entry.text == null) gallery = listOf(entry) + gallery else messages = (messages + entry).sortedBy { it.id }
        store { a, e -> a.save(entry, pixels, e) }
    }
    fun delete(entry: AudioEntry) {
        val epoch = archiveEpoch
        storageScope.launch {
            try {
                withContext(files) { archive.delete(entry, epoch) }
                if (archive.epoch == epoch) { messages = messages.filterNot { it.id == entry.id }; gallery = gallery.filterNot { it.id == entry.id } }
            } catch (_: java.util.concurrent.CancellationException) { }
            catch (_: Exception) { if (archive.epoch == epoch) error = "Não foi possível excluir o item." }
        }
    }
    suspend fun pixels(entry: AudioEntry): IntArray {
        val epoch = archiveEpoch
        val pixels = withContext(files) { archive.pixels(entry, epoch) }
        if (archive.epoch != epoch) throw CancellationException()
        return pixels
    }
    fun saveSettings(key: String = sharedKey) {
        if (!ready || !healthy || busy) return
        try {
            sharedKey = AudioPairing.key(key)
            val settings = AudioSettings(sharedKey, vox, multiple)
            store { a, e -> a.saveSettings(settings, e) }
        } catch (e: Exception) { error = e.message }
    }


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
                catch (e: Exception) { update(token) { stop("Falha no envio"); error = e.message ?: "Falha no áudio" } }
                finally { update(token) { stop() } }
            }
        }
    }
    private val kind get() = if (encrypted) "secure" else "open"
    private val keyID get() = if (encrypted) java.util.Base64.getEncoder().encodeToString(
        java.security.MessageDigest.getInstance("SHA-256").digest(sharedKey.encodeToByteArray())) else null

    fun discardSequence(kind: String) {
        if (!ready || busy || preparingSequence) return
        val expected = sequences[kind] ?: return
        sequences = sequences - kind
        store { a, e -> a.discardSequence(expected, kind, e) }
    }

    fun resumeSequence(encrypted: Boolean) {
        if (!ready || busy || preparingSequence || sstv) return
        this.encrypted = encrypted
        val sequence = sequences[kind]
        if (sequence == null || sequence.keyID != keyID) {
            error = "A chave mudou. Descarte as partes pendentes ou recoloque a chave original."
            return
        }
        sendSequence(sequence)
    }

    fun send() {
        if (!ready || !healthy || busy || preparingSequence) return
        val image = if (sstv) photo?.let { bitmap ->
            IntArray(320 * 240).also { bitmap.getPixels(it, 0, 320, 0, 0, 320, 240) }
        } ?: return else null
        val text = draft
        if (image == null) {
            if (text.isEmpty() || sequences[kind] != null) return
            val parts = MessageParts.split(text, if (encrypted) 95 else 170, multiple) ?: return
            if (parts.size > 1) { sendSequence(AudioSequence(parts, keyID = keyID)); return }
        }
        val wire = try { if (image == null) AudioEnvelope.encode(text, encrypted, sharedKey) else null }
            catch (e: Exception) { error = e.message; return }
        val leading = if (vox) 1080 else 0
        runAudio("Transmitindo áudio — não confirma entrega") { token ->
            play(AudioNative.encode(wire, image, leading) ?: error("Não foi possível gerar o áudio."), token)
            update(token) { stop(TRANSMITTED) }
        }
        if (busy) {
            if (image != null) pendingImage = image
            else {
                val entry = AudioEntry(outgoing = true, encrypted = encrypted, text = text, state = "Transmitindo")
                pendingEntry = entry; append(entry); draft = ""
            }
        }
    }

    private fun sendSequence(sequence: AudioSequence) {
        val kind = kind
        val encrypted = encrypted
        val key = sharedKey
        val epoch = archiveEpoch
        val leading = if (vox) 1080 else 0
        runAudio("Preparando sequência") { token ->
            for (index in sequence.next until sequence.parts.size) {
                if (generation.get() != token) break
                val part = sequence.parts[index]
                val wire = AudioEnvelope.encode(part, encrypted, key)
                val pcm = AudioNative.encode(wire, null, leading) ?: error("Não foi possível gerar o áudio.")
                val entry = AudioEntry(outgoing = true, encrypted = encrypted, text = part, state = "Transmitindo")
                val reserved = sequence.copy(next = index + 1, inFlight = entry)
                val started = withContext(Dispatchers.Main) {
                    if (generation.get() != token) return@withContext false
                    preparingSequence = true
                    try {
                        withContext(files) { archive.reserveSequence(sequence.copy(next = index), reserved, kind, epoch) }
                        if (archive.epoch != epoch) return@withContext false
                        sequences = if (reserved.next < reserved.parts.size) sequences + (kind to reserved) else sequences - kind
                        drafts = drafts - encrypted
                        if (generation.get() != token) {
                            val interrupted = entry.copy(state = "Resultado desconhecido — envio interrompido")
                            messages = messages + interrupted
                            finishReservation(kind, reserved, interrupted)
                            return@withContext false
                        }
                        pendingEntry = entry
                        activeSequence = kind to reserved
                        messages = messages + entry
                        status = "Transmitindo parte ${index + 1}/${sequence.parts.size}"
                        true
                    } catch (e: Exception) {
                        if (archive.epoch == epoch) { healthy = false; ready = false }
                        throw e
                    } finally { preparingSequence = false }
                }
                if (!started) break
                play(pcm, token)
                withContext(Dispatchers.Main) { if (generation.get() == token) finishEntry(TRANSMITTED) }
            }
        }
    }

    private suspend fun play(pcm: ShortArray, token: Long) {
        if (generation.get() != token) return
        val track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(16000).build()
        player = track
        try {
            check(track.state == AudioTrack.STATE_INITIALIZED) { "Saída de áudio indisponível." }
            track.play()
            var offset = 0
            while (offset < pcm.size && generation.get() == token) {
                val n = track.write(pcm, offset, minOf(1600, pcm.size - offset), AudioTrack.WRITE_BLOCKING)
                check(n > 0) { "Falha na reprodução ($n)." }
                offset += n
                update(token) { progress = offset.toFloat() / pcm.size }
            }
            while (generation.get() == token && track.playbackHeadPosition < offset) delay(25)
        } finally { if (player === track) player = null; runCatching { track.stop() }; track.release() }
    }
    private fun recognized(token: Long) { update(token) { receiveDeadline?.recognized(android.os.SystemClock.elapsedRealtime()) } }
    @Suppress("MissingPermission")
    fun listen() {
        if (!ready || !healthy || busy) return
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
                    if (got) recognized(token)
                    if(imageMode) {
                        val lines=AudioNative.lines(rx)
                        if(lines<lastLines) lastLines=0
                        if(got || lines-lastLines>=8) {
                            recognized(token)
                            lastLines=lines
                            val pixels=AudioNative.image(rx)
                            if(pixels.size==320*240) {
                                val bitmap=Bitmap.createBitmap(pixels,320,240,Bitmap.Config.ARGB_8888)
                                update(token) {
                                    receivedImage=bitmap; receivedComplete=got; progress=if(got) 1f else lines/240f
                                    if (got) append(AudioEntry(outgoing=false, encrypted=false, state="Recebida"), pixels)
                                }
                            }
                            if(got) update(token) { status="Imagem recebida — sem criptografia" }
                        }
                    } else if(got) {
                        try {
                            val frame=AudioEnvelope.decode(AudioNative.text(rx),key)
                            update(token) {
                                if(frame.token == null || seen.add(frame.token)) {
                                    if(seen.size>256) seen.remove(seen.first())
                                    val kind = if(frame.encrypted) "secure" else "open"
                                    append(AudioEntry(outgoing=false, encrypted=frame.encrypted, text=frame.text, state="Recebida", unread=visibleKind != kind))
                                    error=null
                                }
                            }
                        } catch (_: Exception) { update(token) { error="Pacote criptografado rejeitado. Verifique a chave compartilhada." } }
                    }
                }
            } finally { if(recorder===audio) recorder=null; runCatching { audio?.stop() }; audio?.release(); AudioNative.destroy(rx) }
        }
        if (busy) {
            val token = generation.get()
            receiveDeadline = AudioIdleDeadline(android.os.SystemClock.elapsedRealtime())
            idleJob = viewModelScope.launch {
                while (generation.get() == token) {
                    delay(250)
                    if (generation.get() == token && receiveDeadline?.expired(android.os.SystemClock.elapsedRealtime()) == true) {
                        stop(); status = "Pronto — Recepção encerrada por inatividade"
                    }
                }
            }
        }
    }
    private fun finishReservation(kind: String, sequence: AudioSequence, entry: AudioEntry) {
        store { a, e -> a.finishSequence(sequence, kind, entry, e) }
    }
    private fun finishEntry(outcome: String) {
        pendingEntry?.let { current ->
            pendingEntry = null
            val entry = current.copy(state = outcome)
            messages = messages.map { if (it.id == entry.id) entry else it }
            val sequence = activeSequence
            if (sequence == null) store { a, e -> a.save(entry, epoch = e) }
            else finishReservation(sequence.first, sequence.second, entry)
            activeSequence = null
        }
    }
    fun stop(outcome: String = "Cancelada") {
        idleJob?.cancel(); idleJob = null; receiveDeadline = null
        finishEntry(if (activeSequence != null && outcome != TRANSMITTED) "Resultado desconhecido — envio interrompido" else outcome)
        activeSequence = null
        pendingImage?.let { image ->
            pendingImage = null
            if (outcome == "Transmitida — entrega não confirmada") append(AudioEntry(outgoing=true, encrypted=false, state=outcome), image)
        }
        generation.incrementAndGet()
        runCatching { recorder?.stop() }; runCatching { player?.pause(); player?.flush() }
        focus?.let { audioManager.abandonAudioFocusRequest(it) }; focus=null
        busy=false; status="Pronto"; progress=0f
    }
    private fun resetMemory() { messages=emptyList(); gallery=emptyList(); receivedImage=null; receivedComplete=false; photo=null; drafts=emptyMap(); sequences=emptyMap(); multiple=false; sharedKey=""; seen.clear(); vox=false; loadingPages=emptySet() }
    fun clear() {
        stop(); ready=false; AudioArchive.block(); val epoch=archive.epoch; resetMemory()
        storageScope.launch {
            try {
                val erased = withContext(files) { archive.erase(expectedEpoch=epoch) }
                if (archive.epoch != epoch+1) return@launch
                if (erased && AudioArchive.resume(expectedEpoch=epoch+1)) restoreArchive()
                else error = "Limpeza de áudio pendente. Tente novamente."
            } catch (_: java.util.concurrent.CancellationException) { }
        }
    }
    override fun onCleared() { stop(); super.onCleared() }

    companion object {
        private const val TRANSMITTED = "Transmitida — entrega não confirmada"
        private val instances=mutableListOf<java.lang.ref.WeakReference<AudioViewModel>>()
        private val files = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "roma-audio-archive").apply { isDaemon = true } }.asCoroutineDispatcher()
        fun clearForPanic(context: android.content.Context): Boolean {
            AudioArchive.block()
            instances.removeAll { it.get()==null }
            instances.mapNotNull { it.get() }.forEach { it.stop(); it.ready=false; it.resetMemory() }
            return AudioArchive.erase(context)
        }
        fun resumeAfterPanic() { AudioArchive.resume(); instances.mapNotNull { it.get() }.forEach { it.restoreArchive() } }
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
