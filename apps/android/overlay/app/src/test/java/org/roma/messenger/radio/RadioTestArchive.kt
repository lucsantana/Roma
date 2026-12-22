// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import com.bitchat.android.services.ConversationStorageCipher
import java.io.File
import java.nio.file.Files

/** Radio history for view-model tests: Robolectric has no Android Keystore, so a reversible test cipher seals it. */
internal object RadioTestArchive {
    private class XorCipher : ConversationStorageCipher {
        override fun encrypt(plaintext: ByteArray, associatedData: ByteArray) = plaintext.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun decrypt(envelope: ByteArray, associatedData: ByteArray) = encrypt(envelope, associatedData)
        override fun destroyKey() {}
    }

    fun install(): File {
        val dir = Files.createTempDirectory("roma-radio-vm").toFile()
        MeshtasticViewModel.archiveFactory = { RadioArchive(dir, XorCipher()) }
        return dir
    }
}
