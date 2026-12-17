// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import android.util.AtomicFile
import com.bitchat.android.services.ConversationStorageCipher
import org.roma.desktop.platform.DesktopStorageCipher
import org.roma.desktop.platform.RomaPaths
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException

// Desktop port of the Android AudioArchive: same records, paging, lock and erase rules (the Android
// AudioArchiveTest runs against it). Only the folder and the key store differ.
// Per-item encryption and a process-wide lock also cover panic without an open AudioPane.
class AudioArchive internal constructor(
    private val root: File,
    private val cipher: () -> ConversationStorageCipher = { desktopCipher },
    private val keyAvailable: () -> Boolean = { desktopCipher.keyExists() }
) {
    companion object {
        private const val KEY_ALIAS = "roma_audio_archive_v1"
        private val lock = Any()
        private var revision = 0L
        private var blocked = false
        private val desktopCipher by lazy { DesktopStorageCipher(KEY_ALIAS) }
        fun open() = AudioArchive(File(RomaPaths.data, "roma-audio"))
        fun block() = synchronized(lock) { blocked = true; revision++ }
        fun resume(expectedEpoch: Long? = null): Boolean = synchronized(lock) {
            if (expectedEpoch != null && expectedEpoch != revision) false else { blocked=false; true }
        }
        fun erase(): Boolean = open().erase()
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
            AudioSettings(AudioPairing.key(json.getString("sharedKey")), json.getBoolean("vox"))
        } else {
            check(!root.exists() || root.list()?.isEmpty() == true) { "Configuração de áudio indisponível. Os dados foram preservados." }
            AudioSettings().also { saveSettings(it, epoch) }
        }
    }
    fun saveSettings(settings: AudioSettings, epoch: Long) = checked(epoch) {
        write(JSONObject().put("sharedKey", settings.sharedKey).put("vox", settings.vox).toString().toByteArray(Charsets.UTF_8), "settings")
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
