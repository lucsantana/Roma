// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.nostr

import java.io.File

/** Authenticated encryption for data at rest. The app backs it with DesktopStorageCipher (DPAPI on Windows). */
interface Sealer {
    fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray
    fun decrypt(envelope: ByteArray, associatedData: ByteArray): ByteArray
    fun destroyKey()
}

/** One sealed file, replaced atomically on every write. */
class SealedFile(private val file: File, private val sealer: Sealer, purpose: String) {
    private val associatedData = "roma-desktop:$purpose:v1".toByteArray()

    val exists: Boolean get() = file.isFile

    /** Null when there is no file; throws when the file exists but cannot be opened (lost key, damage). */
    fun read(): ByteArray? = if (file.isFile) sealer.decrypt(file.readBytes(), associatedData) else null

    @Synchronized
    fun write(plaintext: ByteArray) {
        val folder = file.absoluteFile.parentFile
        check(folder.isDirectory || folder.mkdirs()) { "Cannot create ${folder.path}" }
        val temp = File(folder, file.name + ".new")
        temp.writeBytes(sealer.encrypt(plaintext, associatedData))
        if (!temp.renameTo(file)) {
            check(!file.exists() || file.delete()) { "Cannot replace ${file.path}" }
            check(temp.renameTo(file)) { "Cannot write ${file.path}" }
        }
    }

    /** Deletes the file and the key, so a copy of the file made earlier can no longer be opened either. */
    @Synchronized
    fun destroy() {
        check(!file.exists() || file.delete()) { "Cannot delete ${file.path}" }
        File(file.absoluteFile.parentFile, file.name + ".new").delete()
        sealer.destroyKey()
    }
}
