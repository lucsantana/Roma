// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import android.util.AtomicFile
import com.bitchat.android.services.ConversationStorageCipher
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Radio history, one AES-256-GCM sealed file per radio (USB port, Bluetooth address or TCP host), in the JSON
 * shape Android first used. An unreadable file is never overwritten. Shared unchanged by Android and desktop;
 * each platform's RadioArchiveStore.kt says where it lives and which key store protects it.
 */
class RadioArchive internal constructor(private val root: File, private val cipher: ConversationStorageCipher) {
    companion object {
        internal const val KEY_ALIAS = "roma_radio_v1"
    }

    private fun file(key: String): AtomicFile {
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
        return AtomicFile(File(root, "$name.radio"))
    }

    fun exists(key: String) = file(key).baseFile.exists()

    fun load(key: String): List<RadioMessage> {
        val file = file(key)
        if (!file.baseFile.exists()) return emptyList()
        return decode(cipher.decrypt(file.readFully(), key.toByteArray()).toString(Charsets.UTF_8))
    }

    fun save(key: String, messages: List<RadioMessage>) {
        val sealed = cipher.encrypt(encode(messages).toByteArray(Charsets.UTF_8), key.toByteArray())
        check(root.isDirectory || root.mkdirs()) { "Não foi possível criar o histórico do rádio." }
        val file = file(key)
        val stream = file.startWrite()
        try { stream.write(sealed); file.finishWrite(stream) } catch (e: Exception) { file.failWrite(stream); throw e }
    }

    /** Every radio's history and its key (Ajustes › Rádio, panic). */
    fun erase(): Boolean {
        val key = runCatching { cipher.destroyKey(); true }.getOrDefault(false)
        val files = runCatching { !root.exists() || root.deleteRecursively() }.getOrDefault(false)
        return key && files
    }

    internal fun encode(messages: List<RadioMessage>): String {
        val json = JSONArray()
        messages.forEach { m ->
            json.put(JSONObject().put("id", m.id).put("packet", m.packetID).put("from", m.from).put("to", m.to).put("channel", m.channel)
                .put("text", m.text).put("time", m.time).put("outgoing", m.outgoing).put("status", m.status).put("unread", m.unread))
        }
        return json.toString()
    }

    /** Also reads the plain JSON that Android kept in SharedPreferences before history was sealed. */
    internal fun decode(json: String): List<RadioMessage> {
        val array = JSONArray(json)
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            RadioProtocol.restored(RadioMessage(o.getString("id"), o.getInt("packet"), o.getInt("from"), o.getInt("to"), o.getInt("channel"),
                o.getString("text"), o.getLong("time"), o.getBoolean("outgoing"), o.getString("status"), o.getBoolean("unread")))
        }
    }
}
