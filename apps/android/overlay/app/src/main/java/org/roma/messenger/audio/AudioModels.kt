// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import org.json.JSONObject
import java.util.Base64
import java.util.UUID

// Plain JVM models shared by Android and the Windows/Linux desktop app (copied by scripts/prepare.py).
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
data class AudioSettings(val sharedKey: String = AudioEnvelope.newKey(), val vox: Boolean = false)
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
