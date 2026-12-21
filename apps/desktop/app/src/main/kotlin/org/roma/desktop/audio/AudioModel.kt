// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.audio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.roma.desktop.platform.KeepAwake
import org.roma.messenger.audio.AudioArchive
import org.roma.messenger.audio.open
import org.roma.messenger.audio.AudioEntry
import org.roma.messenger.audio.AudioEnvelope
import org.roma.messenger.audio.AudioIdleDeadline
import org.roma.messenger.audio.AudioNative
import org.roma.messenger.audio.AudioPairing
import org.roma.messenger.audio.AudioSettings
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Desktop port of Android's AudioViewModel: same states, archive rules, texts and timeouts.
 * Java Sound replaces AudioRecord/AudioTrack, a chosen device replaces audio focus, and the computer
 * is kept awake while busy.
 */
class AudioModel internal constructor(private val archive: AudioArchive = AudioArchive.open()) {
    var sstv by mutableStateOf(false)
    var encrypted by mutableStateOf(true)
    var sharedKey by mutableStateOf(AudioEnvelope.newKey())
    var draft by mutableStateOf("")
    var vox by mutableStateOf(false)
    var busy by mutableStateOf(false); private set
    var listening by mutableStateOf(false); private set
    var status by mutableStateOf("Pronto"); private set
    var error by mutableStateOf<String?>(null)
    var progress by mutableFloatStateOf(0f); private set
    var receivedImage by mutableStateOf<IntArray?>(null); private set
    var receivedComplete by mutableStateOf(false); private set
    var photo by mutableStateOf(Pixels.testImage())
    var messages by mutableStateOf(listOf<AudioEntry>()); private set
    var gallery by mutableStateOf(listOf<AudioEntry>()); private set
    var ready by mutableStateOf(false); private set
    var more by mutableStateOf(setOf("secure", "open", "photo")); private set
    var loadingPages by mutableStateOf(setOf<String>()); private set
    var input by mutableStateOf(AudioPrefs.input)
    var output by mutableStateOf(AudioPrefs.output)
    var visibleKind: String? = "text"
    val contentEpoch: Long get() = archive.epoch

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var archiveEpoch = archive.epoch
    private var healthy = true
    private var pendingEntry: AudioEntry? = null
    private var pendingImage: IntArray? = null
    private var receiveDeadline: AudioIdleDeadline? = null
    private var idleJob: Job? = null
    private val generation = AtomicLong()
    private val mutex = Mutex()
    @Volatile private var capture: SoundDevices.Capture? = null
    @Volatile private var playback: SoundDevices.Playback? = null
    private val seen = LinkedHashSet<String>()

    init { restoreArchive() }

    private fun now() = System.nanoTime() / 1_000_000

    private fun store(work: (AudioArchive, Long) -> Unit) {
        val epoch = archiveEpoch
        scope.launch {
            try { withContext(files) { work(archive, epoch) } }
            catch (_: CancellationException) { }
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
        scope.launch {
            try {
                val result = withContext(files) {
                    Pair(archive.settings(epoch), listOf("secure", "open", "photo").associateWith { archive.page(it, null, epoch) })
                }
                if (archive.epoch != epoch) return@launch
                sharedKey = result.first.sharedKey; vox = result.first.vox
                messages = (result.second.getValue("secure") + result.second.getValue("open")).sortedBy { it.id }
                gallery = result.second.getValue("photo")
                more = result.second.filterValues { it.size == 50 }.keys
                ready = true; markRead(visibleKind)
            } catch (_: CancellationException) { }
            catch (e: Exception) {
                if (archive.epoch == epoch) { healthy = false; error = "Não foi possível abrir o arquivo de áudio. Os dados foram preservados: ${e.message}" }
            }
        }
    }

    fun loadMore(kind: String) {
        if (!ready || !healthy || kind !in more || kind in loadingPages) return
        loadingPages = loadingPages + kind
        val before = (if (kind == "photo") gallery else messages.filter { it.kind == kind }).minOfOrNull { it.filename }
        val epoch = archiveEpoch
        scope.launch {
            try {
                val page = withContext(files) { archive.page(kind, before, epoch) }
                if (archive.epoch != epoch) return@launch
                if (page.size < 50) more = more - kind
                if (kind == "photo") gallery = (gallery + page).distinctBy { it.id }
                else { messages = (messages + page).distinctBy { it.id }.sortedBy { it.id }; markRead(visibleKind) }
            } catch (_: CancellationException) { }
            catch (_: Exception) { if (archive.epoch == epoch) error = "Não foi possível carregar mais itens. Os dados foram preservados." }
            finally { if (archive.epoch == epoch) loadingPages = loadingPages - kind }
        }
    }

    fun markRead(kind: String?) {
        visibleKind = kind
        messages = messages.map { entry ->
            if (isVisible(entry.kind) && entry.unread) entry.copy(unread = false).also { saved -> store { a, e -> a.save(saved, epoch = e) } } else entry
        }
    }

    /** "text" is the unified conversation: encrypted and open messages are shown together. */
    private fun isVisible(kind: String) = visibleKind == kind || (visibleKind == "text" && kind != "photo")

    val unread: Int get() = messages.count { it.text != null && it.unread }

    private fun append(entry: AudioEntry, pixels: IntArray? = null) {
        if (entry.text == null) gallery = listOf(entry) + gallery else messages = (messages + entry).sortedBy { it.id }
        store { a, e -> a.save(entry, pixels, e) }
    }

    fun delete(entry: AudioEntry) {
        val epoch = archiveEpoch
        scope.launch {
            try {
                withContext(files) { archive.delete(entry, epoch) }
                if (archive.epoch == epoch) { messages = messages.filterNot { it.id == entry.id }; gallery = gallery.filterNot { it.id == entry.id } }
            } catch (_: CancellationException) { }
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
            val settings = AudioSettings(sharedKey, vox)
            store { a, e -> a.saveSettings(settings, e) }
        } catch (e: Exception) { error = e.message }
    }

    fun chooseInput(name: String?) { if (!busy) { input = name; AudioPrefs.input = name } }
    fun chooseOutput(name: String?) { if (!busy) { output = name; AudioPrefs.output = name } }

    private fun update(token: Long, action: () -> Unit) {
        scope.launch { if (generation.get() == token) action() }
    }

    private fun runAudio(label: String, action: suspend (Long) -> Unit) {
        stop()
        val token = generation.get()
        busy = true; status = label; error = null; progress = 0f
        KeepAwake.hold(true)
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                if (generation.get() != token) return@withLock
                try { action(token) }
                catch (e: Exception) { update(token) { stop("Falha no envio"); error = e.message ?: "Falha no áudio" } }
                finally { update(token) { stop() } }
            }
        }
    }

    fun send() {
        if (!ready || !healthy || busy) return
        val outgoingText = draft; val outgoingEncrypted = encrypted
        val image = if (sstv) photo.copyOf() else null
        val text = try { if (sstv) null else AudioEnvelope.encode(draft, encrypted, sharedKey) }
            catch (e: Exception) { error = e.message; return }
        val leading = if (vox) 1080 else 0
        val device = output
        runAudio("Transmitindo áudio — não confirma entrega") { token ->
            val pcm = AudioNative.encode(text, image, leading) ?: error("Não foi possível gerar o áudio.")
            if (generation.get() != token) return@runAudio
            val speaker = SoundDevices.openPlayback(device)
            playback = speaker
            try {
                var offset = 0
                while (offset < pcm.size && generation.get() == token) {
                    val n = minOf(1600, pcm.size - offset)
                    speaker.write(pcm, offset, n); offset += n
                    update(token) { progress = offset.toFloat() / pcm.size }
                }
                while (generation.get() == token && speaker.played < offset) delay(25)
                update(token) { stop("Transmitida — entrega não confirmada") }
            } finally { if (playback === speaker) playback = null; speaker.close() }
        }
        if (busy) {
            if (image != null) pendingImage = image
            else {
                val entry = AudioEntry(outgoing = true, encrypted = outgoingEncrypted, text = outgoingText, state = "Transmitindo")
                pendingEntry = entry; append(entry); draft = ""
            }
        }
    }

    private fun recognized(token: Long) { update(token) { receiveDeadline?.recognized(now()) } }

    fun listen() {
        if (!ready || !healthy || busy) return
        val imageMode = sstv; val key = sharedKey; val device = input
        runAudio("Ouvindo — ${if (imageMode) "SSTV Robot 36" else "Rattlegram"}") { token ->
            val rx = AudioNative.create(imageMode); check(rx != 0L) { "Decoder indisponível." }
            var microphone: SoundDevices.Capture? = null
            try {
                val mic = SoundDevices.openCapture(device)
                microphone = mic; capture = mic
                var lastLines = 0
                while (generation.get() == token) {
                    val buffer = mic.read()
                    if (generation.get() != token) break
                    if (buffer.isEmpty()) continue
                    val got = AudioNative.feed(rx, buffer, buffer.size) > 0
                    if (got) recognized(token)
                    if (imageMode) {
                        val lines = AudioNative.lines(rx)
                        if (lines < lastLines) lastLines = 0
                        if (got || lines - lastLines >= 8) {
                            recognized(token)
                            lastLines = lines
                            val pixels = AudioNative.image(rx)
                            if (pixels.size == Pixels.WIDTH * Pixels.HEIGHT) update(token) {
                                receivedImage = pixels; receivedComplete = got; progress = if (got) 1f else lines / 240f
                                if (got) append(AudioEntry(outgoing = false, encrypted = false, state = "Recebida"), pixels)
                            }
                            if (got) update(token) { status = "Imagem recebida — sem criptografia" }
                        }
                    } else if (got) {
                        try {
                            val frame = AudioEnvelope.decode(AudioNative.text(rx), key)
                            update(token) {
                                if (frame.token == null || seen.add(frame.token)) {
                                    if (seen.size > 256) seen.remove(seen.first())
                                    val kind = if (frame.encrypted) "secure" else "open"
                                    append(AudioEntry(outgoing = false, encrypted = frame.encrypted, text = frame.text, state = "Recebida", unread = !isVisible(kind)))
                                    error = null
                                }
                            }
                        } catch (_: Exception) { update(token) { error = "Pacote criptografado rejeitado. Verifique a chave compartilhada." } }
                    }
                }
            } finally { if (capture === microphone) capture = null; microphone?.close(); AudioNative.destroy(rx) }
        }
        if (busy) {
            val token = generation.get()
            receiveDeadline = AudioIdleDeadline(now())
            idleJob = scope.launch {
                while (generation.get() == token) {
                    delay(250)
                    if (generation.get() == token && receiveDeadline?.expired(now()) == true) {
                        stop(); status = "Pronto — Recepção encerrada por inatividade"
                    }
                }
            }
        }
        listening = busy
    }

    fun stop(outcome: String = "Cancelada") {
        idleJob?.cancel(); idleJob = null; receiveDeadline = null
        pendingEntry?.let { current ->
            pendingEntry = null
            val entry = current.copy(state = outcome)
            messages = messages.map { if (it.id == entry.id) entry else it }
            store { a, e -> a.save(entry, epoch = e) }
        }
        pendingImage?.let { image ->
            pendingImage = null
            if (outcome == "Transmitida — entrega não confirmada") append(AudioEntry(outgoing = true, encrypted = false, state = outcome), image)
        }
        generation.incrementAndGet()
        capture?.stop(); playback?.stop()
        KeepAwake.hold(false)
        busy = false; listening = false; status = "Pronto"; progress = 0f
    }

    private fun resetMemory() {
        messages = emptyList(); gallery = emptyList(); receivedImage = null; receivedComplete = false
        photo = Pixels.testImage(); draft = ""; sharedKey = ""; seen.clear(); vox = false; loadingPages = emptySet()
    }

    /** Ajustes › Áudio › apagar: history, gallery and key, then a fresh archive. */
    fun clear() {
        stop(); ready = false; AudioArchive.block(); val epoch = archive.epoch; resetMemory()
        scope.launch {
            try {
                val erased = withContext(files) { archive.erase(expectedEpoch = epoch) }
                if (archive.epoch != epoch + 1) return@launch
                if (erased && AudioArchive.resume(expectedEpoch = epoch + 1)) restoreArchive()
                else error = "Limpeza de áudio pendente. Tente novamente."
            } catch (_: CancellationException) { }
        }
    }

    private companion object {
        val files = Executors.newSingleThreadExecutor { r -> Thread(r, "roma-audio-archive").apply { isDaemon = true } }.asCoroutineDispatcher()
    }
}
