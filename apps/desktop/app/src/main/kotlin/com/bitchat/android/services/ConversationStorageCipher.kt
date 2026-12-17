// SPDX-License-Identifier: GPL-3.0-or-later
package com.bitchat.android.services

/**
 * Same contract as Bitchat Android's ConversationStorageCipher, so Roma's archive code and its
 * tests are shared. The desktop implementation is org.roma.desktop.platform.DesktopStorageCipher.
 */
internal interface ConversationStorageCipher {
    fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray
    fun decrypt(envelope: ByteArray, associatedData: ByteArray): ByteArray
    fun destroyKey()
}
