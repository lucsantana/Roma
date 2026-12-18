// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.nostr

import com.bitchat.android.nostr.NostrCrypto
import com.bitchat.android.nostr.NostrIdentity
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Desktop port of Bitchat's NostrIdentityBridge.deriveIdentity: one unlinkable Nostr key per geohash,
 * derived from a 32-byte device seed exactly like Android and iOS (HMAC-SHA256(seed, geohash ‖ LE32(i))
 * for i in 0..9, then SHA-256(seed ‖ geohash) as the last resort). The seed is kept by the caller, sealed.
 */
class GeohashIdentities(seed: ByteArray) {
    private val seed = seed.copyOf()
    private val cache = ConcurrentHashMap<String, NostrIdentity>()

    init { require(seed.size == 32) { "The device seed has 32 bytes" } }

    fun forGeohash(geohash: String): NostrIdentity = cache.getOrPut(geohash) { derive(seed, geohash) }

    companion object {
        fun newSeed(): ByteArray = ByteArray(32).also(SecureRandom()::nextBytes)

        fun derive(seed: ByteArray, geohash: String): NostrIdentity {
            val message = geohash.toByteArray(Charsets.UTF_8)
            for (i in 0 until 10) {
                val counter = byteArrayOf(i.toByte(), (i ushr 8).toByte(), (i ushr 16).toByte(), (i ushr 24).toByte())
                val candidate = hex(hmacSha256(seed, message + counter))
                if (NostrCrypto.isValidPrivateKey(candidate)) return NostrIdentity.fromPrivateKey(candidate)
            }
            return NostrIdentity.fromPrivateKey(hex(MessageDigest.getInstance("SHA-256").digest(seed + message)))
        }

        private fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(message)

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    }
}
