// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.internet

import org.roma.desktop.nostr.Sealer
import org.roma.desktop.platform.DesktopStorageCipher

/** The internet conversations' file uses the same protection as the other archives (DPAPI key on Windows). */
internal class DesktopSealer(alias: String) : Sealer {
    private val cipher = DesktopStorageCipher(alias)
    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray) = cipher.encrypt(plaintext, associatedData)
    override fun decrypt(envelope: ByteArray, associatedData: ByteArray) = cipher.decrypt(envelope, associatedData)
    override fun destroyKey() = cipher.destroyKey()
}
