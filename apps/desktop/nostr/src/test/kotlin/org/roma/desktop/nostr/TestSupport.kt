// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.nostr

import org.junit.Assert.fail
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-GCM sealer with an in-memory key, standing in for DesktopStorageCipher (which needs the app module). */
class MemorySealer(private var key: ByteArray? = ByteArray(32).also(SecureRandom()::nextBytes)) : Sealer {
    var destroyed = false
        private set

    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(), GCMParameterSpec(128, nonce))
        cipher.updateAAD(associatedData)
        return nonce + cipher.doFinal(plaintext)
    }

    override fun decrypt(envelope: ByteArray, associatedData: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, envelope.copyOfRange(0, 12)))
        cipher.updateAAD(associatedData)
        return cipher.doFinal(envelope, 12, envelope.size - 12)
    }

    override fun destroyKey() {
        destroyed = true
        key = ByteArray(32).also(SecureRandom()::nextBytes)
    }

    private fun secretKey() = SecretKeySpec(checkNotNull(key), "AES")
}

/** Polls [condition] until it holds or [timeoutMs] passes. */
fun eventually(what: String, timeoutMs: Long = 15_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        if (runCatching(condition).getOrDefault(false)) return
        Thread.sleep(50)
    }
    fail("Timed out waiting for: $what")
}
