// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import android.content.Context
import android.util.AtomicFile
import com.bitchat.android.services.AndroidConversationStorageCipher
import com.bitchat.android.services.ConversationStorageCipher
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.Base64
import java.util.concurrent.CancellationException

data class AudioEntry(
    val id: String = "%013d".format(java.util.Locale.ROOT, System.currentTimeMillis()) + "-" + UUID.randomUUID(),
    val time: Long = System.currentTimeMillis(),
    val outgoing: Boolean,
    val encrypted: Boolean,
    val text: String? = null,
    val state: String,
    val unread: Boolean = false
) {
    val kind: String get() = if (text == null) "photo" else if (encrypted) "secure" else "open"
    val filename: String get() = "$id.$kind"
    fun json(): ByteArray = JSONObject().put("id", id).put("time", time).put("outgoing", outgoing)
        .put("encrypted", encrypted).put("text", text ?: JSONObject.NULL).put("state", state).put("unread", unread).toString().toByteArray(Charsets.UTF_8)
    companion object {
        fun read(bytes: ByteArray): AudioEntry = JSONObject(bytes.toString(Charsets.UTF_8)).let {
            AudioEntry(it.getString("id"), it.getLong("time"), it.getBoolean("outgoing"), it.getBoolean("encrypted"),
                if (it.isNull("text")) null else it.getString("text"), it.getString("state"), it.getBoolean("unread"))
        }
    }
}
data class AudioSettings(val sharedKey: String = AudioEnvelope.newKey(), val vox: Boolean = false, val multiple: Boolean = false)
data class AudioSequence(val parts: List<String>, val next: Int = 0, val keyID: String?, val inFlight: AudioEntry? = null,
    val id: String = UUID.randomUUID().toString(), val process: String? = null)
class AudioIdleDeadline(now: Long) {
    var deadline = now + 60_000L; private set
    fun recognized(now: Long) { deadline = now + 60_000L }
    fun expired(now: Long) = now >= deadline
}
object AudioPairing {
    const val PREFIX = "roma-audio-key:v1:"
    fun key(input: String, qr: Boolean = false): String {
        val value = input.trim()
        require(!qr || value.startsWith(PREFIX)) { "QR de chave ROMA inválido ou versão incompatível." }
        val raw = if (qr) value.removePrefix(PREFIX) else value
        val bytes = try { Base64.getDecoder().decode(raw) } catch (_: IllegalArgumentException) { throw IllegalArgumentException("Use uma chave de 32 bytes em Base64.") }
        require(bytes.size == 32) { "Use uma chave de 32 bytes em Base64." }
        return Base64.getEncoder().encodeToString(bytes)
    }
}

// Per-item encryption and a process-wide lock also cover panic without an open AudioPane.
class AudioArchive internal constructor(
    private val root: File,
    private val cipher: () -> ConversationStorageCipher = { AndroidConversationStorageCipher(KEY_ALIAS) },
    private val keyAvailable: () -> Boolean = {
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(KEY_ALIAS)
    }
) {
    companion object {
        private val sequenceProcess = UUID.randomUUID().toString()
        private const val KEY_ALIAS = "roma_audio_archive_v1"
        private val lock = Any()
        private var revision = 0L
        private var blocked = false
        fun open(context: Context) = AudioArchive(File(context.noBackupFilesDir, "roma-audio"))
        fun block() = synchronized(lock) { blocked = true; revision++ }
        fun resume(expectedEpoch: Long? = null): Boolean = synchronized(lock) {
            if (expectedEpoch != null && expectedEpoch != revision) false else { blocked=false; true }
        }
        fun erase(context: Context): Boolean = open(context).erase()
    }
    val epoch: Long get() = synchronized(lock) { revision }
    private fun <T> checked(epoch: Long, work: () -> T): T = synchronized(lock) {
        if (blocked || epoch != revision) throw CancellationException()
        work()
    }
    private fun file(name: String): File {
        require(!name.contains('/') && !name.contains("..")) { "Registro inválido." }
        return File(root, name)
    }
    private fun write(bytes: ByteArray, name: String) {
        // Keep a sentinel: never generate a replacement key for an existing archive.
        val marker = File(root, "initialized")
        check(!marker.exists() || keyAvailable()) { "Chave do arquivo de áudio indisponível. Os dados foram preservados." }
        val sealed = cipher().encrypt(bytes, name.toByteArray(Charsets.UTF_8))
        check(root.isDirectory || root.mkdirs()) { "Não foi possível criar o arquivo de áudio." }
        if (!marker.exists()) marker.writeText("1")
        val atomic = AtomicFile(file(name))
        val stream = atomic.startWrite()
        try { stream.write(sealed); atomic.finishWrite(stream) }
        catch (e: Exception) { atomic.failWrite(stream); throw e }
    }
    private fun read(name: String): ByteArray {
        check(keyAvailable()) { "Chave do arquivo de áudio indisponível. Os dados foram preservados." }
        return cipher().decrypt(AtomicFile(file(name)).readFully(), name.toByteArray(Charsets.UTF_8))
    }
    fun settings(epoch: Long): AudioSettings = checked(epoch) {
        if (file("settings").exists() || file("settings.bak").exists()) {
            val json = JSONObject(read("settings").toString(Charsets.UTF_8))
            AudioSettings(AudioPairing.key(json.getString("sharedKey")), json.getBoolean("vox"), json.optBoolean("multiple"))
        } else {
            check(!root.exists() || root.list()?.isEmpty() == true) { "Configuração de áudio indisponível. Os dados foram preservados." }
            AudioSettings().also { saveSettings(it, epoch) }
        }
    }
    fun saveSettings(settings: AudioSettings, epoch: Long) = checked(epoch) {
        write(JSONObject().put("sharedKey", settings.sharedKey).put("vox", settings.vox).put("multiple", settings.multiple).toString().toByteArray(Charsets.UTF_8), "settings")
    }
    private fun readSequence(kind: String): AudioSequence? {
        val name = "pending-$kind"
        if (!file(name).exists() && !file("$name.bak").exists()) return null
        val json = JSONObject(read(name).toString(Charsets.UTF_8))
        val parts = json.getJSONArray("parts").let { a -> List(a.length()) { a.getString(it) } }
        val next = json.getInt("next")
        require(parts.size in 2..5 && next in 0..parts.size)
        val entry = json.optJSONObject("inFlight")?.let { AudioEntry.read(it.toString().encodeToByteArray()) }
        return AudioSequence(parts, next, json.optString("key").ifEmpty { null }, entry,
            json.getString("id"), json.optString("process").ifEmpty { null })
    }

    fun sequence(kind: String, epoch: Long): AudioSequence? = checked(epoch) {
        val value = readSequence(kind) ?: return@checked null
        val remaining = value.takeIf { it.next < it.parts.size }?.copy(inFlight = null, process = null)
        value.inFlight?.let { entry ->
            if (value.process == sequenceProcess) return@checked null
            if (!file(entry.filename).exists() && !file(entry.filename + ".bak").exists()) {
                save(entry.copy(state = "Resultado desconhecido — envio interrompido"), epoch = epoch)
            }
            saveSequence(remaining, kind, epoch)
        }
        remaining
    }
    fun reserveSequence(expected: AudioSequence, reservation: AudioSequence, kind: String, epoch: Long) = checked(epoch) {
        val current = readSequence(kind)
        check((current == null && expected.next == 0) ||
            (current?.id == expected.id && current.next == expected.next && current.inFlight == null)) {
            "A sequência mudou em outra janela. Reabra a conversa."
        }
        saveSequence(reservation.copy(process = sequenceProcess), kind, epoch)
    }

    fun finishSequence(reservation: AudioSequence, kind: String, entry: AudioEntry, epoch: Long) = checked(epoch) {
        save(entry, epoch = epoch)
        val current = readSequence(kind)
        if (current?.id == reservation.id && current.next == reservation.next) {
            saveSequence(current.takeIf { it.next < it.parts.size }?.copy(inFlight = null, process = null), kind, epoch)
        }
    }

    fun discardSequence(expected: AudioSequence, kind: String, epoch: Long) = checked(epoch) {
        val current = readSequence(kind)
        if (current?.id == expected.id && current.next == expected.next && current.inFlight == null) {
            saveSequence(null, kind, epoch)
        }
    }

    fun saveSequence(value: AudioSequence?, kind: String, epoch: Long) = checked(epoch) {
        val name = "pending-$kind"
        if (value == null) android.util.AtomicFile(file(name)).delete()
        else write(JSONObject().put("parts",org.json.JSONArray(value.parts)).put("next",value.next)
            .put("id",value.id).put("process",value.process.orEmpty()).put("key",value.keyID.orEmpty()).put("inFlight", value.inFlight?.let { JSONObject(it.json().decodeToString()) })
            .toString().encodeToByteArray(), name)
    }
    fun save(entry: AudioEntry, pixels: IntArray? = null, epoch: Long) = checked(epoch) {
        if (pixels != null) {
            require(pixels.size == 320*240)
            val buffer = ByteBuffer.allocate(pixels.size*4).order(ByteOrder.LITTLE_ENDIAN)
            buffer.asIntBuffer().put(pixels)
            write(buffer.array(), entry.id + ".pixels")
        }
        write(entry.json(), entry.filename)
    }
    fun page(kind: String, before: String?, epoch: Long): List<AudioEntry> = checked(epoch) {
        require(kind in listOf("secure", "open", "photo"))
        if (!root.exists()) return@checked emptyList()
        // shortcut: filenames are sorted in memory; add an index if directory enumeration becomes slow.
        val names = root.list() ?: error("Não foi possível ler o arquivo de áudio.")
        names.map { it.removeSuffix(".bak") }.distinct().filter { it.endsWith(".$kind") && (before == null || it < before) }.sortedDescending().take(50).map { name ->
            val entry = AudioEntry.read(read(name))
            require(entry.filename == name) { "Registro de áudio inválido." }
            if (entry.outgoing && entry.state == "Transmitindo") entry.copy(state="Resultado desconhecido — envio interrompido").also { write(it.json(), name) } else entry
        }
    }
    fun pixels(entry: AudioEntry, epoch: Long): IntArray = checked(epoch) {
        val bytes = read(entry.id + ".pixels")
        require(bytes.size == 320*240*4) { "Imagem arquivada inválida." }
        IntArray(320*240).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it) }
    }
    fun delete(entry: AudioEntry, epoch: Long) = checked(epoch) {
        check(file(entry.filename).delete()) { "Não foi possível excluir o item." }
        val pixels = file(entry.id + ".pixels")
        check(!pixels.exists() || pixels.delete()) { "Não foi possível excluir a imagem." }
    }
    fun erase(expectedEpoch: Long? = null): Boolean = synchronized(lock) {
        if (expectedEpoch != null && expectedEpoch != revision) throw CancellationException()
        blocked = true; revision++
        val keyDeleted = runCatching { cipher().destroyKey(); true }.getOrDefault(false)
        val filesDeleted = runCatching { !root.exists() || root.deleteRecursively() }.getOrDefault(false)
        keyDeleted && filesDeleted
    }
}
