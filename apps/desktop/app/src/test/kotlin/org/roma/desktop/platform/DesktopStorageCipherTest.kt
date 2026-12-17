// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.platform

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class DesktopStorageCipherTest {
    @Test fun sealsWithTheStoredKeyAndDestroyingItMakesDataUnreadable() {
        val folder = Files.createTempDirectory("roma-keys").toFile()
        try {
            val cipher = DesktopStorageCipher("test", folder)
            assertFalse(cipher.keyExists())
            val sealed = cipher.encrypt("segredo".toByteArray(), "a.secure".toByteArray())
            assertTrue(cipher.keyExists())
            assertFalse(String(sealed, Charsets.ISO_8859_1).contains("segredo"))
            // A new instance reads the same protected key from disk.
            assertArrayEquals("segredo".toByteArray(), DesktopStorageCipher("test", folder).decrypt(sealed, "a.secure".toByteArray()))
            assertThrows(Exception::class.java) { cipher.decrypt(sealed, "b.secure".toByteArray()) }
            val key = File(folder, "test.key")
            if (RomaPaths.isWindows) {
                assertTrue("DPAPI blob is larger than the raw key", key.length() > 32)
            } else {
                assertEquals(32L, key.length())
                assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(key.toPath())))
            }
            cipher.destroyKey()
            assertFalse(key.exists())
            assertThrows(Exception::class.java) { DesktopStorageCipher("test", folder).decrypt(sealed, "a.secure".toByteArray()) }
        } finally { folder.deleteRecursively() }
    }
}
