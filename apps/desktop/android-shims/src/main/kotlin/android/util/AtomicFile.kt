// SPDX-License-Identifier: GPL-3.0-or-later
package android.util

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Desktop AtomicFile with the Android contract: a write goes to "<name>.new", is flushed to disk
 * and then replaces the file in one rename, so readers see the old or the new bytes, never a mix.
 */
class AtomicFile(val baseFile: File) {
    private val newFile = File(baseFile.path + ".new")

    fun startWrite(): FileOutputStream {
        baseFile.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Cannot create ${it.path}") }
        return FileOutputStream(newFile)
    }

    fun finishWrite(stream: FileOutputStream) {
        stream.fd.sync()
        stream.close()
        try {
            Files.move(newFile.toPath(), baseFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(newFile.toPath(), baseFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun failWrite(stream: FileOutputStream) {
        runCatching { stream.close() }
        newFile.delete()
    }

    fun readFully(): ByteArray = baseFile.readBytes()

    fun delete() { baseFile.delete(); newFile.delete() }
}
