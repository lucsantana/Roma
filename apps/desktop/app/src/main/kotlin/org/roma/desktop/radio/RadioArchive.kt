// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.radio

import android.util.AtomicFile
import com.bitchat.android.services.ConversationStorageCipher
import org.json.JSONArray
import org.json.JSONObject
import org.roma.desktop.platform.DesktopStorageCipher
import org.roma.desktop.platform.RomaPaths
import org.roma.messenger.radio.RadioMessage
import java.io.File
import java.security.MessageDigest

/**
 * Radio history per radio (USB port, Bluetooth address or TCP host), in the same JSON shape as Android,
 * each file sealed with AES-256-GCM. An unreadable file is never overwritten.
 */
internal class RadioArchive(
    private val root: File = File(RomaPaths.data, "roma-radio"),
    private val cipher: ConversationStorageCipher = DesktopStorageCipher("roma_radio_v1"),
) {
    private fun file(key: String): AtomicFile {
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
        return AtomicFile(File(root, "$name.radio"))
    }

    fun load(key: String): List<RadioMessage> {
        val file = file(key)
        if (!file.baseFile.exists()) return emptyList()
        val array = JSONArray(cipher.decrypt(file.readFully(), key.toByteArray()).toString(Charsets.UTF_8))
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            RadioMessage(o.getString("id"), o.getInt("packet"), o.getInt("from"), o.getInt("to"), o.getInt("channel"), o.getString("text"),
                o.getLong("time"), o.getBoolean("outgoing"),
                if (o.getString("status") == "Enviando ao rádio") "Resultado desconhecido" else o.getString("status"), o.getBoolean("unread"))
        }
    }

    fun save(key: String, messages: List<RadioMessage>) {
        val json = JSONArray()
        messages.forEach { m ->
            json.put(JSONObject().put("id", m.id).put("packet", m.packetID).put("from", m.from).put("to", m.to).put("channel", m.channel)
                .put("text", m.text).put("time", m.time).put("outgoing", m.outgoing).put("status", m.status).put("unread", m.unread))
        }
        val sealed = cipher.encrypt(json.toString().toByteArray(Charsets.UTF_8), key.toByteArray())
        check(root.isDirectory || root.mkdirs()) { "Não foi possível criar o histórico do rádio." }
        val file = file(key)
        val stream = file.startWrite()
        try { stream.write(sealed); file.finishWrite(stream) } catch (e: Exception) { file.failWrite(stream); throw e }
    }

    /** Ajustes › Rádio: every radio's history and its key. */
    fun erase(): Boolean {
        val key = runCatching { cipher.destroyKey(); true }.getOrDefault(false)
        val files = runCatching { !root.exists() || root.deleteRecursively() }.getOrDefault(false)
        return key && files
    }
}
