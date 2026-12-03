// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import java.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.nio.ByteBuffer

/** Text armor keeps encrypted ROMA frames compatible with the upstream UTF-8 modem. */
object AudioEnvelope {
    private const val prefix = "R1:"
    private val aad = "ROMA-AUDIO-1".toByteArray(Charsets.US_ASCII)
    private val random = SecureRandom()
    fun newKey(): String = Base64.getEncoder().encodeToString(ByteArray(32).also(random::nextBytes))
    private fun key(value: String): SecretKeySpec {
        val bytes = Base64.getDecoder().decode(value.trim())
        require(bytes.size == 32) { "Use uma chave compartilhada de 256 bits (Base64)." }
        return SecretKeySpec(bytes, "AES")
    }
    fun encode(text: String, encrypted: Boolean, sharedKey: String): ByteArray {
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.isNotEmpty() && !text.contains('\u0000')) { "Digite uma mensagem sem bytes nulos." }
        val result = if (encrypted) {
            require(bytes.size <= 95) { "Com criptografia, o limite é 95 bytes." }
            val nonce = ByteArray(12).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(sharedKey), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            (prefix + Base64.getEncoder().encodeToString(nonce + cipher.doFinal(bytes))).toByteArray(Charsets.US_ASCII)
        } else {
            require(!text.startsWith(prefix)) { "O prefixo R1: é reservado ao modo criptografado." }
            bytes
        }
        require(result.size <= 170) { "O limite sem criptografia é 170 bytes." }
        return result
    }
    data class Received(val text: String, val encrypted: Boolean, val token: String?)
    fun decode(bytes: ByteArray, sharedKey: String): Received {
        require(bytes.size <= 170) { "Pacote de áudio grande demais." }
        val wire = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        if (!wire.startsWith(prefix)) return Received(wire, false, null)
        val sealed = Base64.getDecoder().decode(wire.removePrefix(prefix))
        require(sealed.size >= 29) { "Pacote criptografado incompleto." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(sharedKey), GCMParameterSpec(128, sealed.copyOfRange(0,12)))
        cipher.updateAAD(aad)
        val clear = cipher.doFinal(sealed.copyOfRange(12,sealed.size))
        return Received(clear.toString(Charsets.UTF_8), true, wire)
    }
}
