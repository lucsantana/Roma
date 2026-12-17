// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.platform

import com.bitchat.android.services.ConversationStorageCipher
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM with a random per-archive key, the desktop counterpart of the Android Keystore cipher.
 * Windows protects the key with DPAPI for the signed-in user; Linux keeps it in a file only the user can read.
 * Destroying the key makes every archived item unreadable even if a file survives.
 */
internal class DesktopStorageCipher(alias: String, folder: File = File(RomaPaths.data, "keys")) : ConversationStorageCipher {
    private val keyFile = File(folder, "$alias.key")
    private val random = SecureRandom()
    @Volatile private var cached: SecretKeySpec? = null

    fun keyExists(): Boolean = keyFile.isFile

    private fun key(create: Boolean): SecretKeySpec = synchronized(this) {
        cached?.let { return it }
        val raw = if (keyFile.isFile) unprotect(keyFile.readBytes()) else {
            check(create) { "Storage key unavailable" }
            ByteArray(32).also(random::nextBytes).also { write(protect(it)) }
        }
        require(raw.size == 32) { "Invalid storage key" }
        SecretKeySpec(raw, "AES").also { cached = it }
    }

    private fun write(bytes: ByteArray) {
        val folder = keyFile.parentFile
        check(folder.isDirectory || folder.mkdirs()) { "Cannot create ${folder.path}" }
        val temp = File(folder, keyFile.name + ".new")
        if (!RomaPaths.isWindows) {
            Files.deleteIfExists(temp.toPath())
            Files.createFile(temp.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        }
        temp.writeBytes(bytes)
        check(temp.renameTo(keyFile)) { "Cannot store key" }
    }

    private fun protect(raw: ByteArray): ByteArray =
        if (RomaPaths.isWindows) Crypt32Util.cryptProtectData(raw) else raw

    private fun unprotect(stored: ByteArray): ByteArray =
        if (RomaPaths.isWindows) Crypt32Util.cryptUnprotectData(stored) else stored

    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true), GCMParameterSpec(128, iv))
        cipher.updateAAD(associatedData)
        return iv + cipher.doFinal(plaintext)
    }

    override fun decrypt(envelope: ByteArray, associatedData: ByteArray): ByteArray {
        require(envelope.size > 28) { "Truncated record" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, envelope.copyOfRange(0, 12)))
        cipher.updateAAD(associatedData)
        return cipher.doFinal(envelope.copyOfRange(12, envelope.size))
    }

    override fun destroyKey() = synchronized(this) {
        cached = null
        check(!keyFile.exists() || keyFile.delete()) { "Cannot delete storage key" }
    }
}
